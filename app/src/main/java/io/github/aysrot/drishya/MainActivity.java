// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.drishya;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.ComponentName;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.media3.ui.PlayerView;

import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.aysrot.core.AudioSource;
import io.github.aysrot.core.ResolveException;
import io.github.aysrot.core.Resolved;
import io.github.aysrot.core.Track;
import io.github.aysrot.core.VideoSource;

public final class MainActivity extends Activity {
    private static final int GOLD = Color.rgb(210, 184, 126), DIM = Color.rgb(153, 148, 139),
            TEXT = Color.rgb(244, 240, 231), CARD = Color.rgb(18, 17, 19), LINE = Color.rgb(54, 48, 39);

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newCachedThreadPool();
    private final Thumbs thumbs = new Thumbs();
    private final List<Row> rows = new ArrayList<>();
    private final List<Track> queue = new ArrayList<>();
    private final List<String> played = new ArrayList<>();
    private List<Track> related = new ArrayList<>();
    private Library library;

    private ListenableFuture<MediaController> controllerFuture;
    private MediaController player;
    private Resolved current;
    // Browsing and playback are counted apart so one never cancels the other.
    private int listRequest, playRequest;
    private boolean retried, fullscreen;

    private LinearLayout root, header, watch, actions, tabs;
    private PlayerView playerView;
    private TextView nowTitle, heading, status;
    private TextView followButton, saveButton, playerSettingsButton;
    private EditText query;
    private ListView list;

