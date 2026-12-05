// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** A playable audio URL. Send {@link #headers} with the playback request. */
public final class AudioSource {
    public final String url, mimeType;
    /** Kilobits per second, 0 if unknown. */
    public final int bitrateKbps;
    public final Map<String, String> headers;

    public AudioSource(String url, String mimeType, int bitrateKbps, Map<String, String> headers) {
        this.url = url;
        this.mimeType = mimeType == null ? "" : mimeType;
        this.bitrateKbps = Math.max(0, bitrateKbps);
        this.headers = Collections.unmodifiableMap(
                new LinkedHashMap<>(headers == null ? Collections.<String, String>emptyMap() : headers));
    }
}
