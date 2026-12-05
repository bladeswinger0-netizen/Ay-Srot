// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

/** A playlist as listed on a channel. The video count is -1 when unknown. */
public final class PlaylistRef {
    public final String id, title;
    public final long count;

    public PlaylistRef(String id, String title, long count) {
        this.id = id;
        this.title = title == null ? "" : title;
        this.count = count < 0 ? -1 : count;
    }
}
