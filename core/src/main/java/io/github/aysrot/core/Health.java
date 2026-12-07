// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.function.LongSupplier;

/** Circuit breaker plus moving-average latency for one backend. */
final class Health {
    private static final int TRIP_AFTER = 3;
    private static final long BASE_COOLDOWN_MS = 30_000, MAX_COOLDOWN_MS = 15 * 60_000;

    private final LongSupplier clock;
    private int failures;
    private long openUntil;
    private double latencyMs;

    Health(LongSupplier clock) { this.clock = clock; }

    synchronized void success(long tookMs) {
        failures = 0;
        openUntil = 0;
        latencyMs = latencyMs == 0 ? tookMs : latencyMs * 0.7 + tookMs * 0.3;
    }

    synchronized void failure() {
        failures++;
        if (failures >= TRIP_AFTER) {
            long cooldown = BASE_COOLDOWN_MS << Math.min(failures - TRIP_AFTER, 5);
            openUntil = clock.getAsLong() + Math.min(cooldown, MAX_COOLDOWN_MS);
        }
    }

    synchronized boolean available() { return clock.getAsLong() >= openUntil; }

    /** Lower is better. */
    synchronized double score() { return failures * 100_000.0 + latencyMs; }

    synchronized int failures() { return failures; }

    synchronized double latencyMs() { return latencyMs; }

    synchronized long openUntil() { return openUntil; }
}
