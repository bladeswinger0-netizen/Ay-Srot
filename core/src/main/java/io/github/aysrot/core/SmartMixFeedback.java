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

        public Stats(int skips, int completions) {
            this.skips = Math.max(0, skips);
            this.completions = Math.max(0, completions);
        }
    }

    /** A single skip is weak evidence; repeated skips gradually lower relevance. */
    public static double adjustment(Stats stats) {
        if (stats == null) return 0.0;
        double skipPenalty = Math.min(3.0, Math.max(0, stats.skips - 1) * 0.65);
        double completionCredit = Math.min(1.0, stats.completions * 0.20);
        return completionCredit - skipPenalty;
    }
}
