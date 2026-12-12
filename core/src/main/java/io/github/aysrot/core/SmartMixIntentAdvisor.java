// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.Map;

/** Suggests (but never silently changes) a better Smart Mix direction from local outcomes. */
public final class SmartMixIntentAdvisor {
    public static final long DEFAULT_HALF_LIFE_MILLIS = 30L * 24L * 60L * 60L * 1000L;
    private static final int MIN_OBSERVATIONS = 4;
    private static final double MIN_SCORE_GAP = 0.18;

    private SmartMixIntentAdvisor() {}

    /** Immutable aggregate for tracks selected by one explicit intent. */
    public static final class Stats {
        public final int positive;
        public final int negative;
        public final long updatedAtMillis;

        public Stats(int positive, int negative, long updatedAtMillis) {
            this.positive = Math.max(0, positive);
            this.negative = Math.max(0, negative);
            this.updatedAtMillis = Math.max(0L, updatedAtMillis);
        }

        public int observations() { return positive + negative; }
    }

    /** A non-binding suggestion; callers must leave the listener's selected intent unchanged. */
    public static final class Suggestion {
        public final SmartMixIntent intent;
        public final double confidence;
        public final double scoreGap;

        private Suggestion(SmartMixIntent intent, double confidence, double scoreGap) {
            this.intent = intent;
            this.confidence = confidence;
            this.scoreGap = scoreGap;
        }
    }

    public static Suggestion suggest(SmartMixIntent selected,
                                     Map<SmartMixIntent, Stats> outcomes,
                                     long nowMillis) {
        SmartMixIntent current = selected == null
                ? SmartMixIntent.SIMILAR_TRACKS : selected;
        Stats currentStats = outcomes == null ? null : outcomes.get(current);
        double currentScore = score(currentStats, nowMillis);
        Suggestion best = null;
        for (SmartMixIntent candidate : SmartMixIntent.values()) {
            if (candidate == current) continue;
            Stats stats = outcomes == null ? null : outcomes.get(candidate);
            if (stats == null || effectiveObservations(stats, nowMillis) < MIN_OBSERVATIONS) continue;
            double confidence = confidence(stats, nowMillis);
            double gap = score(stats, nowMillis) - currentScore;
            if (confidence < 0.60 || gap < MIN_SCORE_GAP) continue;
            if (best == null || gap > best.scoreGap) {
                best = new Suggestion(candidate, confidence, gap);
            }
        }
        return best;
    }

    public static double confidence(Stats stats, long nowMillis) {
        return stats == null ? 0.0 : Math.min(1.0, effectiveObservations(stats, nowMillis) / 6.0);
    }

    /** Smoothed success rate prevents tiny samples from appearing perfect. */
    public static double score(Stats stats, long nowMillis) {
        if (stats == null) return 0.5;
        double factor = decay(stats, nowMillis);
        double positive = stats.positive * factor;
        double total = (stats.positive + (double) stats.negative) * factor;
        return (positive + 1.0) / (total + 2.0);
    }

    private static double effectiveObservations(Stats stats, long nowMillis) {
        return stats.observations() * decay(stats, nowMillis);
    }

    private static double decay(Stats stats, long nowMillis) {
        if (stats.updatedAtMillis <= 0L || nowMillis <= stats.updatedAtMillis) return 1.0;
        return Math.pow(0.5, (double) (nowMillis - stats.updatedAtMillis)
                / (double) DEFAULT_HALF_LIFE_MILLIS);
    }
}
