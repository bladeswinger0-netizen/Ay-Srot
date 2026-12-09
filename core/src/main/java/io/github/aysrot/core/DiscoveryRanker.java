// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Stable metadata-based ranking for search and popular discovery. */
public final class DiscoveryRanker {
    private DiscoveryRanker() {}

    /** Rank search matches by title and artist relevance, preserving ties. */
    public static List<Track> rankSearch(String query, List<Track> candidates) {
        if (candidates == null || candidates.isEmpty()) return new ArrayList<>();

        String normalized = normalize(query);
        Set<String> queryTokens = tokens(normalized);
        Map<String, Scored> unique = new LinkedHashMap<>();
        int order = 0;

        for (Track track : candidates) {
            int discoveryOrder = order++;
            if (!valid(track) || unique.containsKey(track.id)) continue;

            String title = normalize(track.title);
            String artist = normalize(track.artist);
            int score = 0;

            if (!normalized.isEmpty()) {
                if (title.equals(normalized)) score += 100;
                else if (title.contains(normalized)) score += 70;

                if (!artist.isEmpty() && artist.equals(normalized)) score += 55;
                else if (!artist.isEmpty() && artist.contains(normalized)) score += 35;

                Set<String> titleTokens = tokens(title);
                Set<String> artistTokens = tokens(artist);
                int matched = 0;

                for (String token : queryTokens) {
                    boolean titleMatch = titleTokens.contains(token);
                    boolean artistMatch = artistTokens.contains(token);
                    if (titleMatch) score += 8;
                    if (artistMatch) score += 4;
                    if (titleMatch || artistMatch) matched++;
                }

                if (!queryTokens.isEmpty()) {
                    score += (matched * 20) / queryTokens.size();
                }
            }

            unique.put(track.id, new Scored(track, score, discoveryOrder));
        }

        List<Scored> scored = new ArrayList<>(unique.values());
        scored.sort(Comparator
                .comparingInt((Scored item) -> item.score).reversed()
                .thenComparingInt(item -> item.order));

        List<Track> result = new ArrayList<>(scored.size());
        for (Scored item : scored) result.add(item.track);
        return result;
    }

    /** Rank popular results by known views; unknown counts remain at the end. */
    public static List<Track> rankTrending(List<Track> candidates) {
        if (candidates == null || candidates.isEmpty()) return new ArrayList<>();

        Map<String, Scored> unique = new LinkedHashMap<>();
        int order = 0;

        for (Track track : candidates) {
            int discoveryOrder = order++;
            if (!valid(track) || unique.containsKey(track.id)) continue;
            unique.put(track.id, new Scored(track, 0, discoveryOrder));
        }

        List<Scored> scored = new ArrayList<>(unique.values());
        scored.sort((left, right) -> {
            long a = left.track.viewCount;
            long b = right.track.viewCount;

            if (a < 0 && b >= 0) return 1;
            if (a >= 0 && b < 0) return -1;

            if (a >= 0) {
                int popularity = Long.compare(b, a);
                if (popularity != 0) return popularity;
            }
            return Integer.compare(left.order, right.order);
        });

        List<Track> result = new ArrayList<>(scored.size());
        for (Scored item : scored) result.add(item.track);
        return result;
    }

    private static boolean valid(Track track) {
        return track != null && track.id != null && !track.id.trim().isEmpty();
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ");
    }

    private static Set<String> tokens(String value) {
        if (value == null || value.isEmpty()) return Collections.emptySet();
        return new HashSet<>(Arrays.asList(value.split("[^\\p{L}\\p{N}]+")));
    }

    private static final class Scored {
        final Track track;
        final int score;
        final int order;

        Scored(Track track, int score, int order) {
            this.track = track;
            this.score = score;
            this.order = order;
        }
    }
}
