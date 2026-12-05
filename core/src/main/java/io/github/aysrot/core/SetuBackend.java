// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.aysrot.core.ResolveException.Kind;

/**
 * Client for the Setu service. Wire format: one record per line, tab-separated,
 * every field percent-encoded. T=track (id, title, channel, seconds, views, upload date; the last two may be empty), S=audio, C=caption (url, language, name, auto), P=playlist (id, title, count), H=header of the preceding audio, V=video.
 */
public final class SetuBackend implements Backend {
    private final String base, token;

    public SetuBackend(String baseUrl, String token) {
        this.base = baseUrl.replaceAll("/+$", "");
        this.token = token;
    }

    @Override public String name() { return "setu"; }

    @Override public List<Track> search(String query, int limit) throws ResolveException {
        List<Track> out = new ArrayList<>();
        for (String[] f : get("/search?q=" + encode(query) + "&limit=" + limit)) {
            if (f[0].equals("T") && (f.length == 5 || f.length == 7 || f.length == 8)) out.add(track(f));
        }
        return out;
    }

    @Override public List<Track> channelVideos(String channelId, int limit) throws ResolveException {
        return tracks(get("/channel/videos?id=" + encode(channelId) + "&limit=" + limit));
    }

    @Override public List<Track> playlistVideos(String playlistId, int limit) throws ResolveException {
        return tracks(get("/playlist?id=" + encode(playlistId) + "&limit=" + limit));
    }

    @Override public List<PlaylistRef> channelPlaylists(String channelId, int limit) throws ResolveException {
        List<PlaylistRef> out = new ArrayList<>();
        for (String[] f : get("/channel/playlists?id=" + encode(channelId) + "&limit=" + limit)) {
            if (f[0].equals("P") && f.length == 4) out.add(new PlaylistRef(f[1], f[2], f[3].isEmpty() ? -1 : number(f[3])));
        }
        return out;
    }

    private static List<Track> tracks(List<String[]> rows) throws ResolveException {
        List<Track> out = new ArrayList<>();
        for (String[] f : rows) if (f[0].equals("T") && (f.length == 5 || f.length == 7 || f.length == 8)) out.add(track(f));
        return out;
    }

    @Override public Resolved resolve(String id) throws ResolveException {
        Track track = null;
        List<AudioSource> sources = new ArrayList<>();
        List<VideoSource> videos = new ArrayList<>();
        List<Caption> captions = new ArrayList<>();
        String url = null, mime = "";
        int kbps = 0;
        Map<String, String> headers = new LinkedHashMap<>();
        for (String[] f : get("/resolve?id=" + encode(id))) {
            if (f[0].equals("T") && (f.length == 5 || f.length == 7 || f.length == 8)) {
                track = track(f);
            } else if (f[0].equals("C") && f.length == 5) {
                captions.add(new Caption(f[1], f[2], f[3], f[4].equals("1")));
            } else if (f[0].equals("S") && f.length == 4) {
                if (url != null) sources.add(new AudioSource(url, mime, kbps, headers));
                url = f[1];
                mime = f[2];
                kbps = (int) number(f[3]);
                headers = new LinkedHashMap<>();
            } else if (f[0].equals("V") && f.length == 4) {
                videos.add(new VideoSource(f[1], (int) number(f[2]), f[3].equals("1"), null));
            } else if (f[0].equals("H") && f.length == 3) {
                headers.put(f[1], f[2]);
            }
        }
        if (url != null) sources.add(new AudioSource(url, mime, kbps, headers));
        if (track == null) throw new ResolveException(Kind.BROKEN, "Setu sent no track");
        return new Resolved(track, sources, videos, captions, name());
    }

    private static Track track(String[] f) throws ResolveException {
        // Fields 5 and 6 (views, upload date) are optional and may be empty: unknown, never guessed.
        long views = f.length >= 7 && !f[5].isEmpty() ? number(f[5]) : -1;
        String date = f.length >= 7 ? f[6] : "";
        String channel = f.length == 8 ? f[7] : "";
        return new Track(f[1], f[2], f[3], number(f[4]), views, date, channel);
    }

    private static long number(String s) throws ResolveException {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            throw new ResolveException(Kind.BROKEN, "Setu sent a bad number", e);
        }
    }

    private static String encode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }

    private List<String[]> get(String path) throws ResolveException {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(base + path).openConnection();
            c.setConnectTimeout(5_000);
            c.setReadTimeout(30_000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("Authorization", "Bearer " + token);
            int code = c.getResponseCode();
            if (code != 200) {
                String kind = c.getHeaderField("X-Srot-Error");
                Kind k = Kind.BROKEN;
                for (Kind candidate : Kind.values()) if (candidate.name().equals(kind)) k = candidate;
                throw new ResolveException(k, "Setu answered HTTP " + code);
            }
            List<String[]> rows = new ArrayList<>();
            try (InputStream in = c.getInputStream();
                 BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    String[] f = line.split("\t", -1);
                    for (int i = 0; i < f.length; i++) f[i] = URLDecoder.decode(f[i], "UTF-8");
                    rows.add(f);
                }
            }
            return rows;
        } catch (IOException | IllegalArgumentException e) {
            throw new ResolveException(Kind.NETWORK, "Cannot reach Setu", e);
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
