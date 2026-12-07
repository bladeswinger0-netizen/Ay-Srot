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

    List<Track> tracks(String key) {
        List<Track> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString(key, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                // Entries saved before views and dates existed read as unknown (-1 and "").
                out.add(new Track(o.getString("id"), o.optString("title"), o.optString("artist"), o.optLong("duration"),
                        o.has("views") ? o.optLong("views", -1) : -1, o.optString("uploadDate", ""),
                        o.optString("channelId", "")));
            }
        } catch (JSONException e) {
            // A damaged list reads as empty.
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
        try {
            JSONArray a = new JSONArray(prefs.getString("follows", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (JSONException e) {
            // A damaged list reads as empty.
        }
        return out;
    }

    void toggleFollow(String channel) {
        List<String> list = follows();
        if (!list.remove(channel)) list.add(0, channel);
        prefs.edit().putString("follows", new JSONArray(list).toString()).apply();
    }

    // ---- local playlists (named lists of videos, kept on this phone) ----

    List<String> playlistNames() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("playlist.names", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (JSONException e) {
            // A damaged list reads as empty.
        }
        return out;
    }

    List<Track> playlist(String name) { return tracks("playlist:" + name); }

    /** Creates or replaces a playlist; an existing name is kept in place. */
    void savePlaylist(String name, List<Track> tracks) {
        List<String> names = playlistNames();
        if (!names.contains(name)) names.add(0, name);
        prefs.edit().putString("playlist.names", new JSONArray(names).toString()).apply();
        write("playlist:" + name, new ArrayList<>(tracks));
    }

    void deletePlaylist(String name) {
        List<String> names = playlistNames();
        names.remove(name);
        prefs.edit().putString("playlist.names", new JSONArray(names).toString()).remove("playlist:" + name).apply();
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
            return new JSONObject(prefs.getString("positions", "{}")).optLong(id);
        } catch (JSONException e) {
            return 0;
        }
    }

    void position(String id, long positionMs, long durationMs) {
        try {
            JSONObject all = new JSONObject(prefs.getString("positions", "{}"));
            all.remove(id);
            if (positionMs > 5_000 && positionMs < durationMs - 10_000) all.put(id, positionMs);
            while (all.length() > LIMIT) all.remove(all.keys().next());
            prefs.edit().putString("positions", all.toString()).apply();
        } catch (JSONException e) {
            prefs.edit().remove("positions").apply();
        }
    }

    // -1 means automatically use the highest available video resolution.
    // Zero remains reserved for audio-only playback.
    int maxHeight() { return prefs.getInt("height", -1); }
    void maxHeight(int h) { prefs.edit().putInt("height", h).apply(); }
    boolean autoplay() { return prefs.getBoolean("autoplay", true); }
    void autoplay(boolean on) { prefs.edit().putBoolean("autoplay", on).apply(); }
    String backupToken() { return prefs.getString("token", ""); }
    void backupToken(String t) { prefs.edit().putString("token", t.trim()).apply(); }
}
