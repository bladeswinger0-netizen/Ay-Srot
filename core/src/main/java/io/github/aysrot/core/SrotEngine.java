// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.aysrot.core.ResolveException.Kind;

/**
 * Routes requests across backends: healthiest first, a hedged second attempt when the first is
 * slow or fails, a circuit breaker, expiry-aware caching and de-duplication of identical calls.
 * Calls block; run them off the UI thread.
 */
public final class SrotEngine implements AutoCloseable {
    private static final int CACHE_SIZE = 200;
    private static final int ENGINE_WORKERS = 4;
    private static final int ENGINE_QUEUE_CAPACITY = 16;
    private static final long DEFAULT_TTL_MS = 10 * 60_000, EXPIRY_MARGIN_MS = 5 * 60_000;
    private static final Pattern EXPIRE = Pattern.compile("[?&/]expire[=/](\\d{9,11})");

    private interface Call<T> { T on(Backend b) throws ResolveException; }

    private static final class Cached {
        final Resolved value;
        final long expiresAt;
        Cached(Resolved value, long expiresAt) { this.value = value; this.expiresAt = expiresAt; }
    }

    private static final class Attempt<T> {
        final Backend backend;
        final Future<T> future;
        final AtomicBoolean running;

        Attempt(Backend backend, Future<T> future, AtomicBoolean running) {
            this.backend = backend;
            this.future = future;
            this.running = running;
        }
    }

    private final List<Backend> backends;
    private final Map<Backend, Health> health = new LinkedHashMap<>();
    private final long hedgeDelayMs, timeoutMs;
    private final LongSupplier clock;
    private final ExecutorService pool = new ThreadPoolExecutor(
            ENGINE_WORKERS, ENGINE_WORKERS, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(ENGINE_QUEUE_CAPACITY),
            r -> {
                Thread t = new Thread(r, "srot");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.AbortPolicy());
    private static final class Flight {
        FutureTask<Resolved> task;
    }

    private final Map<String, Flight> inFlight = new ConcurrentHashMap<>();

    // Fixed stripes avoid an unbounded per-video lock registry.
    private final Object[] resolutionLocks = createResolutionLocks();

    private static Object[] createResolutionLocks() {
        Object[] locks = new Object[64];
        for (int i = 0; i < locks.length; i++) locks[i] = new Object();
        return locks;
    }

    private Object resolutionLock(String id) {
        return resolutionLocks[(id.hashCode() & 0x7fffffff) % resolutionLocks.length];
    }
    private final Map<String, Cached> cache = Collections.synchronizedMap(
            new LinkedHashMap<String, Cached>(16, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, Cached> e) {
                    return size() > CACHE_SIZE;
                }
            });

    public SrotEngine(List<Backend> backends) {
        this(backends, 2_500, 30_000, System::currentTimeMillis);
    }

    public SrotEngine(List<Backend> backends, long hedgeDelayMs, long timeoutMs, LongSupplier clock) {
        if (backends.isEmpty()) throw new IllegalArgumentException("At least one backend is required");
        this.backends = new ArrayList<>(backends);
        this.hedgeDelayMs = hedgeDelayMs;
        this.timeoutMs = timeoutMs;
        this.clock = clock;
        for (Backend b : backends) health.put(b, new Health(clock));
    }

    public List<Track> search(String query, int limit) throws ResolveException {
        if (query == null || query.trim().isEmpty() || query.length() > 200) {
            throw new ResolveException(Kind.BAD_INPUT, "Search text must be 1 to 200 characters");
        }
        int n = Math.max(1, Math.min(limit, 50));
        return route(b -> b.search(query.trim(), n));
    }

    public List<Track> channelVideos(String channelId, int limit) throws ResolveException {
        String id = Ids.channel(channelId);
        int n = Math.max(1, Math.min(limit, 100));
        return route(b -> b.channelVideos(id, n));
    }

    public List<PlaylistRef> channelPlaylists(String channelId, int limit) throws ResolveException {
        String id = Ids.channel(channelId);
        int n = Math.max(1, Math.min(limit, 100));
        return route(b -> b.channelPlaylists(id, n));
    }

