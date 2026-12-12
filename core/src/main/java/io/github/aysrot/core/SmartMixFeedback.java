// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

/** Small, bounded preference signal derived from explicit listening outcomes. */
public final class SmartMixFeedback {
    private SmartMixFeedback() {}

    /** Immutable counters for one recording. Negative feedback needs repetition. */
    public static final class Stats {
        public final int skips;
        public final int completions;
        public final int likes;

        public Stats(int skips, int completions) {
            this(skips, completions, 0);
        }

        public Stats(int skips, int completions, int likes) {
            this.skips = Math.max(0, skips);
            this.completions = Math.max(0, completions);
            this.likes = Math.max(0, likes);
        }
    }

    /**
     * Repeated rejection suppresses a track until positive listening evidence
     * meaningfully outweighs the skips. This is reversible, not a blacklist.
     */
    public static boolean isRejected(Stats stats) {
        return stats != null && stats.skips >= 3
                && stats.skips > stats.completions + stats.likes + 1;
    }

    /** A single skip is weak evidence; repeated skips gradually lower relevance. */
    public static double adjustment(Stats stats) {
        if (stats == null) return 0.0;
        double skipPenalty = Math.min(3.0, Math.max(0, stats.skips - 1) * 0.65);
        double completionCredit = Math.min(1.0, stats.completions * 0.20);
        double likeCredit = Math.min(1.5, stats.likes * 0.30);
        return completionCredit + likeCredit - skipPenalty;
    }
}
