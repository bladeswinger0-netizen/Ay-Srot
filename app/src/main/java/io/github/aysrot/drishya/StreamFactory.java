// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.drishya;

import android.net.Uri;
import android.os.Bundle;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.common.MimeTypes;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Plays one stream, or joins a silent video stream with its audio stream. */
@UnstableApi
final class StreamFactory implements MediaSource.Factory {
    private DrmSessionManagerProvider drmSessionManagerProvider;
    private LoadErrorHandlingPolicy loadErrorHandlingPolicy;

    static final String AUDIO = "audio";
    static final String HEADERS = "headers";
    /** The one caption to show, if any. Sent in extras because the session strips subtitle settings. */
    static final String CAPTION_URL = "captionUrl", CAPTION_LANG = "captionLang", CAPTION_NAME = "captionName";

    @Override
    public MediaSource createMediaSource(MediaItem item) {
        Bundle extras = item.requestMetadata.extras;
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0")
                .setAllowCrossProtocolRedirects(false)
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(30_000);
        String audio = null, captionUrl = null, captionLang = "", captionName = "";
        if (extras != null) {
            audio = extras.getString(AUDIO);
            captionUrl = extras.getString(CAPTION_URL);
            captionLang = extras.getString(CAPTION_LANG, "");
            captionName = extras.getString(CAPTION_NAME, "");
            Bundle headers = extras.getBundle(HEADERS);
            if (headers != null) {
                Map<String, String> map = new HashMap<>();
                for (String key : headers.keySet()) map.put(key, headers.getString(key, ""));
                http.setDefaultRequestProperties(map);
            }
        }
        ProgressiveMediaSource.Factory progressive = new ProgressiveMediaSource.Factory(http);
        if (drmSessionManagerProvider != null) {
            progressive.setDrmSessionManagerProvider(drmSessionManagerProvider);
        }
        if (loadErrorHandlingPolicy != null) {
            progressive.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy);
        }
        MediaSource main;
        if (captionUrl == null) {
            main = progressive.createMediaSource(item);
        } else {
            // The stock factory knows how to attach and parse a WebVTT track.
            MediaItem.SubtitleConfiguration caption = new MediaItem.SubtitleConfiguration.Builder(Uri.parse(captionUrl))
                    .setMimeType(MimeTypes.TEXT_VTT)
                    .setLanguage(captionLang.isEmpty() ? null : captionLang)
                    .setLabel(captionName.isEmpty() ? null : captionName)
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build();
            DefaultMediaSourceFactory subtitleFactory = new DefaultMediaSourceFactory(http);
            if (drmSessionManagerProvider != null) {
                subtitleFactory.setDrmSessionManagerProvider(drmSessionManagerProvider);
            }
            if (loadErrorHandlingPolicy != null) {
                subtitleFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy);
            }
            main = subtitleFactory.createMediaSource(
                    item.buildUpon().setSubtitleConfigurations(Collections.singletonList(caption)).build());
        }
        if (audio == null) return main;
        return new MergingMediaSource(main, progressive.createMediaSource(MediaItem.fromUri(Uri.parse(audio))));
    }

    @Override
    public MediaSource.Factory setDrmSessionManagerProvider(DrmSessionManagerProvider p) {
        if (p == null) throw new NullPointerException("drmSessionManagerProvider");
        drmSessionManagerProvider = p;
        return this;
    }

    @Override
    public MediaSource.Factory setLoadErrorHandlingPolicy(LoadErrorHandlingPolicy p) {
        if (p == null) throw new NullPointerException("loadErrorHandlingPolicy");
        loadErrorHandlingPolicy = p;
        return this;
    }

    @Override public int[] getSupportedTypes() { return new int[]{C.CONTENT_TYPE_OTHER}; }
}