    public List<Track> playlistVideos(String playlistId, int limit) throws ResolveException {
        String id = Ids.playlist(playlistId);
        int n = Math.max(1, Math.min(limit, 100));
        return route(b -> b.playlistVideos(id, n));
    }

    public Resolved resolve(String idOrLink) throws ResolveException {
        String id = VideoId.parse(idOrLink);
        Object lock = resolutionLock(id);
        Flight flight;
        boolean owner = false;

        synchronized (lock) {
            Cached hit = cache.get(id);
            long now = clock.getAsLong();

            if (hit != null && now < hit.expiresAt) return hit.value;
            if (hit != null) cache.remove(id);

            flight = inFlight.get(id);
            if (flight == null) {
                Flight created = new Flight();
                created.task = new FutureTask<>(() -> {
                    Resolved r = route(b -> {
                        Resolved out = b.resolve(id);
                        if (out == null || (out.sources.isEmpty() && out.videos.isEmpty())) {
                            throw new ResolveException(
                                    Kind.BROKEN, b.name() + " returned nothing playable");
                        }
                        return out;
                    });

                    // Only the currently registered flight may publish to cache.
                    synchronized (lock) {
                        if (inFlight.get(id) == created) {
                            cache.put(id, new Cached(r, expiryOf(r)));
                        }
                    }
                    return r;
                });

                inFlight.put(id, created);
                flight = created;
                owner = true;
            }
        }

        if (owner) {
            try {
                flight.task.run();
            } finally {
                synchronized (lock) {
                    // An older completion must never remove a newer flight.
                    if (inFlight.get(id) == flight) inFlight.remove(id);
                }
            }
        }

        try {
            return flight.task.get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof ResolveException) {
                throw (ResolveException) e.getCause();
            }
            throw new ResolveException(Kind.BROKEN, "Unexpected failure", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResolveException(Kind.TIMEOUT, "Interrupted", e);
        }
    }

    /** Invalidate cached and in-flight results after an expired or forbidden stream URL. */
    public void invalidate(String idOrLink) throws ResolveException {
        String id = VideoId.parse(idOrLink);
        Object lock = resolutionLock(id);

        synchronized (lock) {
            cache.remove(id);
            // Existing callers may finish their old task, but new callers cannot join it.
            inFlight.remove(id);
        }
    }

    private long expiryOf(Resolved r) {
        long now = clock.getAsLong(), earliest = Long.MAX_VALUE;
        for (AudioSource s : r.sources) {
            Matcher m = EXPIRE.matcher(s.url);
            if (m.find()) earliest = Math.min(earliest, Long.parseLong(m.group(1)) * 1000 - EXPIRY_MARGIN_MS);
        }
        for (VideoSource v : r.videos) {
            Matcher m = EXPIRE.matcher(v.url);
            if (m.find()) earliest = Math.min(earliest, Long.parseLong(m.group(1)) * 1000 - EXPIRY_MARGIN_MS);
        }
        return earliest == Long.MAX_VALUE ? now + DEFAULT_TTL_MS : earliest;
    }

    private List<Backend> ranked() {
        List<Backend> up = new ArrayList<>();
        for (Backend b : backends) if (health.get(b).available()) up.add(b);
        // If every breaker is open, still try rather than failing without an attempt.
        if (up.isEmpty()) up.addAll(backends);
        // Scores are copied first so concurrent updates cannot upset the sort.
        Map<Backend, Double> score = new java.util.HashMap<>();
        for (Backend b : up) score.put(b, health.get(b).score());
        up.sort(Comparator.comparing(score::get));
        return up;
    }

