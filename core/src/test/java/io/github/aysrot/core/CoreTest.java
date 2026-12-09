// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.*;
import java.util.concurrent.atomic.*;
import io.github.aysrot.core.ResolveException.Kind;

/** Dependency-free tests. With SROT_URL and SROT_TOKEN set, also talks to a real Setu server. */
public final class CoreTest {
    static int checks;
    static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    static final class Fake implements Backend {
        final String name; final AtomicInteger calls = new AtomicInteger();
        volatile long delayMs; volatile Kind fail; volatile String url = "https://x.test/a";
        Fake(String name) { this.name = name; }
        public String name() { return name; }
        public List<Track> search(String q, int n) throws ResolveException {
            act(); return Collections.singletonList(new Track("abcdefghijk", name, "", 1));
        }
        public Resolved resolve(String id) throws ResolveException {
            act();
            return new Resolved(new Track(id, "t", "a", 1),
                    Collections.singletonList(new AudioSource(url, "audio/webm", 128, null)), name);
        }
        void act() throws ResolveException {
            calls.incrementAndGet();
            try { Thread.sleep(delayMs); } catch (InterruptedException e) { throw new ResolveException(Kind.NETWORK, "cancelled"); }
            if (fail != null) throw new ResolveException(fail, name + " failed");
        }
    }

    static Kind kindOf(SrotEngine e, String id) {
        try { e.resolve(id); return null; } catch (ResolveException x) { return x.kind; }
    }

