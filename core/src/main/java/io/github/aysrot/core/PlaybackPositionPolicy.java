// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

/** Decides whether a playback position should be saved, cleared, or left untouched. */
public final class PlaybackPositionPolicy {
    public enum Action { IGNORE, SAVE, CLEAR }

    private PlaybackPositionPolicy() {}

    public static Action decide(long positionMs, long durationMs) {
        if (durationMs <= 0) return Action.IGNORE;
        return positionMs > 5_000 && positionMs < durationMs - 10_000
                ? Action.SAVE : Action.CLEAR;
    }
}
