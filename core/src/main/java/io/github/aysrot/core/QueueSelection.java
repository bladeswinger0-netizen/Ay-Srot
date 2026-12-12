// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.List;

/** Commits a pending queue selection only while that exact entry remains queued. */
public final class QueueSelection {
    private QueueSelection() {}

    public static <T> boolean commit(List<T> queue, T selected) {
        if (queue == null || selected == null) return false;
        for (int i = 0; i < queue.size(); i++) {
            if (queue.get(i) == selected) {
                queue.remove(i);
                return true;
            }
        }
        return false;
    }
}
