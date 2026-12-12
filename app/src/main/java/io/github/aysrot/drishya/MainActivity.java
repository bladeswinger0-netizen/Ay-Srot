// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.drishya;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.ComponentName;
import android.content.Intent;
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
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.media3.ui.PlayerView;
import androidx.media3.common.util.UnstableApi;

import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import io.github.aysrot.core.AudioSource;
import io.github.aysrot.core.Caption;
import io.github.aysrot.core.DiscoveryRanker;
import io.github.aysrot.core.PlaylistRef;
import io.github.aysrot.core.ResolveException;
import io.github.aysrot.core.Resolved;
import io.github.aysrot.core.SrotEngine;
import io.github.aysrot.core.Track;
import io.github.aysrot.core.SmartMixIntent;
import io.github.aysrot.core.SmartMixIntentAdvisor;
import io.github.aysrot.core.VideoSource;

@UnstableApi
public final class MainActivity extends Activity {
    private static final int GOLD = Color.rgb(210, 184, 126), DIM = Color.rgb(153, 148, 139),
            TEXT = Color.rgb(244, 240, 231), CARD = Color.rgb(18, 17, 19), LINE = Color.rgb(54, 48, 39);

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService playbackWork = boundedExecutor(2, 4, "srot-playback");
    private final ExecutorService browseWork = boundedExecutor(2, 8, "srot-browse");
    private final Thumbs thumbs = new Thumbs();
    private final List<Row> rows = new ArrayList<>();
    private final List<Track> queue = new ArrayList<>();
    private final Map<String, Boolean> preparedTracks = new ConcurrentHashMap<>();
    private final Set<String> preparingTracks = ConcurrentHashMap.newKeySet();
    // Smart Mix lifecycle and mutable session collections are owned by one core component.
    private final io.github.aysrot.core.SmartMixSession smartMix =
            new io.github.aysrot.core.SmartMixSession();
    private final io.github.aysrot.core.PlaybackCompletionGuard completionGuard =
            new io.github.aysrot.core.PlaybackCompletionGuard();
    private final io.github.aysrot.core.SmartDiscoveryCoordinator smartDiscovery =
            new io.github.aysrot.core.SmartDiscoveryCoordinator();
    private final io.github.aysrot.core.SmartMixLifecycle smartLifecycle =
            new io.github.aysrot.core.SmartMixLifecycle();
    private Library library;

    private final Runnable smartRefillTick = new Runnable() {
        @Override public void run() {
            if (destroyed || player == null || !player.isPlaying()
                    || !smartMix.isActive() || library == null || !library.smartAutoplay()
                    || current == null) return;
            if (smartMix.queue().size() <= 5) replenishSmartQueue();
            main.postDelayed(this, 15_000L);
        }
    };

    private ListenableFuture<MediaController> controllerFuture;
    private MediaController player;
    private Resolved current;
    private boolean currentFromSmartMix;
    private SmartMixIntent currentSmartMixIntent = SmartMixIntent.SIMILAR_TRACKS;
    // Browsing and playback are counted apart so one never cancels the other.
    private int listRequest, playRequest;
    private final io.github.aysrot.core.PlaybackQueueTransaction<Track>
            pendingQueueTransaction = new io.github.aysrot.core.PlaybackQueueTransaction<>();
    private boolean retried, fullscreen, loop;
    private int transientRetryCount;
    private Runnable transientRetry;
    private boolean transientRecoveryStatusPending;
    private int transientRecoveryRequest = -1;
    // Captions: index into current.captions, -1 = off. Sleep timer: pauses playback when it fires.
    private int captionIndex = -1;
    private long sleepEndsAt;
    private boolean destroyed;
    private final Runnable sleepStop = () -> {
        sleepEndsAt = 0;
        if (player != null) player.pause();
        android.widget.Toast.makeText(this, "Sleep timer: paused", android.widget.Toast.LENGTH_SHORT).show();
    };

    private LinearLayout root, header, watch, actions, tabs;
    private int selectedTab = 0;
    private PlayerView playerView;
    private FrameLayout playerStage;
    private TextView nowTitle, nowChannel, nowMeta, heading, status;
    private TextView followButton, saveButton, closeButton;
    private EditText query;
    private ListView list;

    private static final class Row {
        final String title, subtitle, thumbId;
        final int iconRes;
        final Runnable tap, hold;
        Row(String title, String subtitle, String thumbId, Runnable tap, Runnable hold) {
            this(title, subtitle, thumbId, 0, tap, hold);
        }
        Row(String title, String subtitle, String thumbId, int iconRes, Runnable tap, Runnable hold) {
            this.title = title; this.subtitle = subtitle; this.thumbId = thumbId;
            this.iconRes = iconRes; this.tap = tap; this.hold = hold;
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
                view.setPadding(dp(10), dp(10), dp(12), dp(10));
                view.setMinimumHeight(dp(88));
                // ListView owns row gestures; rows must not capture focus.
                view.setFocusable(false);
                view.setFocusableInTouchMode(false);
                view.setClickable(true);
                view.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
                view.setGravity(Gravity.CENTER_VERTICAL);
                view.setBackground(shape(Color.rgb(15, 14, 16), 16));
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

            // Each recycled row owns its action; do not depend on ListView item callbacks.
            view.setOnClickListener(v -> {
                if (row.tap != null) row.tap.run();
            });
            view.setOnLongClickListener(v -> {
                if (row.hold == null) return false;
                row.hold.run();
                return true;
            });

            ImageView image = (ImageView) view.getChildAt(0);
            if (row.thumbId != null) {
                image.setVisibility(View.VISIBLE);
                image.setLayoutParams(new LinearLayout.LayoutParams(dp(132), dp(74)));
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                image.setPadding(0, 0, 0, 0);
                image.clearColorFilter();
                image.setImageDrawable(null);
                image.setContentDescription(row.title);
                thumbs.load(row.thumbId, image);
            } else if (row.iconRes != 0) {
                image.setVisibility(View.VISIBLE);
                image.setLayoutParams(new LinearLayout.LayoutParams(dp(52), dp(52)));
                image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                image.setPadding(dp(13), dp(13), dp(13), dp(13));
                image.setImageResource(row.iconRes);
                image.setColorFilter(GOLD);
                image.setContentDescription(row.title);
            } else {
                image.setVisibility(View.GONE);
                image.setImageDrawable(null);
                image.clearColorFilter();
            }
            LinearLayout words = (LinearLayout) view.getChildAt(1);
            ((TextView) words.getChildAt(0)).setText(row.title);
            ((TextView) words.getChildAt(1)).setText(row.subtitle);
            return view;
        }
    };

