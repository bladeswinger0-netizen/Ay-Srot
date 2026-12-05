// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

/** One search result. */
public final class Track {
    public final String id, title, artist;
    public final long durationSeconds;

    public Track(String id, String title, String artist, long durationSeconds) {
        this.id = id;
        this.title = title == null ? "" : title;
        this.artist = artist == null ? "" : artist;
        this.durationSeconds = Math.max(0, durationSeconds);
    }
}
