// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.drishya;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Small thumbnail loader with a memory cache. */
final class Thumbs {
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(
            3, 3, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(48),
            runnable -> {
                Thread thread = new Thread(runnable, "srot-thumbnails");
                thread.setPriority(Thread.NORM_PRIORITY - 1);
                return thread;
            },
            new ThreadPoolExecutor.AbortPolicy()
    );
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };

    void load(String id, ImageView into) {
        if (closed.get()) return;
        into.setTag(id);
        Bitmap hit = cache.get(id);
        into.setImageBitmap(hit);
        if (hit != null) return;
        try {
            pool.execute(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL("https://i.ytimg.com/vi/" + id + "/mqdefault.jpg").openConnection();
                c.setConnectTimeout(8_000);
                c.setReadTimeout(8_000);
                try (InputStream in = c.getInputStream()) {
                    Bitmap bitmap = BitmapFactory.decodeStream(in);
                    if (bitmap == null) return;
                    if (!closed.get()) cache.put(id, bitmap);
                    main.post(() -> {
                        if (!closed.get() && id.equals(into.getTag())) {
                            into.setImageBitmap(bitmap);
                        }
                    });
                }
            } catch (IOException e) {
                // The placeholder stays.
            } finally {
                if (c != null) c.disconnect();
            }
            });
        } catch (RejectedExecutionException ignored) {
            // Queue is full or loader is shutting down; keep the placeholder.
        }
    }

    void close() {
        if (!closed.compareAndSet(false, true)) return;
        pool.shutdownNow();
    }
}
