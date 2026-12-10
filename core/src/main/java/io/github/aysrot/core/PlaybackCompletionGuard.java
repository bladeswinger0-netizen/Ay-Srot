// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

/** Claims one automatic queue advance per completed media item. */
public final class PlaybackCompletionGuard {
    private String handledMediaId = "";

    /** Returns true once for a non-empty media ID until reset or another ID is claimed. */
    public synchronized boolean claim(String mediaId) {
        if (mediaId == null || mediaId.trim().isEmpty()
                || mediaId.equals(handledMediaId)) return false;
        handledMediaId = mediaId;
        return true;
    }

    /** Call when Media3 reports a new media-item transition. */
    public synchronized void reset() {
        handledMediaId = "";
    }
}