    public static void main(String[] args) throws Exception {
        // Retiring an engine must not interrupt an operation protected by a lease.
        java.util.concurrent.CountDownLatch backendStarted =
                new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch allowBackend =
                new java.util.concurrent.CountDownLatch(1);

        Backend blockingBackend = new Backend() {
            public String name() { return "leased"; }

            public List<Track> search(String query, int limit) throws ResolveException {
                backendStarted.countDown();
                try {
                    if (!allowBackend.await(3, java.util.concurrent.TimeUnit.SECONDS)) {
                        throw new ResolveException(Kind.NETWORK, "test backend timed out");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new ResolveException(Kind.NETWORK, "test backend interrupted");
                }
                return Collections.singletonList(
                        new Track("abcdefghijk", "leased", "", 1));
            }

            public Resolved resolve(String id) throws ResolveException {
                throw new ResolveException(Kind.UNAVAILABLE, "unused in lease test");
            }
        };

        SrotEngine leasedEngine = new SrotEngine(
                Collections.singletonList(blockingBackend));
        SrotEngine.Lease lease = leasedEngine.acquireLease();

        java.util.concurrent.FutureTask<List<Track>> pending =
                new java.util.concurrent.FutureTask<>(
                        () -> lease.engine().search("lease test", 1));
        Thread operation = new Thread(pending, "lease-regression-test");

        try {
            operation.start();

            check(backendStarted.await(2, java.util.concurrent.TimeUnit.SECONDS),
                    "backend operation started");

            leasedEngine.close();
            allowBackend.countDown();

            check(pending.get(3, java.util.concurrent.TimeUnit.SECONDS).size() == 1,
                    "in-flight operation survives engine retirement");
        } finally {
            leasedEngine.close();
            allowBackend.countDown();
            lease.close();

            if (operation.isAlive()) {
                operation.interrupt();
                operation.join(1_000);
            }
        }

        lease.close();
        boolean closedLeaseRejected = false;
        try {
            lease.engine();
        } catch (IllegalStateException expected) {
            closedLeaseRejected = true;
        }
        check(closedLeaseRejected, "closed lease rejects engine access");

        boolean retiredRejected = false;
        try {
            leasedEngine.acquireLease();
        } catch (IllegalStateException expected) {
            retiredRejected = true;
        }
        check(retiredRejected, "retired engine rejects new leases");

        // A bounded engine must reject excess work without running it on caller threads.
        final int overloadCallers = 21;
        java.util.concurrent.CountDownLatch callersReady =
                new java.util.concurrent.CountDownLatch(overloadCallers);
        java.util.concurrent.CountDownLatch startCallers =
                new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch workersStarted =
                new java.util.concurrent.CountDownLatch(4);
        java.util.concurrent.CountDownLatch releaseWorkers =
                new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch overloadObserved =
                new java.util.concurrent.CountDownLatch(1);
        AtomicInteger overloadSuccesses = new AtomicInteger();
        AtomicInteger overloadRejections = new AtomicInteger();
        AtomicInteger overloadUnexpected = new AtomicInteger();

        Backend saturatedBackend = new Backend() {
            public String name() { return "saturated"; }

            public List<Track> search(String query, int limit) throws ResolveException {
                workersStarted.countDown();
                try {
                    if (!releaseWorkers.await(15, java.util.concurrent.TimeUnit.SECONDS)) {
                        throw new ResolveException(Kind.NETWORK, "overload test release timed out");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new ResolveException(Kind.NETWORK, "overload test interrupted");
                }
                return Collections.singletonList(
                        new Track("abcdefghijk", "saturated", "", 1));
            }

            public Resolved resolve(String id) throws ResolveException {
                throw new ResolveException(Kind.UNAVAILABLE, "unused in overload test");
            }
        };

        SrotEngine saturatedEngine = new SrotEngine(
                Collections.singletonList(saturatedBackend),
                50, 10_000, System::currentTimeMillis);
        Thread[] overloadThreads = new Thread[overloadCallers];

        try {
            for (int i = 0; i < overloadCallers; i++) {
                final int request = i;
                overloadThreads[i] = new Thread(() -> {
                    callersReady.countDown();
                    try {
                        startCallers.await();
                        List<Track> result = saturatedEngine.search(
                                "overload-" + request, 1);
                        if (result.size() == 1) overloadSuccesses.incrementAndGet();
                        else overloadUnexpected.incrementAndGet();
                    } catch (ResolveException e) {
                        if (e.kind == Kind.TIMEOUT) {
                            overloadRejections.incrementAndGet();
                            overloadObserved.countDown();
                        } else {
                            overloadUnexpected.incrementAndGet();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        overloadUnexpected.incrementAndGet();
                    }
                }, "engine-overload-" + i);
                overloadThreads[i].start();
            }

            check(callersReady.await(5, java.util.concurrent.TimeUnit.SECONDS),
                    "overload callers are ready");
            startCallers.countDown();

            boolean workersReady = workersStarted.await(
                    5, java.util.concurrent.TimeUnit.SECONDS);
            boolean rejected = overloadObserved.await(
                    5, java.util.concurrent.TimeUnit.SECONDS);

            releaseWorkers.countDown();

            for (Thread thread : overloadThreads) {
                thread.join(6_000);
            }

            check(workersReady, "all four engine workers become occupied");
            check(rejected, "excess backend work is rejected");
            check(overloadRejections.get() >= 1,
                    "overload returns a controlled timeout result");
            check(overloadSuccesses.get() == 20,
                    "all accepted worker and queued requests complete");
            check(overloadUnexpected.get() == 0,
                    "overload produces no unexpected errors");
        } finally {
            startCallers.countDown();
            releaseWorkers.countDown();
            for (Thread thread : overloadThreads) {
                if (thread != null && thread.isAlive()) {
                    thread.interrupt();
                }
            }
            for (Thread thread : overloadThreads) {
                if (thread != null && thread.isAlive()) {
                    thread.join(1_000);
                }
            }
            saturatedEngine.close();
        }

        // Unsupported optional operations must be typed distinctly and fail over.
        Backend unsupportedBackend = new Backend() {
            public String name() { return "unsupported"; }
            public List<Track> search(String query, int limit) {
                return Collections.emptyList();
            }
            public Resolved resolve(String requestedId) throws ResolveException {
                throw new ResolveException(Kind.UNAVAILABLE, "unused");
            }
        };

        boolean noChannelPages = false;
        try {
            unsupportedBackend.channelVideos("UC1234567890123456789012", 5);
        } catch (ResolveException e) {
            noChannelPages = e.kind == Kind.UNSUPPORTED;
        }
        check(noChannelPages, "missing channel videos are unsupported");

        boolean noChannelPlaylists = false;
        try {
            unsupportedBackend.channelPlaylists("UC1234567890123456789012", 5);
        } catch (ResolveException e) {
            noChannelPlaylists = e.kind == Kind.UNSUPPORTED;
        }
        check(noChannelPlaylists, "missing channel playlists are unsupported");

        boolean noPlaylistVideos = false;
        try {
            unsupportedBackend.playlistVideos("playlist", 5);
        } catch (ResolveException e) {
            noPlaylistVideos = e.kind == Kind.UNSUPPORTED;
        }
        check(noPlaylistVideos, "missing playlist videos are unsupported");

        Backend channelFallback = new Backend() {
            public String name() { return "channel-fallback"; }
            public List<Track> search(String query, int limit) {
                return Collections.emptyList();
            }
            public Resolved resolve(String requestedId) throws ResolveException {
                throw new ResolveException(Kind.UNAVAILABLE, "unused");
            }
            public List<Track> channelVideos(String channelId, int limit) {
                return Collections.singletonList(
                        new Track("abcdefghijk", "fallback", "", 1));
            }
        };

        try (SrotEngine e = new SrotEngine(
                Arrays.asList(unsupportedBackend, channelFallback))) {
            List<Track> result = e.channelVideos("UC1234567890123456789012", 5);
            check(result.size() == 1 && result.get(0).title.equals("fallback"),
                    "unsupported channel operation falls back to another backend");
        }

        AtomicLong now = new AtomicLong(1_800_000_000_000L);
        String id = "abcdefghijk";

        for (String ok : new String[]{id, "https://youtu.be/" + id, "https://music.youtube.com/watch?v=" + id + "&x=1",
                "https://www.youtube.com/shorts/" + id}) check(VideoId.parse(ok).equals(id), ok);
        for (String bad : new String[]{null, "", "--exec=rm", "https://evil.test/watch?v=" + id,
                "https://youtube.com.evil.test/watch?v=" + id, "file:///etc/passwd"}) {
            try { VideoId.parse(bad); check(false, "accepted " + bad); }
            catch (ResolveException e) { check(e.kind == Kind.BAD_INPUT, "kind"); }
        }

        Fake a = new Fake("a"), b = new Fake("b");
        a.fail = Kind.BROKEN;
        try (SrotEngine e = new SrotEngine(Arrays.asList(a, b), 5_000, 10_000, now::get)) {
            check(e.resolve(id).backend.equals("b"), "failover");
            e.resolve(id);
            check(b.calls.get() == 1, "cached");
            e.invalidate(id);
            e.resolve(id);
            check(b.calls.get() == 2, "invalidate");
            check(a.calls.get() == 1, "healthy backend now ranked first");
        }

        Fake slow = new Fake("slow"), fast = new Fake("fast");
        slow.delayMs = 3_000;
        try (SrotEngine e = new SrotEngine(Arrays.asList(slow, fast), 50, 10_000, now::get)) {
            long start = System.nanoTime();
            check(e.resolve(id).backend.equals("fast"), "hedge");
            check((System.nanoTime() - start) < 2_000_000_000L, "hedge is quick");
        }

        Fake only = new Fake("only");
        only.delayMs = 3_000;
        try (SrotEngine e = new SrotEngine(Collections.singletonList(only), 50, 100, now::get)) {
            check(kindOf(e, id) == Kind.TIMEOUT, "timeout");
        }

        Fake x = new Fake("x"), y = new Fake("y");
        x.fail = Kind.BROKEN;
        y.fail = Kind.BROKEN;
        try (SrotEngine e = new SrotEngine(Arrays.asList(x, y), 5_000, 10_000, now::get)) {
            for (int i = 0; i < 3; i++) kindOf(e, id);
            y.fail = null;
            now.addAndGet(31_000);
            check(e.resolve(id).backend.equals("y"), "recovers after cooldown");
        }

        Fake exp = new Fake("exp");
        exp.url = "https://x.test/a?expire=" + (now.get() / 1000 + 600);
        try (SrotEngine e = new SrotEngine(Collections.singletonList(exp), 50, 5_000, now::get)) {
            e.resolve(id);
            now.addAndGet(299_000); e.resolve(id);
            check(exp.calls.get() == 1, "still fresh");
            now.addAndGet(2_000); e.resolve(id);
            check(exp.calls.get() == 2, "refreshed before URL expiry");
        }

        Fake once = new Fake("once");
        once.delayMs = 200;
        try (SrotEngine e = new SrotEngine(Collections.singletonList(once), 50, 5_000, now::get)) {
            Thread[] t = new Thread[8];
            for (int i = 0; i < t.length; i++) (t[i] = new Thread(() -> kindOf(e, id))).start();
            for (Thread th : t) th.join();
            check(once.calls.get() == 1, "de-duplicated");
        }

        // Invalidating an in-flight resolution must isolate subsequent callers
        // from the old task and prevent its late result from overwriting the cache.
        java.util.concurrent.CountDownLatch oldResolveStarted =
                new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch releaseOldResolve =
                new java.util.concurrent.CountDownLatch(1);
        AtomicInteger invalidationCalls = new AtomicInteger();
        AtomicReference<Resolved> oldResolveResult = new AtomicReference<>();
        AtomicReference<Throwable> oldResolveFailure = new AtomicReference<>();

        Backend invalidationBackend = new Backend() {
            public String name() { return "invalidation-race"; }

            public List<Track> search(String query, int limit) {
                return Collections.emptyList();
            }

            public Resolved resolve(String requestedId) throws ResolveException {
                int call = invalidationCalls.incrementAndGet();
                String url;
                if (call == 1) {
                    oldResolveStarted.countDown();
                    try {
                        if (!releaseOldResolve.await(15,
                                java.util.concurrent.TimeUnit.SECONDS)) {
                            throw new ResolveException(Kind.TIMEOUT,
                                    "invalidation test release timed out");
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new ResolveException(Kind.TIMEOUT,
                                "invalidation test interrupted", e);
                    }
                    url = "https://x.test/old";
                } else {
                    url = "https://x.test/new";
                }

                return new Resolved(
                        new Track(requestedId, "race", "", 1),
                        Collections.singletonList(
                                new AudioSource(url, "audio/webm", 128, null)),
                        name());
            }
        };

        try (SrotEngine e = new SrotEngine(
                Collections.singletonList(invalidationBackend),
                20_000, 10_000, System::currentTimeMillis)) {
            Thread oldResolver = new Thread(() -> {
                try {
                    oldResolveResult.set(e.resolve(id));
                } catch (Throwable failure) {
                    oldResolveFailure.set(failure);
                }
            }, "in-flight-invalidation-test");

            boolean started;
            try {
                oldResolver.start();
                started = oldResolveStarted.await(
                        3, java.util.concurrent.TimeUnit.SECONDS);
                check(started, "first resolution enters backend before invalidation");

                if (started) {
                    e.invalidate(id);
                    Resolved fresh = e.resolve(id);
                    check(fresh.sources.get(0).url.equals("https://x.test/new"),
                            "post-invalidation caller starts a fresh resolution");
                }
            } finally {
                releaseOldResolve.countDown();
                oldResolver.join(5_000);
            }

            check(!oldResolver.isAlive(), "old resolution finishes after release");
            check(oldResolveFailure.get() == null && oldResolveResult.get() != null,
                    "existing waiter can finish its original resolution");

            if (oldResolveResult.get() != null) {
                check(oldResolveResult.get().sources.get(0).url.equals("https://x.test/old"),
                        "original waiter receives its original result");
            }

            check(e.resolve(id).sources.get(0).url.equals("https://x.test/new"),
                    "late old completion cannot overwrite the fresh cache entry");
            check(invalidationCalls.get() == 2,
                    "invalidation starts one new backend resolution, not a duplicate");
        }

        // Diagnostics are bounded, chronological and contain no request identifiers.
        AtomicInteger diagnosticCalls = new AtomicInteger();
        Backend diagnosticBackend = new Backend() {
            public String name() { return "diagnostic-test"; }

            public List<Track> search(String query, int limit) {
                diagnosticCalls.incrementAndGet();
                return Collections.singletonList(new Track(id, "diagnostic", "", 1));
            }

            public Resolved resolve(String requestedId) throws ResolveException {
                throw new ResolveException(Kind.UNAVAILABLE, "not used by this test");
            }
        };

        try (SrotEngine e = new SrotEngine(
                Collections.singletonList(diagnosticBackend))) {
            for (int i = 0; i < 70; i++) {
                e.search("diagnostic query", 1);
            }

            List<SrotEngine.DiagnosticEvent> events = e.diagnostics();
            check(events.size() == 128, "diagnostic event history remains bounded");
            check(events.get(0).sequence < events.get(events.size() - 1).sequence,
                    "diagnostic events remain chronological");

            boolean sawStart = false;
            boolean sawSuccess = false;
            for (SrotEngine.DiagnosticEvent event : events) {
                if (event.type == SrotEngine.DiagnosticType.BACKEND_STARTED) sawStart = true;
                if (event.type == SrotEngine.DiagnosticType.BACKEND_SUCCEEDED) sawSuccess = true;
                check(!event.backend.contains(id),
                        "diagnostic event does not contain request identifier");
            }
            check(sawStart && sawSuccess, "backend start and success events recorded");

            List<SrotEngine.BackendHealthSnapshot> snapshots = e.backendHealth();
            check(snapshots.size() == 1, "backend health snapshot available");
            check(snapshots.get(0).backend.equals("diagnostic-test"),
                    "health snapshot identifies backend");
            check(snapshots.get(0).available, "successful backend remains available");
            check(diagnosticCalls.get() == 70, "diagnostic instrumentation preserves requests");
        }

        Resolved r = new Resolved(new Track(id, "", "", 0), Arrays.asList(
                new AudioSource("u1", "", 48, null), new AudioSource("u2", "", 160, null)), "z");
        check(r.best(128).url.equals("u1") && r.best(320).url.equals("u2") && r.best(10).url.equals("u1"), "quality");

        Resolved v = new Resolved(new Track(id, "", "", 0), r.sources, Arrays.asList(
                new VideoSource("silent360", 360, false, null), new VideoSource("muxed360", 360, true, null),
                new VideoSource("hd", 1080, false, null), new VideoSource("later", 1080, false, null)), "z");
        check(v.videos.size() == 2 && v.videos.get(0).url.equals("hd"), "one per height, tallest first");
        check(v.video(720).url.equals("muxed360") && v.video(100).url.equals("muxed360") && v.video(2160).url.equals("hd"), "pick video");
        check(v.video(-1).url.equals("hd"), "auto selects highest available video");
        check(new Resolved(v.track, Collections.<AudioSource>emptyList(), v.videos, "z").videos.size() == 1, "silent needs audio");

        Track plain = new Track(id, "t", "a", 1);
        check(plain.viewCount == -1 && plain.uploadDate.isEmpty(), "default metadata is unknown");
        check(new Track(id, "t", "a", 1, -9, null).viewCount == -1, "negative views are unknown");

        String cid = "UC" + "a".repeat(22);
        check(new Track(id, "t", "a", 1, 1, "", cid).channelId.equals(cid), "channel id kept");
        check(new Track(id, "t", "a", 1, 1, "", "not-a-channel").channelId.isEmpty(), "bad channel id dropped");
        for (String bad : new String[]{"", "short", "../x", cid + "x"}) {
            boolean rejected = false;
            try { Ids.channel(bad); } catch (ResolveException ex) { rejected = ex.kind == Kind.BAD_INPUT; }
            check(rejected, "channel id rejected: " + bad);
        }
        check(Ids.playlist("PLabcdefghij").equals("PLabcdefghij"), "playlist id ok");
        try (SrotEngine e = new SrotEngine(Collections.<Backend>singletonList(new Fake("plain")))) {
            boolean unsupported = false;
            try { e.channelVideos(cid, 5); } catch (ResolveException ex) { unsupported = ex.kind == Kind.UNSUPPORTED; }
            check(unsupported, "backend without channel pages fails cleanly");
            boolean bad = false;
            try { e.playlistVideos("x", 5); } catch (ResolveException ex) { bad = ex.kind == Kind.BAD_INPUT; }
            check(bad, "bad playlist id never reaches a backend");
        }
        check(new Resolved(plain, Collections.<AudioSource>emptyList(), Collections.<VideoSource>emptyList(), "z").captions.isEmpty(),
                "no captions by default");

        // Setu protocol parser: valid encoded text remains lossless.
        String wire = "T\tabcdefghijk\t%E0%A4%97%E0%A5%80%E0%A4%A4%09Tab%20%26%20100%25\tA%0AB\t61\t\t\t\n";
        List<String[]> parsed = SetuBackend.readRows(
                new java.io.ByteArrayInputStream(
                        wire.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        check(parsed.size() == 1
                && parsed.get(0).length == 8
                && parsed.get(0)[2].equals("गीत\tTab & 100%")
                && parsed.get(0)[3].equals("A\nB"),
                "Setu parser preserves encoded text and validates track shape");

        boolean badEscape = false;
        try {
            SetuBackend.readRows(new java.io.ByteArrayInputStream(
                    "T\tabcdefghijk\t%Q0\ta\t1\t\t\t\n".getBytes(
                            java.nio.charset.StandardCharsets.UTF_8)));
        } catch (ResolveException e) {
            badEscape = e.kind == Kind.BROKEN;
        }
        check(badEscape, "Setu rejects malformed percent encoding");

        boolean badShape = false;
        try {
            SetuBackend.readRows(new java.io.ByteArrayInputStream(
                    "T\ttoo-few-fields\n".getBytes(
                            java.nio.charset.StandardCharsets.UTF_8)));
        } catch (ResolveException e) {
            badShape = e.kind == Kind.BROKEN;
        }
        check(badShape, "Setu rejects malformed record shape");

        boolean badNumber = false;
        try {
            SetuBackend.readRows(new java.io.ByteArrayInputStream(
                    "T\tabcdefghijk\tTitle\tArtist\tNaN\t\t\t\n".getBytes(
                            java.nio.charset.StandardCharsets.UTF_8)));
        } catch (ResolveException e) {
            badNumber = e.kind == Kind.BROKEN;
        }
        check(badNumber, "Setu rejects invalid numeric fields");

        boolean negativeNumber = false;
        try {
            SetuBackend.readRows(new java.io.ByteArrayInputStream(
                    "T\tabcdefghijk\tTitle\tArtist\t-1\t\t\t\n".getBytes(
                            java.nio.charset.StandardCharsets.UTF_8)));
        } catch (ResolveException e) {
            negativeNumber = e.kind == Kind.BROKEN;
        }
        check(negativeNumber, "Setu rejects negative numeric fields");

        boolean badBoolean = false;
        try {
            SetuBackend.readRows(new java.io.ByteArrayInputStream(
                    "V\thttps%3A%2F%2Fx.test%2Fa\t720\t2\n".getBytes(
                            java.nio.charset.StandardCharsets.UTF_8)));
        } catch (ResolveException e) {
            badBoolean = e.kind == Kind.BROKEN;
        }
        check(badBoolean, "Setu rejects invalid boolean fields");

        boolean unknownRecord = false;
        try {
            SetuBackend.readRows(new java.io.ByteArrayInputStream(
                    "X\tunknown\n".getBytes(
                            java.nio.charset.StandardCharsets.UTF_8)));
        } catch (ResolveException e) {
            unknownRecord = e.kind == Kind.BROKEN;
        }
        check(unknownRecord, "Setu rejects unknown record type");

        boolean oversized = false;
        try {
            SetuBackend.readRows(new java.io.ByteArrayInputStream(
                    new byte[SetuBackend.MAX_RESPONSE_BYTES + 1]));
        } catch (ResolveException e) {
            oversized = e.kind == Kind.BROKEN;
        }
        check(oversized, "Setu rejects oversized response");

        boolean tooManyRows = false;
        try {
            StringBuilder many = new StringBuilder();
            for (int i = 0; i <= SetuBackend.MAX_RECORDS; i++) {
                many.append("P\tplaylist\tTitle\t4\n");
            }
            SetuBackend.readRows(new java.io.ByteArrayInputStream(
                    many.toString().getBytes(
                            java.nio.charset.StandardCharsets.UTF_8)));
        } catch (ResolveException e) {
            tooManyRows = e.kind == Kind.BROKEN;
        }
        check(tooManyRows, "Setu rejects excessive record count");

        boolean invalidUtf8 = false;
        try {
            SetuBackend.readRows(new java.io.ByteArrayInputStream(
                    new byte[]{'T', '\t', (byte) 0xC3, (byte) 0x28, '\n'}));
        } catch (ResolveException e) {
            invalidUtf8 = e.kind == Kind.BROKEN;
        }
        check(invalidUtf8, "Setu rejects invalid UTF-8");

        String url = System.getenv("SROT_URL");
        if (url != null) {
            SetuBackend s = new SetuBackend(url, System.getenv("SROT_TOKEN"));
            Track t = s.search("x y&z", 5).get(0);
            check(t.title.equals("गीत\tTab & 100%") && t.artist.equals("A\nB"), "wire text");
            check(t.viewCount == -1 && t.uploadDate.isEmpty(), "unknown metadata stays unknown");
            List<Track> up = s.channelVideos(cid, 5);
            check(up.size() == 1 && up.get(0).channelId.equals(cid) && up.get(0).viewCount == 7, "wire channel videos");
            List<PlaylistRef> lists = s.channelPlaylists(cid, 5);
            check(lists.size() == 2 && lists.get(0).count == 4 && lists.get(1).count == -1
                    && lists.get(0).title.equals("Mix & Match"), "wire channel playlists");
            check(s.playlistVideos("PLabcdefghij", 5).get(0).title.equals("In list"), "wire playlist");
            Resolved real = s.resolve(id);
            check(real.captions.size() == 2 && !real.captions.get(0).auto && real.captions.get(1).auto
                    && real.captions.get(0).name.equals("Hindi"), "wire captions");
            check(real.track.channelId.equals(cid), "wire channel id");
            check(real.track.viewCount == 1234567 && real.track.uploadDate.equals("2024-02-29"), "wire metadata");
            check(real.sources.size() == 2 && real.track.title.equals("Song + one"), "wire resolve");
            check(real.sources.get(0).url.equals("https://x.test/a?expire=4000000000&sig=a%3Db+c"), "url unchanged");
            check(real.sources.get(0).headers.get("User-Agent").equals("UA/1.0 (x; y)"), "headers");
            check(real.videos.size() == 2 && real.videos.get(0).height == 720 && !real.videos.get(0).hasAudio
                    && real.videos.get(1).hasAudio, "wire video");
            try { s.resolve("privatevid0"); check(false, "private"); }
            catch (ResolveException e) { check(e.kind == Kind.UNAVAILABLE, "typed over wire"); }
            try { new SetuBackend(url, "wrong").search("x", 1); check(false, "auth"); }
            catch (ResolveException e) { check(e.kind == Kind.BLOCKED, "auth kind"); }
        }
        // Discovery search ranking: relevance, deduplication and stable ties.
        Track searchExact = new Track("searchExact01", "Midnight City", "M83", 240);
        Track searchPartial = new Track("searchPart001", "Midnight City live", "Unknown", 200);
        Track searchArtist = new Track("searchArtist1", "Live at the venue", "M83", 180);
        Track searchOther = new Track("searchOther01", "Cooking tutorial", "Kitchen", 300);

        List<Track> searchRanked = DiscoveryRanker.rankSearch("Midnight City",
                Arrays.asList(searchOther, searchPartial, searchExact, searchArtist,
                        searchExact, null));

        check(searchRanked.size() == 4,
                "discovery search removes duplicate and null tracks");
        check(searchRanked.get(0).id.equals("searchExact01"),
                "exact title match ranks first");
        check(searchRanked.get(1).id.equals("searchPart001"),
                "partial title match ranks above unrelated results");

        List<Track> searchTied = DiscoveryRanker.rankSearch("unknown phrase",
                Arrays.asList(searchOther,
                        new Track("searchOther02", "Another result", "Different", 100)));
        check(searchTied.get(0).id.equals("searchOther01"),
                "discovery search preserves provider order on ties");
        check(DiscoveryRanker.rankSearch("x", null).isEmpty(),
                "discovery search handles null result lists");

        // Trending ranks known view counts first and preserves discovery order on ties.
        Track viewsLow = new Track("viewsLow0001", "Low", "A", 10, 50, "", "");
        Track viewsHigh = new Track("viewsHigh001", "High", "B", 10, 9000, "", "");
        Track viewsUnknown = new Track("viewsUnknown", "Unknown", "C", 10);
        Track viewsTie = new Track("viewsTie0001", "Tie", "D", 10, 9000, "", "");

        List<Track> popular = DiscoveryRanker.rankTrending(Arrays.asList(
                viewsLow, viewsUnknown, viewsHigh, viewsTie, viewsHigh, null));

        check(popular.size() == 4, "trending removes duplicate and null tracks");
        check(popular.get(0).id.equals("viewsHigh001")
                        && popular.get(1).id.equals("viewsTie0001"),
                "trending ranks higher known view counts first and preserves ties");
        check(popular.get(3).id.equals("viewsUnknown"),
                "trending puts unknown popularity metadata after known counts");
        check(DiscoveryRanker.rankTrending(null).isEmpty(),
                "trending handles null result lists");

        // Smart Mix ranking is relevant, stable, deduplicated and repeat-safe.
        Track playing = new Track(
                "currenttrack01", "Midnight City", "M83", 240,
                -1, "", "UC1234567890123456789012");
        Track sameArtist = new Track(
                "sameartist001", "Wait", "M83", 220);
        Track titleMatch = new Track(
                "titlematch001", "Midnight City live", "Unknown Artist", 200);
        Track unrelated = new Track(
                "unrelated001", "Cooking tutorial", "Kitchen Channel", 600);
        Track sameArtistDuplicate = new Track(
                "sameartist001", "Duplicate", "M83", 100);
        Track alreadyPlayed = new Track(
                "playedtrack01", "Outro", "M83", 180);

        List<Track> ranked = RecommendationRanker.rank(
                playing,
                Arrays.asList(
                        unrelated, titleMatch, sameArtist, sameArtistDuplicate,
                        playing, alreadyPlayed),
                Collections.singletonList("playedtrack01"));

        check(ranked.size() == 3, "ranker removes current, played and duplicate IDs");
        check(ranked.get(0).id.equals("sameartist001"),
                "artist relevance outranks unrelated discovery results");
        check(ranked.get(1).id.equals("titlematch001"),
                "title overlap contributes to recommendation relevance");

        List<Track> tied = RecommendationRanker.rank(
                null,
                Arrays.asList(unrelated, new Track("anothertrack01", "Different", "Artist", 100)),
                null);
        check(tied.size() == 2 && tied.get(0).id.equals("unrelated001"),
                "equal recommendation scores preserve discovery order");

        check(RecommendationRanker.rank(playing, null, null).isEmpty(),
                "ranker safely handles null candidate lists");
        System.out.println("PASS " + checks + " checks" + (url != null ? " (with live Setu bridge)" : ""));
    }
}
