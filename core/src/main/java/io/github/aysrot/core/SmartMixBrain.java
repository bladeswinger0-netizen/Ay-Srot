// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.List;
import java.util.Map;

/**
 * Single policy entry point for Smart Mix recommendation decisions.
 * Discovery, ranking, queue policy and playback remain separate concerns;
 * this facade keeps every playback path using the same ranking inputs.
 */
public final class SmartMixBrain {
    private SmartMixBrain() {}

    /** Ranks discovered tracks with the current local listening feedback. */
    public static List<Track> rank(Track current, List<Track> candidates,
                                   List<String> playedIds,
                                   Map<String, SmartMixFeedback.Stats> feedback) {
        return RecommendationRanker.rank(current, candidates, playedIds, feedback);
    }

    /** Adds candidates under the shared queue, deduplication and diversity policy. */
    public static int refill(List<Track> destination, List<Track> candidates,
                             Track current, List<String> playedIds,
                             List<Track> manualQueue,
                             Map<String, SmartMixFeedback.Stats> feedback) {
        return SmartMixPlanner.append(destination, candidates, current, playedIds,
                manualQueue, feedback);
    }

    /** Peeks at the next eligible item for preparation without consuming the queue. */
    public static Track peekNext(List<Track> smartQueue, Track current,
                                 List<String> playedIds, List<Track> manualQueue,
                                 Map<String, SmartMixFeedback.Stats> feedback) {
        return SmartMixPlanner.peekNext(
                smartQueue, current, playedIds, manualQueue, feedback);
    }

    /** Consumes the next eligible automatic item, preserving manual queue priority. */
    public static Track takeNext(List<Track> smartQueue, Track current,
                                 List<String> playedIds, List<Track> manualQueue) {
        return SmartMixPlanner.takeNext(smartQueue, current, playedIds, manualQueue);
    }

    /** Feedback-aware handoff used by the active playback session. */
    public static Track takeNext(List<Track> smartQueue, Track current,
                                 List<String> playedIds, List<Track> manualQueue,
                                 Map<String, SmartMixFeedback.Stats> feedback) {
        return SmartMixPlanner.takeNext(
                smartQueue, current, playedIds, manualQueue, feedback);
    }
}
