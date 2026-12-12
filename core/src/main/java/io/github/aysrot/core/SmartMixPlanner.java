// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Locale;
import java.util.Map;

/** Deterministic policy for filling and consuming the automatic Smart Mix queue. */
public final class SmartMixPlanner {
    public static final int MAX_QUEUE_SIZE = 20;
    public static final int MAX_PER_CHANNEL = 2;
    /** Avoid filling a short automatic queue with one artist when alternatives exist. */
    public static final int MAX_PER_ARTIST = 2;

    private SmartMixPlanner() {}

    /** Adds ranked candidates without disturbing existing queue order. */
    public static int append(List<Track> destination, List<Track> candidates,
                             Track current, List<String> playedIds,
                             List<Track> manualQueue) {
        return append(destination, candidates, current, playedIds, manualQueue, null);
    }

    public static int append(List<Track> destination, List<Track> candidates,
                             Track current, List<String> playedIds,
                             List<Track> manualQueue,
                             Map<String, SmartMixFeedback.Stats> feedback) {
        if (destination == null || candidates == null
                || destination.size() >= MAX_QUEUE_SIZE) return 0;

        Set<String> blocked = new HashSet<>();
        addTrackIds(blocked, destination);
        addTrackIds(blocked, manualQueue);
        if (playedIds != null) {
            for (String id : playedIds) if (validId(id)) blocked.add(id);
        }
        if (current != null && validId(current.id)) blocked.add(current.id);

        java.util.Map<String, Integer> byChannel = new java.util.HashMap<>();
        java.util.Map<String, Integer> byArtist = new java.util.HashMap<>();
        for (Track track : destination) {
            if (track == null) continue;
            if (!track.channelId.isEmpty()) {
                byChannel.put(track.channelId, byChannel.getOrDefault(track.channelId, 0) + 1);
            }
            String artist = artistKey(track);
            if (!artist.isEmpty()) byArtist.put(artist, byArtist.getOrDefault(artist, 0) + 1);
        }

        int added = 0;
        for (Track candidate : RecommendationRanker.rank(current, candidates, playedIds, feedback)) {
            if (destination.size() >= MAX_QUEUE_SIZE) break;
            if (candidate == null || !validId(candidate.id) || !blocked.add(candidate.id)) continue;
            String artist = artistKey(candidate);
            if ((!candidate.channelId.isEmpty()
                    && byChannel.getOrDefault(candidate.channelId, 0) >= MAX_PER_CHANNEL)
                    || (!artist.isEmpty()
                    && byArtist.getOrDefault(artist, 0) >= MAX_PER_ARTIST)) {
                blocked.remove(candidate.id);
                continue;
            }
            destination.add(candidate);
            added++;
            if (!candidate.channelId.isEmpty()) {
                byChannel.put(candidate.channelId, byChannel.getOrDefault(candidate.channelId, 0) + 1);
            }
            if (!artist.isEmpty()) byArtist.put(artist, byArtist.getOrDefault(artist, 0) + 1);
        }
        return added;
    }

    /**
     * Peeks at the next eligible automatic item using the exact handoff policy.
     * The caller's queue is never mutated; this is suitable for advance preparation.
     */
    public static Track peekNext(List<Track> smartQueue, Track current,
                                 List<String> playedIds, List<Track> manualQueue,
                                 Map<String, SmartMixFeedback.Stats> feedback) {
        if (smartQueue == null || smartQueue.isEmpty()) return null;
        return takeNext(new java.util.ArrayList<>(smartQueue), current,
                playedIds, manualQueue, feedback);
    }

    /** Backwards-compatible queue handoff without listening feedback. */
    public static Track takeNext(List<Track> smartQueue, Track current,
                                 List<String> playedIds, List<Track> manualQueue) {
        return takeNext(smartQueue, current, playedIds, manualQueue, null);
    }

    /**
     * Removes stale, manually queued and repeatedly rejected entries before
     * choosing the next diverse automatic track.
     */
    public static Track takeNext(List<Track> smartQueue, Track current,
                                 List<String> playedIds, List<Track> manualQueue,
                                 Map<String, SmartMixFeedback.Stats> feedback) {
        return takeNext(smartQueue, current, playedIds, manualQueue, feedback,
                System.currentTimeMillis());
    }

    /** Deterministic handoff variant; queued feedback rejection uses the same decay as ranking. */
    public static Track takeNext(List<Track> smartQueue, Track current,
                                 List<String> playedIds, List<Track> manualQueue,
                                 Map<String, SmartMixFeedback.Stats> feedback, long nowMillis) {
        if (smartQueue == null || smartQueue.isEmpty()) return null;
        Set<String> played = new HashSet<>();
        if (playedIds != null) {
            for (String id : playedIds) if (validId(id)) played.add(id);
        }
        Set<String> manual = new HashSet<>();
        addTrackIds(manual, manualQueue);

        int fallbackIndex = -1;
        int preferredIndex = -1;
        int artistPreferredIndex = -1;
        int balancedPreferredIndex = -1;
        String currentChannel = current == null ? "" : current.channelId;
        String currentArtist = artistKey(current);
        for (int i = 0; i < smartQueue.size();) {
            Track candidate = smartQueue.get(i);
            if (candidate == null || !validId(candidate.id) || played.contains(candidate.id)
                    || (current != null && candidate.id.equals(current.id))
                    || manual.contains(candidate.id)
                    || SmartMixFeedback.isRejected(
                            feedback == null ? null : feedback.get(candidate.id), nowMillis,
                            SmartMixFeedback.DEFAULT_HALF_LIFE_MILLIS)) {
                smartQueue.remove(i);
                continue;
            }
            if (fallbackIndex < 0) fallbackIndex = i;
            String candidateArtist = artistKey(candidate);
            boolean differentArtist = !currentArtist.isEmpty() && !candidateArtist.isEmpty()
                    && !currentArtist.equals(candidateArtist);
            boolean differentChannel = !currentChannel.isEmpty() && !candidate.channelId.isEmpty()
                    && !currentChannel.equals(candidate.channelId);
            if (artistPreferredIndex < 0 && differentArtist) artistPreferredIndex = i;
            if (preferredIndex < 0 && differentChannel) preferredIndex = i;
            if (balancedPreferredIndex < 0 && differentArtist && differentChannel) {
                balancedPreferredIndex = i;
            }
            i++;
        }
        int selected = balancedPreferredIndex >= 0 ? balancedPreferredIndex
                : artistPreferredIndex >= 0 ? artistPreferredIndex
                : preferredIndex >= 0 ? preferredIndex : fallbackIndex;
        return selected < 0 ? null : smartQueue.remove(selected);
    }

    private static void addTrackIds(Set<String> target, List<Track> tracks) {
        if (tracks == null) return;
        for (Track track : tracks) if (track != null && validId(track.id)) target.add(track.id);
    }

    private static String artistKey(Track track) {
        if (track == null || track.artist == null) return "";
        String artist = track.artist.trim().toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ");
        if (artist.isEmpty() || artist.equals("unknown") || artist.equals("unknown artist")
                || artist.equals("various artists") || artist.equals("various")) return "";
        return artist;
    }

    private static boolean validId(String id) {
        return id != null && !id.trim().isEmpty();
    }
}