    private static final class Row {
        final String title, subtitle, thumbId;
        final Runnable tap, hold;
        Row(String title, String subtitle, String thumbId, Runnable tap, Runnable hold) {
            this.title = title; this.subtitle = subtitle; this.thumbId = thumbId; this.tap = tap; this.hold = hold;
        }
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View reuse, ViewGroup parent) {
            LinearLayout view = (LinearLayout) reuse;
            if (view == null) {
                view = new LinearLayout(MainActivity.this);
                view.setPadding(dp(14), dp(8), dp(14), dp(8));
                view.setGravity(Gravity.CENTER_VERTICAL);
                ImageView image = new ImageView(MainActivity.this);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                image.setBackground(shape(CARD, 12));
                image.setClipToOutline(true);
                view.addView(image, new LinearLayout.LayoutParams(dp(132), dp(74)));
                LinearLayout words = column();
                words.setPadding(dp(12), 0, 0, 0);
                TextView title = text("", 15, TEXT);
                title.setMaxLines(2);
                title.setEllipsize(TextUtils.TruncateAt.END);
                words.addView(title);
                words.addView(text("", 12, DIM));
                view.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
            }
            Row row = rows.get(i);
            ImageView image = (ImageView) view.getChildAt(0);
            image.setVisibility(row.thumbId == null ? View.GONE : View.VISIBLE);
            if (row.thumbId != null) thumbs.load(row.thumbId, image);
            LinearLayout words = (LinearLayout) view.getChildAt(1);
            ((TextView) words.getChildAt(0)).setText(row.title);
            ((TextView) words.getChildAt(1)).setText(row.subtitle);
            return view;
        }
    };

    private final Player.Listener listener = new Player.Listener() {
        @Override public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_ENDED && library.autoplay()) next();
        }

        @Override public void onIsPlayingChanged(boolean playing) {
            if (!playing) remember();
            if (playing) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        // Online links expire; fetch fresh ones once and carry on from the same moment.
        @Override public void onPlayerError(PlaybackException error) {
            if (current == null) return;
            if (retried) { status("Playback failed. Try another quality."); return; }
            retried = true;
            String id = current.track.id;
            long at = player.getCurrentPosition();
            int mine = playRequest;
            work.execute(() -> {
                try {
                    app().engine().invalidate(id);
                    Resolved fresh = app().engine().resolve(id);
                    main.post(() -> { if (mine == playRequest) { current = fresh; play(at); } });
                } catch (ResolveException e) {
                    main.post(() -> { if (mine == playRequest) status(message(e)); });
                }
            });
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        library = new Library(this);
        buildScreen();
        home();
        controllerFuture = new MediaController.Builder(this,
                new SessionToken(this, new ComponentName(this, PlaybackService.class))).buildAsync();
        controllerFuture.addListener(() -> {
            if (controllerFuture.isCancelled()) return;
            try {
                player = controllerFuture.get();
            } catch (Exception e) {
                status("The player could not start.");
                return;
            }
            player.addListener(listener);
            playerView.setPlayer(player);
            if (current != null) play(library.position(current.track.id));
        }, main::post);
    }

    @Override
    protected void onStop() {
        remember();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (player != null) {
            player.removeListener(listener);
            // Leaving for good with nothing playing: do not keep the service alive.
            if (!player.getPlayWhenReady()) player.stop();
        }
        MediaController.releaseFuture(controllerFuture);
        work.shutdownNow();
        thumbs.close();
        super.onDestroy();
    }

    // ---- screen ----

    private void buildScreen() {
        root = column();
        root.setBackgroundColor(Color.rgb(8, 8, 9));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });

        header = column();
        header.setPadding(dp(14), dp(10), dp(14), dp(6));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout brand = column();
        brand.addView(text("A² PRESENTS", 10, DIM));
        TextView name = text("AY+ Srot", 21, GOLD);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        brand.addView(name);
        top.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(chip("Settings", v -> settings()));
        header.addView(top);

        query = new EditText(this);
        query.setHint("Search videos, music, topics…");
        query.setSingleLine(true);
        query.setTextColor(TEXT);
        query.setHintTextColor(DIM);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        query.setBackground(shape(CARD, 24));
        query.setPadding(dp(18), dp(11), dp(18), dp(11));
        query.setOnEditorActionListener((v, action, event) -> {
            String q = query.getText().toString().trim();
            if (!q.isEmpty()) search(q);
            return true;
        });
        LinearLayout.LayoutParams qp = new LinearLayout.LayoutParams(-1, -2);
        qp.topMargin = dp(8);
        header.addView(query, qp);
        root.addView(header);

        watch = column();
        watch.setVisibility(View.GONE);
        playerView = new PlayerView(this);
        playerView.setBackgroundColor(Color.BLACK);
        playerView.setControllerShowTimeoutMs(3200);
        playerView.setControllerHideOnTouch(true);
        playerView.setShowNextButton(false);
        playerView.setShowPreviousButton(false);
        playerView.setFullscreenButtonClickListener(this::setFullscreen);
        FrameLayout playerStage = new FrameLayout(this);
        playerStage.setBackgroundColor(Color.BLACK);
        playerStage.addView(playerView, new FrameLayout.LayoutParams(-1, -1));
        playerSettingsButton = text("⚙", 21, TEXT);
        playerSettingsButton.setGravity(Gravity.CENTER);
        playerSettingsButton.setBackground(shape(Color.argb(210, 12, 11, 18), 28));
        FrameLayout.LayoutParams gearParams = new FrameLayout.LayoutParams(dp(46), dp(46),
                Gravity.TOP | Gravity.END);
        gearParams.setMargins(0, dp(12), dp(12), 0);
        playerStage.addView(playerSettingsButton, gearParams);
        playerSettingsButton.setOnClickListener(v -> choosePlaybackSettings());
        watch.addView(playerStage, new LinearLayout.LayoutParams(-1, videoHeight()));
        nowTitle = text("", 17, TEXT);
        nowTitle.setMaxLines(2);
        nowTitle.setPadding(dp(14), dp(10), dp(14), dp(4));
        watch.addView(nowTitle);
        actions = new LinearLayout(this);
        actions.setPadding(dp(10), dp(4), dp(10), dp(6));
        followButton = addAction("Follow", v -> {
            if (current != null) { library.toggleFollow(current.track.artist); labels(); }
        });
        saveButton = addAction("Save", v -> {
            if (current != null) { library.toggleSaved(current.track); labels(); }
        });
        addAction("Next", v -> next());
        addAction("Pop out", v -> {
            if (current != null) enterPictureInPictureMode(new PictureInPictureParams.Builder().build());
        });
        addAction("Close", v -> close());
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(actions);
        watch.addView(scroll);
        root.addView(watch);

        heading = text("", 12, DIM);
        heading.setPadding(dp(14), dp(8), dp(14), dp(2));
        root.addView(heading);
        status = text("", 14, GOLD);
        status.setPadding(dp(14), dp(4), dp(14), dp(4));
        root.addView(status);

        list = new ListView(this);
        list.setDivider(null);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> rows.get(i).tap.run());
        list.setOnItemLongClickListener((p, v, i, id) -> {
            if (rows.get(i).hold != null) rows.get(i).hold.run();
            return true;
        });
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));

        tabs = new LinearLayout(this);
        addTab("Home", this::home);
        addTab("Trending", this::trending);
        addTab("Explore", this::explore);
        addTab("Library", this::showLibrary);
        root.addView(tabs);
        setContentView(root);
    }

    private TextView addAction(String label, View.OnClickListener click) {
        TextView chip = chip(label, click);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.setMargins(dp(4), 0, dp(4), 0);
        actions.addView(chip, p);
        return chip;
    }

    private void addTab(String label, Runnable run) {
        TextView tab = text(label, 13, DIM);
        tab.setGravity(Gravity.CENTER);
        tab.setPadding(0, dp(15), 0, dp(15));
        tab.setOnClickListener(v -> {
            for (int i = 0; i < tabs.getChildCount(); i++) ((TextView) tabs.getChildAt(i)).setTextColor(DIM);
            tab.setTextColor(GOLD);
            run.run();
        });
        tabs.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private TextView chip(String label, View.OnClickListener click) {
        TextView t = text(label, 13, TEXT);
        t.setPadding(dp(15), dp(9), dp(15), dp(9));
        t.setBackground(shape(CARD, 24));
        t.setOnClickListener(click);
        return t;
    }

    private GradientDrawable shape(int fill, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radius));
        d.setStroke(dp(1), LINE);
        return d;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private int videoHeight() { return getResources().getDisplayMetrics().widthPixels * 9 / 16; }

    // ---- lists ----

    private void show(String title, List<Row> items, String empty) {
        heading.setText(title);
        rows.clear();
        rows.addAll(items);
        adapter.notifyDataSetChanged();
        status(items.isEmpty() ? empty : "");
    }

    private void status(String s) {
        status.setText(s);
        status.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private List<Row> cards(List<Track> tracks) {
        List<Row> out = new ArrayList<>();
        for (Track t : tracks) {
            String length = t.durationSeconds > 0 ? " · " + clock(t.durationSeconds) : "";
            out.add(new Row(t.title, t.artist + length, t.id, () -> open(t), () -> {
                queue.add(t);
                android.widget.Toast.makeText(this, "Added to queue", android.widget.Toast.LENGTH_SHORT).show();
            }));
        }
        return out;
    }

    private static String clock(long s) {
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    private void local(String title, List<Track> tracks, String empty) {
        ++listRequest;
        show(title, cards(tracks), empty);
    }

    private void home() {
        List<Track> history = library.tracks("history");
        local(history.isEmpty() ? "" : "WATCH AGAIN", history.subList(0, Math.min(12, history.size())),
                "Search to start watching. Hold a video to queue it.");
    }

    private void trending() {
        search("trending videos India", "TRENDING DISCOVERY", "Discovery search results — not an official or ranked trending chart.");
    }

    private void explore() {
        ++listRequest;
        String[] topics = {"Music", "Gaming", "News", "Sports", "Education", "Entertainment",
                "Technology", "Travel", "Science", "Comedy", "Podcasts", "Devotional"};
        List<Row> out = new ArrayList<>();
        for (String topic : topics) out.add(new Row(topic, "Explore " + topic.toLowerCase() + " videos", null,
                () -> search(topic, topic.toUpperCase(), "Explore results"), null));
        show("EXPLORE", out, "");
    }

    private void showLibrary() {
        ++listRequest;
        List<Row> out = new ArrayList<>();
        out.add(new Row("Saved", library.tracks("saved").size() + " videos", null,
                () -> local("SAVED", library.tracks("saved"), "Use Save on a video to keep it here."), null));
        out.add(new Row("History", library.tracks("history").size() + " videos", null,
                () -> local("HISTORY", library.tracks("history"), "Videos you watch appear here."), null));
        out.add(new Row("Following", library.follows().size() + " channels", null, this::follows, null));
        out.add(new Row("Queue", queue.size() + " videos", null, this::showQueue, null));
        show("YOUR LIBRARY · STORED ON THIS DEVICE", out, "");
    }

    private void follows() {
        ++listRequest;
        List<Row> out = new ArrayList<>();
        for (String c : library.follows()) {
            out.add(new Row(c, "Show videos", null, () -> search(c), () -> { library.toggleFollow(c); follows(); labels(); }));
        }
        show("FOLLOWING · HOLD TO REMOVE", out, "Follow a channel from its video.");
    }

    private void showQueue() {
        ++listRequest;
        List<Row> out = new ArrayList<>();
        for (Track t : queue) {
            out.add(new Row(t.title, t.artist, t.id, () -> { queue.remove(t); open(t); showQueue(); },
                    () -> { queue.remove(t); showQueue(); }));
        }
        show("UP NEXT · HOLD TO REMOVE", out, "Hold any video to queue it.");
    }

    private void search(String q) { search(q, "RESULTS", "Nothing found."); }

    private void search(String q, String title, String empty) {
        int mine = ++listRequest;
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(query.getWindowToken(), 0);
        query.clearFocus();
        show("", new ArrayList<>(), "Searching…");
        work.execute(() -> {
            try {
                List<Track> found = app().engine().search(q, 24);
                main.post(() -> { if (mine == listRequest) {
                    show(title, cards(found), found.isEmpty() ? empty : "");
                    if ("TRENDING DISCOVERY".equals(title)) status("Discovery search results — not an official or ranked trending chart.");
                }});
            } catch (ResolveException e) {
                main.post(() -> { if (mine == listRequest) status(message(e)); });
            }
        });
    }

    // ---- playback ----

    private void open(Track t) {
        remember();
        int mine = ++playRequest;
        int browsing = ++listRequest;
        if (current != null) played.add(current.track.id);
        current = null;
        retried = false;
        if (player != null) player.stop();
        watch.setVisibility(View.VISIBLE);
        nowTitle.setText(t.title);
        show("", new ArrayList<>(), "Loading…");
        work.execute(() -> {
            try {
                Resolved found = app().engine().resolve(t.id);
                main.post(() -> {
                    if (mine != playRequest) return;
                    current = found;
                    nowTitle.setText(found.track.title);
                    library.watched(found.track);
                    labels();
                    play(library.position(found.track.id));
                    if (browsing == listRequest) status("");
                });
                List<Track> more = app().engine().search(
                        found.track.artist.isEmpty() ? found.track.title : found.track.artist, 13);
                main.post(() -> {
                    if (mine != playRequest) return;
                    List<Track> others = new ArrayList<>();
                    for (Track m : more) if (!m.id.equals(t.id)) others.add(m);
                    related = others;
                    if (browsing == listRequest) show("MORE LIKE THIS", cards(others), "");
                });
            } catch (ResolveException e) {
                main.post(() -> { if (mine == playRequest) status(message(e)); });
            }
        });
    }

    private void play(long atMs) {
        if (player == null || current == null) return;
        int wanted = library.maxHeight();
        VideoSource video = wanted == 0 ? null : current.video(wanted);
        AudioSource audio = current.best(256);
        if (video == null && audio == null) {
            VideoSource only = current.video(720);
            video = only;
        }
        if (video == null && audio == null) { status("No playable format for this video."); return; }

        Uri uri = Uri.parse(video != null ? video.url : audio.url);
        Bundle extras = new Bundle();
        if (video != null && !video.hasAudio) extras.putString(StreamFactory.AUDIO, audio.url);
        Map<String, String> headers = video == null ? audio.headers
                : !video.headers.isEmpty() || video.hasAudio ? video.headers : audio.headers;
        Bundle h = new Bundle();
        for (Map.Entry<String, String> e : headers.entrySet()) h.putString(e.getKey(), e.getValue());
        extras.putBundle(StreamFactory.HEADERS, h);

        MediaItem item = new MediaItem.Builder()
                .setMediaId(current.track.id)
                .setUri(uri)
                .setRequestMetadata(new MediaItem.RequestMetadata.Builder().setMediaUri(uri).setExtras(extras).build())
                .setMediaMetadata(new MediaMetadata.Builder()
                        .setTitle(current.track.title)
                        .setArtist(current.track.artist)
                        .setArtworkUri(Uri.parse("https://i.ytimg.com/vi/" + current.track.id + "/hqdefault.jpg"))
                        .build())
                .build();
        player.setMediaItem(item, atMs);
        player.prepare();
        player.play();
        // Current quality is shown in the in-player settings menu, not in the action row.
    }

    private void next() {
        Track pick = queue.isEmpty() ? null : queue.remove(0);
        if (pick == null) {
            for (Track t : related) if (!played.contains(t.id)) { pick = t; break; }
        }
        if (pick != null) open(pick);
    }

    private void close() {
        remember();
        ++playRequest;
        current = null;
        if (player != null) { player.stop(); player.clearMediaItems(); }
        watch.setVisibility(View.GONE);
    }

    private void remember() {
        if (current == null || player == null || player.getDuration() <= 0) return;
        if (!current.track.id.equals(player.getCurrentMediaItem() == null ? null : player.getCurrentMediaItem().mediaId)) return;
        library.position(current.track.id, player.getCurrentPosition(), player.getDuration());
    }

    private void labels() {
        if (current == null) return;
        followButton.setText(library.follows().contains(current.track.artist) ? "Following ✓" : "Follow");
        saveButton.setText(library.isSaved(current.track.id) ? "Saved ✓" : "Save");
    }

    private void chooseQuality() {
        if (current == null || player == null) return;
        List<String> names = new ArrayList<>();
        List<Integer> heights = new ArrayList<>();
        for (VideoSource v : current.videos) { names.add(v.height + "p"); heights.add(v.height); }
        if (!current.sources.isEmpty()) { names.add("Audio only"); heights.add(0); }
        new AlertDialog.Builder(this).setTitle("Quality")
                .setItems(names.toArray(new String[0]), (d, i) -> {
                    library.maxHeight(heights.get(i));
                    retried = false;
                    play(player.getCurrentPosition());
                }).show();
    }

    private void chooseSpeed() {
        if (player == null) return;
        float[] speeds = {0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f};
        String[] names = {"0.25×", "0.5×", "0.75×", "Normal · 1×", "1.25×", "1.5×", "1.75×", "2×"};
        new AlertDialog.Builder(this).setTitle("Playback speed").setItems(names, (d, i) ->
                player.setPlaybackSpeed(speeds[i])).show();
    }

    private void choosePlaybackSettings() {
        if (current == null || player == null) {
            new AlertDialog.Builder(this).setTitle("Player settings")
                    .setMessage("Start a video to access playback settings.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        String quality = library.maxHeight() == 0 ? "Audio only" : library.maxHeight() + "p maximum";
        String speed = String.format(Locale.ROOT, "%.2g×", player.getPlaybackParameters().speed);
        String[] items = {"Quality · " + quality, "Playback speed · " + speed,
                "Autoplay · " + (library.autoplay() ? "On" : "Off")};
        new AlertDialog.Builder(this).setTitle("Playback settings")
                .setItems(items, (dialog, which) -> {
                    if (which == 0) chooseQuality();
                    else if (which == 1) chooseSpeed();
                    else { library.autoplay(!library.autoplay()); choosePlaybackSettings(); }
                }).show();
    }

    private void settings() {
        LinearLayout content = column();
        EditText token = new EditText(this);
        token.setHint("Backup service token (optional)");
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setText(library.backupToken());
        content.addView(token);
        android.widget.CheckBox autoplay = new android.widget.CheckBox(this);
        autoplay.setText("Autoplay next video");
        autoplay.setTextColor(TEXT);
        autoplay.setButtonTintList(android.content.res.ColorStateList.valueOf(GOLD));
        autoplay.setChecked(library.autoplay());
        content.addView(autoplay);
        TextView quality = text("Default quality · " + (library.maxHeight() == 0 ? "Audio only" : library.maxHeight() + "p"), 14, GOLD);
        quality.setPadding(0, dp(12), 0, dp(8));
        quality.setOnClickListener(v -> {
            String[] choices = {"144p", "240p", "360p", "480p", "720p", "1080p", "Audio only"};
            int[] heights = {144, 240, 360, 480, 720, 1080, 0};
            new AlertDialog.Builder(this).setTitle("Default playback quality").setItems(choices, (dialog, which) -> {
                library.maxHeight(heights[which]);
                quality.setText("Default quality · " + choices[which]);
            }).show();
        });
        content.addView(quality);
        TextView privacy = text("Saved videos, follows and history stay on this device. No account is required.", 12, DIM);
        privacy.setPadding(0, dp(8), 0, dp(8));
        content.addView(privacy);
        TextView legal = text("Open-source licences & credits", 14, GOLD);
        legal.setPadding(0, dp(14), 0, dp(8));
        legal.setOnClickListener(v -> showLegalNotices());
        content.addView(legal);
        new AlertDialog.Builder(this).setTitle("Settings").setView(content)
                .setPositiveButton("Save", (d, w) -> {
                    library.backupToken(token.getText().toString());
                    library.autoplay(autoplay.isChecked());
                    app().rebuildEngine();
                    labels();
                })
                .setNeutralButton("Clear history", (d, w) -> { library.clearHistory(); home(); })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showLegalNotices() {
        String notices = readBundledText("THIRD_PARTY_NOTICES.txt");
        new AlertDialog.Builder(this).setTitle("Open-source licences & credits")
                .setMessage(notices)
                .setPositiveButton("GPL-3.0-or-later", (d, w) -> showBundledLicence("GPL-3.0-or-later.txt"))
                .setNeutralButton("Apache-2.0", (d, w) -> showBundledLicence("Apache-2.0.txt"))
                .setNegativeButton("Close", null).show();
    }

    private String readBundledText(String filename) {
        StringBuilder body = new StringBuilder();
        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(getAssets().open(filename), java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) body.append(line).append('\n');
        } catch (java.io.IOException e) {
            body.append("Notice text is unavailable in this build. See the source distribution.");
        }
        return body.toString();
    }

    private void showBundledLicence(String filename) {
        TextView text = new TextView(this);
        text.setText(readBundledText("licenses/" + filename));
        text.setTextColor(TEXT);
        text.setTextSize(12);
        text.setPadding(dp(18), dp(12), dp(18), dp(12));
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(text);
        new AlertDialog.Builder(this).setTitle(filename).setView(scroll)
                .setPositiveButton("Close", null).show();
    }

    private App app() { return (App) getApplication(); }

    private static String message(ResolveException e) {
        switch (e.kind) {
            case UNAVAILABLE: return "This video is not available.";
            case BLOCKED: return "The online service refused the request. Try again later.";
            case NETWORK: return "No connection to the online service.";
            case TIMEOUT: return "The online service took too long.";
            default: return "Could not load this. The app may need an update.";
        }
    }

    // ---- full screen and picture in picture ----

    private void setFullscreen(boolean on) {
        fullscreen = on;
        setRequestedOrientation(on ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        getWindow().getDecorView().setSystemUiVisibility(on ? View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY : 0);
        videoOnly(on);
    }

    private void videoOnly(boolean on) {
        int visibility = on ? View.GONE : View.VISIBLE;
        for (View v : new View[]{header, heading, list, tabs, nowTitle, (View) actions.getParent()}) v.setVisibility(visibility);
        if (on) status.setVisibility(View.GONE);
        playerView.getLayoutParams().height = on ? ViewGroup.LayoutParams.MATCH_PARENT : videoHeight();
        if (on) watch.setLayoutParams(new LinearLayout.LayoutParams(-1, -1));
        else watch.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        playerView.requestLayout();
    }

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (!fullscreen && !isInPictureInPictureMode()) {
            playerView.getLayoutParams().height = videoHeight();
            playerView.requestLayout();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip, Configuration config) {
        super.onPictureInPictureModeChanged(inPip, config);
        playerView.setUseController(!inPip);
        videoOnly(inPip || fullscreen);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (fullscreen) {
            setFullscreen(false);
        } else {
            // Keep playing in the background instead of closing.
            moveTaskToBack(true);
        }
    }
}
