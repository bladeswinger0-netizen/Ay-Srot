// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

/** One search result. Views and upload date are optional: unknown is -1 and "". */
public final class Track {
    public final String id, title, artist;
    public final long durationSeconds;
    /** View count, or -1 when the source did not report one. */
    public final long viewCount;
    /** "YYYY-MM-DD" when exact, the source's own wording (such as "2 years ago") when not, "" when unknown. */
    public final String uploadDate;

    public Track(String id, String title, String artist, long durationSeconds) {
        this(id, title, artist, durationSeconds, -1, "");
    }

    public Track(String id, String title, String artist, long durationSeconds, long viewCount, String uploadDate) {
        this.id = id;
        this.title = title == null ? "" : title;
        this.artist = artist == null ? "" : artist;
        this.durationSeconds = Math.max(0, durationSeconds);
        this.viewCount = viewCount < 0 ? -1 : viewCount;
        this.uploadDate = uploadDate == null ? "" : uploadDate.trim();
    }
}
