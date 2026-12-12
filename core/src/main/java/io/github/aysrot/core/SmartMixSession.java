// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Main-thread-confined owner for one Smart Mix playback session.
 * It owns session mode, bounded listening history, related discoveries and the
 * automatic queue. Persistence and discovery I/O remain with the application layer.
 */
public final class SmartMixSession {
    public static final int MAX_RECENT_TRACKS = 100;
    public static final int MAX_RELATED_TRACKS = 40;

    private boolean active;
    private SmartMixIntent intent = SmartMixIntent.SIMILAR_TRACKS;
    private final List<String> playedIds = new ArrayList<>();
    private final List<Track> relatedTracks = new ArrayList<>();
    private final List<Track> queue = new ArrayList<>();

    /** Restores a persisted session without sharing caller-owned collection instances. */
    public void restore(boolean active, List<String> recent, List<Track> related,
                        List<Track> upcoming) {
        this.active = active;
        playedIds.clear();
        if (recent != null) {
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            for (String id : recent) {
                if (!validId(id)) continue;
                String value = id.trim();
                if (seen.add(value)) playedIds.add(value);
                if (playedIds.size() >= MAX_RECENT_TRACKS) break;
            }
        }
        replaceRelated(related);
        queue.clear();
        if (upcoming != null) {
            for (Track track : upcoming) {
                if (track == null || !validId(track.id) || queue.size() >= SmartMixPlanner.MAX_QUEUE_SIZE) continue;
                queue.add(track);
            }
        }
        if (!active) clearRecommendations();
    }

    public boolean isActive() { return active; }

    /** The explicit discovery direction survives automatic track transitions. */
    public SmartMixIntent intent() { return intent; }

    public void setIntent(SmartMixIntent intent) {
        this.intent = intent == null ? SmartMixIntent.SIMILAR_TRACKS : intent;
    }

    public void setActive(boolean active) {
        this.active = active;
        if (!active) clearRecommendations();
    }

    /** Adds the most recently played ID at the front, deduplicated and bounded. */
    public void rememberPlayed(String id) {
        if (!validId(id)) return;
        String value = id.trim();
        playedIds.remove(value);
        playedIds.add(0, value);
        while (playedIds.size() > MAX_RECENT_TRACKS) {
            playedIds.remove(playedIds.size() - 1);
        }
    }

    /** Replaces related results while preserving discovery order and unique IDs. */
    public void replaceRelated(List<Track> tracks) {
        relatedTracks.clear();
        appendRelated(tracks);
    }

    /** Appends only new valid discoveries, bounded for persistence and memory. */
    public int appendRelated(List<Track> tracks) {
        if (tracks == null) return 0;
        int added = 0;
        for (Track track : tracks) {
            if (relatedTracks.size() >= MAX_RELATED_TRACKS) break;
            if (track == null || !validId(track.id) || containsId(relatedTracks, track.id)) continue;
            relatedTracks.add(track);
            added++;
        }
        return added;
    }

    /** Refill through the shared ranking, rejection, deduplication and diversity policy. */
    public int refill(List<Track> candidates, Track current, List<Track> manualQueue,
                      Map<String, SmartMixFeedback.Stats> feedback) {
        return SmartMixBrain.refill(queue, candidates, current, playedIds, manualQueue, feedback);
    }

    /** Non-mutating advance preparation using the exact handoff policy. */
    public Track peekNext(Track current, List<Track> manualQueue,
                          Map<String, SmartMixFeedback.Stats> feedback) {
        return SmartMixBrain.peekNext(queue, current, playedIds, manualQueue, feedback);
    }

    /** Consumes the next automatic item after manual-queue priority is handled by caller. */
    public Track takeNext(Track current, List<Track> manualQueue,
                          Map<String, SmartMixFeedback.Stats> feedback) {
        return SmartMixBrain.takeNext(queue, current, playedIds, manualQueue, feedback);
    }

    /** Clears session recommendations but deliberately retains listening history. */
    public void clearRecommendations() {
        relatedTracks.clear();
        queue.clear();
    }

    /** Mutable views are intended only for the owning UI thread; copy for background work. */
    public List<String> playedIds() { return playedIds; }
    public List<Track> relatedTracks() { return relatedTracks; }
    public List<Track> queue() { return queue; }

    public List<String> playedSnapshot() { return Collections.unmodifiableList(new ArrayList<>(playedIds)); }
    public List<Track> relatedSnapshot() { return Collections.unmodifiableList(new ArrayList<>(relatedTracks)); }
    public List<Track> queueSnapshot() { return Collections.unmodifiableList(new ArrayList<>(queue)); }

    private static boolean containsId(List<Track> tracks, String id) {
        for (Track track : tracks) if (track != null && id.equals(track.id)) return true;
        return false;
    }

    private static boolean validId(String id) { return id != null && !id.trim().isEmpty(); }
}
