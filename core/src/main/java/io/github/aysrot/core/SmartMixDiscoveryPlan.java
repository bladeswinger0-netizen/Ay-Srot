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
        LinkedHashSet<String> queries = new LinkedHashSet<>();
        if (track == null) return new ArrayList<>();

        String title = clean(track.title);
        String artist = clean(track.artist);
        String combined = join(title, artist);

        if (!title.isEmpty() && !artist.isEmpty()) {
            add(queries, combined);
            add(queries, combined + " similar songs");
        }
        if (!artist.isEmpty()) add(queries, artist + " songs");
        if (!title.isEmpty()) {
            add(queries, title);
            add(queries, title + " related songs");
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
