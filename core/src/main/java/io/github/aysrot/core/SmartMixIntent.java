// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

/** Explicit listener-selected discovery direction; never inferred from playback telemetry. */
public enum SmartMixIntent {
    SIMILAR_TRACKS("Similar tracks"),
    MORE_FROM_ARTIST("More from this artist"),
    DISCOVER_ARTISTS("Discover new artists");

    private final String label;

    SmartMixIntent(String label) { this.label = label; }

    public String label() { return label; }

    /** Safely restores persisted values while remaining compatible with older installs. */
    public static SmartMixIntent fromStored(String value) {
        if (value == null) return SIMILAR_TRACKS;
        try { return valueOf(value.trim()); }
        catch (IllegalArgumentException ignored) { return SIMILAR_TRACKS; }
    }
}
