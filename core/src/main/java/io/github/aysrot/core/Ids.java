// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.regex.Pattern;

/** Strict id shapes for channels and playlists, checked before anything reaches a backend. */
public final class Ids {
    public static final Pattern CHANNEL = Pattern.compile("UC[A-Za-z0-9_-]{22}");
    public static final Pattern PLAYLIST = Pattern.compile("[A-Za-z0-9_-]{10,64}");

    private Ids() {}

    public static String channel(String id) throws ResolveException {
        if (id != null && CHANNEL.matcher(id).matches()) return id;
        throw new ResolveException(ResolveException.Kind.BAD_INPUT, "Not a channel id");
    }

    public static String playlist(String id) throws ResolveException {
        if (id != null && PLAYLIST.matcher(id).matches()) return id;
        throw new ResolveException(ResolveException.Kind.BAD_INPUT, "Not a playlist id");
    }
}
