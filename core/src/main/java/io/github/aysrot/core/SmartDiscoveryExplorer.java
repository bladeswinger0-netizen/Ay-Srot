// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Deterministic, bounded exploration that occasionally promotes a credible new voice. */
public final class SmartDiscoveryExplorer {
    private SmartDiscoveryExplorer() {}

    /**
     * Keeps the ranked order except at each exploration interval, where one later
     * candidate with a new channel (or artist when channels are unknown) is promoted.
     * The candidate must already be in the quality-ranked input; no weak result is invented.
     */
    public static List<Track> interleave(List<Track> ranked, int limit, int interval) {
        List<Track> result = new ArrayList<>();
        if (ranked == null || ranked.isEmpty() || limit <= 0) return result;
        int cadence = Math.max(2, interval);
        List<Track> remaining = new ArrayList<>();
        for (Track track : ranked) if (track != null) remaining.add(track);
        Set<String> usedIds = new HashSet<>();
        Set<String> channels = new HashSet<>();
        Set<String> artists = new HashSet<>();

        while (!remaining.isEmpty() && result.size() < limit) {
            boolean exploreSlot = (result.size() + 1) % cadence == 0;
            int chosen = 0;
            if (exploreSlot && !isNovel(remaining.get(0), channels, artists)) {
                for (int i = 1; i < remaining.size(); i++) {
                    if (isNovel(remaining.get(i), channels, artists)) {
                        chosen = i;
                        break;
                    }
                }
            }
            Track selected = remaining.remove(chosen);
            if (selected.id == null || selected.id.isEmpty() || !usedIds.add(selected.id)) continue;
            result.add(selected);
            if (!selected.channelId.isEmpty()) channels.add(selected.channelId);
            if (!selected.artist.trim().isEmpty()) artists.add(normalize(selected.artist));
        }
        return result;
    }

    private static boolean isNovel(Track candidate, Set<String> channels, Set<String> artists) {
        boolean newChannel = !candidate.channelId.isEmpty()
                && !channels.contains(candidate.channelId);
        boolean newArtist = !candidate.artist.trim().isEmpty()
                && !artists.contains(normalize(candidate.artist));
        return newChannel || (candidate.channelId.isEmpty() && newArtist);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT)
                .replaceAll("\\s+", " ");
    }
}
