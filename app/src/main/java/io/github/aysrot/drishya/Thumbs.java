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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Small thumbnail loader with a memory cache. */
final class Thumbs {
    private final ExecutorService pool = Executors.newFixedThreadPool(3);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };

    void load(String id, ImageView into) {
        into.setTag(id);
        Bitmap hit = cache.get(id);
        into.setImageBitmap(hit);
        if (hit != null) return;
        pool.execute(() -> {
            if (!id.equals(into.getTag())) return; // the row was reused
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL("https://i.ytimg.com/vi/" + id + "/mqdefault.jpg").openConnection();
                c.setConnectTimeout(8_000);
                c.setReadTimeout(8_000);
                try (InputStream in = c.getInputStream()) {
                    Bitmap bitmap = BitmapFactory.decodeStream(in);
                    if (bitmap == null) return;
                    cache.put(id, bitmap);
                    main.post(() -> { if (id.equals(into.getTag())) into.setImageBitmap(bitmap); });
                }
            } catch (IOException e) {
                // The placeholder stays.
            } finally {
                if (c != null) c.disconnect();
            }
        });
    }

    void close() { pool.shutdownNow(); }
}
