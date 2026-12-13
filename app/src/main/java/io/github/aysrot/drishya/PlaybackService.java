// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.drishya;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.PlaybackException;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;
import androidx.media3.common.util.UnstableApi;

import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import io.github.aysrot.core.AudioSource;
import io.github.aysrot.core.Caption;
import io.github.aysrot.core.Resolved;
import io.github.aysrot.core.SrotEngine;
import io.github.aysrot.core.VideoSource;

/** Holds playback beyond the Activity lifecycle and periodically saves its position. */
@UnstableApi
public final class PlaybackService extends MediaSessionService {
    static final String ACTION_RECOVERY_STATUS = "io.github.aysrot.drishya.PLAYBACK_RECOVERY_STATUS";
    static final String EXTRA_RECOVERY_MEDIA_ID = "mediaId";
    static final String EXTRA_RECOVERY_STATE = "state";
    static final String EXTRA_RECOVERY_MESSAGE = "message";
    private static final long NO_GENERATION = Long.MIN_VALUE;

    private MediaSession session;
    private Library library;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor recoveryWorker = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1),
            task -> {
                Thread thread = new Thread(task, "srot-service-recovery");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.AbortPolicy());
    private long recoveryGeneration;
    private long activeItemToken = NO_GENERATION;
    private String activeRecoveryMediaId;
    private int transientRecoveryAttempts;
    private int expiredRecoveryAttempts;
    private Runnable delayedRecovery;
    private String pendingRecoveryMediaId;
    private long pendingRecoveryGeneration = -1L;
    private long pendingRecoveryToken = NO_GENERATION;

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
                if (isPlaying) completeRecoveryIfPlaying(player);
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
                // An Activity-generated token changes on every explicit play/reload. A service
                // recovery replacement preserves it, so it cannot invalidate its own result.
                adoptRecoveryGeneration(item);
                captureAndPersistCurrentPosition();
            }

            @Override public void onPlayerError(PlaybackException error) {
                recoverPlayback(player, error);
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


    private long itemToken(MediaItem item) {
        if (item == null || item.requestMetadata == null
                || item.requestMetadata.extras == null) return NO_GENERATION;
        return item.requestMetadata.extras.getLong(StreamFactory.RECOVERY_GENERATION, NO_GENERATION);
    }

    private void adoptRecoveryGeneration(MediaItem item) {
        long token = itemToken(item);
        String mediaId = item == null ? null : item.mediaId;
        if (token == activeItemToken && java.util.Objects.equals(mediaId, activeRecoveryMediaId)) return;

        activeItemToken = token;
        activeRecoveryMediaId = mediaId;
        recoveryGeneration++;
        transientRecoveryAttempts = 0;
        expiredRecoveryAttempts = 0;
        pendingRecoveryMediaId = null;
        pendingRecoveryGeneration = -1L;
        pendingRecoveryToken = NO_GENERATION;
        if (delayedRecovery != null) handler.removeCallbacks(delayedRecovery);
        delayedRecovery = null;
    }

    private void markRecoveryPlaybackPending(String mediaId, long generation, long token) {
        pendingRecoveryMediaId = mediaId;
        pendingRecoveryGeneration = generation;
        pendingRecoveryToken = token;
    }

    private void completeRecoveryIfPlaying(ExoPlayer player) {
        if (pendingRecoveryMediaId == null || session == null
                || session.getPlayer() != player || !player.getPlayWhenReady()) return;
        MediaItem item = player.getCurrentMediaItem();
        if (item == null || !pendingRecoveryMediaId.equals(item.mediaId)
                || pendingRecoveryGeneration != recoveryGeneration
                || pendingRecoveryToken != itemToken(item)) return;
        sendRecoveryStatus(pendingRecoveryMediaId, "recovered", null);
        pendingRecoveryMediaId = null;
        pendingRecoveryGeneration = -1L;
        pendingRecoveryToken = NO_GENERATION;
    }

    private void sendRecoveryStatus(String mediaId, String state, String message) {
        Intent intent = new Intent(ACTION_RECOVERY_STATUS)
                .setPackage(getPackageName())
                .putExtra(EXTRA_RECOVERY_MEDIA_ID, mediaId)
                .putExtra(EXTRA_RECOVERY_STATE, state);
        if (message != null) intent.putExtra(EXTRA_RECOVERY_MESSAGE, message);
        sendBroadcast(intent);
    }

    private static boolean isTransientNetworkError(PlaybackException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException || cause instanceof UnknownHostException
                    || cause instanceof ConnectException || cause instanceof SocketException) return true;
        }
        return false;
    }

    private static boolean isExpiredStreamResponse(PlaybackException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpDataSource.InvalidResponseCodeException) {
                int code = ((HttpDataSource.InvalidResponseCodeException) cause).responseCode;
                if (code == 403 || code == 410) return true;
            }
        }
        return false;
    }

    private void failRecovery(String mediaId, String message) {
        if (mediaId != null && mediaId.equals(pendingRecoveryMediaId)) {
            pendingRecoveryMediaId = null;
            pendingRecoveryGeneration = -1L;
            pendingRecoveryToken = NO_GENERATION;
        }
        sendRecoveryStatus(mediaId, "failed", message);
    }

    private void recoverPlayback(ExoPlayer player, PlaybackException error) {
        if (session == null || player == null) return;
        MediaItem item = player.getCurrentMediaItem();
        if (item == null || item.mediaId == null || item.mediaId.isEmpty()) return;
        adoptRecoveryGeneration(item);

        final String mediaId = item.mediaId;
        final long generation = recoveryGeneration;
        final long token = itemToken(item);
        final long position = Math.max(0L, player.getCurrentPosition());

        if (!player.getPlayWhenReady()) {
            failRecovery(mediaId, "Playback stopped. Press play to try again.");
            return;
        }

        if (isTransientNetworkError(error)) {
            if (transientRecoveryAttempts >= 1) {
                failRecovery(mediaId, "Network recovery failed. Try another quality.");
                return;
            }
            transientRecoveryAttempts++;
            sendRecoveryStatus(mediaId, "retrying", null);
            if (delayedRecovery != null) handler.removeCallbacks(delayedRecovery);
            delayedRecovery = () -> {
                delayedRecovery = null;
                if (!isRecoveryCurrent(player, mediaId, generation, token)) return;
                if (!player.getPlayWhenReady()) {
                    failRecovery(mediaId, "Playback was paused. Press play to resume.");
                    return;
                }
                try {
                    markRecoveryPlaybackPending(mediaId, generation, token);
                    player.setMediaItem(item, position);
                    player.prepare();
                    if (player.getPlayWhenReady()) player.play();
                } catch (RuntimeException failure) {
                    failRecovery(mediaId, "Network recovery failed. Try another quality.");
                }
            };
            handler.postDelayed(delayedRecovery, 1_200L);
            return;
        }

        if (!isExpiredStreamResponse(error)) {
            failRecovery(mediaId, "Playback failed. Try another quality.");
            return;
        }
        if (expiredRecoveryAttempts >= 1) {
            failRecovery(mediaId, "Stream link remains unavailable. Try another quality.");
            return;
        }
        expiredRecoveryAttempts++;
        sendRecoveryStatus(mediaId, "refreshing", null);

        try {
            recoveryWorker.execute(() -> {
                Resolved fresh;
                try (SrotEngine.Lease lease = ((App) getApplication()).acquireEngine()) {
                    SrotEngine engine = lease.engine();
                    engine.invalidate(mediaId);
                    fresh = engine.resolve(mediaId);
                } catch (Exception failure) {
                    handler.post(() -> {
                        if (isRecoveryCurrent(player, mediaId, generation, token))
                            failRecovery(mediaId, "Could not refresh the stream. Try another quality.");
                    });
                    return;
                }

                final Resolved resolved = fresh;
                handler.post(() -> {
                    if (!isRecoveryCurrent(player, mediaId, generation, token)) return;
                    if (!player.getPlayWhenReady()) {
                        failRecovery(mediaId, "Playback was paused. Press play to resume.");
                        return;
                    }
                    MediaItem replacement = refreshedItem(item, resolved);
                    if (replacement == null) {
                        failRecovery(mediaId, "No refreshed stream is available. Try another quality.");
                        return;
                    }
                    try {
                        markRecoveryPlaybackPending(mediaId, generation, token);
                        player.setMediaItem(replacement, position);
                        player.prepare();
                        if (player.getPlayWhenReady()) player.play();
                    } catch (RuntimeException failure) {
                        failRecovery(mediaId, "Could not apply the refreshed stream. Try another quality.");
                    }
                });
            });
        } catch (RejectedExecutionException busy) {
            failRecovery(mediaId, "Playback recovery is busy. Try another quality.");
        }
    }

    private boolean isRecoveryCurrent(ExoPlayer player, String mediaId, long generation, long token) {
        if (session == null || session.getPlayer() != player || recoveryGeneration != generation) return false;
        MediaItem now = player.getCurrentMediaItem();
        return now != null && mediaId.equals(now.mediaId) && itemToken(now) == token;
    }

    private MediaItem refreshedItem(MediaItem previous, Resolved fresh) {
        if (previous == null || fresh == null || fresh.track == null) return null;
        int wanted = library.maxHeight();
        VideoSource video = wanted == 0 ? null : fresh.video(wanted);
        AudioSource audio = fresh.best(256);
        if (video == null && audio == null) video = fresh.video(720);
        if (video == null && audio == null) return null;

        Uri uri = Uri.parse(video != null ? video.url : audio.url);
        Bundle extras = previous.requestMetadata != null && previous.requestMetadata.extras != null
                ? new Bundle(previous.requestMetadata.extras) : new Bundle();
        Map<String, String> headers = video == null ? audio.headers : video.headers;
        Bundle primaryHeaders = new Bundle();
        for (Map.Entry<String, String> entry : headers.entrySet())
            primaryHeaders.putString(entry.getKey(), entry.getValue());
        extras.putBundle(StreamFactory.HEADERS, primaryHeaders);

        if (video != null && !video.hasAudio) {
            if (audio == null) return null;
            extras.putString(StreamFactory.AUDIO, audio.url);
            Bundle audioHeaders = new Bundle();
            for (Map.Entry<String, String> entry : audio.headers.entrySet())
                audioHeaders.putString(entry.getKey(), entry.getValue());
            extras.putBundle(StreamFactory.AUDIO_HEADERS, audioHeaders);
        } else {
            extras.remove(StreamFactory.AUDIO);
            extras.remove(StreamFactory.AUDIO_HEADERS);
        }

        // A refreshed stream must never retain an expired subtitle URL. Preserve the user's
        // selected language/name when the backend offers a corresponding fresh caption.
        String oldLanguage = extras.getString(StreamFactory.CAPTION_LANG, "");
        String oldName = extras.getString(StreamFactory.CAPTION_NAME, "");
        Caption selected = null;
        if (!oldLanguage.isEmpty()) {
            for (Caption caption : fresh.captions) {
                if (caption.language.equalsIgnoreCase(oldLanguage)
                        && caption.name.equalsIgnoreCase(oldName)) {
                    selected = caption;
                    break;
                }
            }
            if (selected == null) {
                for (Caption caption : fresh.captions) {
                    if (caption.language.equalsIgnoreCase(oldLanguage)) {
                        selected = caption;
                        break;
                    }
                }
            }
        }
        if (selected != null && selected.url != null && !selected.url.isEmpty()) {
            extras.putString(StreamFactory.CAPTION_URL, selected.url);
            extras.putString(StreamFactory.CAPTION_LANG, selected.language);
            extras.putString(StreamFactory.CAPTION_NAME, selected.name);
        } else {
            extras.remove(StreamFactory.CAPTION_URL);
            extras.remove(StreamFactory.CAPTION_LANG);
            extras.remove(StreamFactory.CAPTION_NAME);
        }

        MediaItem.RequestMetadata request = new MediaItem.RequestMetadata.Builder()
                .setMediaUri(uri).setExtras(extras).build();
        return previous.buildUpon().setUri(uri).setRequestMetadata(request)
                .setMediaMetadata(previous.mediaMetadata).build();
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
        if (session != null) {
            captureAndPersistCurrentPosition();
            handler.removeCallbacks(positionSaver);
            Player player = session.getPlayer();
            session.release();
            player.release();
            session = null;
        }
        if (delayedRecovery != null) handler.removeCallbacks(delayedRecovery);
        delayedRecovery = null;
        recoveryGeneration++;
        pendingRecoveryMediaId = null;
        pendingRecoveryGeneration = -1L;
        pendingRecoveryToken = NO_GENERATION;
        recoveryWorker.shutdownNow();
    }

    @Override
    public void onDestroy() {
        releaseSession();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
