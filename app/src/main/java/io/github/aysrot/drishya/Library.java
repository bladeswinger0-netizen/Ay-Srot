// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.drishya;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import io.github.aysrot.core.Track;

/** Saved videos, history, followed channels and settings. All of it stays on this phone. */
final class Library {
    private static final int LIMIT = 200;
    private final SharedPreferences prefs;

    Library(Context context) {
        prefs = context.getSharedPreferences("library", Context.MODE_PRIVATE);
    }


    private void preserveMalformed(String key, String raw) {
        String recoveryKey = "recovery:" + key;
        if (!prefs.contains(recoveryKey)) {
            prefs.edit().putString(recoveryKey, raw).commit();
        }
    }

    private JSONArray readArray(String key) {
        String raw = prefs.getString(key, "[]");
        try {
            return new JSONArray(raw);
        } catch (JSONException e) {
            preserveMalformed(key, raw);
            return new JSONArray();
        }
    }

        List<Track> tracks(String key) {
        List<Track> out = new ArrayList<>();
        JSONArray a = readArray(key);
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < a.length() && out.size() < LIMIT; i++) {
            try {
                JSONObject o = a.getJSONObject(i);
                String id = o.getString("id");
                if (id.isEmpty() || !seen.add(id)) continue;
                out.add(new Track(id, o.optString("title"), o.optString("artist"),
                        Math.max(0, o.optLong("duration")),
                        o.has("views") ? o.optLong("views", -1) : -1,
                        o.optString("uploadDate", ""), o.optString("channelId", "")));
            } catch (JSONException ignored) {
                // Ignore an invalid individual entry without losing valid entries.
            }
        }
        return out;
    }

    private void write(String key, List<Track> tracks) {
        JSONArray a = new JSONArray();
        try {
            for (Track t : tracks.subList(0, Math.min(tracks.size(), LIMIT))) {
                a.put(new JSONObject().put("id", t.id).put("title", t.title)
                        .put("artist", t.artist).put("duration", t.durationSeconds)
                        .put("views", t.viewCount).put("uploadDate", t.uploadDate).put("channelId", t.channelId));
            }
        } catch (JSONException e) {
            return;
        }
        prefs.edit().putString(key, a.toString()).apply();
    }

    private static boolean remove(List<Track> list, String id) {
        boolean found = false;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).id.equals(id)) { list.remove(i); found = true; }
        }
        return found;
    }

    void watched(Track t) {
        List<Track> list = tracks("history");
        remove(list, t.id);
        list.add(0, t);
        write("history", list);
    }

    boolean isSaved(String id) {
        for (Track t : tracks("saved")) if (t.id.equals(id)) return true;
        return false;
    }

    void toggleSaved(Track t) {
        List<Track> list = tracks("saved");
        if (!remove(list, t.id)) list.add(0, t);
        write("saved", list);
    }

        List<String> follows() {
        List<String> out = new ArrayList<>();
        JSONArray a = readArray("follows");
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < a.length() && out.size() < LIMIT; i++) {
            String channel = a.optString(i, "").trim();
            if (!channel.isEmpty() && seen.add(channel)) out.add(channel);
        }
        return out;
    }

        void toggleFollow(String channel) {
        String value = channel == null ? "" : channel.trim();
        if (value.isEmpty()) return;
        List<String> list = follows();
        if (!list.remove(value)) {
            if (list.size() >= LIMIT) list.remove(list.size() - 1);
            list.add(0, value);
        }
        prefs.edit().putString("follows", new JSONArray(list).toString()).apply();
    }

    // ---- local playlists (named lists of videos, kept on this phone) ----

        List<String> playlistNames() {
        List<String> out = new ArrayList<>();
        JSONArray a = readArray("playlist.names");
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < a.length() && out.size() < 50; i++) {
            String name = a.optString(i, "").trim();
            if (validPlaylistName(name) && seen.add(name)) out.add(name);
        }
        return out;
    }

    List<Track> playlist(String name) {
        if (!validPlaylistName(name)) return new ArrayList<>();
        return tracks("playlist:" + name);
    }

    private static boolean validPlaylistName(String name) {
        return name != null && !name.trim().isEmpty() && name.trim().length() <= 60
                && !name.contains("/") && !name.contains("\\");
    }

    /** Creates or replaces a playlist; an existing name is kept in place. */
        void savePlaylist(String name, List<Track> tracks) {
        if (!validPlaylistName(name) || tracks == null) return;
        name = name.trim();
        List<String> names = playlistNames();
        if (!names.contains(name)) {
            if (names.size() >= 50) return;
            names.add(0, name);
        }
        prefs.edit().putString("playlist.names", new JSONArray(names).toString()).apply();
        write("playlist:" + name, new ArrayList<>(tracks));
    }

        void deletePlaylist(String name) {
        if (!validPlaylistName(name)) return;
        List<String> names = playlistNames();
        names.remove(name.trim());
        prefs.edit().putString("playlist.names", new JSONArray(names).toString())
                .remove("playlist:" + name.trim()).apply();
    }

    void clearHistory() { prefs.edit().remove("history").remove("positions").apply(); }

    // The playback queue is stored with the same bounded Track format as other library lists.
    List<Track> queueTracks() {
        return tracks("queue");
    }

    void queueTracks(List<Track> tracks) {
        write("queue", tracks);
    }

        long position(String id) {
        try {
            return Math.max(0, new JSONObject(prefs.getString("positions", "{}")).optLong(id));
        } catch (JSONException e) {
            preserveMalformed("positions", prefs.getString("positions", "{}"));
            return 0;
        }
    }

        void position(String id, long positionMs, long durationMs) {
        if (id == null || id.isEmpty()) return;
        try {
            String raw = prefs.getString("positions", "{}");
            JSONObject all;
            try {
                all = new JSONObject(raw);
            } catch (JSONException damaged) {
                preserveMalformed("positions", raw);
                all = new JSONObject();
            }
            all.remove(id);
            if (positionMs > 5_000 && positionMs < durationMs - 10_000) {
                all.put(id, positionMs);
            }
            while (all.length() > LIMIT) {
                java.util.Iterator<String> keys = all.keys();
                if (!keys.hasNext()) break;
                all.remove(keys.next());
            }
            prefs.edit().putString("positions", all.toString()).apply();
        } catch (JSONException ignored) {
            // Do not destroy the stored positions on serialization failure.
        }
    }

    // -1 means automatically use the highest available video resolution.
    // Zero remains reserved for audio-only playback.
    int maxHeight() { return prefs.getInt("height", -1); }
    void maxHeight(int h) { prefs.edit().putInt("height", h).apply(); }
    boolean autoplay() { return prefs.getBoolean("autoplay", true); }
    void autoplay(boolean on) { prefs.edit().putBoolean("autoplay", on).apply(); }
    boolean smartAutoplay() { return prefs.getBoolean("smart_autoplay", true); }
    void smartAutoplay(boolean on) { prefs.edit().putBoolean("smart_autoplay", on).apply(); }

    List<String> recentMusicIds() {
        List<String> out = new ArrayList<>();
        JSONArray a = readArray("recent.music");
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < a.length() && out.size() < 100; i++) {
            String id = a.optString(i, "").trim();
            if (!id.isEmpty() && seen.add(id)) out.add(id);
        }
        return out;
    }

    void rememberMusicTrack(String id) {
        if (id == null || id.trim().isEmpty()) return;
        String value = id.trim();
        List<String> recent = recentMusicIds();
        recent.remove(value);
        recent.add(0, value);
        while (recent.size() > 100) recent.remove(recent.size() - 1);
        prefs.edit().putString("recent.music", new JSONArray(recent).toString()).apply();
    }
        String backupToken() {
        return TokenVault.read(prefs);
    }
        void backupToken(String t) {
        TokenVault.write(prefs, t);
    }
}
