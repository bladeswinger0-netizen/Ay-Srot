// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.List;

/** One way of reaching the online source. Implementations must be thread-safe. */
public interface Backend {
    String name();

    List<Track> search(String query, int limit) throws ResolveException;

    /** @param id an id already validated by {@link VideoId} */
    Resolved resolve(String id) throws ResolveException;

    /** A channel's own uploads. Backends that cannot do this fail, and the next one is tried. */
    default List<Track> channelVideos(String channelId, int limit) throws ResolveException {
        throw new ResolveException(ResolveException.Kind.UNSUPPORTED, name() + " has no channel pages");
    }

    default List<PlaylistRef> channelPlaylists(String channelId, int limit) throws ResolveException {
        throw new ResolveException(ResolveException.Kind.UNSUPPORTED, name() + " has no channel playlists");
    }

    default List<Track> playlistVideos(String playlistId, int limit) throws ResolveException {
        throw new ResolveException(ResolveException.Kind.UNSUPPORTED, name() + " has no playlists");
    }
}
