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
import java.util.LinkedHashMap;
import java.util.Map;

import io.github.aysrot.core.SmartMixFeedback;
import io.github.aysrot.core.SmartMixIntent;
import io.github.aysrot.core.SmartMixIntentAdvisor;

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
                        o.optString("uploadDate", ""), o.optString("channelId", ""),
                        o.optString("albumTitle", "")));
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
                        .put("views", t.viewCount).put("uploadDate", t.uploadDate).put("channelId", t.channelId)
                        .put("albumTitle", t.albumTitle));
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

        static final class FollowedChannel {
        final String id;
        final String name;

        FollowedChannel(String id, String name) {
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
        }
    }

    private static boolean validFollowChannelId(String id) {
        return id != null && io.github.aysrot.core.Ids.CHANNEL.matcher(id).matches();
    }

    /**
     * Returns distinct channel identities. Two channels with the same display
     * name remain separate when their channel IDs differ. Legacy name-only
     * follows are retained as separate, searchable entries.
     */
    List<FollowedChannel> followedChannels() {
        List<FollowedChannel> out = new ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        JSONArray a = readArray("follows");

        for (int i = 0; i < a.length() && out.size() < LIMIT; i++) {
            Object item = a.opt(i);
            String id = "";
            String name = "";

            if (item instanceof JSONObject) {
                JSONObject entry = (JSONObject) item;
                String candidateId = entry.optString("id", "").trim();
                name = entry.optString("name", "").trim();
                if (validFollowChannelId(candidateId)) id = candidateId;
            } else {
                name = a.optString(i, "").trim();
            }

            // An identified channel can still be followed when its display name was
            // unavailable in the source response. Keep it visible using its stable ID.
            if (name.isEmpty() && !id.isEmpty()) name = id;
            if (name.isEmpty()) continue;

            String identity = id.isEmpty() ? "legacy:" + name : "id:" + id;
            if (seen.add(identity)) out.add(new FollowedChannel(id, name));
        }
        return out;
    }

    // Compatibility display list. Identity-aware UI should use followedChannels().
    List<String> follows() {
        List<String> out = new ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (FollowedChannel channel : followedChannels()) {
            if (seen.add(channel.name)) out.add(channel.name);
        }
        return out;
    }

    boolean isFollowing(Track track) {
        if (track == null) return false;

        String id = track.channelId == null ? "" : track.channelId.trim();
        String name = track.artist == null ? "" : track.artist.trim();
        boolean validId = validFollowChannelId(id);
        if (!validId && name.isEmpty()) return false;

        JSONArray a = readArray("follows");
        for (int i = 0; i < a.length(); i++) {
            Object item = a.opt(i);

            if (item instanceof JSONObject) {
                JSONObject entry = (JSONObject) item;
                String savedId = entry.optString("id", "").trim();
                String savedName = entry.optString("name", "").trim();

                // A known channel ID is authoritative. Never conflate two
                // channels merely because their display names happen to match.
                if (validId) {
                    if (id.equals(savedId)) return true;
                } else if (name.equals(savedName)) {
                    return true;
                }
            } else if (!validId && name.equals(a.optString(i, "").trim())) {
                // A legacy name can only be matched when the track has no ID.
                return true;
            }
        }
        return false;
    }

    void toggleFollow(Track track) {
        if (track == null) return;

        String id = track.channelId == null ? "" : track.channelId.trim();
        String name = track.artist == null ? "" : track.artist.trim();
        boolean validId = validFollowChannelId(id);
        if (name.isEmpty() && !validId) return;

        JSONArray old = readArray("follows");
        JSONArray next = new JSONArray();
        boolean removed = false;

        for (int i = 0; i < old.length(); i++) {
            Object item = old.opt(i);
            boolean match = false;

            if (item instanceof JSONObject) {
                JSONObject entry = (JSONObject) item;
                String savedId = entry.optString("id", "").trim();
                String savedName = entry.optString("name", "").trim();

                if (validId) {
                    match = id.equals(savedId);
                } else {
                    match = !validFollowChannelId(savedId) && name.equals(savedName);
                }
            } else {
                String legacyName = old.optString(i, "").trim();
                match = !validId && name.equals(legacyName);
            }

            if (match) {
                removed = true;
            } else if (item != null) {
                next.put(item);
            }
        }

        if (!removed) {
            if (next.length() >= LIMIT) {
                JSONArray bounded = new JSONArray();
                for (int i = 0; i < LIMIT - 1; i++) bounded.put(next.opt(i));
                next = bounded;
            }

            if (validId) {
                try {
                    next.put(new JSONObject().put("id", id).put("name", name));
                } catch (JSONException ignored) {
                    return;
                }
            } else {
                next.put(name);
            }
        }

        prefs.edit().putString("follows", next.toString()).apply();
    }

    /** Remove exactly one identified channel, regardless of its display name. */
    void removeFollowById(String channelId) {
        if (!validFollowChannelId(channelId)) return;

        JSONArray old = readArray("follows");
        JSONArray next = new JSONArray();
        boolean removed = false;

        for (int i = 0; i < old.length(); i++) {
            Object item = old.opt(i);
            boolean match = false;

            if (item instanceof JSONObject) {
                String savedId = ((JSONObject) item).optString("id", "").trim();
                match = channelId.equals(savedId);
            }

            if (match) removed = true;
            else if (item != null) next.put(item);
        }

        if (removed) prefs.edit().putString("follows", next.toString()).apply();
    }

    /** Remove only a legacy name-only entry; identified channels are untouched. */
    void removeLegacyFollow(String name) {
        if (name == null || name.trim().isEmpty()) return;

        String wanted = name.trim();
        JSONArray old = readArray("follows");
        JSONArray next = new JSONArray();
        boolean removed = false;

        for (int i = 0; i < old.length(); i++) {
            Object item = old.opt(i);
            boolean legacy = false;
            String savedName = "";

            if (item instanceof JSONObject) {
                JSONObject entry = (JSONObject) item;
                savedName = entry.optString("name", "").trim();
                legacy = !validFollowChannelId(entry.optString("id", "").trim());
            } else {
                savedName = old.optString(i, "").trim();
                legacy = true;
            }

            if (legacy && wanted.equals(savedName)) {
                removed = true;
            } else if (item != null) {
                next.put(item);
            }
        }

        if (removed) prefs.edit().putString("follows", next.toString()).apply();
    }

    // Compatibility name-based lookup. New UI should retain and use channel IDs.
    String followChannelId(String name) {
        if (name == null) return "";
        String wanted = name.trim();

        for (FollowedChannel channel : followedChannels()) {
            if (wanted.equals(channel.name) && !channel.id.isEmpty()) return channel.id;
        }
        return "";
    }

    // Compatibility removal affects legacy entries only, never identified channels.
    void removeFollow(String name) {
        removeLegacyFollow(name);
    }

    // Compatibility for callers that still toggle a name-only legacy entry.
    void toggleFollow(String channel) {
        String value = channel == null ? "" : channel.trim();
        if (value.isEmpty()) return;

        boolean legacyExists = false;
        for (FollowedChannel item : followedChannels()) {
            if (item.id.isEmpty() && value.equals(item.name)) {
                legacyExists = true;
                break;
            }
        }

        if (legacyExists) {
            removeLegacyFollow(value);
            return;
        }

        JSONArray a = readArray("follows");
        if (a.length() >= LIMIT) return;
        a.put(value);
        prefs.edit().putString("follows", a.toString()).apply();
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
        io.github.aysrot.core.PlaybackPositionPolicy.Action action =
                io.github.aysrot.core.PlaybackPositionPolicy.decide(positionMs, durationMs);
        if (action == io.github.aysrot.core.PlaybackPositionPolicy.Action.IGNORE) return;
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
            if (action == io.github.aysrot.core.PlaybackPositionPolicy.Action.SAVE) {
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
    io.github.aysrot.core.SmartMixIntent smartMixIntent() {
        return io.github.aysrot.core.SmartMixIntent.fromStored(
                prefs.getString("mix.intent", "SIMILAR_TRACKS"));
    }
    void smartMixIntent(io.github.aysrot.core.SmartMixIntent intent) {
        io.github.aysrot.core.SmartMixIntent safe = intent == null
                ? io.github.aysrot.core.SmartMixIntent.SIMILAR_TRACKS : intent;
        prefs.edit().putString("mix.intent", safe.name()).apply();
    }

    /** Stores only bounded aggregate outcomes for tracks selected by each explicit intent. */
    void recordSmartMixIntentOutcome(SmartMixIntent intent, boolean positive) {
        SmartMixIntent safe = intent == null ? SmartMixIntent.SIMILAR_TRACKS : intent;
        String key = "mix.intent.outcomes";
        JSONObject all;
        try {
            all = new JSONObject(prefs.getString(key, "{}"));
        } catch (JSONException malformed) {
            preserveMalformed(key, prefs.getString(key, "{}"));
            all = new JSONObject();
        }
        JSONObject prior = all.optJSONObject(safe.name());
        int good = prior == null ? 0 : Math.max(0, prior.optInt("positive", 0));
        int bad = prior == null ? 0 : Math.max(0, prior.optInt("negative", 0));
        if (positive) good = Math.min(1000, good + 1);
        else bad = Math.min(1000, bad + 1);
        try {
            all.put(safe.name(), new JSONObject().put("positive", good)
                    .put("negative", bad).put("updatedAt", System.currentTimeMillis()));
            prefs.edit().putString(key, all.toString()).apply();
        } catch (JSONException ignored) {
            // Keep the previous aggregate snapshot on serialization failure.
        }
    }

    Map<SmartMixIntent, SmartMixIntentAdvisor.Stats> smartMixIntentOutcomes() {
        Map<SmartMixIntent, SmartMixIntentAdvisor.Stats> out =
                new java.util.EnumMap<>(SmartMixIntent.class);
        try {
            JSONObject all = new JSONObject(prefs.getString("mix.intent.outcomes", "{}"));
            for (SmartMixIntent intent : SmartMixIntent.values()) {
                JSONObject value = all.optJSONObject(intent.name());
                if (value != null) out.put(intent, new SmartMixIntentAdvisor.Stats(
                        value.optInt("positive", 0), value.optInt("negative", 0),
                        value.optLong("updatedAt", 0L)));
            }
        } catch (JSONException malformed) {
            preserveMalformed("mix.intent.outcomes", prefs.getString("mix.intent.outcomes", "{}"));
        }
        return out;
    }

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

    // Smart Mix session state is local and bounded. Keep it separate from the
    // user's explicit manual queue so Activity recreation cannot change priority.
    boolean musicSession() { return prefs.getBoolean("music.session", false); }

    void musicSession(boolean active) {
        prefs.edit().putBoolean("music.session", active).apply();
    }

    List<Track> smartMixRelated() { return tracks("mix.related"); }

    List<Track> smartMixQueue() { return tracks("mix.queue"); }

    void smartMixState(List<Track> related, List<Track> upcoming) {
        write("mix.related", related == null ? new ArrayList<>() : related);
        write("mix.queue", upcoming == null ? new ArrayList<>() : upcoming);
    }

    void clearSmartMix() {
        prefs.edit().remove("music.session").remove("mix.related").remove("mix.queue").apply();
    }

    /** Record explicit listening outcomes locally; retain at most 100 IDs. */
    void recordSmartFeedback(String id, boolean completed) {
        recordSmartFeedback(id, completed, false);
    }

    /** An early abandonment is stronger negative evidence than a mid-track skip. */
    void recordSmartFeedback(String id, boolean completed, boolean earlySkip) {
        updateSmartFeedback(id, completed, false, earlySkip);
    }

    /** A deliberate Save action is positive preference evidence for Smart Mix. */
    void recordSmartLike(String id) {
        updateSmartFeedback(id, false, true, false);
    }

    private void updateSmartFeedback(String id, boolean completed, boolean liked,
                                     boolean earlySkip) {
        if (id == null || id.trim().isEmpty()) return;
        String key = id.trim();
        JSONObject all;
        try {
            all = new JSONObject(prefs.getString("mix.feedback", "{}"));
        } catch (JSONException malformed) {
            preserveMalformed("mix.feedback", prefs.getString("mix.feedback", "{}"));
            all = new JSONObject();
        }
        JSONObject prior = all.optJSONObject(key);
        int skips = prior == null ? 0 : Math.max(0, prior.optInt("skips", 0));
        int completions = prior == null ? 0 : Math.max(0, prior.optInt("completions", 0));
        int likes = prior == null ? 0 : Math.max(0, prior.optInt("likes", 0));
        int earlySkips = prior == null ? 0 : Math.max(0, prior.optInt("earlySkips", 0));
        if (completed) completions = Math.min(1000, completions + 1);
        else if (liked) likes = Math.min(1000, likes + 1);
        else if (earlySkip) earlySkips = Math.min(1000, earlySkips + 1);
        else skips = Math.min(1000, skips + 1);
        try {
            all.put(key, new JSONObject().put("skips", skips)
                    .put("earlySkips", earlySkips)
                    .put("completions", completions).put("likes", likes)
                    .put("updatedAt", System.currentTimeMillis()));
            // Keep the updated ID and bound the remaining entries; JSON key iteration order is unspecified.
            JSONObject bounded = new JSONObject();
            bounded.put(key, all.get(key));
            java.util.Iterator<String> names = all.keys();
            while (names.hasNext() && bounded.length() < 100) {
                String name = names.next();
                if (!key.equals(name)) bounded.put(name, all.get(name));
            }
            prefs.edit().putString("mix.feedback", bounded.toString()).apply();
        } catch (JSONException ignored) {
            // Keep the previous feedback snapshot if serialization fails.
        }
    }

    Map<String, SmartMixFeedback.Stats> smartFeedback() {
        Map<String, SmartMixFeedback.Stats> out = new LinkedHashMap<>();
        try {
            JSONObject all = new JSONObject(prefs.getString("mix.feedback", "{}"));
            java.util.Iterator<String> names = all.keys();
            while (names.hasNext() && out.size() < 100) {
                String id = names.next();
                JSONObject value = all.optJSONObject(id);
                if (value != null && !id.trim().isEmpty()) {
                    out.put(id, new SmartMixFeedback.Stats(
                            value.optInt("skips", 0), value.optInt("completions", 0),
                            value.optInt("likes", 0), value.optInt("earlySkips", 0),
                            value.optLong("updatedAt", 0L)));
                }
            }
        } catch (JSONException malformed) {
            preserveMalformed("mix.feedback", prefs.getString("mix.feedback", "{}"));
        }
        return out;
    }
    // ---- recent searches (stored locally on this device) ----

    List<String> recentSearches() {
        List<String> out = new ArrayList<>();
        JSONArray a = readArray("recent.searches");
        java.util.HashSet<String> seen = new java.util.HashSet<>();

        for (int i = 0; i < a.length() && out.size() < 20; i++) {
            String value = a.optString(i, "").trim();
            String key = value.toLowerCase(java.util.Locale.ROOT);
            if (!value.isEmpty() && value.length() <= 200 && seen.add(key)) {
                out.add(value);
            }
        }
        return out;
    }

    void rememberSearch(String query) {
        if (query == null) return;
        String value = query.trim();
        if (value.isEmpty() || value.length() > 200) return;

        List<String> recent = recentSearches();
        for (int i = recent.size() - 1; i >= 0; i--) {
            if (recent.get(i).equalsIgnoreCase(value)) recent.remove(i);
        }
        recent.add(0, value);
        while (recent.size() > 20) recent.remove(recent.size() - 1);

        prefs.edit().putString("recent.searches", new JSONArray(recent).toString()).apply();
    }

    void removeSearch(String query) {
        if (query == null || query.trim().isEmpty()) return;
        String wanted = query.trim();
        List<String> recent = recentSearches();

        for (int i = recent.size() - 1; i >= 0; i--) {
            if (recent.get(i).equalsIgnoreCase(wanted)) recent.remove(i);
        }
        prefs.edit().putString("recent.searches", new JSONArray(recent).toString()).apply();
    }

    void clearSearches() {
        prefs.edit().remove("recent.searches").apply();
    }

        String backupToken() {
        return TokenVault.read(prefs);
    }
        void backupToken(String t) {
        TokenVault.write(prefs, t);
    }
}
