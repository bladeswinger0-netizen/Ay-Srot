// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

/** A subtitle track offered by the source (WebVTT). */
public final class Caption {
    public final String url, language, name;
    /** True for machine-made captions. */
    public final boolean auto;

    public Caption(String url, String language, String name, boolean auto) {
        this.url = url;
        this.language = language == null ? "" : language;
        this.name = name == null || name.isEmpty() ? this.language : name;
        this.auto = auto;
    }
}
