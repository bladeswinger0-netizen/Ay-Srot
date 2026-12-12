// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Combines probe relevance, independent query-family corroboration and metadata confidence. */
public final class SmartDiscoveryQualityRanker {
    private SmartDiscoveryQualityRanker() {}

    /** Search families are deliberately broader than literal query strings. */
    public enum ProbeKind {
        PRECISE(1.00), RELATED(0.88), ARTIST_FALLBACK(0.76),
        TITLE_FALLBACK(0.62), EXPLORATION(0.68), OTHER(0.70);
        final double weight;
        ProbeKind(double weight) { this.weight = weight; }
    }

    /** One query and the provider results returned for that query. */
    public static final class ProbeBatch {
        public final String query;
        public final List<Track> tracks;
        public final ProbeKind kind;

        public ProbeBatch(String query, List<Track> tracks) {
            this(query, tracks, classify(query, null));
        }

        public ProbeBatch(String query, List<Track> tracks, Track sourceTrack) {
            this(query, tracks, classify(query, sourceTrack));
        }

        public ProbeBatch(String query, List<Track> tracks, ProbeKind kind) {
            this.query = query == null ? "" : query;
            this.tracks = tracks == null ? new ArrayList<>() : new ArrayList<>(tracks);
            this.kind = kind == null ? ProbeKind.OTHER : kind;
        }
    }

    /** Rank unique candidates; unknown channel IDs do not consume diversity slots. */
    public static List<Track> rank(Track current, List<ProbeBatch> probes,
                                   Collection<String> excludedIds, int limit,
                                   int maxPerChannel) {
        if (probes == null || probes.isEmpty() || limit <= 0) return new ArrayList<>();
        Set<String> excluded = new HashSet<>();
        if (excludedIds != null) for (String id : excludedIds) {
            if (id != null && !id.trim().isEmpty()) excluded.add(id);
        }
        if (current != null && current.id != null) excluded.add(current.id);

        Map<String, Score> scores = new LinkedHashMap<>();
        int order = 0;
        for (ProbeBatch probe : probes) {
            if (probe == null || probe.tracks.isEmpty()) continue;
            List<Track> batch = DiscoveryRanker.rankSearch(probe.query, probe.tracks);
            int position = 0;
            for (Track track : batch) {
                int rankPosition = position++;
                if (track == null || track.id == null || track.id.trim().isEmpty()
                        || excluded.contains(track.id)) continue;
                Score score = scores.get(track.id);
                if (score == null) {
                    score = new Score(track, order++);
                    scores.put(track.id, score);
                } else {
                    score.track = enrichMissingMetadata(score.track, track);
                }
                score.relevance = Math.max(score.relevance,
                        (1000.0 / (rankPosition + 1)) * probe.kind.weight);
                score.probeKinds.add(probe.kind);
                score.metadata = Math.max(score.metadata, metadataConfidence(score.track));
            }
        }

        List<Score> ranked = new ArrayList<>(scores.values());
        ranked.sort(Comparator.comparingDouble(Score::value).reversed()
                .thenComparingInt(item -> item.order));
        List<Track> result = new ArrayList<>();
        Map<String, Integer> channels = new HashMap<>();
        int channelLimit = Math.max(1, maxPerChannel);
        for (Score item : ranked) {
            if (result.size() >= limit) break;
            String channel = item.track.channelId;
            if (channel != null && !channel.isEmpty()) {
                int count = channels.containsKey(channel) ? channels.get(channel) : 0;
                if (count >= channelLimit) continue;
                channels.put(channel, count + 1);
            }
            result.add(item.track);
        }
        return result;
    }

    private static ProbeKind classify(String query, Track sourceTrack) {
        String value = normalize(query);
        if (value.contains("similar artists")) return ProbeKind.EXPLORATION;
        if (value.contains("similar songs") || value.contains("related songs")) {
            return ProbeKind.RELATED;
        }
        if (value.endsWith(" songs")) return ProbeKind.ARTIST_FALLBACK;
        if (sourceTrack != null && !sourceTrack.title.trim().isEmpty()
                && value.equals(normalize(sourceTrack.title))) return ProbeKind.TITLE_FALLBACK;
        if (!value.isEmpty()) return ProbeKind.PRECISE;
        return ProbeKind.OTHER;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ");
    }

    /**
     * Merge only missing descriptive fields from another result for the same provider ID.
     * First-known values win: a later probe cannot silently replace conflicting metadata.
     * Popularity and upload-date fields are carried only when absent and never affect ranking.
     */
    private static Track enrichMissingMetadata(Track known, Track incoming) {
        if (known == null) return incoming;
        if (incoming == null) return known;
        String title = present(known.title) ? known.title : incoming.title;
        String artist = present(known.artist) ? known.artist : incoming.artist;
        long duration = known.durationSeconds > 0
                ? known.durationSeconds : incoming.durationSeconds;
        String channel = present(known.channelId) ? known.channelId : incoming.channelId;
        String album = present(known.albumTitle) ? known.albumTitle : incoming.albumTitle;
        long views = known.viewCount >= 0 ? known.viewCount : incoming.viewCount;
        String uploadDate = present(known.uploadDate) ? known.uploadDate : incoming.uploadDate;
        return new Track(known.id, title, artist, duration, views, uploadDate, channel, album);
    }

    private static boolean present(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static double metadataConfidence(Track track) {
        double score = 0.0;
        if (track.title != null && !track.title.trim().isEmpty()) score += 1.0;
        if (track.artist != null && !track.artist.trim().isEmpty()) score += 1.0;
        if (track.durationSeconds > 0) score += 0.5;
        if (track.channelId != null && !track.channelId.isEmpty()) score += 0.5;
        if (track.albumTitle != null && !track.albumTitle.isEmpty()) score += 0.5;
        return score;
    }

    private static final class Score {
        Track track;
        final int order;
        double relevance;
        final Set<ProbeKind> probeKinds = new HashSet<>();
        double metadata;
        Score(Track track, int order) { this.track = track; this.order = order; }
        double value() {
            // Only distinct evidence families corroborate. The bonus is weighted by
            // family quality, so several weak fallbacks cannot outweigh a precise match.
            double strongest = 0.0;
            double supporting = 0.0;
            for (ProbeKind kind : probeKinds) {
                if (kind.weight > strongest) {
                    supporting += strongest;
                    strongest = kind.weight;
                } else {
                    supporting += kind.weight;
                }
            }
            return relevance + Math.min(60.0, supporting * 20.0)
                    + Math.min(3.5, metadata) * 3.0;
        }
    }
}