    private <T> T route(Call<T> call) throws ResolveException {
        List<Backend> order = ranked();
        CompletionService<T> done = new ExecutorCompletionService<>(pool);
        List<Attempt<T>> started = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        ResolveException last = null;
        int next = 0, pending = 0;

        try {
            while (next < order.size() || pending > 0) {
                if (pending == 0) {
                    while (next < order.size() && pending == 0) {
                        Backend backend = order.get(next++);
                        try {
                            AtomicBoolean running = new AtomicBoolean();
                            Future<T> future = submit(done, backend, call, running);
                            started.add(new Attempt<>(backend, future, running));
                            pending++;
                        } catch (RejectedExecutionException e) {
                            last = new ResolveException(
                                    Kind.TIMEOUT, "Backend capacity is busy", e);
                        }
                    }
                    if (pending == 0) break;
                }

                long left = deadline - System.nanoTime();
                if (left <= 0) break;

                long wait = next < order.size()
                        ? Math.min(left, TimeUnit.MILLISECONDS.toNanos(hedgeDelayMs))
                        : left;

                Future<T> completed = done.poll(wait, TimeUnit.NANOSECONDS);
                if (completed == null) {
                    if (next < order.size() && System.nanoTime() < deadline) {
                        Backend backend = order.get(next++);
                        try {
                            AtomicBoolean running = new AtomicBoolean();
                            Future<T> future = submit(done, backend, call, running);
                            started.add(new Attempt<>(backend, future, running));
                            pending++;
                        } catch (RejectedExecutionException e) {
                            last = new ResolveException(
                                    Kind.TIMEOUT, "Backend capacity is busy", e);
                        }
                        continue;
                    }
                    break;
                }

                pending--;
                try {
                    return completed.get();
                } catch (ExecutionException e) {
                    last = e.getCause() instanceof ResolveException
                            ? (ResolveException) e.getCause()
                            : new ResolveException(
                                    Kind.BROKEN, "Backend crashed", e.getCause());
                }
            }

            if (pending > 0) {
                for (Attempt<T> attempt : started) {
                    if (attempt.running.get() && !attempt.future.isDone()) {
                        health.get(attempt.backend).failure();
                    }
                }
                throw new ResolveException(
                        Kind.TIMEOUT, "No backend answered in time", last);
            }

            throw last != null
                    ? last
                    : new ResolveException(
                            Kind.TIMEOUT, "No backend answered in time");

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResolveException(Kind.TIMEOUT, "Interrupted", e);
        } finally {
            for (Attempt<T> attempt : started) {
                attempt.future.cancel(true);
            }
        }
    }

    private <T> Future<T> submit(CompletionService<T> done, Backend b,
            Call<T> call, AtomicBoolean running) {
        Health h = health.get(b);
        return done.submit(() -> {
            running.set(true);
            long start = System.nanoTime();
            try {
                T out = call.on(b);
                h.success(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                return out;
            } catch (ResolveException e) {
                // A cancelled loser of the race, or an unavailable track, says nothing about health.
                if (!Thread.currentThread().isInterrupted()
                        && e.kind != Kind.UNAVAILABLE && e.kind != Kind.BAD_INPUT) h.failure();
                throw e;
            } catch (RuntimeException | LinkageError e) {
                h.failure();
                throw new ResolveException(Kind.BROKEN, b.name() + " crashed", e);
            }
        });
    }

    /**
     * Retire this engine without interrupting operations protected by active leases.
     */
    private final Object lifecycleLock = new Object();
    private int activeLeases;
    private boolean closeRequested;
    private boolean poolClosed;

    public static final class Lease implements AutoCloseable {
        private final SrotEngine owner;
        private boolean released;

        private Lease(SrotEngine owner) {
            this.owner = owner;
        }

        public SrotEngine engine() {
            synchronized (owner.lifecycleLock) {
                if (released) throw new IllegalStateException("Engine lease is closed");
                return owner;
            }
        }

        @Override public void close() {
            synchronized (owner.lifecycleLock) {
                if (released) return;
                released = true;
                owner.activeLeases--;
                owner.shutdownIfRetired();
            }
        }
    }

    public Lease acquireLease() {
        synchronized (lifecycleLock) {
            if (closeRequested) {
                throw new IllegalStateException("Engine has been retired");
            }
            activeLeases++;
            return new Lease(this);
        }
    }

    private void shutdownIfRetired() {
        if (closeRequested && activeLeases == 0 && !poolClosed) {
            poolClosed = true;
            pool.shutdownNow();
        }
    }

    @Override public void close() {
        synchronized (lifecycleLock) {
            closeRequested = true;
            shutdownIfRetired();
        }
    }
}
