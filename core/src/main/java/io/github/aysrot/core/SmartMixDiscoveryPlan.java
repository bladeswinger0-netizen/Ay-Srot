// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Builds a small, deterministic set of independent search probes for Smart Mix. */
public final class SmartMixDiscoveryPlan {
    private SmartMixDiscoveryPlan() {}

    /**
     * Prefer precise title/artist searches, then broaden without issuing duplicate
     * queries. Missing metadata never produces an empty or punctuation-only probe.
     */
    public static List<String> queries(Track track) {
        return queries(track, SmartMixIntent.SIMILAR_TRACKS);
    }

    /** Builds probes in the order appropriate to an explicit, session-stable intent. */
    public static List<String> queries(Track track, SmartMixIntent intent) {
        LinkedHashSet<String> queries = new LinkedHashSet<>();
        if (track == null) return new ArrayList<>();

        String title = clean(track.title);
        String artist = clean(track.artist);
        String combined = join(title, artist);
        SmartMixIntent selected = intent == null
                ? SmartMixIntent.SIMILAR_TRACKS : intent;

        if (selected == SmartMixIntent.MORE_FROM_ARTIST && !artist.isEmpty()) {
            add(queries, artist + " songs");
            add(queries, combined);
            add(queries, combined + " similar songs");
            if (!title.isEmpty()) {
                add(queries, title);
                add(queries, title + " related songs");
            }
        } else if (selected == SmartMixIntent.DISCOVER_ARTISTS && !artist.isEmpty()) {
            add(queries, artist + " similar artists songs");
            add(queries, combined + " similar songs");
            add(queries, artist + " songs");
            if (!title.isEmpty()) {
                add(queries, title + " related songs");
                add(queries, title);
            }
        } else {
            if (!title.isEmpty() && !artist.isEmpty()) {
                add(queries, combined);
                add(queries, combined + " similar songs");
            }
            if (!artist.isEmpty()) add(queries, artist + " songs");
            if (!title.isEmpty()) {
                add(queries, title);
                add(queries, title + " related songs");
            }
        }
        return new ArrayList<>(queries);
    }

    private static void add(LinkedHashSet<String> queries, String value) {
        String cleaned = clean(value);
        if (!cleaned.isEmpty()) queries.add(cleaned);
    }

    private static String join(String left, String right) {
        if (left.isEmpty()) return right;
        if (right.isEmpty()) return left;
        return left + " " + right;
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ");
    }
}
