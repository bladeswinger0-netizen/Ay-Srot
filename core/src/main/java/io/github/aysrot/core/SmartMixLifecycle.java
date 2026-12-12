// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

/**
 * Thread-safe guard for asynchronous Smart Mix discovery across playback/session changes.
 * A token is valid only for the playback request, source track and explicit intent
 * that created it. The application still owns I/O and queue mutation.
 */
public final class SmartMixLifecycle {
    private long generation;

    public static final class Token {
        public final long generation;
        public final int playbackRequest;
        public final String trackId;
        public final SmartMixIntent intent;

        private Token(long generation, int playbackRequest, String trackId,
                      SmartMixIntent intent) {
            this.generation = generation;
            this.playbackRequest = playbackRequest;
            this.trackId = trackId;
            this.intent = intent;
        }
    }

    /** Starts a request tied to the exact playback context that initiated it. */
    public synchronized Token begin(int playbackRequest, String trackId,
                                     SmartMixIntent intent) {
        if (trackId == null || trackId.trim().isEmpty()) return null;
        return new Token(generation, playbackRequest, trackId,
                intent == null ? SmartMixIntent.SIMILAR_TRACKS : intent);
    }

    /** Invalidates every token created before a track/session transition. */
    public synchronized void invalidate() {
        generation++;
    }

    /** Validates both the captured context and the live app state before accepting results. */
    public synchronized boolean isCurrent(Token token, int playbackRequest,
                                           String trackId, SmartMixIntent intent,
                                           boolean sessionActive, boolean smartAutoplay) {
        SmartMixIntent liveIntent = intent == null
                ? SmartMixIntent.SIMILAR_TRACKS : intent;
        return token != null && token.generation == generation
                && token.playbackRequest == playbackRequest
                && token.trackId.equals(trackId)
                && token.intent == liveIntent
                && sessionActive && smartAutoplay;
    }

    public synchronized long generation() { return generation; }
}
