// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** A video stream. When {@link #hasAudio} is false, play it together with an {@link AudioSource}. */
public final class VideoSource {
    public final String url;
    public final int height;
    public final boolean hasAudio;
    public final Map<String, String> headers;

    public VideoSource(String url, int height, boolean hasAudio, Map<String, String> headers) {
        this.url = url;
        this.height = Math.max(0, height);
        this.hasAudio = hasAudio;
        this.headers = Collections.unmodifiableMap(
                new LinkedHashMap<>(headers == null ? Collections.<String, String>emptyMap() : headers));
    }
}
