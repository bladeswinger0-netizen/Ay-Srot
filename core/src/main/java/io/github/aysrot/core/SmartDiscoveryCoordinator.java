// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Thread-safe lifecycle and bounded aggregation for one Smart Mix discovery session.
 * It deliberately performs no I/O: callers own search execution and playback validation.
 */
public final class SmartDiscoveryCoordinator {
    public static final int DEFAULT_MAX_ATTEMPTS = 2;
    public static final int DEFAULT_MAX_CANDIDATES = 40;

    private int generation;
    private int attempts;
    private boolean inFlight;
    private final Set<String> acceptedIds = new HashSet<>();

    /** Immutable token that identifies one discovery attempt. */
    public static final class Request {
        public final int generation;
        public final int attempt;

        private Request(int generation, int attempt) {
            this.generation = generation;
            this.attempt = attempt;
        }
    }

    /** Starts a request, or returns null while busy or after the retry budget is spent. */
    public synchronized Request begin() {
        return begin(DEFAULT_MAX_ATTEMPTS);
    }

    public synchronized Request begin(int maxAttempts) {
        if (inFlight || maxAttempts < 1 || attempts >= maxAttempts) return null;
        attempts++;
        inFlight = true;
        return new Request(generation, attempts);
    }

    /** True only while this token still owns the active request slot. */
    public synchronized boolean isCurrent(Request request) {
        return request != null && request.generation == generation
                && inFlight && request.attempt == attempts;
    }

    /**
     * Completes a current request and returns fresh, valid candidates in discovery order.
     * IDs are remembered across attempts to prevent repeated results within one session.
     */
    public synchronized List<Track> complete(Request request, List<Track> candidates) {
        return complete(request, candidates, DEFAULT_MAX_CANDIDATES);
    }

    public synchronized List<Track> complete(Request request, List<Track> candidates,
                                             int maxCandidates) {
        if (!isCurrent(request)) return new ArrayList<>();
        inFlight = false;
        List<Track> fresh = new ArrayList<>();
        if (candidates == null || maxCandidates <= 0) return fresh;
        for (Track track : candidates) {
            if (fresh.size() >= maxCandidates) break;
            if (track == null || track.id == null || track.id.trim().isEmpty()
                    || !acceptedIds.add(track.id)) continue;
            fresh.add(track);
        }
        return fresh;
    }

    /** Releases a failed/rejected request without resetting its bounded retry budget. */
    public synchronized boolean fail(Request request) {
        if (!isCurrent(request)) return false;
        inFlight = false;
        return true;
    }

    /** Cancels all outstanding work and starts a clean session with a new generation. */
    public synchronized void reset() {
        generation++;
        attempts = 0;
        inFlight = false;
        acceptedIds.clear();
    }

    public synchronized int attempts() { return attempts; }
    public synchronized boolean inFlight() { return inFlight; }
    public synchronized int rememberedCandidateCount() { return acceptedIds.size(); }
}
