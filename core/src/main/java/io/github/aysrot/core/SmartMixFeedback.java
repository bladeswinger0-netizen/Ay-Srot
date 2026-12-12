// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

/** Small, bounded preference signal derived from explicit listening outcomes. */
public final class SmartMixFeedback {
    /** Thirty-day half-life lets preferences recover instead of becoming permanent. */
    public static final long DEFAULT_HALF_LIFE_MILLIS = 30L * 24L * 60L * 60L * 1000L;
    private SmartMixFeedback() {}

    /** Immutable counters for one recording. A zero timestamp denotes legacy data. */
    public static final class Stats {
        public final int skips;
        public final int completions;
        public final int likes;
        /** Stronger negative evidence when a listener abandons a track very early. */
        public final int earlySkips;
        public final long updatedAtMillis;

        public Stats(int skips, int completions) { this(skips, completions, 0, 0, 0L); }
        public Stats(int skips, int completions, int likes) { this(skips, completions, likes, 0, 0L); }
        public Stats(int skips, int completions, int likes, long updatedAtMillis) {
            this(skips, completions, likes, 0, updatedAtMillis);
        }
        public Stats(int skips, int completions, int likes, int earlySkips, long updatedAtMillis) {
            this.skips = Math.max(0, skips);
            this.completions = Math.max(0, completions);
            this.likes = Math.max(0, likes);
            this.earlySkips = Math.max(0, earlySkips);
            this.updatedAtMillis = Math.max(0L, updatedAtMillis);
        }
    }

    /** Legacy-compatible rejection rule for records without a timestamp. */
    public static boolean isRejected(Stats stats) {
        if (stats == null) return false;
        double negative = stats.skips + stats.earlySkips * 1.5;
        return negative >= 3.0
                && negative > stats.completions + stats.likes + 1;
    }

    /** Time-aware rejection naturally expires as old evidence loses weight. */
    public static boolean isRejected(Stats stats, long nowMillis, long halfLifeMillis) {
        if (stats == null || stats.updatedAtMillis <= 0L) return isRejected(stats);
        double factor = decayFactor(stats, nowMillis, halfLifeMillis);
        double skips = (stats.skips + stats.earlySkips * 1.5) * factor;
        double positives = (stats.completions + stats.likes) * factor;
        return skips >= 3.0 && skips > positives + 1.0;
    }

    /** Legacy-compatible bounded adjustment. */
    public static double adjustment(Stats stats) {
        return adjustmentFromWeighted(stats == null ? 0.0
                        : stats.skips + stats.earlySkips * 1.5,
                stats == null ? 0.0 : stats.completions,
                stats == null ? 0.0 : stats.likes) * confidence(stats);
    }

    /** Decays old outcomes with a configurable half-life; future timestamps are treated as now. */
    public static double adjustment(Stats stats, long nowMillis, long halfLifeMillis) {
        if (stats == null || stats.updatedAtMillis <= 0L) return adjustment(stats);
        double factor = decayFactor(stats, nowMillis, halfLifeMillis);
        return adjustmentFromWeighted((stats.skips + stats.earlySkips * 1.5) * factor,
                stats.completions * factor, stats.likes * factor) * confidence(stats);
    }

    private static double decayFactor(Stats stats, long nowMillis, long halfLifeMillis) {
        if (halfLifeMillis <= 0L || nowMillis <= stats.updatedAtMillis) return 1.0;
        double age = (double) (nowMillis - stats.updatedAtMillis);
        return Math.pow(0.5, age / (double) halfLifeMillis);
    }

    /**
     * Confidence rises with independent listening outcomes and reaches full strength
     * after three observations. Sparse feedback is useful, but deliberately gentle.
     */
    public static double confidence(Stats stats) {
        if (stats == null) return 0.0;
        long observations = (long) stats.skips + stats.earlySkips
                + stats.completions + stats.likes;
        return Math.min(1.0, observations / 3.0);
    }

    private static double adjustmentFromWeighted(double skips, double completions, double likes) {
        double skipPenalty = Math.min(3.0, Math.max(0.0, skips - 1.0) * 0.65);
        double completionCredit = Math.min(1.0, completions * 0.20);
        double likeCredit = Math.min(1.5, likes * 0.30);
        return completionCredit + likeCredit - skipPenalty;
    }
}
