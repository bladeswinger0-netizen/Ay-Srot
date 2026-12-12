// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

/**
 * Holds a queue selection until the matching media item is actually playing.
 * Request generations prevent late player callbacks from consuming newer work.
 */
public final class PlaybackQueueTransaction<T> {
    private T selected;
    private String mediaId;
    private int request;
    private boolean automatic;

    public void begin(T selected, String mediaId, int request, boolean automatic) {
        cancel();
        if (selected == null || mediaId == null || mediaId.isEmpty()) return;
        this.selected = selected;
        this.mediaId = mediaId;
        this.request = request;
        this.automatic = automatic;
    }

    public Confirmation<T> confirm(boolean isPlaying, int request, String mediaId) {
        if (!isPlaying || selected == null || mediaId == null
                || this.request != request || !this.mediaId.equals(mediaId)) {
            return null;
        }
        Confirmation<T> result = new Confirmation<>(selected, automatic);
        cancel();
        return result;
    }

    public boolean isPending() {
        return selected != null;
    }

    public void cancel() {
        selected = null;
        mediaId = null;
        request = 0;
        automatic = false;
    }

    public static final class Confirmation<T> {
        public final T selected;
        public final boolean automatic;

        private Confirmation(T selected, boolean automatic) {
            this.selected = selected;
            this.automatic = automatic;
        }
    }
}
