// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.drishya;

import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.List;

/** Holds playback beyond the Activity lifecycle and periodically saves its position. */
public final class PlaybackService extends MediaSessionService {
    private MediaSession session;
    private Library library;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // Last known position belongs to the outgoing item until a new item is captured.
    private String trackedMediaId;
    private long trackedPositionMs;
    private long trackedDurationMs;

    private final Runnable positionSaver = new Runnable() {
        @Override public void run() {
            captureAndPersistCurrentPosition();
            if (session != null) handler.postDelayed(this, 5_000L);
        }
    };

    @androidx.media3.common.util.UnstableApi
    @Override
    public void onCreate() {
        super.onCreate();
        library = new Library(this);

        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(20_000, 60_000, 1_500, 4_000)
                .build();

        ExoPlayer player = new ExoPlayer.Builder(this)
                .setLoadControl(loadControl)
                .setMediaSourceFactory(new StreamFactory())
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(), true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .setSeekBackIncrementMs(10_000)
                .setSeekForwardIncrementMs(10_000)
                .build();

        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                captureAndPersistCurrentPosition();
            }

            @Override public void onIsPlayingChanged(boolean isPlaying) {
                captureAndPersistCurrentPosition();
            }

            @Override public void onPositionDiscontinuity(
                    Player.PositionInfo oldPosition,
                    Player.PositionInfo newPosition,
                    int reason) {
                MediaItem oldItem = oldPosition.mediaItem;
                if (oldItem != null && oldItem.mediaId != null
                        && oldItem.mediaId.equals(trackedMediaId)) {
                    trackedPositionMs = Math.max(0L, oldPosition.positionMs);
                    persistTrackedPosition();
                }
                captureAndPersistCurrentPosition();
            }

            @Override public void onMediaItemTransition(MediaItem item, int reason) {
                // captureAndPersist saves the previous snapshot before adopting the new ID.
                captureAndPersistCurrentPosition();
            }
        });

        session = new MediaSession.Builder(this, player)
                .setCallback(new MediaSession.Callback() {
                    @Override
                    public ListenableFuture<List<MediaItem>> onAddMediaItems(
                            MediaSession s, MediaSession.ControllerInfo controller,
                            List<MediaItem> items) {
                        List<MediaItem> out = new ArrayList<>();

                        // Only this app may choose what is played.
                        if (!getPackageName().equals(controller.getPackageName())) {
                            return Futures.immediateFuture(out);
                        }
                        if (items == null) {
                            return Futures.immediateFailedFuture(
                                    new IllegalArgumentException("Media items are missing"));
                        }

                        for (MediaItem item : items) {
                            if (item == null || item.requestMetadata == null
                                    || item.requestMetadata.mediaUri == null) {
                                return Futures.immediateFailedFuture(
                                        new IllegalArgumentException("Media item has no request URI"));
                            }

                            android.net.Uri mediaUri = item.requestMetadata.mediaUri;
                            String scheme = mediaUri.getScheme();
                            String host = mediaUri.getHost();

                            if ((!"https".equalsIgnoreCase(scheme)
                                    && !"http".equalsIgnoreCase(scheme))
                                    || host == null || host.isEmpty()) {
                                return Futures.immediateFailedFuture(
                                        new IllegalArgumentException("Unsupported media URI scheme"));
                            }

                            out.add(item.buildUpon().setUri(mediaUri).build());
                        }
                        return Futures.immediateFuture(out);
                    }
                }).build();

        handler.postDelayed(positionSaver, 5_000L);
    }

    private void captureAndPersistCurrentPosition() {
        if (session == null || library == null) return;

        Player player = session.getPlayer();
        MediaItem item = player.getCurrentMediaItem();

        if (item == null || item.mediaId == null || item.mediaId.isEmpty()) return;

        String mediaId = item.mediaId;

        // Flush the previous item's snapshot before changing ownership of the snapshot.
        if (trackedMediaId != null && !trackedMediaId.equals(mediaId)) {
            persistTrackedPosition();
        }

        trackedMediaId = mediaId;
        trackedPositionMs = Math.max(0L, player.getCurrentPosition());

        long duration = player.getDuration();
        trackedDurationMs = duration == C.TIME_UNSET || duration < 0L ? 0L : duration;

        persistTrackedPosition();
    }

    private void persistTrackedPosition() {
        persistPosition(trackedMediaId, trackedPositionMs, trackedDurationMs);
    }

    private void persistPosition(String mediaId, long positionMs, long durationMs) {
        if (library == null || mediaId == null || mediaId.isEmpty()) return;

        try {
            library.position(mediaId, Math.max(0L, positionMs), Math.max(0L, durationMs));
        } catch (RuntimeException ignored) {
            // A persistence failure must never interrupt playback.
        }
    }

    @Override
    public MediaSession onGetSession(MediaSession.ControllerInfo controller) {
        return session;
    }

    @Override
    @androidx.media3.common.util.UnstableApi
    public void onTaskRemoved(Intent rootIntent) {
        captureAndPersistCurrentPosition();

        if (session != null && isPlaybackOngoing()) {
            Player player = session.getPlayer();
            int state = player.getPlaybackState();

            // Preserve active playback, including a stream that is buffering.
            if (player.getPlayWhenReady()
                    && state != Player.STATE_IDLE
                    && state != Player.STATE_ENDED) {
                return;
            }
        }

        releaseSession();
        stopSelf();
    }

    private void releaseSession() {
        if (session == null) return;

        captureAndPersistCurrentPosition();
        handler.removeCallbacks(positionSaver);

        Player player = session.getPlayer();
        session.release();
        player.release();
        session = null;
    }

    @Override
    public void onDestroy() {
        releaseSession();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
