// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.Objects;

/**
 * Owns bounded playback-recovery state independently of Android and Media3.
 */
public final class PlaybackRecoveryPolicy {
    private String activeMediaId;
    private long activeToken = Long.MIN_VALUE;
    private long generation;
    private boolean transientRetryClaimed;
    private boolean expiredRefreshClaimed;

    /**
     * Adopts a new playback identity. Re-adopting the same identity preserves
     * its retry budgets and generation.
     *
     * @return true only when the active identity changed
     */
    public synchronized boolean adopt(String mediaId, long token) {
        if (Objects.equals(activeMediaId, mediaId) && activeToken == token) {
            return false;
        }

        activeMediaId = mediaId;
        activeToken = token;
        generation++;
        transientRetryClaimed = false;
        expiredRefreshClaimed = false;
        return true;
    }

    public synchronized long generation() {
        return generation;
    }

    public synchronized boolean isCurrent(
            String mediaId, long expectedGeneration, long token) {
        return generation == expectedGeneration
                && activeToken == token
                && Objects.equals(activeMediaId, mediaId);
    }

    public synchronized boolean claimTransientRetry() {
        if (transientRetryClaimed) return false;
        transientRetryClaimed = true;
        return true;
    }

    public synchronized boolean claimExpiredRefresh() {
        if (expiredRefreshClaimed) return false;
        expiredRefreshClaimed = true;
        return true;
    }

    public boolean mayRecover(boolean playWhenReady) {
        return playWhenReady;
    }

    /** Invalidates outstanding asynchronous recovery operations. */
    public synchronized void invalidate() {
        activeMediaId = null;
        activeToken = Long.MIN_VALUE;
        generation++;
        transientRetryClaimed = false;
        expiredRefreshClaimed = false;
    }
}
