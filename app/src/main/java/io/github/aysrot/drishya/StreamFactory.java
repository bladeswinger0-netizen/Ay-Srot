// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.drishya;

import android.net.Uri;
import android.os.Bundle;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy;

import java.util.HashMap;
import java.util.Map;

/** Plays one stream, or joins a silent video stream with its audio stream. */
final class StreamFactory implements MediaSource.Factory {
    static final String AUDIO = "audio";
    static final String HEADERS = "headers";

    @Override
    public MediaSource createMediaSource(MediaItem item) {
        Bundle extras = item.requestMetadata.extras;
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0")
                .setAllowCrossProtocolRedirects(false);
        String audio = null;
        if (extras != null) {
            audio = extras.getString(AUDIO);
            Bundle headers = extras.getBundle(HEADERS);
            if (headers != null) {
                Map<String, String> map = new HashMap<>();
                for (String key : headers.keySet()) map.put(key, headers.getString(key, ""));
                http.setDefaultRequestProperties(map);
            }
        }
        ProgressiveMediaSource.Factory progressive = new ProgressiveMediaSource.Factory(http);
        MediaSource main = progressive.createMediaSource(item);
        if (audio == null) return main;
        return new MergingMediaSource(main, progressive.createMediaSource(MediaItem.fromUri(Uri.parse(audio))));
    }

    @Override public MediaSource.Factory setDrmSessionManagerProvider(DrmSessionManagerProvider p) { return this; }

    @Override public MediaSource.Factory setLoadErrorHandlingPolicy(LoadErrorHandlingPolicy p) { return this; }

    @Override public int[] getSupportedTypes() { return new int[]{C.CONTENT_TYPE_OTHER}; }
}
