// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Strict parser: only known hosts and well-formed ids ever reach a backend. */
public final class VideoId {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final Pattern PATH = Pattern.compile("/(?:shorts|embed|live)/([A-Za-z0-9_-]{11})/?");
    private static final Pattern QUERY = Pattern.compile("(?:^|&)v=([A-Za-z0-9_-]{11})(?:&|$)");

    private VideoId() {}

    public static String parse(String input) throws ResolveException {
        if (input != null) {
            String s = input.trim();
            if (ID.matcher(s).matches()) return s;
            try {
                URI u = new URI(s);
                String host = u.getHost() == null ? "" : u.getHost().toLowerCase(java.util.Locale.ROOT);
                String path = u.getPath() == null ? "" : u.getPath();
                if ("https".equalsIgnoreCase(u.getScheme()) || "http".equalsIgnoreCase(u.getScheme())) {
                    if (host.equals("youtu.be") && path.length() > 1 && ID.matcher(path.substring(1)).matches()) {
                        return path.substring(1);
                    }
                    if (host.equals("youtube.com") || host.equals("www.youtube.com")
                            || host.equals("m.youtube.com") || host.equals("music.youtube.com")) {
                        Matcher m = PATH.matcher(path);
                        if (m.matches()) return m.group(1);
                        if (path.equals("/watch") && u.getRawQuery() != null) {
                            m = QUERY.matcher(u.getRawQuery());
                            if (m.find()) return m.group(1);
                        }
                    }
                }
            } catch (URISyntaxException ignored) {
                // falls through to the error below
            }
        }
        throw new ResolveException(ResolveException.Kind.BAD_INPUT, "Not a recognised track id or link");
    }
}
