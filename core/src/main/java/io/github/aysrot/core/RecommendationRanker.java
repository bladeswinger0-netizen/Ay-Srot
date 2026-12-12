// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Stable, metadata-only ranking for Smart Mix candidates. */
public final class RecommendationRanker {
    private static final Set<String> NOISE = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "official", "video", "audio", "lyrics", "lyric",
                    "visualizer", "hd", "4k", "topic", "music",
                    "song", "songs", "full"
            ))
    );

    private RecommendationRanker() {}

    /**
     * Ranks candidates by artist and title token overlap.
     * Excludes the current and previously played IDs, removes duplicates,
     * and preserves discovery order when scores tie.
     */
    public static List<Track> rank(
            Track current, List<Track> candidates, Collection<String> excludedIds) {
        return rank(current, candidates, excludedIds, null);
    }

    /** Ranks with optional local listening feedback while preserving stable discovery ties. */
    public static List<Track> rank(Track current, List<Track> candidates,
                                   Collection<String> excludedIds,
                                   Map<String, SmartMixFeedback.Stats> feedback) {
        return rank(current, candidates, excludedIds, feedback, System.currentTimeMillis());
    }

    /** Deterministic clock-injected ranking for tests and time-aware preference decay. */
    public static List<Track> rank(Track current, List<Track> candidates,
                                   Collection<String> excludedIds,
                                   Map<String, SmartMixFeedback.Stats> feedback,
                                   long nowMillis) {
        if (candidates == null || candidates.isEmpty()) return new ArrayList<>();

        Set<String> excluded = new HashSet<>();
        if (excludedIds != null) {
            for (String id : excludedIds) {
                if (id != null && !id.isEmpty()) excluded.add(id);
            }
        }
        if (current != null && current.id != null && !current.id.isEmpty()) {
            excluded.add(current.id);
        }

        Set<String> currentTitle = tokens(current == null ? "" : current.title);
        Set<String> currentArtist = tokens(current == null ? "" : current.artist);
        String currentChannel = current == null ? "" : current.channelId;
        RecordingVariant currentVariant = RecordingVariant.of(current);

        Map<String, Scored> unique = new LinkedHashMap<>();
        int order = 0;
        for (Track candidate : candidates) {
            int discoveryOrder = order++;
            if (candidate == null || candidate.id == null || candidate.id.isEmpty()
                    || excluded.contains(candidate.id) || unique.containsKey(candidate.id)
                    || SmartMixFeedback.isRejected(
                            feedback == null ? null : feedback.get(candidate.id), nowMillis,
                            SmartMixFeedback.DEFAULT_HALF_LIFE_MILLIS)
                    || !currentVariant.compatibleWith(RecordingVariant.of(candidate))
                    || RecordingIdentity.sameRecording(current, candidate)
                    || duplicatesAcceptedRecording(candidate, unique)) {
                continue;
            }

            double score = overlap(currentArtist, tokens(candidate.artist)) * 5.0
                    + overlap(currentTitle, tokens(candidate.title)) * 2.0;
            score += UploadFreshness.bonus(candidate.uploadDate);
            if (feedback != null) score += SmartMixFeedback.adjustment(feedback.get(candidate.id),
                    nowMillis, SmartMixFeedback.DEFAULT_HALF_LIFE_MILLIS);

            if (!currentChannel.isEmpty() && currentChannel.equals(candidate.channelId)) {
                score -= 0.35;
            }

            unique.put(candidate.id, new Scored(candidate, score, discoveryOrder));
        }

        List<Scored> scored = new ArrayList<>(unique.values());
        scored.sort(Comparator
                .comparingDouble((Scored item) -> item.score).reversed()
                .thenComparingInt(item -> item.order));

        List<Track> result = new ArrayList<>(scored.size());
        for (Scored item : scored) result.add(item.track);
        return result;
    }

    private static boolean duplicatesAcceptedRecording(Track candidate,
                                                         Map<String, Scored> accepted) {
        for (Scored item : accepted.values()) {
            // Within one result batch, require matching publication metadata too;
            // otherwise keep both so freshness and provider ordering remain meaningful.
            if (item.track.uploadDate.equals(candidate.uploadDate)
                    && RecordingIdentity.sameRecording(item.track, candidate)) return true;
        }
        return false;
    }

    private static double overlap(Set<String> left, Set<String> right) {
        if (left.isEmpty() || right.isEmpty()) return 0.0;
        int common = 0;
        for (String token : left) {
            if (right.contains(token)) common++;
        }
        return (double) common / (left.size() + right.size() - common);
    }

    private static Set<String> tokens(String value) {
        Set<String> result = new HashSet<>();
        if (value == null || value.isEmpty()) return result;

        String normalized = value.toLowerCase(Locale.ROOT);
        for (String token : normalized.split("[^\\p{L}\\p{N}]+")) {
            if (token.length() > 1 && !NOISE.contains(token)) result.add(token);
        }
        return result;
    }

    private static final class Scored {
        final Track track;
        final double score;
        final int order;

        Scored(Track track, double score, int order) {
            this.track = track;
            this.score = score;
            this.order = order;
        }
    }
}
