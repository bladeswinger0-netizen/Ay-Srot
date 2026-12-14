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
 * every field percent-encoded. T=track (id, title, artist, seconds, optional views/date/channel ID;
 * legacy 5-field and 7-field records are accepted), S=audio, C=caption (url, language, name, auto),
 * P=playlist (id, title, count), H=header of the preceding audio, V=video, VH=header of the
 * preceding video.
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
            if (isTrackRecord(f)) out.add(track(f));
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
        for (String[] f : rows) if (isTrackRecord(f)) out.add(track(f));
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
        String videoUrl = null;
        int videoHeight = 0;
        boolean videoHasAudio = false;
        Map<String, String> videoHeaders = new LinkedHashMap<>();
        for (String[] f : get("/resolve?id=" + encode(id))) {
            if (videoUrl != null && !f[0].equals("VH")) {
                videos.add(new VideoSource(videoUrl, videoHeight, videoHasAudio, videoHeaders));
                videoUrl = null;
                videoHeaders = new LinkedHashMap<>();
            }
            if (f[0].equals("T") && f.length == 8) {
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
                videoUrl = f[1];
                videoHeight = (int) number(f[2]);
                videoHasAudio = f[3].equals("1");
            } else if (f[0].equals("VH") && f.length == 3) {
                if (videoUrl != null) videoHeaders.put(f[1], f[2]);
            } else if (f[0].equals("H") && f.length == 3) {
                headers.put(f[1], f[2]);
            }
        }
        if (videoUrl != null) {
            videos.add(new VideoSource(videoUrl, videoHeight, videoHasAudio, videoHeaders));
        }
        if (url != null) sources.add(new AudioSource(url, mime, kbps, headers));
        if (track == null) throw new ResolveException(Kind.BROKEN, "Setu sent no track");
        return new Resolved(track, sources, videos, captions, name());
    }

    private static boolean isTrackRecord(String[] f) {
        return f != null && f.length > 0 && "T".equals(f[0])
                && (f.length == 5 || f.length == 7 || f.length == 8);
    }

    /** Package-private so the dependency-free protocol tests cover legacy row decoding too. */
    static Track track(String[] f) throws ResolveException {
        if (!isTrackRecord(f)) {
            throw new ResolveException(Kind.BROKEN, "Setu sent an invalid track record");
        }
        // Older bridges omitted views, upload date and/or channel identity.
        long views = f.length >= 7 && !f[5].isEmpty() ? number(f[5]) : -1;
        String date = f.length >= 7 ? f[6] : "";
        String channel = f.length >= 8 ? f[7] : "";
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

    static final int MAX_RESPONSE_BYTES = 8 * 1024 * 1024;
    static final int MAX_RECORDS = 4096;

    private static final class ResponseTooLargeException extends IOException {
        private static final long serialVersionUID = 1L;

        ResponseTooLargeException() {
            super("Setu response exceeds size limit");
        }
    }

    /**
     * Enforces a byte ceiling without buffering the complete response.
     * Reads at most one byte beyond the limit to distinguish EOF from overflow.
     */
    private static final class LimitedInputStream extends InputStream {
        private final InputStream in;
        private long count;

        LimitedInputStream(InputStream in) {
            this.in = in;
        }

        @Override
        public int read() throws IOException {
            int value = in.read();
            if (value == -1) return -1;
            if (count >= MAX_RESPONSE_BYTES) {
                throw new ResponseTooLargeException();
            }
            count++;
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length)
                throws IOException {
            if (length == 0) return 0;

            long remaining = MAX_RESPONSE_BYTES - count;
            int allowed = (int) Math.min((long) length, remaining + 1);
            int n = in.read(buffer, offset, allowed);

            if (n > 0) {
                if (n > remaining) throw new ResponseTooLargeException();
                count += n;
            }
            return n;
        }
    }

    /**
     * Read and validate the Setu wire response incrementally.
     * Network I/O errors remain IOException; invalid protocol data is BROKEN.
     */
    static List<String[]> readRows(InputStream in)
            throws IOException, ResolveException {
        List<String[]> rows = new ArrayList<>();

        java.nio.charset.CharsetDecoder decoder =
                StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);

        try {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(new LimitedInputStream(in), decoder),
                    8192);

            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    throw new ResolveException(
                            Kind.BROKEN, "Setu sent an empty record");
                }

                if (rows.size() >= MAX_RECORDS) {
                    throw new ResolveException(
                            Kind.BROKEN, "Setu response has too many records");
                }

                String[] fields = line.split("\\t", -1);
                try {
                    for (int i = 0; i < fields.length; i++) {
                        fields[i] = URLDecoder.decode(fields[i], "UTF-8");
                    }
                } catch (IllegalArgumentException e) {
                    throw new ResolveException(
                            Kind.BROKEN, "Setu sent invalid field encoding", e);
                } catch (UnsupportedEncodingException e) {
                    throw new AssertionError(e);
                }

                if (!validRecord(fields)) {
                    throw new ResolveException(
                            Kind.BROKEN, "Setu sent an invalid record");
                }

                rows.add(fields);
            }
        } catch (ResponseTooLargeException e) {
            throw new ResolveException(
                    Kind.BROKEN, "Setu response exceeds size limit", e);
        } catch (java.nio.charset.CharacterCodingException e) {
            throw new ResolveException(
                    Kind.BROKEN, "Setu sent invalid UTF-8", e);
        }

        return rows;
    }

    private static boolean integerField(String value) {
        if (value == null || value.isEmpty()) return false;
        try {
            return Long.parseLong(value) >= 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean optionalIntegerField(String value) {
        return value != null && (value.isEmpty() || integerField(value));
    }

    private static boolean booleanField(String value) {
        return "0".equals(value) || "1".equals(value);
    }

    private static boolean validRecord(String[] f) {
        if (f.length == 0) return false;

        switch (f[0]) {
            case "T":
                return (f.length == 5 && integerField(f[4]))
                        || ((f.length == 7 || f.length == 8)
                        && integerField(f[4]) && optionalIntegerField(f[5]));
            case "S":
                return f.length == 4 && integerField(f[3]);
            case "C":
                return f.length == 5 && booleanField(f[4]);
            case "P":
                return f.length == 4 && optionalIntegerField(f[3]);
            case "H":
            case "VH":
                return f.length == 3;
            case "V":
                return f.length == 4
                        && integerField(f[2])
                        && booleanField(f[3]);
            case "OK":
                return f.length == 1;
            default:
                return false;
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
                for (Kind candidate : Kind.values()) {
                    if (candidate.name().equals(kind)) k = candidate;
                }
                throw new ResolveException(k, "Setu answered HTTP " + code);
            }

            try (InputStream in = c.getInputStream()) {
                return readRows(in);
            }
        } catch (ResolveException e) {
            throw e;
        } catch (IOException e) {
            throw new ResolveException(Kind.NETWORK, "Cannot reach Setu", e);
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
