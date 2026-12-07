// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.drishya;

import android.content.Intent;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.List;

/** Holds the player so sound continues with the screen off or the app in the background. */
public final class PlaybackService extends MediaSessionService {
    private MediaSession session;

    @androidx.media3.common.util.UnstableApi
    @Override
    public void onCreate() {
        super.onCreate();
        ExoPlayer player = new ExoPlayer.Builder(this)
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
        session = new MediaSession.Builder(this, player).setCallback(new MediaSession.Callback() {
            @Override
            public ListenableFuture<List<MediaItem>> onAddMediaItems(
                    MediaSession s, MediaSession.ControllerInfo controller, List<MediaItem> items) {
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
    }

    @Override
    public MediaSession onGetSession(MediaSession.ControllerInfo controller) {
        return session;
    }

    @Override
    @androidx.media3.common.util.UnstableApi
    public void onTaskRemoved(Intent rootIntent) {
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

        // No active playback: release the session so external controllers disconnect.
        releaseSession();
        stopSelf();
    }

    private void releaseSession() {
        if (session == null) return;

        Player player = session.getPlayer();
        session.release();
        player.release();
        session = null;
    }

    @Override
    public void onDestroy() {
        releaseSession();
        super.onDestroy();
    }
}
