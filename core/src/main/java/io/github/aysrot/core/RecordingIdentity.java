// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.Locale;

/** Conservative cross-upload identity checks; unknown metadata never creates a match. */
public final class RecordingIdentity {
    private static final double MAX_DURATION_DELTA = 0.03;
    private static final long MIN_DURATION_DELTA_SECONDS = 8;

    private RecordingIdentity() {}

    /**
     * True only when title and artist agree after removing distribution noise, explicit
     * variants are compatible, known album metadata does not conflict, and durations
     * are close. Version labels remain part of the title identity.
     */
    public static boolean sameRecording(Track left, Track right) {
        if (left == null || right == null) return false;
        if (left.id != null && !left.id.isEmpty() && left.id.equals(right.id)) return true;

        String leftTitle = titleKey(left.title);
        String rightTitle = titleKey(right.title);
        String leftArtist = artistKey(left.artist);
        String rightArtist = artistKey(right.artist);
        if (leftTitle.isEmpty() || !leftTitle.equals(rightTitle)
                || leftArtist.isEmpty() || !leftArtist.equals(rightArtist)
                || left.durationSeconds <= 0 || right.durationSeconds <= 0
                || !RecordingVariant.of(left).compatibleWith(RecordingVariant.of(right))) {
            return false;
        }

        String leftAlbum = albumKey(left.albumTitle);
        String rightAlbum = albumKey(right.albumTitle);
        if (!leftAlbum.isEmpty() && !rightAlbum.isEmpty() && !leftAlbum.equals(rightAlbum)) {
            return false;
        }

        long delta = Math.abs(left.durationSeconds - right.durationSeconds);
        long allowed = Math.max(MIN_DURATION_DELTA_SECONDS,
                Math.round(Math.max(left.durationSeconds, right.durationSeconds)
                        * MAX_DURATION_DELTA));
        return delta <= allowed;
    }

    private static String titleKey(String value) {
        String normalized = normalize(value);
        // Strip distribution wrappers only; musical-version descriptors remain identity evidence.
        normalized = normalized.replaceAll("\\b(official audio|official video|lyrics video|lyric video|visualizer|audio|video|hd|4k)\\b", " ");
        return compact(normalized);
    }

    private static String artistKey(String value) {
        String normalized = normalize(value);
        normalized = normalized.replaceAll("\\b(topic|official artist channel)\\b", " ");
        return compact(normalized);
    }

    private static String albumKey(String value) {
        return compact(normalize(value));
    }

    private static String normalize(String value) {
        if (value == null) return "";
        return value.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    private static String compact(String value) {
        return value.replaceAll("\\s+", " ").trim();
    }
}