    private static boolean isTransientNetworkError(PlaybackException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException
                    || cause instanceof UnknownHostException
                    || cause instanceof ConnectException
                    || cause instanceof SocketException) {
                return true;
            }
        }
        return false;
    }

    private void clearTransientRecoveryStatus() {
        transientRecoveryStatusPending = false;
        transientRecoveryRequest = -1;
    }

    private void cancelTransientRetry(boolean resetAttempts) {
        if (transientRetry != null) {
            main.removeCallbacks(transientRetry);
            transientRetry = null;
        }
        clearTransientRecoveryStatus();
        if (resetAttempts) transientRetryCount = 0;
    }

    private static boolean isExpiredStreamResponse(PlaybackException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpDataSource.InvalidResponseCodeException) {
                int code = ((HttpDataSource.InvalidResponseCodeException) cause).responseCode;
                return code == 403 || code == 410;
            }
        }
        return false;
    }

    private final Player.Listener listener = new Player.Listener() {
        @Override public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_ENDED && current != null
                    && (!queue.isEmpty() || (library != null
                    && (smartMix.isActive() ? library.smartAutoplay() : library.autoplay())))
                    && completionGuard.claim(current.track.id)) next(false);
        }

        @Override public void onMediaItemTransition(MediaItem mediaItem, int reason) {
            completionGuard.reset();
            confirmPendingQueuePlayback();
        }

        @Override public void onIsPlayingChanged(boolean playing) {
            if (!playing) {
                remember();
                main.removeCallbacks(smartRefillTick);
            } else {
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                main.removeCallbacks(smartRefillTick);
                main.postDelayed(smartRefillTick, 15_000L);
            }
            if (!playing) {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            } else {
                confirmPendingQueuePlayback();
                if (transientRecoveryStatusPending
                        && transientRecoveryRequest == playRequest
                        && current != null
                        && TextUtils.equals(status.getText(),
                                "Connection interrupted. Retrying once…")) {
                    clearTransientRecoveryStatus();
                    status("");
                }
            }
        }

        // Online links expire; fetch fresh ones once and carry on from the same moment.
        @Override public void onPlayerError(PlaybackException error) {
            if (current == null || player == null) return;

            // One bounded retry for clearly transient network failures.
            // Keep manual queue transactions pending until recovery completes.
            if (isTransientNetworkError(error)) {
                if (transientRetryCount >= 1) {
                    cancelTransientRetry(false);
                    pendingQueueTransaction.cancel();
                    status("Network recovery failed. Try another quality.");
                    return;
                }

                transientRetryCount++;
                final String id = current.track.id;
                final long at = player.getCurrentPosition();
                final int mine = playRequest;

                cancelTransientRetry(false);
                transientRecoveryStatusPending = true;
                transientRecoveryRequest = mine;

                transientRetry = () -> {
                    transientRetry = null;
                    if (mine != playRequest || current == null || player == null
                            || !id.equals(current.track.id)) return;

                    if (play(at)) {
                        confirmPendingQueuePlayback();
                    } else {
                        clearTransientRecoveryStatus();
                        pendingQueueTransaction.cancel();
                        status("Network recovery failed. Try another quality.");
                    }
                };
                main.postDelayed(transientRetry, 1_200L);
                status("Connection interrupted. Retrying once…");
                return;
            }

            // A different error supersedes any scheduled transient retry.
            cancelTransientRetry(false);

            // Only expired/forbidden stream URLs justify fetching a fresh stream.
            if (!isExpiredStreamResponse(error)) {
                pendingQueueTransaction.cancel();
                status("Playback failed. Try another quality.");
                return;
            }

            if (retried) {
                pendingQueueTransaction.cancel();
                status("Stream link remains unavailable. Try another quality.");
                return;
            }

            retried = true;
            String id = current.track.id;
            long at = player.getCurrentPosition();
            int mine = playRequest;

            try {
                playbackWork.execute(() -> {
                    try (SrotEngine.Lease lease = app().acquireEngine()) {
                        SrotEngine engine = lease.engine();

                        try {
                            engine.invalidate(id);
                            Resolved fresh = engine.resolve(id);

                            main.post(() -> {
                                if (mine != playRequest || current == null || player == null
                                        || !id.equals(current.track.id)) return;
                                current = fresh;
                                if (play(at)) {
                                    confirmPendingQueuePlayback();
                                } else {
                                    pendingQueueTransaction.cancel();
                                }
                            });
                        } catch (ResolveException e) {
                            main.post(() -> {
                                if (mine == playRequest && current != null
                                        && id.equals(current.track.id)) {
                                    clearTransientRecoveryStatus();
                                    pendingQueueTransaction.cancel();
                                    status(message(e));
                                }
                            });
                        } catch (RuntimeException e) {
                            main.post(() -> {
                                if (mine == playRequest && current != null
                                        && id.equals(current.track.id)) {
                                    clearTransientRecoveryStatus();
                                    pendingQueueTransaction.cancel();
                                    status("Could not refresh the stream. Try another quality.");
                                }
                            });
                        }
                    }
                });
            } catch (RejectedExecutionException e) {
                if (mine == playRequest && current != null
                        && id.equals(current.track.id)) {
                    clearTransientRecoveryStatus();
                    pendingQueueTransaction.cancel();
                    status("Playback recovery is busy. Try another quality.");
                }
            }
        }
    };

    private static ExecutorService boundedExecutor(int threads, int queued, String name) {
        return new ThreadPoolExecutor(
                threads, threads, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queued),
                task -> {
                    Thread thread = new Thread(task, name);
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    private void submitBrowse(int request, Runnable task) {
        try {
            browseWork.execute(task);
        } catch (RejectedExecutionException e) {
            if (!destroyed && request == listRequest) {
                status("Too many browsing requests. Please try again shortly.");
            }
        }
    }

    private void submitPlayback(int request, Runnable task, String busyMessage) {
        try {
            playbackWork.execute(task);
        } catch (RejectedExecutionException e) {
            if (!destroyed && request == playRequest) {
                status(busyMessage);
            }
        }
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        library = new Library(this);
        smartMix.restore(library.musicSession(), library.recentMusicIds(),
                library.smartMixRelated(), library.smartMixQueue());
        smartMix.setIntent(library.smartMixIntent());
        queue.addAll(library.queueTracks());
        if (queue.size() > 200) {
            while (queue.size() > 200) queue.remove(queue.size() - 1);
            library.queueTracks(queue);
        }
        buildScreen();
        explore();
        controllerFuture = new MediaController.Builder(this,
                new SessionToken(this, new ComponentName(this, PlaybackService.class))).buildAsync();
        controllerFuture.addListener(() -> {
            if (destroyed || controllerFuture.isCancelled()) return;
            try {
                player = controllerFuture.get();
            } catch (Exception e) {
                if (!destroyed) status("The player could not start.");
                return;
            }
            if (destroyed) return;
            player.addListener(listener);
            playerView.setPlayer(player);
            loop = player.getRepeatMode() == Player.REPEAT_MODE_ONE;
            if (playRequest == 0) {
                restoreSessionTrack();
            } else if (current != null) {
                play(library.position(current.track.id));
            }
        }, main::post);
    }

    /** Restore Activity metadata around the existing MediaSession item; never restart playback. */
    private void restoreSessionTrack() {
        if (player == null) return;
        MediaItem item = player.getCurrentMediaItem();
        if (item == null || item.mediaId == null || item.mediaId.isEmpty()) return;

        String id = item.mediaId;
        MediaMetadata metadata = item.mediaMetadata;
        String title = metadata.title == null ? "" : metadata.title.toString();
        String artist = metadata.artist == null ? "" : metadata.artist.toString();
        String album = metadata.albumTitle == null ? "" : metadata.albumTitle.toString();
        long durationMs = player.getDuration();
        Track snapshot = new Track(id, title, artist,
                durationMs > 0 ? durationMs / 1000L : 0L, -1, "", "", album);

        watch.setVisibility(View.VISIBLE);
        nowTitle.setText(snapshot.title);
        showMeta(snapshot, null);

        int mine = ++playRequest;
        try {
            playbackWork.execute(() -> {
                try (SrotEngine.Lease lease = app().acquireEngine()) {
                    SrotEngine engine = lease.engine();

                    try {
                        Resolved found = engine.resolve(id);
                        main.post(() -> {
                            if (destroyed || mine != playRequest || player == null) return;
                            MediaItem active = player.getCurrentMediaItem();
                            if (active == null || !id.equals(active.mediaId)) return;

                            current = withAlbumMetadata(found, snapshot);
                            nowTitle.setText(current.track.title);
                            showMeta(current.track, snapshot);
                            labels();
                            if (smartMix.isActive()) {
                                show("MORE LIKE THIS", cards(smartMix.relatedTracks(), true),
                                        smartMix.relatedTracks().isEmpty() ? "Restoring your Mix…" : "");
                                prepareNext();
                            }
                        });
                    } catch (ResolveException | RuntimeException e) {
                        main.post(() -> {
                            if (destroyed || mine != playRequest || player == null) return;
                            MediaItem active = player.getCurrentMediaItem();
                            if (active != null && id.equals(active.mediaId))
                                status("Could not refresh video details. Playback can continue.");
                        });
                    }

                }
            });
        } catch (RejectedExecutionException e) {
            status("Video details are temporarily unavailable.");
        }
    }

    @Override
    protected void onStop() {
        remember();
        // Stopping while still in pop-out mode means the pop-out window was dismissed: end playback
        // rather than leaving a video the person just closed playing on in the background.
        if (isInPictureInPictureMode() && current != null) close();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        smartLifecycle.invalidate();
        smartDiscovery.reset();
        ++playRequest;
        pendingQueueTransaction.cancel();
        ++listRequest;
        if (player != null) {
            player.removeListener(listener);
        }
        // Activity destruction must not stop the shared background playback session.
        MediaController.releaseFuture(controllerFuture);
        // Clear queued UI callbacks; request tokens reject results posted later by workers.
        cancelTransientRetry(true);
        main.removeCallbacksAndMessages(null);
        playbackWork.shutdownNow();
        browseWork.shutdownNow();

        // Drop cached stream resolutions and pending markers with this Activity.
        preparedTracks.clear();
        preparingTracks.clear();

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

        // Minimal, accessible header action: no pill or decorative oval.
        TextView settingsButton = text("SETTINGS", 11, GOLD);
        settingsButton.setGravity(Gravity.CENTER);
        settingsButton.setPadding(dp(14), 0, dp(4), 0);
        settingsButton.setMinWidth(dp(76));
        settingsButton.setMinHeight(dp(48));
        settingsButton.setFocusable(true);
        settingsButton.setClickable(true);
        settingsButton.setContentDescription("Open settings");
        settingsButton.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.argb(38, 210, 184, 126)),
                null, null));
        settingsButton.setOnClickListener(v -> {
            if (library == null) {
                toast("Settings are not ready yet.");
                return;
            }
            settings();
        });
        top.addView(settingsButton, new LinearLayout.LayoutParams(-2, dp(48)));
        header.addView(top);

        query = new EditText(this);
        query.setHint("Search videos, music, topics…");
        query.setContentDescription("Search videos, music and topics");
        query.setMinHeight(dp(48));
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
        playerStage = new FrameLayout(this);
        playerStage.setBackgroundColor(Color.BLACK);
        playerStage.addView(playerView, new FrameLayout.LayoutParams(-1, -1));
        // The one settings gear is the player's own, in its bottom bar beside full screen.
        // Its click opens our menu (quality, speed, autoplay) instead of the stock one.
        int gearId = androidx.media3.ui.R.id.exo_settings;
        View gear = gearId == 0 ? null : playerView.findViewById(gearId);
        if (gear != null) {
            gear.setVisibility(View.VISIBLE);
            gear.setContentDescription("Playback settings");
            gear.setMinimumWidth(dp(48));
            gear.setMinimumHeight(dp(48));
            gear.setClickable(true);
            gear.setFocusable(true);
            gear.setOnClickListener(v -> choosePlaybackSettings());
        } else {
            // Defensive: only if the player layout ever lacks its gear. Still exactly one.
            TextView fallback = text("⚙", 21, TEXT);
            fallback.setGravity(Gravity.CENTER);
            fallback.setContentDescription("Playback settings");
            fallback.setMinimumWidth(dp(48));
            fallback.setMinimumHeight(dp(48));
            fallback.setFocusable(true);
            fallback.setClickable(true);
            // Transparent at rest; only a restrained touch ripple, never an oval.
            fallback.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Color.argb(48, 210, 184, 126)),
                    null, null));
            FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM | Gravity.END);
            fp.setMargins(0, 0, dp(12), dp(56));
            playerStage.addView(fallback, fp);
            fallback.setOnClickListener(v -> choosePlaybackSettings());
        }
        // X inside the player: stops playback and closes the video. Shown with the player controls.
        closeButton = text("", 20, TEXT);
        closeButton.setGravity(Gravity.CENTER);
        android.graphics.drawable.Drawable closeIcon = getDrawable(R.drawable.ic_close);
        if (closeIcon != null) {
            closeIcon.setTint(TEXT);
            closeButton.setCompoundDrawablesWithIntrinsicBounds(closeIcon, null, null, null);
        }
        closeButton.setMinWidth(dp(48));
        closeButton.setMinHeight(dp(48));
        closeButton.setContentDescription("Close video");
        closeButton.setBackground(null); // Clean standalone close icon; retain its 48dp touch target.
        FrameLayout.LayoutParams closeParams = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.END);
        closeParams.setMargins(0, dp(10), dp(10), 0);
        playerStage.addView(closeButton, closeParams);
        closeButton.setOnClickListener(v -> close());
        playerView.setControllerVisibilityListener((PlayerView.ControllerVisibilityListener) visibility ->
                closeButton.setVisibility(visibility == View.VISIBLE && !isInPictureInPictureMode()
                        ? View.VISIBLE : View.GONE));
        watch.addView(playerStage, new LinearLayout.LayoutParams(-1, videoHeight()));
        nowTitle = text("", 17, TEXT);
        nowTitle.setMaxLines(2);
        nowTitle.setPadding(dp(14), dp(10), dp(14), dp(2));
        watch.addView(nowTitle);
        nowChannel = text("", 14, GOLD);
        nowChannel.setTypeface(Typeface.DEFAULT_BOLD);
        nowChannel.setSingleLine(true);
        nowChannel.setEllipsize(TextUtils.TruncateAt.END);
        nowChannel.setPadding(dp(14), dp(2), dp(14), dp(2));
        nowChannel.setMinHeight(dp(48));
        nowChannel.setContentDescription("Open channel");
        nowChannel.setVisibility(View.GONE);
        nowChannel.setOnClickListener(v -> { if (current != null) openChannelOf(current.track); });
        watch.addView(nowChannel);
        nowMeta = text("", 13, DIM);
        nowMeta.setMaxLines(2);
        nowMeta.setEllipsize(TextUtils.TruncateAt.END);
        nowMeta.setPadding(dp(14), 0, dp(14), dp(4));
        nowMeta.setVisibility(View.GONE);
        watch.addView(nowMeta);
        actions = new LinearLayout(this);
        actions.setPadding(dp(10), dp(4), dp(10), dp(6));
        followButton = addAction("Follow", v -> {
            if (current != null) { library.toggleFollow(current.track); labels(); }
        });
        saveButton = addAction("Save", v -> {
            if (current != null) {
                boolean adding = !library.isSaved(current.track.id);
                library.toggleSaved(current.track);
                if (adding && smartMix.isActive()) library.recordSmartLike(current.track.id);
                labels();
            }
        });
        addAction("Next", v -> next(true));
        addAction("Pop out", v -> {
            if (current != null) enterPictureInPictureMode(pipParams());
        });
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(actions);
        watch.addView(scroll);
        root.addView(watch);

        heading = text("", 12, DIM);
        heading.setPadding(dp(14), dp(8), dp(14), dp(2));
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            heading.setAccessibilityHeading(true);
        }
        root.addView(heading);
        status = text("", 14, GOLD);
        status.setPadding(dp(14), dp(4), dp(14), dp(4));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        root.addView(status);

        list = new ListView(this);
        list.setDivider(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        list.setDividerHeight(dp(8));
        list.setClipToPadding(false);
        list.setItemsCanFocus(false);
        list.setFocusable(true);
        list.setClickable(true);
        list.setPadding(dp(10), dp(4), dp(10), dp(8));
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));

        tabs = new LinearLayout(this);
        addTab("Explore", R.drawable.ic_compass, this::explore);
        addTab("Trending", R.drawable.ic_trending, this::trending);
        addTab("Library", R.drawable.ic_library, this::showLibrary);
        selectTab(0);
        root.addView(tabs);
        setContentView(root);
    }

    private TextView addAction(String label, View.OnClickListener click) {
        TextView chip = chip(label, click);
        int res = actionIcon(label);
        if (res != 0) {
            android.graphics.drawable.Drawable d = getDrawable(res);
            if (d != null) {
                d.setTint(GOLD);
                chip.setCompoundDrawablesWithIntrinsicBounds(d, null, null, null);
                chip.setCompoundDrawablePadding(dp(6));
            }
        }
        chip.setContentDescription(label);
        chip.setMinHeight(dp(48));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.setMargins(dp(4), 0, dp(4), 0);
        actions.addView(chip, p);
        return chip;
    }

    private int actionIcon(String label) {
        switch (label) {
            case "Follow": case "Following ✓": return R.drawable.ic_user_add;
            case "Save": case "Saved ✓": return R.drawable.ic_bookmark;
            case "Next": return R.drawable.ic_skip;
            case "Pop out": return R.drawable.ic_external;
            default: return 0;
        }
    }

    private ImageView iconView(int res, String description, int size, int tint) {
        ImageView image = new ImageView(this);
        image.setImageResource(res);
        image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        image.setColorFilter(tint);
        image.setContentDescription(description);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        image.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return image;
    }

    private void selectTab(int index) {
        if (tabs == null || index < 0 || index >= tabs.getChildCount()) return;
        selectedTab = index;
        for (int i = 0; i < tabs.getChildCount(); i++) {
            LinearLayout tab = (LinearLayout) tabs.getChildAt(i);
            int tint = i == index ? GOLD : DIM;
            ((ImageView) tab.getChildAt(0)).setColorFilter(tint);
            ((TextView) tab.getChildAt(1)).setTextColor(tint);
            tab.setSelected(i == index);
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                tab.setStateDescription(i == index ? "Selected" : "");
            }
        }
    }

    private void addTab(String label, int iconRes, Runnable run) {
        LinearLayout tab = column();
        tab.setGravity(Gravity.CENTER);
        tab.setFocusable(true);
        tab.setClickable(true);
        tab.setMinimumHeight(dp(64));
        tab.setBackgroundResource(android.R.drawable.list_selector_background);
        tab.setContentDescription(label);
        tab.addView(iconView(iconRes, label, 22, DIM));
        TextView caption = text(label, 11, DIM);
        caption.setGravity(Gravity.CENTER);
        caption.setPadding(0, dp(3), 0, 0);
        tab.addView(caption);
        tab.setOnClickListener(v -> {
            selectTab(tabs.indexOfChild(tab));
            run.run();
        });
        tabs.addView(tab, new LinearLayout.LayoutParams(0, dp(68), 1));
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

    private String smartMixIntentAdvice() {
        SmartMixIntentAdvisor.Suggestion suggestion = SmartMixIntentAdvisor.suggest(
                library.smartMixIntent(), library.smartMixIntentOutcomes(), System.currentTimeMillis());
        if (suggestion == null) {
            return "Smart Mix learns from completed and skipped automatic Mix picks. Your selected intent stays in control.";
        }
        return "Recent Mix outcomes suggest trying “" + suggestion.intent.label()
                + "”. This is only a suggestion; your current intent will not change automatically.";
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
        t.setMinHeight(dp(48));
        t.setFocusable(true);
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

    private List<Row> cards(List<Track> tracks) { return cards(tracks, false); }

    private List<Row> cards(List<Track> tracks, boolean music) {
        List<Row> out = new ArrayList<>();
        for (Track t : tracks) {
            String length = t.durationSeconds > 0 ? clock(t.durationSeconds) : "";
            out.add(new Row(t.title, Meta.join(t.artist, Meta.views(t.viewCount), Meta.date(t.uploadDate), length), t.id,
                    () -> open(t, music), () -> trackMenu(t)));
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
        final int mine = ++listRequest;
        show("", new ArrayList<>(), "Finding popular videos in India…");

        submitBrowse(mine, () -> {
            List<Track> merged = new ArrayList<>();
            ResolveException failure = null;

            try (SrotEngine.Lease lease = app().acquireEngine()) {
                SrotEngine engine = lease.engine();
                String[] queries = {
                        "popular videos India",
                        "trending music India",
                        "trending gaming India",
                        "popular news India"
                };

                for (String discoveryQuery : queries) {
                    try {
                        merged.addAll(engine.search(discoveryQuery, 12));
                    } catch (ResolveException e) {
                        if (failure == null) failure = e;
                    }
                }
            }

            final List<Track> ranked = DiscoveryRanker.rankTrending(merged);
            final ResolveException problem = failure;

            main.post(() -> {
                if (mine != listRequest) return;
                if (ranked.isEmpty() && problem != null) {
                    show("", new ArrayList<>(), "");
                    status(message(problem));
                    return;
                }
                show("POPULAR DISCOVERY · INDIA",
                        cards(ranked.subList(0, Math.min(36, ranked.size()))),
                        "No popular videos found right now. Try again shortly.");
            });
        });
    }

    private int topicIcon(String topic) {
        switch (topic) {
            case "Music": return R.drawable.ic_music;
            case "Gaming": return R.drawable.ic_gamepad;
            case "News": return R.drawable.ic_news;
            case "Sports": return R.drawable.ic_trophy;
            case "Education": return R.drawable.ic_education;
            case "Entertainment": return R.drawable.ic_film;
            case "Technology": return R.drawable.ic_cpu;
            case "Travel": return R.drawable.ic_plane;
            case "Science": return R.drawable.ic_flask;
            case "Comedy": return R.drawable.ic_smile;
            case "Podcasts": return R.drawable.ic_mic;
            case "Devotional": return R.drawable.ic_heart;
            case "History": return R.drawable.ic_history;
            case "Food": return R.drawable.ic_food;
            case "Nature": return R.drawable.ic_nature;
            case "Automotive": return R.drawable.ic_automotive;
            case "Business": return R.drawable.ic_business;
            case "Lifestyle": return R.drawable.ic_lifestyle;
            default: return R.drawable.ic_compass;
        }
    }

    private void explore() {
        ++listRequest;
        List<Row> out = new ArrayList<>();

        out.add(new Row("Recent searches", "Search again or hold an item to remove it",
                null, R.drawable.ic_history, this::searchHistory, null));

        String[] topics = {
                "Music", "Gaming", "News", "Sports", "Education", "Entertainment",
                "Technology", "Travel", "Science", "Comedy", "Podcasts", "Devotional",
                "History", "Food", "Nature", "Automotive", "Business", "Lifestyle"
        };

        for (String topic : topics) {
            out.add(new Row(topic,
                    "Explore " + topic.toLowerCase(Locale.ROOT) + " videos",
                    null, topicIcon(topic),
                    () -> search(topic, topic.toUpperCase(Locale.ROOT), "Explore results",
                            topic.equals("Music")), null));
        }
        show("EXPLORE", out, "");
    }

    private void showLibrary() {
        ++listRequest;
        List<Row> out = new ArrayList<>();
        out.add(new Row("Saved", library.tracks("saved").size() + " videos", null, R.drawable.ic_bookmark,
                () -> local("SAVED", library.tracks("saved"), "Use Save on a video to keep it here."), null));
        out.add(new Row("History", library.tracks("history").size() + " videos", null, R.drawable.ic_history,
                () -> local("HISTORY", library.tracks("history"), "Videos you watch appear here."), null));
        out.add(new Row("Following", library.followedChannels().size() + " channels", null, R.drawable.ic_users, this::follows, null));
        out.add(new Row("Playlists", library.playlistNames().size() + " playlists", null, R.drawable.ic_playlist, this::showPlaylists, null));
        out.add(new Row("Queue", queue.size() + " videos", null, R.drawable.ic_queue, this::showQueue, null));
        show("YOUR LIBRARY · STORED ON THIS DEVICE", out, "");
    }

    private void follows() {
        ++listRequest;
        List<Row> out = new ArrayList<>();

        for (Library.FollowedChannel channel : library.followedChannels()) {
            final String channelId = channel.id;
            final String channelName = channel.name;
            String subtitle = channelId.isEmpty()
                    ? "Show videos · Legacy follow"
                    : "Show videos · Channel";

            out.add(new Row(channelName, subtitle, null,
                    () -> {
                        if (!channelId.isEmpty()) openChannel(channelId, channelName);
                        else search(channelName);
                    },
                    () -> {
                        if (!channelId.isEmpty()) library.removeFollowById(channelId);
                        else library.removeLegacyFollow(channelName);
                        follows();
                        labels();
                    }));
        }

        show("FOLLOWING · HOLD TO REMOVE", out, "Follow a channel from its video.");
    }

    private void saveQueue() {
        while (queue.size() > 200) queue.remove(queue.size() - 1);
        library.queueTracks(queue);
        prepareNext();
    }

    private void showQueue() {
        ++listRequest;
        List<Row> out = new ArrayList<>();
        if (!queue.isEmpty()) {
            out.add(new Row("⇄  Shuffle queue", queue.size() + " videos", null, () -> { Collections.shuffle(queue); saveQueue(); showQueue(); }, null));
            out.add(new Row("＋  Save queue as playlist", "Keep it in your library", null,
                    () -> askName("Save queue as playlist", name -> {
                        library.savePlaylist(name, new ArrayList<>(queue));
                        toast("Saved playlist “" + name + "”");
                    }), null));
            out.add(new Row("✕  Clear queue", "Remove every video from Up next", null, () -> { queue.clear(); saveQueue(); showQueue(); }, null));
        }
        for (int i = 0; i < queue.size(); i++) {
            Track t = queue.get(i);
            out.add(new Row(t.title, Meta.join(t.artist, Meta.stats(t)), t.id,
                    () -> { openQueued(t); showQueue(); }, () -> queueItemMenu(t)));
        }
        show("UP NEXT · HOLD FOR OPTIONS", out, "Hold any video and choose Add to queue.");
    }

    private void queueItemMenu(Track t) {
        String[] items = {"Play now", "Move up", "Move down", "Remove"};
        new AlertDialog.Builder(this).setTitle(t.title).setItems(items, (d, which) -> {
            int at = queue.indexOf(t);
            if (at < 0) return;
            if (which == 0) {
                openQueued(t);
            } else {
                if (which == 1 && at > 0) Collections.swap(queue, at, at - 1);
                else if (which == 2 && at < queue.size() - 1) Collections.swap(queue, at, at + 1);
                else if (which == 3) queue.remove(t);
                saveQueue();
            }
            showQueue();
        }).show();
    }

    /** Hold menu for any video in a list. */
    private void trackMenu(Track t) {
        List<String> items = new ArrayList<>(java.util.Arrays.asList("Play next", "Add to queue", "Add to playlist"));
        if (!t.channelId.isEmpty() || !t.artist.isEmpty()) items.add("Open channel");
        new AlertDialog.Builder(this).setTitle(t.title).setItems(items.toArray(new String[0]), (d, which) -> {
            if (which == 0) { queue.add(0, t); toast("Playing next"); }
            else if (which == 1) { queue.add(t); toast("Added to queue"); }
            else if (which == 2) addToPlaylist(t);
            else openChannelOf(t);
            if (which == 0 || which == 1) saveQueue();
        }).show();
    }

    private void toast(String s) { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show(); }

    private void askName(String title, java.util.function.Consumer<String> done) {
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setHint("Playlist name");
        name.setTextColor(TEXT);
        name.setHintTextColor(DIM);
        new AlertDialog.Builder(this).setTitle(title).setView(name)
                .setPositiveButton("Save", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (!n.isEmpty() && n.length() <= 60) done.accept(n);
                }).setNegativeButton("Cancel", null).show();
    }

    private void addToPlaylist(Track t) {
        List<String> names = library.playlistNames();
        List<String> items = new ArrayList<>(names);
        items.add("New playlist…");
        new AlertDialog.Builder(this).setTitle("Add to playlist").setItems(items.toArray(new String[0]), (d, which) -> {
            if (which < names.size()) {
                String name = names.get(which);
                List<Track> list = library.playlist(name);
                for (Track x : list) if (x.id.equals(t.id)) { toast("Already in “" + name + "”"); return; }
                list.add(t);
                library.savePlaylist(name, list);
                toast("Added to “" + name + "”");
            } else {
                askName("New playlist", name -> { library.savePlaylist(name, Collections.singletonList(t)); toast("Saved in “" + name + "”"); });
            }
        }).show();
    }

    // ---- your playlists ----

    private void showPlaylists() {
        ++listRequest;
        List<Row> out = new ArrayList<>();
        for (String name : library.playlistNames()) {
            out.add(new Row(name, library.playlist(name).size() + " videos", null, () -> showPlaylist(name),
                    () -> new AlertDialog.Builder(this).setTitle("Delete “" + name + "”?")
                            .setPositiveButton("Delete", (d, w) -> { library.deletePlaylist(name); showPlaylists(); })
                            .setNegativeButton("Keep", null).show()));
        }
        show("PLAYLISTS · HOLD TO DELETE", out, "Hold any video and choose Add to playlist.");
    }

    private void showPlaylist(String name) {
        ++listRequest;
        List<Track> tracks = library.playlist(name);
        List<Row> out = new ArrayList<>();
        if (!tracks.isEmpty()) out.add(new Row("▶  Play all", tracks.size() + " videos", null, () -> playAll(tracks), null));
        for (Track t : tracks) {
            out.add(new Row(t.title, Meta.join(t.artist, Meta.stats(t)), t.id, () -> open(t), () ->
                    new AlertDialog.Builder(this).setTitle(t.title).setItems(new String[]{"Remove from playlist"}, (d, w) -> {
                        List<Track> rest = new ArrayList<>(tracks);
                        rest.remove(t);
                        library.savePlaylist(name, rest);
                        showPlaylist(name);
                    }).show()));
        }
        show("PLAYLIST · " + name.toUpperCase(Locale.ROOT), out, "This playlist is empty.");
    }

    private void playAll(List<Track> tracks) {
        if (tracks.isEmpty()) return;
        queue.clear();
        queue.addAll(tracks.subList(1, tracks.size()));
        saveQueue();
        open(tracks.get(0));
    }

    // ---- channel pages ----

    private void searchHistory() {
        ++listRequest;
        List<Row> out = new ArrayList<>();
        List<String> recent = library.recentSearches();

        if (!recent.isEmpty()) {
            out.add(new Row("Clear search history", "Remove all locally saved searches",
                    null, R.drawable.ic_close, () -> {
                        library.clearSearches();
                        searchHistory();
                    }, null));
        }

        for (String term : recent) {
            out.add(new Row(term, "Search again · Hold to remove",
                    null, R.drawable.ic_history,
                    () -> search(term),
                    () -> {
                        library.removeSearch(term);
                        searchHistory();
                    }));
        }

        show("RECENT SEARCHES", out, "Your recent searches will appear here.");
    }

    private void openChannelOf(Track t) {
        if (t.channelId.isEmpty()) { search(t.artist); return; }  // no channel id known: fall back to a name search
        openChannel(t.channelId, t.artist);
    }

    private void openChannel(String channelId, String name) {
        int mine = ++listRequest;
        show("", new ArrayList<>(), "Loading channel…");
        submitBrowse(mine, () -> {
            try (SrotEngine.Lease lease = app().acquireEngine()) {
                SrotEngine engine = lease.engine();

                List<Track> videos = new ArrayList<>();
                List<PlaylistRef> lists = new ArrayList<>();
                ResolveException failure = null;
                try { videos = engine.channelVideos(channelId, 40); } catch (ResolveException e) { failure = e; }
                try { lists = engine.channelPlaylists(channelId, 40); } catch (ResolveException e) { if (failure == null) failure = e; }
                List<Track> v = videos;
                List<PlaylistRef> l = lists;
                ResolveException f = failure;
                main.post(() -> {
                    if (mine != listRequest) return;
                    if (v.isEmpty() && l.isEmpty() && f != null) {
                        show("", new ArrayList<>(), "");
                        status(f.kind == ResolveException.Kind.BROKEN
                                ? "Couldn't load this channel right now. Check your connection and try again."
                                : message(f));
                        return;
                    }
                    List<Row> out = new ArrayList<>();
                    if (!l.isEmpty()) out.add(new Row("☰  Playlists", l.size() + " on this channel", null,
                            () -> showChannelPlaylists(channelId, name, l), null));
                    if (!v.isEmpty()) out.add(new Row("▶  Play all uploads", v.size() + " videos", null, () -> playAll(v), null));
                    out.addAll(cards(v));
                    show("CHANNEL · " + (name.isEmpty() ? "" : name.toUpperCase(Locale.ROOT)), out, "Nothing to show for this channel.");
                });

            }
        });
    }

    private void showChannelPlaylists(String channelId, String channelName, List<PlaylistRef> lists) {
        ++listRequest;
        List<Row> out = new ArrayList<>();
        for (PlaylistRef p : lists) {
            out.add(new Row(p.title, p.count >= 0 ? p.count + " videos" : "Playlist", null, () -> openRemotePlaylist(p), null));
        }
        show("PLAYLISTS · " + channelName.toUpperCase(Locale.ROOT), out, "No playlists.");
    }

    private void openRemotePlaylist(PlaylistRef p) {
        int mine = ++listRequest;
        show("", new ArrayList<>(), "Loading playlist…");
        submitBrowse(mine, () -> {
            try (SrotEngine.Lease lease = app().acquireEngine()) {
                SrotEngine engine = lease.engine();

                try {
                    List<Track> videos = engine.playlistVideos(p.id, 50);
                    main.post(() -> {
                        if (mine != listRequest) return;
                        List<Row> out = new ArrayList<>();
                        if (!videos.isEmpty()) out.add(new Row("▶  Play all", videos.size() + " videos", null, () -> playAll(videos), null));
                        out.addAll(cards(videos));
                        show("PLAYLIST · " + p.title.toUpperCase(Locale.ROOT), out, "This playlist is empty.");
                    });
                } catch (ResolveException e) {
                    main.post(() -> { if (mine == listRequest) status(message(e)); });
                }

            }
        });
    }

    private void search(String q) { search(q, "RESULTS", "Nothing found."); }

    private void search(String q, String title, String empty) {
        search(q, title, empty, false);
    }

    private void search(String q, String title, String empty, boolean music) {
        if (q == null) return;
        String term = q.trim();
        if (term.isEmpty()) return;
        if (term.length() > 200) term = term.substring(0, 200);

        final String requested = term;
        int mine = ++listRequest;
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(query.getWindowToken(), 0);
        query.clearFocus();
        show("", new ArrayList<>(), "Searching…");

        submitBrowse(mine, () -> {
            try (SrotEngine.Lease lease = app().acquireEngine()) {
                SrotEngine engine = lease.engine();
                try {
                    List<Track> found = engine.search(requested, 24);
                    List<Track> ranked = DiscoveryRanker.rankSearch(requested, found);

                    main.post(() -> {
                        if (mine != listRequest) return;
                        library.rememberSearch(requested);
                        show(title, cards(ranked, music), ranked.isEmpty() ? empty : "");
                    });
                } catch (ResolveException e) {
                    main.post(() -> {
                        if (mine == listRequest) status(message(e));
                    });
                }
            }
        });
    }

    // ---- playback ----

    private void rememberCurrentMusicTrack() {
        if (!smartMix.isActive() || current == null || current.track.id == null
                || current.track.id.isEmpty()) return;
        String id = current.track.id;
        smartMix.rememberPlayed(id);
        library.rememberMusicTrack(id);
    }

    private void open(Track t) { open(t, false, false); }

    private void open(Track t, boolean music) { open(t, music, false); }

    private void open(Track t, boolean music, boolean automatic) {
        open(t, music, automatic, false);
    }

    private void openQueued(Track t) {
        open(t, false, false, false, t);
    }

    private void open(Track t, boolean music, boolean automatic, boolean fromSmartMix) {
        open(t, music, automatic, fromSmartMix, null);
    }

    private void open(Track t, boolean music, boolean automatic,
            boolean fromSmartMix, Track pendingQueueTrack) {
        currentFromSmartMix = music && fromSmartMix;
        currentSmartMixIntent = smartMix.intent();
        rememberCurrentMusicTrack();
        main.removeCallbacks(smartRefillTick);
        smartLifecycle.invalidate();
        smartDiscovery.reset();
        smartMix.setActive(music);
        library.musicSession(music);
        if (!automatic) {
            smartMix.queue().clear();
            smartMix.relatedTracks().clear();
        }
        if (!music) {
            smartMix.queue().clear();
            smartMix.relatedTracks().clear();
            library.clearSmartMix();
        } else {
            saveSmartMixState();
        }
        remember();
        cancelTransientRetry(true);
        int mine = ++playRequest;
        pendingQueueTransaction.cancel();
        int browsing = ++listRequest;
        final List<String> recentMusicSnapshot = music
                ? new ArrayList<>(smartMix.playedIds()) : Collections.emptyList();
        final io.github.aysrot.core.SmartMixIntent discoveryIntent = smartMix.intent();
        current = null;
        retried = false;
        captionIndex = -1;
        if (player != null) player.stop();
        watch.setVisibility(View.VISIBLE);
        nowTitle.setText(t.title);
        showMeta(t, null);
        show("", new ArrayList<>(), "Loading…");
        submitPlayback(mine, () -> {
            try (SrotEngine.Lease lease = app().acquireEngine()) {
                SrotEngine engine = lease.engine();

                try {
                    // The engine owns expiry-aware caching. Never reuse a Resolved
                    // object directly from the Activity's preparation marker.
                    preparedTracks.remove(t.id);
                    final Resolved resolved = engine.resolve(t.id);
                    final Resolved found = withAlbumMetadata(resolved, t);
                    main.post(() -> {
                        if (mine != playRequest) return;
                        current = found;
                        nowTitle.setText(found.track.title);
                        showMeta(found.track, t);
                        if (smartMix.isActive()) rememberCurrentMusicTrack();
                        library.watched(found.track);
                        labels();
                        if (pendingQueueTrack != null) {
                            pendingQueueTransaction.begin(
                                    pendingQueueTrack, found.track.id, mine, automatic);
                        }
                        if (play(library.position(found.track.id))) {
                            confirmPendingQueuePlayback();
                        } else {
                            pendingQueueTransaction.cancel();
                        }
                        if (browsing == listRequest) status("");
                    });

                    List<Track> more = new ArrayList<>();
                    // Probe precise and broadened queries in a stable order. Discovery is
                    // best-effort: an unavailable probe never interrupts playback.
                    for (String discoveryQuery :
                            io.github.aysrot.core.SmartMixDiscoveryPlan.queries(found.track, discoveryIntent)) {
                        if (freshRecommendationCount(more, found.track.id, recentMusicSnapshot) >= 12
                                || more.size() >= 60) break;
                        try {
                            List<Track> batch = engine.search(discoveryQuery, 20);
                            if (batch != null) {
                                for (Track candidate : batch) {
                                    if (candidate != null && more.size() < 60) more.add(candidate);
                                }
                            }
                        } catch (ResolveException ignored) {
                            // A recommendation failure must never interrupt successful playback.
                        }
                    }

                    List<Track> others = new ArrayList<>();
                    List<String> seen = new ArrayList<>();
                    for (Track candidate : more) {
                        if (candidate == null || candidate.id == null || candidate.id.isEmpty()
                                || candidate.id.equals(found.track.id) || seen.contains(candidate.id)) continue;
                        seen.add(candidate.id);
                        others.add(candidate);
                    }

                    List<Track> recommendations = others;
                    main.post(() -> {
                        if (mine != playRequest || browsing != listRequest) return;
                        smartMix.replaceRelated(recommendations);
                        if (smartMix.isActive() && library.smartAutoplay()) addSmartTracks(recommendations);
                        saveSmartMixState();
                        prepareNext();
                        show("MORE LIKE THIS", cards(recommendations, smartMix.isActive()),
                                recommendations.isEmpty() ? "No related videos found." : "");
                    });
                } catch (ResolveException e) {
                    main.post(() -> {
                        if (mine == playRequest) status(message(e));
                    });
                }

            }
        }, "Playback is busy. Try again shortly.");
    }

    private void confirmPendingQueuePlayback() {
        if (player == null || current == null || !pendingQueueTransaction.isPending()) return;
        MediaItem item = player.getCurrentMediaItem();
        if (item == null || item.mediaId == null
                || !current.track.id.equals(item.mediaId)) return;

        io.github.aysrot.core.PlaybackQueueTransaction.Confirmation<Track> confirmed =
                pendingQueueTransaction.confirm(player.isPlaying(), playRequest, item.mediaId);
        if (confirmed != null) {
            commitQueuedTrack(confirmed.selected, confirmed.automatic);
        }
    }

    private void commitQueuedTrack(Track selected, boolean automatic) {
        if (selected == null) return;
        if (!io.github.aysrot.core.QueueSelection.commit(queue, selected)) return;

        boolean smartQueueChanged = false;
        if (automatic && selected.id != null) {
            for (int i = smartMix.queue().size() - 1; i >= 0; i--) {
                Track queued = smartMix.queue().get(i);
                if (queued != null && selected.id.equals(queued.id)) {
                    smartMix.queue().remove(i);
                    smartQueueChanged = true;
                }
            }
        }

        saveQueue();
        if (smartQueueChanged) saveSmartMixState();
    }

    private static Resolved withAlbumMetadata(Resolved resolved, Track fallback) {
        if (resolved == null || resolved.track == null || fallback == null
                || fallback.albumTitle.isEmpty() || !resolved.track.albumTitle.isEmpty()) {
            return resolved;
        }
        Track enriched = resolved.track.withAlbumTitle(fallback.albumTitle);
        return new Resolved(enriched, resolved.sources, resolved.videos, resolved.captions,
                resolved.backend);
    }

    private boolean play(long atMs) {
        if (player == null || current == null) return false;

        try {
            int wanted = library.maxHeight();
            VideoSource video = wanted == 0 ? null : current.video(wanted);
            AudioSource audio = current.best(256);

            if (video == null && audio == null) {
                VideoSource only = current.video(720);
                video = only;
            }
            if (video == null && audio == null) {
                status("No playable format for this video.");
                return false;
            }

            Uri uri = Uri.parse(video != null ? video.url : audio.url);
            Bundle extras = new Bundle();

            if (video != null && !video.hasAudio) {
                extras.putString(StreamFactory.AUDIO, audio.url);
            }

            Map<String, String> headers = video == null ? audio.headers : video.headers;
            Bundle h = new Bundle();
            for (Map.Entry<String, String> e : headers.entrySet()) {
                h.putString(e.getKey(), e.getValue());
            }
            extras.putBundle(StreamFactory.HEADERS, h);

            if (video != null && !video.hasAudio) {
                Bundle audioHeaders = new Bundle();
                for (Map.Entry<String, String> e : audio.headers.entrySet()) {
                    audioHeaders.putString(e.getKey(), e.getValue());
                }
                extras.putBundle(StreamFactory.AUDIO_HEADERS, audioHeaders);
            }

            if (captionIndex >= 0 && captionIndex < current.captions.size()) {
                Caption c = current.captions.get(captionIndex);
                extras.putString(StreamFactory.CAPTION_URL, c.url);
                extras.putString(StreamFactory.CAPTION_LANG, c.language);
                extras.putString(StreamFactory.CAPTION_NAME, c.name);
            }

            MediaItem item = new MediaItem.Builder()
                    .setMediaId(current.track.id)
                    .setUri(uri)
                    .setRequestMetadata(
                            new MediaItem.RequestMetadata.Builder()
                                    .setMediaUri(uri)
                                    .setExtras(extras)
                                    .build())
                    .setMediaMetadata(
                            new MediaMetadata.Builder()
                                    .setTitle(current.track.title)
                                    .setArtist(current.track.artist)
                                    .setAlbumTitle(current.track.albumTitle)
                                    .setArtworkUri(Uri.parse(
                                            "https://i.ytimg.com/vi/"
                                                    + current.track.id
                                                    + "/hqdefault.jpg"))
                                    .build())
                    .build();

            player.setRepeatMode(
                    loop ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
            player.setMediaItem(item, atMs);
            player.prepare();
            player.play();

            // Successful command submission is not playback confirmation.
            return true;
        } catch (RuntimeException e) {
            status("Could not start playback. Try another quality.");
            return false;
        }
    }

    private int freshRecommendationCount(List<Track> candidates, String currentId,
                                         List<String> excludedIds) {
        if (candidates == null) return 0;
        List<String> seen = new ArrayList<>();
        if (excludedIds != null) seen.addAll(excludedIds);
        if (currentId != null) seen.add(currentId);
        int count = 0;
        for (Track candidate : candidates) {
            if (candidate == null || candidate.id == null || candidate.id.isEmpty()
                    || seen.contains(candidate.id)) continue;
            seen.add(candidate.id);
            count++;
        }
        return count;
    }

    private void saveSmartMixState() {
        if (library == null) return;
        if (!smartMix.isActive()) {
            library.clearSmartMix();
            return;
        }
        library.musicSession(true);
        library.smartMixState(smartMix.relatedTracks(), smartMix.queue());
    }

    private void replenishSmartQueue() {
        if (destroyed || !smartMix.isActive() || library == null || !library.smartAutoplay()
                || current == null || smartMix.queue().size() > 5) return;

        final io.github.aysrot.core.SmartDiscoveryCoordinator.Request request =
                smartDiscovery.begin();
        if (request == null) return;

        final int playbackRequest = playRequest;
        final Track sourceTrack = current.track;
        final String trackId = sourceTrack.id;
        final List<String> recentSnapshot = new ArrayList<>(smartMix.playedIds());
        final io.github.aysrot.core.SmartMixIntent discoveryIntent = smartMix.intent();
        final io.github.aysrot.core.SmartMixLifecycle.Token lifecycleToken =
                smartLifecycle.begin(playbackRequest, trackId, discoveryIntent);

        try {
            browseWork.execute(() -> {
                List<io.github.aysrot.core.SmartDiscoveryQualityRanker.ProbeBatch> probes =
                        new ArrayList<>();
                List<Track> discovered = new ArrayList<>();
                try (SrotEngine.Lease lease = app().acquireEngine()) {
                    SrotEngine engine = lease.engine();
                    List<String> excluded = new ArrayList<>(recentSnapshot);
                    excluded.add(trackId);
                    for (String discoveryQuery :
                            io.github.aysrot.core.SmartMixDiscoveryPlan.queries(sourceTrack, discoveryIntent)) {
                        try {
                            List<Track> batch = engine.search(discoveryQuery, 20);
                            if (batch == null || batch.isEmpty()) continue;
                            List<Track> eligible = new ArrayList<>();
                            for (Track candidate : batch) {
                                if (candidate == null || candidate.id == null || candidate.id.isEmpty()
                                        || excluded.contains(candidate.id)) continue;
                                eligible.add(candidate);
                            }
                            if (!eligible.isEmpty()) {
                                probes.add(new io.github.aysrot.core.SmartDiscoveryQualityRanker.ProbeBatch(
                                        discoveryQuery, eligible, sourceTrack));
                            }
                        } catch (ResolveException ignored) {
                            // A failed probe does not suppress the remaining discovery paths.
                        }
                    }
                    discovered = io.github.aysrot.core.SmartDiscoveryQualityRanker.rank(
                            sourceTrack, probes, recentSnapshot, 24, 2);
                    discovered = io.github.aysrot.core.SmartDiscoveryExplorer.interleave(
                            discovered, 24, 5);
                } catch (RuntimeException ignored) {
                    // Discovery is optional; current playback continues uninterrupted.
                }

                final List<Track> results = discovered;
                main.post(() -> {
                    if (!smartDiscovery.isCurrent(request)) return;
                    List<Track> fresh = smartDiscovery.complete(request, results, 24);
                    if (destroyed || playbackRequest != playRequest || current == null
                            || !trackId.equals(current.track.id) || !smartMix.isActive()
                            || library == null || !library.smartAutoplay()
                            || !smartLifecycle.isCurrent(lifecycleToken, playRequest,
                            current.track.id, smartMix.intent(), smartMix.isActive(),
                            library.smartAutoplay())) return;
                    smartMix.appendRelated(fresh);
                    addSmartTracks(fresh);
                    saveSmartMixState();
                });
            });
        } catch (RejectedExecutionException ignored) {
            smartDiscovery.fail(request);
        }
    }


    private void addSmartTracks(List<Track> candidates) {
        if (candidates == null) return;
        smartMix.refill(candidates, current == null ? null : current.track,
                queue, library == null ? null : library.smartFeedback());
        saveSmartMixState();
        prepareNext();
    }

    /**
     * Resolve the most likely next item off the UI thread.
     * This prepares metadata/stream resolution only; it does not preload media bytes.
     */
    private void prepareNext() {
        if (destroyed || current == null || library == null) return;

        Track candidate = null;

        // Manual queue always has priority.
        for (Track item : queue) {
            if (item != null && item.id != null && !item.id.isEmpty()) {
                candidate = item;
                break;
            }
        }

        // Then Smart Mix, using the same rejection/diversity policy as handoff.
        // Peeking must not consume or reorder the persisted automatic queue.
        if (candidate == null && smartMix.isActive() && library.smartAutoplay()) {
            candidate = smartMix.peekNext(current.track, queue, library.smartFeedback());
        }

        // Finally, use the ranked related list when autoplay is enabled.
        if (candidate == null
                && (smartMix.isActive() ? library.smartAutoplay() : library.autoplay())) {
            List<Track> ranked = io.github.aysrot.core.SmartMixBrain.rank(
                    current.track, smartMix.relatedTracks(), smartMix.playedIds(),
                    library == null ? null : library.smartFeedback());
            for (Track item : ranked) {
                if (item != null && item.id != null && !item.id.isEmpty()
                        && !item.id.equals(current.track.id)) {
                    candidate = item;
                    break;
                }
            }
        }

        if (candidate == null) return;

        final String candidateId = candidate.id;
        if (preparedTracks.containsKey(candidateId)
                || !preparingTracks.add(candidateId)) return;

        final int requestAtStart = playRequest;
        final String currentId = current.track.id;

        try {
            playbackWork.execute(() -> {
                Resolved resolved = null;
                try (SrotEngine.Lease lease = app().acquireEngine()) {
                    resolved = lease.engine().resolve(candidateId);
                } catch (ResolveException | RuntimeException ignored) {
                    // Normal playback resolution remains the fallback.
                }

                final Resolved result = resolved;
                main.post(() -> {
                    preparingTracks.remove(candidateId);

                    if (result == null || destroyed || requestAtStart != playRequest
                            || current == null || !currentId.equals(current.track.id)) return;

                    preparedTracks.put(candidateId, Boolean.TRUE);

                    // Bound memory if the queue/discovery list changes repeatedly.
                    while (preparedTracks.size() > 12) {
                        String first = preparedTracks.keySet().iterator().next();
                        preparedTracks.remove(first);
                    }
                });
            });
        } catch (RejectedExecutionException e) {
            preparingTracks.remove(candidateId);
        }
    }

    private void next(boolean userSkip) {
        if (smartMix.isActive() && current != null && library != null) {
            boolean nearCompletion = !userSkip;
            boolean earlySkip = false;
            if (userSkip && player != null && current.track.durationSeconds > 0) {
                long durationMs = current.track.durationSeconds * 1000L;
                long positionMs = Math.max(0L, player.getCurrentPosition());
                nearCompletion = positionMs >= (durationMs * 8L / 10L);
                earlySkip = positionMs < (durationMs / 5L);
            }
            library.recordSmartFeedback(current.track.id, nearCompletion, earlySkip);
            if (currentFromSmartMix) {
                library.recordSmartMixIntentOutcome(currentSmartMixIntent, nearCompletion);
            }
        }
        currentFromSmartMix = false;
        // Explicitly queued tracks always take priority.
        Track pick = queue.isEmpty() ? null : queue.get(0);
        Track pendingQueueTrack = pick;
        boolean pickedFromSmartMix = false;

        if (pick == null && smartMix.isActive() && library.smartAutoplay()) {
            if (smartMix.queue().size() <= 5) addSmartTracks(smartMix.relatedTracks());
            int before = smartMix.queue().size();
            pick = smartMix.takeNext(current == null ? null : current.track,
                    queue, library.smartFeedback());
            pickedFromSmartMix = pick != null;
            if (pick != null || smartMix.queue().size() != before) saveSmartMixState();
        }

        if (pick == null
                && (smartMix.isActive() ? library.smartAutoplay() : library.autoplay())) {
            List<Track> rankedRelated = io.github.aysrot.core.SmartMixBrain.rank(
                    current == null ? null : current.track, smartMix.relatedTracks(), smartMix.playedIds(),
                    library == null ? null : library.smartFeedback());
            for (Track t : rankedRelated) {
                if (t.id != null && !smartMix.playedIds().contains(t.id)
                        && (current == null || !t.id.equals(current.track.id))) {
                    pick = t;
                    pickedFromSmartMix = smartMix.isActive();
                    break;
                }
            }
        }

        if (pick != null) {
            if (pendingQueueTrack != null) {
                open(pick, smartMix.isActive(), true, pickedFromSmartMix, pendingQueueTrack);
            } else {
                open(pick, smartMix.isActive(), true, pickedFromSmartMix);
            }
        }
    }

    /** Stops playback, clears the loaded media and hides the player. Also cancels a video still loading. */
    private void close() {
        if (fullscreen) setFullscreen(false);
        main.removeCallbacks(smartRefillTick);
        smartLifecycle.invalidate();
        smartDiscovery.reset();
        rememberCurrentMusicTrack();
        remember();
        smartMix.setActive(false);
        smartMix.queue().clear();
        smartMix.relatedTracks().clear();
        library.clearSmartMix();
        cancelTransientRetry(true);
        ++playRequest;
        pendingQueueTransaction.cancel();
        preparedTracks.clear();
        preparingTracks.clear();
        current = null;
        retried = false;
        if (player != null) { player.stop(); player.clearMediaItems(); }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        nowTitle.setText("");
        nowChannel.setText("");
        nowChannel.setVisibility(View.GONE);
        nowMeta.setText("");
        nowMeta.setVisibility(View.GONE);
        captionIndex = -1;
        watch.setVisibility(View.GONE);
        status("");
    }

    /** Channel, views and upload date for the playing video; only what is known, falling back to the list entry. */
    private void showMeta(Track main, Track fallback) {
        long views = main.viewCount >= 0 || fallback == null ? main.viewCount : fallback.viewCount;
        String date = !main.uploadDate.isEmpty() || fallback == null ? main.uploadDate : fallback.uploadDate;
        String channel = !main.artist.isEmpty() || fallback == null ? main.artist : fallback.artist;
        String line = Meta.join(Meta.views(views), Meta.date(date));
        nowChannel.setText(channel);
        nowChannel.setVisibility(channel.isEmpty() ? View.GONE : View.VISIBLE);
        nowMeta.setText(line);
        nowMeta.setVisibility(line.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void remember() {
        if (player == null || player.getDuration() <= 0) return;
        MediaItem item = player.getCurrentMediaItem();
        if (item == null || item.mediaId == null || item.mediaId.isEmpty()) return;
        library.position(item.mediaId, player.getCurrentPosition(), player.getDuration());
    }

    private void labels() {
        if (current == null) return;
        followButton.setText(library.isFollowing(current.track) ? "Following ✓" : "Follow");
        saveButton.setText(library.isSaved(current.track.id) ? "Saved ✓" : "Save");
    }

    private static String qualityLabel(int height) {
        if (height < 0) return "Highest available";
        if (height == 0) return "Audio only";
        int[] standard = {144, 240, 360, 480, 720, 1080, 1440, 2160};
        int nearest = standard[0];
        for (int candidate : standard) {
            if (Math.abs((long) height - candidate) < Math.abs((long) height - nearest)) nearest = candidate;
        }
        if (height == nearest) return nearest + "p";
        if (Math.abs((long) height - nearest) <= nearest * 0.10)
            return nearest + "p · source " + height + "px";
        return "Custom · " + height + "px";
    }

    private void chooseQuality() {
        if (current == null || player == null) return;
        List<String> names = new ArrayList<>();
        List<Integer> heights = new ArrayList<>();
        names.add("Auto · Highest available"); heights.add(-1);
        for (VideoSource v : current.videos) { names.add(qualityLabel(v.height)); heights.add(v.height); }
        if (!current.sources.isEmpty()) { names.add("Audio only"); heights.add(0); }
        new AlertDialog.Builder(this).setTitle("Quality")
                .setItems(names.toArray(new String[0]), (d, i) -> {
                    cancelTransientRetry(true);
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

    private void chooseCaptions() {
        if (current == null || current.captions.isEmpty()) return;
        List<String> names = new ArrayList<>();
        names.add("Off");
        for (Caption c : current.captions) names.add(c.name + (c.auto ? " (auto-generated)" : ""));
        new AlertDialog.Builder(this).setTitle("Captions").setItems(names.toArray(new String[0]), (d, which) -> {
            cancelTransientRetry(true);
            captionIndex = which - 1;
            retried = false;
            play(player.getCurrentPosition());  // the caption is part of the media item, so reload at the same moment
        }).show();
    }

    private void chooseSleep() {
        String[] names = {"Off", "15 minutes", "30 minutes", "60 minutes"};
        int[] minutes = {0, 15, 30, 60};
        new AlertDialog.Builder(this).setTitle("Sleep timer").setItems(names, (d, which) -> {
            main.removeCallbacks(sleepStop);
            if (minutes[which] == 0) { sleepEndsAt = 0; return; }
            sleepEndsAt = System.currentTimeMillis() + minutes[which] * 60_000L;
            main.postDelayed(sleepStop, minutes[which] * 60_000L);
            toast("Playback will pause in " + minutes[which] + " minutes");
        }).show();
    }

    private void choosePlaybackSettings() {
        if (current == null || player == null) {
            new AlertDialog.Builder(this).setTitle("Player settings")
                    .setMessage("Start a video to access playback settings.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        String quality = qualityLabel(library.maxHeight()) + (library.maxHeight() > 0 ? " maximum" : "");
        String speed = new java.text.DecimalFormat("0.##", java.text.DecimalFormatSymbols.getInstance(Locale.ROOT))
                .format(player.getPlaybackParameters().speed) + "×";
        String captions = current.captions.isEmpty() ? "Not available"
                : captionIndex < 0 ? "Off" : current.captions.get(captionIndex).name;
        long left = sleepEndsAt - System.currentTimeMillis();
        String sleep = sleepEndsAt == 0 || left <= 0 ? "Off" : (left + 59_999) / 60_000 + " min left";
        String[] items = {"Quality · " + quality, "Playback speed · " + speed, "Captions · " + captions,
                "Autoplay · " + (library.autoplay() ? "On" : "Off"), "Loop · " + (loop ? "On" : "Off"),
                "Sleep timer · " + sleep};
        new AlertDialog.Builder(this).setTitle("Playback settings")
                .setItems(items, (dialog, which) -> {
                    if (which == 0) chooseQuality();
                    else if (which == 1) chooseSpeed();
                    else if (which == 2) { if (current.captions.isEmpty()) toast("This video has no captions"); else chooseCaptions(); }
                    else if (which == 3) { library.autoplay(!library.autoplay()); choosePlaybackSettings(); }
                    else if (which == 4) { loop = !loop; player.setRepeatMode(loop ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF); choosePlaybackSettings(); }
                    else chooseSleep();
                }).show();
    }

    private void settings() {
        LinearLayout content = column();
        EditText token = new EditText(this);
        token.setHint("Backup service token");
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        try {
            token.setText(library.backupToken());
        } catch (RuntimeException e) {
            toast("Saved backup token is unavailable. Re-enter it if needed.");
        }
        token.setSingleLine(true);
        token.setVisibility(View.GONE);
        TextView advanced = text("Advanced · Backup service (optional)", 13, DIM);
        advanced.setPadding(0, dp(8), 0, dp(4));
        advanced.setOnClickListener(v -> token.setVisibility(token.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        content.addView(advanced);
        content.addView(token);
        android.widget.CheckBox autoplay = new android.widget.CheckBox(this);
        autoplay.setText(R.string.autoplay_next_video);
        autoplay.setTextColor(TEXT);
        autoplay.setButtonTintList(android.content.res.ColorStateList.valueOf(GOLD));
        autoplay.setMinHeight(dp(52));
        autoplay.setPadding(dp(4), 0, dp(8), 0);
        autoplay.setClickable(true);
        autoplay.setFocusable(true);
        autoplay.setChecked(library.autoplay());
        content.addView(autoplay);

        android.widget.CheckBox smartAutoplay = new android.widget.CheckBox(this);
        smartAutoplay.setText(R.string.smart_music_autoplay);
        smartAutoplay.setTextColor(TEXT);
        smartAutoplay.setButtonTintList(android.content.res.ColorStateList.valueOf(GOLD));
        smartAutoplay.setMinHeight(dp(52));
        smartAutoplay.setPadding(dp(4), 0, dp(8), 0);
        smartAutoplay.setClickable(true);
        smartAutoplay.setFocusable(true);
        smartAutoplay.setChecked(library.smartAutoplay());
        content.addView(smartAutoplay);
        TextView mixIntent = text("Smart Mix intent · " + library.smartMixIntent().label(), 14, GOLD);
        mixIntent.setPadding(0, dp(12), 0, dp(8));
        TextView intentAdvice = text(smartMixIntentAdvice(), 12, DIM);
        intentAdvice.setPadding(0, 0, 0, dp(8));
        mixIntent.setOnClickListener(v -> {
            io.github.aysrot.core.SmartMixIntent[] choices =
                    io.github.aysrot.core.SmartMixIntent.values();
            String[] labels = new String[choices.length];
            for (int i = 0; i < choices.length; i++) labels[i] = choices[i].label();
            new AlertDialog.Builder(this).setTitle("Smart Mix listening intent")
                    .setSingleChoiceItems(labels, library.smartMixIntent().ordinal(), (dialog, which) -> {
                        io.github.aysrot.core.SmartMixIntent selected = choices[which];
                        library.smartMixIntent(selected);
                        smartMix.setIntent(selected);
                        mixIntent.setText("Smart Mix intent · " + selected.label());
                        intentAdvice.setText(smartMixIntentAdvice());
                        smartLifecycle.invalidate();
                        smartDiscovery.reset();
                        smartMix.clearRecommendations();
                        saveSmartMixState();
                        if (smartMix.isActive() && library.smartAutoplay()
                                && player != null && player.isPlaying()) {
                            main.removeCallbacks(smartRefillTick);
                            replenishSmartQueue();
                            main.postDelayed(smartRefillTick, 15_000L);
                        }
                        dialog.dismiss();
                    }).setNegativeButton("Cancel", null).show();
        });
        content.addView(mixIntent);
        content.addView(intentAdvice);
        TextView quality = text(getString(R.string.default_quality, qualityLabel(library.maxHeight())), 14, GOLD);
        quality.setPadding(0, dp(12), 0, dp(8));
        quality.setOnClickListener(v -> {
            String[] choices = {"Auto · Highest available", "2160p", "1440p", "1080p", "720p", "480p", "360p", "240p", "144p", "Audio only"};
            int[] heights = {-1, 2160, 1440, 1080, 720, 480, 360, 240, 144, 0};
            new AlertDialog.Builder(this).setTitle("Default playback quality").setItems(choices, (dialog, which) -> {
                library.maxHeight(heights[which]);
                quality.setText(getString(R.string.default_quality, qualityLabel(heights[which])));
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
                    try {
                        String oldToken = "";
                        try { oldToken = library.backupToken(); }
                        catch (RuntimeException ignored) { }
                        String newToken = token.getText().toString();
                        library.backupToken(newToken);
                        library.autoplay(autoplay.isChecked());
                        boolean smartEnabled = smartAutoplay.isChecked();
                        library.smartAutoplay(smartEnabled);
                        smartLifecycle.invalidate();
                        smartDiscovery.reset();
                        if (smartEnabled) {
                            if (smartMix.isActive() && player != null && player.isPlaying()) {
                                main.removeCallbacks(smartRefillTick);
                                main.postDelayed(smartRefillTick, 15_000L);
                            }
                        } else {
                            main.removeCallbacks(smartRefillTick);
                            smartMix.queue().clear();
                        }
                        if (!oldToken.equals(newToken)) app().rebuildEngine();
                        labels();
                    } catch (RuntimeException e) {
                        toast("Could not securely save the backup token.");
                    }
                })
                .setNeutralButton("Clear history", (d, w) -> { library.clearHistory(); explore(); })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showLegalNotices() {
        String notices = "AY+ Srot · Copyright © 2026 A² presents\n\n"
                + "This app is distributed under GPL-3.0-or-later.\n\n"
                + "NewPipeExtractor v0.27.1\nCopyright: Team NewPipe and contributors\nLicence: GPL-3.0-or-later\n"
                + "Source: github.com/TeamNewPipe/NewPipeExtractor\n\n"
                + "AndroidX Media3 v1.11.1\nCopyright: Android Open Source Project and contributors\n"
                + "Licence: Apache-2.0\nSource: github.com/androidx/media\n\n"
                + "Transitive components retain their own licences and notices. Their upstream notices are included in the APK.\n\n"
                + "AY+ Srot is not affiliated with or endorsed by the projects listed above.";
        new AlertDialog.Builder(this).setTitle("Credits & licences")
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

    /** The real cause in a few words, so a failure can be reported instead of guessed at. */
    private static String detail(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        String text = root.getMessage() == null ? "" : ": " + root.getMessage().replaceAll("\\s+", " ");
        if (text.length() > 90) text = text.substring(0, 90) + "…";
        return "\n[" + root.getClass().getSimpleName() + text + "]";
    }

    private static String message(ResolveException e) {
        switch (e.kind) {
            case UNAVAILABLE: return "This video is not available.";
            case UNSUPPORTED: return "This feature is not supported by this source.";
            case BLOCKED: return "The online service refused the request. Try again later.";
            case NETWORK: return "No connection to the online service.";
            case TIMEOUT: return "The online service took too long.";
            default: return "Could not load this. The app may need an update." + detail(e);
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
        nowChannel.setVisibility(on || nowChannel.getText().length() == 0 ? View.GONE : View.VISIBLE);
        if (on) status.setVisibility(View.GONE);
        // The details line only returns when it has something to say.
        nowMeta.setVisibility(on || nowMeta.getText().length() == 0 ? View.GONE : View.VISIBLE);
        playerView.getLayoutParams().height = ViewGroup.LayoutParams.MATCH_PARENT;
        playerStage.getLayoutParams().height = on ? ViewGroup.LayoutParams.MATCH_PARENT : videoHeight();
        playerStage.requestLayout();
        if (on) watch.setLayoutParams(new LinearLayout.LayoutParams(-1, -1));
        else watch.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        playerView.requestLayout();
    }

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (!fullscreen && !isInPictureInPictureMode()) {
            playerStage.getLayoutParams().height = videoHeight();
            playerStage.requestLayout();
        }
    }

    /** Pop-out window shaped like the video, kept inside the range Android accepts. */
    private PictureInPictureParams pipParams() {
        int w = 16, h = 9;
        if (player != null && player.getVideoSize().width > 0 && player.getVideoSize().height > 0) {
            w = player.getVideoSize().width;
            h = player.getVideoSize().height;
        }
        double ratio = Math.max(0.42, Math.min(2.39, (double) w / h));
        PictureInPictureParams.Builder builder = new PictureInPictureParams.Builder()
                .setAspectRatio(new android.util.Rational((int) Math.round(ratio * 1000), 1000));
        // Keep PiP user-triggered via Pop out; do not enter automatically on app navigation.
        if (android.os.Build.VERSION.SDK_INT >= 31) builder.setAutoEnterEnabled(false);
        android.graphics.Rect sourceRect = new android.graphics.Rect();
        if (playerStage != null && playerStage.getGlobalVisibleRect(sourceRect)
                && sourceRect.width() > 0 && sourceRect.height() > 0) {
            builder.setSourceRectHint(sourceRect);
        }
        return builder.build();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip, Configuration config) {
        super.onPictureInPictureModeChanged(inPip, config);
        playerView.setUseController(!inPip);
        closeButton.setVisibility(View.GONE);
        videoOnly(inPip || fullscreen);
        if (!inPip && current != null) playerView.showController();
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
