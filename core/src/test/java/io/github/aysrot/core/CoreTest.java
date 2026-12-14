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

    static void playbackPositionPolicyTests() {
        check(PlaybackPositionPolicy.decide(30_000, 0)
                        == PlaybackPositionPolicy.Action.IGNORE,
                "unknown duration preserves existing resume position");
        check(PlaybackPositionPolicy.decide(30_000, -1)
                        == PlaybackPositionPolicy.Action.IGNORE,
                "negative duration is ignored");
        check(PlaybackPositionPolicy.decide(5_000, 60_000)
                        == PlaybackPositionPolicy.Action.CLEAR,
                "five-second boundary clears resume position");
        check(PlaybackPositionPolicy.decide(5_001, 60_000)
                        == PlaybackPositionPolicy.Action.SAVE,
                "valid playback position is saved");
        check(PlaybackPositionPolicy.decide(49_999, 60_000)
                        == PlaybackPositionPolicy.Action.SAVE,
                "position more than ten seconds before end is saved");
        check(PlaybackPositionPolicy.decide(50_000, 60_000)
                        == PlaybackPositionPolicy.Action.CLEAR,
                "ten-second end boundary clears resume position");
        check(PlaybackPositionPolicy.decide(60_000, 60_000)
                        == PlaybackPositionPolicy.Action.CLEAR,
                "completed playback clears resume position");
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
        playbackPositionPolicyTests();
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

        List<String[]> legacyFiveRows = SetuBackend.readRows(
                new java.io.ByteArrayInputStream(
                        "T\tabcdefghijk\tLegacy title\tLegacy artist\t61\n".getBytes(
                                java.nio.charset.StandardCharsets.UTF_8)));
        Track legacyFive = SetuBackend.track(legacyFiveRows.get(0));
        check(legacyFive.title.equals("Legacy title") && legacyFive.viewCount == -1
                        && legacyFive.uploadDate.isEmpty() && legacyFive.channelId.isEmpty(),
                "Setu accepts legacy five-field tracks without inventing metadata");

        List<String[]> legacySevenRows = SetuBackend.readRows(
                new java.io.ByteArrayInputStream(
                        "T\tabcdefghijk\tOlder title\tOlder artist\t62\t1234\t2024-01-02\n".getBytes(
                                java.nio.charset.StandardCharsets.UTF_8)));
        Track legacySeven = SetuBackend.track(legacySevenRows.get(0));
        check(legacySeven.title.equals("Older title") && legacySeven.viewCount == 1234
                        && legacySeven.uploadDate.equals("2024-01-02")
                        && legacySeven.channelId.isEmpty(),
                "Setu accepts legacy seven-field tracks without a channel ID");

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
            check("https://video.example/".equals(real.videos.get(0).headers.get("Referer"))
                    && "video-only".equals(real.videos.get(0).headers.get("X-Video")),
                    "wire video-only headers");
            check("muxed-only".equals(real.videos.get(1).headers.get("X-Video")),
                    "wire muxed video headers");
            check(!real.sources.get(0).headers.containsKey("Referer")
                    && "UA/1.0 (x; y)".equals(real.sources.get(0).headers.get("User-Agent")),
                    "wire audio headers remain independent");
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

        // Smart Mix discovery probes are deterministic, useful and metadata-safe.
        List<String> fullPlan = SmartMixDiscoveryPlan.queries(
                new Track("planTrack0001", "Midnight City", "M83", 240));
        check(fullPlan.size() == 5, "Smart Mix creates four complementary discovery probes");
        check(fullPlan.get(0).equals("Midnight City M83"),
                "Smart Mix starts with the precise title and artist query");
        check(fullPlan.get(1).equals("Midnight City M83 similar songs"),
                "Smart Mix broadens to a similar-songs query second");
        check(fullPlan.get(2).equals("M83 songs")
                        && fullPlan.get(3).equals("Midnight City")
                        && fullPlan.get(4).equals("Midnight City related songs"),
                "Smart Mix includes artist and title discovery fallbacks");
        List<String> artistOnlyPlan = SmartMixDiscoveryPlan.queries(
                new Track("planTrack0002", "", "M83", 240));
        check(artistOnlyPlan.size() == 1 && artistOnlyPlan.get(0).equals("M83 songs"),
                "Smart Mix handles artist-only metadata without empty probes");
        List<String> titleOnlyPlan = SmartMixDiscoveryPlan.queries(
                new Track("planTrack0003", "Midnight City", "", 240));
        check(titleOnlyPlan.size() == 2 && titleOnlyPlan.get(0).equals("Midnight City"),
                "Smart Mix handles title-only metadata");
        check(SmartMixDiscoveryPlan.queries(null).isEmpty()
                        && SmartMixDiscoveryPlan.queries(new Track("planTrack0004", "", "", 1)).isEmpty(),
                "Smart Mix skips missing metadata safely");
        check(SmartMixDiscoveryPlan.queries(
                        new Track("planTrack0005", "Midnight City", "M83", 240),
                        SmartMixIntent.MORE_FROM_ARTIST).get(0).equals("M83 songs"),
                "explicit artist intent puts the artist catalog first");
        check(SmartMixDiscoveryPlan.queries(
                        new Track("planTrack0006", "Midnight City", "M83", 240),
                        SmartMixIntent.DISCOVER_ARTISTS).get(0).equals("M83 similar artists songs"),
                "explicit discovery intent starts with a new-artist probe");
        check(SmartMixIntent.fromStored("unknown-value") == SmartMixIntent.SIMILAR_TRACKS
                        && SmartMixIntent.fromStored("MORE_FROM_ARTIST") == SmartMixIntent.MORE_FROM_ARTIST,
                "Smart Mix intent restores safely and defaults legacy installs to similar tracks");

        // Smart discovery quality combines probe agreement, metadata confidence and channel diversity.
        Track qualityCurrent = new Track("qualityCurrent01", "Midnight City", "M83", 240);
        Track qualityAgreed = new Track("qualityAgreed01", "Midnight City", "M83", 240,
                -1, "", "UC1234567890123456789012");
        Track qualityOneProbe = new Track("qualityOneProbe1", "Midnight City live", "M83", 210,
                -1, "", "UC1234567890123456789012");
        Track qualityOtherChannel = new Track("qualityOtherCh01", "Midnight City cover", "Other", 200,
                -1, "", "UC1234567890123456789013");
        List<SmartDiscoveryQualityRanker.ProbeBatch> qualityProbes = Arrays.asList(
                new SmartDiscoveryQualityRanker.ProbeBatch("Midnight City M83",
                        Arrays.asList(qualityAgreed, qualityOneProbe, qualityOtherChannel)),
                new SmartDiscoveryQualityRanker.ProbeBatch("M83 songs",
                        Collections.singletonList(qualityAgreed)));
        List<Track> qualityRanked = SmartDiscoveryQualityRanker.rank(qualityCurrent,
                qualityProbes, Collections.<String>emptyList(), 10, 1);
        check(qualityRanked.size() == 2,
                "quality ranker deduplicates candidates and applies channel diversity");
        check(qualityRanked.get(0).id.equals("qualityAgreed01"),
                "independent probe agreement improves discovery confidence");
        check(!qualityRanked.get(0).id.equals(qualityCurrent.id),
                "quality ranker excludes the current track");
        check(SmartDiscoveryQualityRanker.rank(qualityCurrent, null, null, 10, 2).isEmpty(),
                "quality ranker handles missing probe batches");
        check(SmartDiscoveryQualityRanker.rank(qualityCurrent, qualityProbes, null, 0, 2).isEmpty(),
                "quality ranker respects zero result limit");
        List<Track> repeatedProbe = SmartDiscoveryQualityRanker.rank(qualityCurrent,
                Arrays.asList(
                        new SmartDiscoveryQualityRanker.ProbeBatch("same query",
                                Collections.singletonList(qualityAgreed)),
                        new SmartDiscoveryQualityRanker.ProbeBatch(" SAME   QUERY ",
                                Collections.singletonList(qualityAgreed))),
                null, 10, 2);
        check(repeatedProbe.size() == 1,
                "repeated identical discovery queries do not manufacture corroboration");
        List<Track> sourceWeighted = SmartDiscoveryQualityRanker.rank(qualityCurrent,
                Arrays.asList(
                        new SmartDiscoveryQualityRanker.ProbeBatch("Midnight City M83",
                                Collections.singletonList(qualityAgreed)),
                        new SmartDiscoveryQualityRanker.ProbeBatch("M83 songs",
                                Collections.singletonList(qualityOneProbe))),
                null, 10, 2);
        check(sourceWeighted.get(0).id.equals("qualityAgreed01"),
                "precise probes outweigh broad artist fallback evidence");
        Track preciseOnly = new Track("preciseOnly0001", "A precise match", "Artist P", 200,
                -1, "", "UC1234567890123456789014");
        Track weakCorroborated = new Track("weakAcross0001", "A broad fallback", "Artist W", 200,
                -1, "", "UC1234567890123456789015");
        List<Track> calibrated = SmartDiscoveryQualityRanker.rank(null, Arrays.asList(
                new SmartDiscoveryQualityRanker.ProbeBatch("precise phrase",
                        Collections.singletonList(preciseOnly),
                        SmartDiscoveryQualityRanker.ProbeKind.PRECISE),
                new SmartDiscoveryQualityRanker.ProbeBatch("Artist W songs",
                        Collections.singletonList(weakCorroborated),
                        SmartDiscoveryQualityRanker.ProbeKind.ARTIST_FALLBACK),
                new SmartDiscoveryQualityRanker.ProbeBatch("A broad fallback",
                        Collections.singletonList(weakCorroborated),
                        SmartDiscoveryQualityRanker.ProbeKind.TITLE_FALLBACK),
                new SmartDiscoveryQualityRanker.ProbeBatch("Artist W similar artists songs",
                        Collections.singletonList(weakCorroborated),
                        SmartDiscoveryQualityRanker.ProbeKind.EXPLORATION)),
                null, 10, 3);
        check(calibrated.size() == 2 && calibrated.get(0).id.equals("preciseOnly0001"),
                "several weak independent fallback families cannot outweigh a precise match");
        List<Track> sameWeakFamily = SmartDiscoveryQualityRanker.rank(null, Arrays.asList(
                new SmartDiscoveryQualityRanker.ProbeBatch("Artist W songs",
                        Collections.singletonList(weakCorroborated),
                        SmartDiscoveryQualityRanker.ProbeKind.ARTIST_FALLBACK),
                new SmartDiscoveryQualityRanker.ProbeBatch("Artist W tracks songs",
                        Collections.singletonList(preciseOnly),
                        SmartDiscoveryQualityRanker.ProbeKind.ARTIST_FALLBACK)),
                null, 10, 3);
        check(sameWeakFamily.get(0).id.equals("weakAcross0001"),
                "repeated weak probes from one family do not create corroboration bonuses");

        Track sparseDiscovery = new Track("enrichCandidate01", "Discovered Track", "", 0);
        Track richDiscovery = new Track("enrichCandidate01", "Discovered Track",
                "Known Artist", 214, -1, "", "UC3234567890123456789012", "Known Album");
        List<Track> enrichedDiscovery = SmartDiscoveryQualityRanker.rank(null, Arrays.asList(
                new SmartDiscoveryQualityRanker.ProbeBatch("precise discovery",
                        Collections.singletonList(sparseDiscovery),
                        SmartDiscoveryQualityRanker.ProbeKind.PRECISE),
                new SmartDiscoveryQualityRanker.ProbeBatch("related discovery",
                        Collections.singletonList(richDiscovery),
                        SmartDiscoveryQualityRanker.ProbeKind.RELATED)),
                null, 5, 3);
        check(enrichedDiscovery.size() == 1
                        && enrichedDiscovery.get(0).artist.equals("Known Artist")
                        && enrichedDiscovery.get(0).durationSeconds == 214
                        && enrichedDiscovery.get(0).channelId.equals("UC3234567890123456789012")
                        && enrichedDiscovery.get(0).albumTitle.equals("Known Album"),
                "duplicate discovery results enrich missing metadata on the returned candidate");

        Track knownAlbumDiscovery = new Track("enrichConflict001", "Conflict Track",
                "Known Artist", 180, -1, "", "", "First Album");
        Track conflictingAlbumDiscovery = new Track("enrichConflict001", "Conflict Track",
                "Known Artist", 180, -1, "", "", "Conflicting Album");
        List<Track> conflictDiscovery = SmartDiscoveryQualityRanker.rank(null, Arrays.asList(
                new SmartDiscoveryQualityRanker.ProbeBatch("first discovery",
                        Collections.singletonList(knownAlbumDiscovery),
                        SmartDiscoveryQualityRanker.ProbeKind.PRECISE),
                new SmartDiscoveryQualityRanker.ProbeBatch("second discovery",
                        Collections.singletonList(conflictingAlbumDiscovery),
                        SmartDiscoveryQualityRanker.ProbeKind.RELATED)),
                null, 5, 3);
        check(conflictDiscovery.size() == 1
                        && conflictDiscovery.get(0).albumTitle.equals("First Album"),
                "discovery enrichment never overwrites conflicting known metadata");
        check(SmartDiscoveryQualityRanker.ProbeKind.RELATED
                        == new SmartDiscoveryQualityRanker.ProbeBatch("M83 similar songs",
                                Collections.<Track>emptyList()).kind,
                "related-song probes receive their own quality family");
        check(SmartDiscoveryQualityRanker.ProbeKind.TITLE_FALLBACK
                        == new SmartDiscoveryQualityRanker.ProbeBatch("Midnight City",
                                Collections.<Track>emptyList(), qualityCurrent).kind,
                "title-only fallback probes are distinguished from precise probes");

        List<Track> explorationInput = Arrays.asList(
                new Track("exploreA00001", "A", "Artist A", 180, -1, "", "UC1234567890123456789011"),
                new Track("exploreA00002", "B", "Artist A", 180, -1, "", "UC1234567890123456789011"),
                new Track("exploreA00003", "C", "Artist A", 180, -1, "", "UC1234567890123456789011"),
                new Track("exploreA00004", "D", "Artist A", 180, -1, "", "UC1234567890123456789011"),
                new Track("exploreA00005", "E", "Artist A", 180, -1, "", "UC1234567890123456789011"),
                new Track("exploreB00006", "F", "Artist B", 180, -1, "", "UC1234567890123456789012"));
        List<Track> explored = SmartDiscoveryExplorer.interleave(explorationInput, 6, 5);
        check(explored.size() == 6 && explored.get(4).id.equals("exploreB00006"),
                "controlled exploration promotes a credible new channel at its cadence");
        check(SmartDiscoveryExplorer.interleave(explorationInput, 6, 5).get(4).id
                        .equals("exploreB00006"),
                "controlled exploration remains deterministic");
        check(SmartDiscoveryExplorer.interleave(explorationInput, 0, 5).isEmpty(),
                "controlled exploration respects a zero result limit");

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

        // Upload freshness: strict dates, bounded influence, no popularity proxy.
        java.time.LocalDate freshnessToday = java.time.LocalDate.of(2026, 12, 11);
        check(UploadFreshness.bonus("2026-12-11", freshnessToday) == 0.25,
                "today receives the maximum bounded freshness bonus");
        check(UploadFreshness.bonus("2026-11-11", freshnessToday) == 0.25,
                "uploads within thirty days receive the maximum bonus");
        check(UploadFreshness.bonus("2026-09-12", freshnessToday) == 0.18,
                "older recent uploads receive a smaller bonus");
        check(UploadFreshness.bonus("2025-12-11", freshnessToday) == 0.06,
                "uploads within one year receive only a small bonus");
        check(UploadFreshness.bonus("2024-01-01", freshnessToday) == 0.0,
                "old uploads receive no freshness bonus");
        check(UploadFreshness.bonus("2 years ago", freshnessToday) == 0.0,
                "relative date wording is ignored");
        check(UploadFreshness.bonus("2026-02-30", freshnessToday) == 0.0,
                "impossible calendar dates are rejected");
        check(UploadFreshness.bonus("2026-12-12", freshnessToday) == 0.0,
                "future upload dates are ignored");
        check(UploadFreshness.bonus("", freshnessToday) == 0.0
                        && UploadFreshness.bonus(null, freshnessToday) == 0.0,
                "unknown dates remain neutral");

        java.time.LocalDate rankingToday =
                java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        Track oldPopular = new Track(
                "oldpopular001", "Freshness comparison", "Unknown", 180,
                Long.MAX_VALUE, rankingToday.minusDays(400).toString());
        Track newUnknown = new Track(
                "newunknown001", "Freshness comparison", "Unknown", 180,
                1, rankingToday.minusDays(1).toString());
        List<Track> freshnessRanked = RecommendationRanker.rank(
                null, Arrays.asList(oldPopular, newUnknown), null);
        check(freshnessRanked.size() == 2
                        && freshnessRanked.get(0).id.equals("newunknown001"),
                "freshness can break ties without using view counts");

        Track olderRelevant = new Track(
                "olderrelevant01", "Wait", "M83", 220, 0, "2025-12-11");
        Track freshUnrelated = new Track(
                "freshunrelated1", "Cooking tutorial", "Kitchen", 600,
                Long.MAX_VALUE, "2026-12-10");
        List<Track> relevanceFirst = RecommendationRanker.rank(
                playing, Arrays.asList(freshUnrelated, olderRelevant), null);
        check(relevanceFirst.size() == 2
                        && relevanceFirst.get(0).id.equals("olderrelevant01"),
                "freshness never outweighs strong artist relevance");

        // Smart Mix feedback: one skip is weak evidence; repeated skips matter,
        // and repeated completions can gently restore a previously skipped item.
        Track feedbackA = new Track("feedbackTrackA", "Wait", "M83", 220);
        Track feedbackB = new Track("feedbackTrackB", "Outro", "M83", 220);
        Map<String, SmartMixFeedback.Stats> feedback = new HashMap<>();
        feedback.put(feedbackA.id, new SmartMixFeedback.Stats(1, 0));
        check(SmartMixFeedback.adjustment(feedback.get(feedbackA.id)) == 0.0,
                "a single skip does not penalize a recommendation");
        feedback.put(feedbackA.id, new SmartMixFeedback.Stats(2, 0));
        feedback.put(feedbackB.id, new SmartMixFeedback.Stats(0, 5));
        List<Track> learned = RecommendationRanker.rank(playing,
                Arrays.asList(feedbackA, feedbackB), null, feedback);
        check(learned.size() == 2 && learned.get(0).id.equals(feedbackB.id),
                "repeated skips lower ranking while completions gently raise it");
        check(SmartMixFeedback.adjustment(new SmartMixFeedback.Stats(100, 0)) == -3.0
                        && SmartMixFeedback.adjustment(new SmartMixFeedback.Stats(0, 100)) == 1.0,
                "feedback influence is capped against runaway learning");
        check(Math.abs(SmartMixFeedback.adjustment(new SmartMixFeedback.Stats(0, 0, 1)) - 0.10) < 0.000001,
                "a single explicit save is positive but confidence-damped evidence");
        check(SmartMixFeedback.confidence(new SmartMixFeedback.Stats(0, 0, 1)) < 1.0
                        && SmartMixFeedback.confidence(new SmartMixFeedback.Stats(1, 1, 1)) == 1.0,
                "feedback confidence grows to full strength after three observations");
        check(SmartMixFeedback.adjustment(new SmartMixFeedback.Stats(0, 0, 100)) == 1.5,
                "explicit preference influence is capped against runaway learning");
        SmartMixFeedback.Stats earlySkip = new SmartMixFeedback.Stats(0, 0, 0, 1, 0L);
        SmartMixFeedback.Stats ordinarySkip = new SmartMixFeedback.Stats(1, 0, 0, 0, 0L);
        check(SmartMixFeedback.adjustment(earlySkip) < SmartMixFeedback.adjustment(ordinarySkip),
                "an early deliberate skip carries stronger negative evidence than a normal skip");
        check(SmartMixFeedback.adjustment(new SmartMixFeedback.Stats(0, 0, 0, 3, 0L))
                        < SmartMixFeedback.adjustment(new SmartMixFeedback.Stats(0, 0, 0, 1, 0L)),
                "repeated early skips accumulate stronger confidence-weighted evidence");
        check(!SmartMixFeedback.isRejected(earlySkip)
                        && SmartMixFeedback.isRejected(new SmartMixFeedback.Stats(0, 0, 0, 2, 0L)),
                "one early skip is not enough to reject, while repeated early skips can be");
        check(SmartMixFeedback.confidence(new SmartMixFeedback.Stats(0, 0, 0, 2, 0L))
                        < SmartMixFeedback.confidence(new SmartMixFeedback.Stats(3, 0, 0)),
                "two early skips remain less certain than three independent outcomes");
        check(SmartMixFeedback.adjustment(new SmartMixFeedback.Stats(0, 0, 0))
                        == SmartMixFeedback.adjustment(new SmartMixFeedback.Stats(0, 0)),
                "legacy feedback records remain behaviorally compatible");
        long learningNow = 2_000_000_000_000L;
        long halfLife = SmartMixFeedback.DEFAULT_HALF_LIFE_MILLIS;
        SmartMixFeedback.Stats recentRejection = new SmartMixFeedback.Stats(6, 0, 0,
                learningNow - halfLife);
        check(SmartMixFeedback.isRejected(recentRejection, learningNow, halfLife),
                "recent repeated skips remain eligible for rejection");
        check(!SmartMixFeedback.isRejected(recentRejection,
                        learningNow + halfLife * 4L, halfLife),
                "old rejection evidence decays and eventually recovers");
        double recentPenalty = SmartMixFeedback.adjustment(recentRejection,
                learningNow, halfLife);
        double decayedPenalty = SmartMixFeedback.adjustment(recentRejection,
                learningNow + halfLife * 2L, halfLife);
        check(decayedPenalty > recentPenalty,
                "skip penalties weaken predictably over time");
        check(SmartMixFeedback.adjustment(new SmartMixFeedback.Stats(6, 0, 0,
                        learningNow - halfLife), learningNow, halfLife)
                        == SmartMixFeedback.adjustment(new SmartMixFeedback.Stats(6, 0, 0),
                        learningNow, halfLife) * 0.0 + recentPenalty,
                "time-aware feedback is deterministic at a fixed clock");
        Track decayTrack = new Track("decayTrack0001", "Wait", "M83", 220);
        Map<String, SmartMixFeedback.Stats> decayFeedback = new HashMap<>();
        decayFeedback.put(decayTrack.id, recentRejection);
        check(RecommendationRanker.rank(playing, Arrays.asList(decayTrack), null,
                        decayFeedback, learningNow + halfLife * 4L).size() == 1,
                "ranker allows a track back after stale rejection evidence decays");

        // Recording-variant safety: reject only explicit contradictory version labels.
        Track liveCut = new Track("liveCut000001", "Midnight City Live", "M83", 240);
        Track studioCut = new Track("studioCut00001", "Midnight City Studio Version", "M83", 240);
        Track slowedCut = new Track("slowedCut00001", "Midnight City Slowed + Reverb", "M83", 260);
        Track spedCut = new Track("spedCut000001", "Midnight City Sped Up", "M83", 180);
        Track instrumentalCut = new Track("instCut000001", "Midnight City Instrumental", "M83", 240);
        Track vocalCut = new Track("vocalCut00001", "Midnight City With Vocals", "M83", 240);
        List<Track> liveResults = RecommendationRanker.rank(liveCut,
                Arrays.asList(studioCut, slowedCut, liveCut), null);
        check(liveResults.size() == 1 && liveResults.get(0).id.equals("slowedCut00001"),
                "variant ranker rejects explicit live-versus-studio mismatch only");
        check(RecommendationRanker.rank(slowedCut, Collections.singletonList(spedCut), null).isEmpty(),
                "variant ranker rejects slowed-versus-sped-up mismatch");
        check(RecommendationRanker.rank(instrumentalCut,
                Collections.singletonList(vocalCut), null).isEmpty(),
                "variant ranker rejects instrumental-versus-vocal mismatch");
        check(RecordingVariant.of(playing).compatibleWith(RecordingVariant.of(
                        new Track("unknownVariant1", "Midnight City", "M83", 240))),
                "variant classifier treats unlabelled recordings as unknown, not conflicting");

        // Recording identity: collapse only high-confidence cross-upload duplicates.
        Track identityCurrent = new Track("identityCurrent1", "Midnight City", "M83", 240);
        Track identityWrapper = new Track("identityWrapper1", "Midnight City (Official Audio)", "M83 - Topic", 242);
        Track identityRemaster = new Track("identityRemaster1", "Midnight City Remastered", "M83", 240);
        Track identityLive = new Track("identityLive0001", "Midnight City Live", "M83", 240);
        Track identityCover = new Track("identityCover001", "Midnight City", "Cover Artist", 240);
        List<Track> identityRanked = RecommendationRanker.rank(identityCurrent,
                Arrays.asList(identityWrapper, identityRemaster, identityLive, identityCover), null);
        check(identityRanked.size() == 3
                        && identityRanked.get(0).id.equals("identityRemaster1")
                        && identityRanked.get(1).id.equals("identityLive0001"),
                "recording identity removes official-upload duplicates but preserves remaster, live and cover versions");
        Track duplicateUpload = new Track("identityDuplicate1", "Midnight City Official Video", "M83", 241);
        Track duplicateUploadTwo = new Track("identityDuplicate2", "Midnight City Audio", "M83 Topic", 243);
        List<Track> duplicateUploads = RecommendationRanker.rank(
                new Track("differentCurrent", "Outro", "M83", 240),
                Arrays.asList(duplicateUpload, duplicateUploadTwo), null);
        check(duplicateUploads.size() == 1 && duplicateUploads.get(0).id.equals("identityDuplicate1"),
                "recording identity deduplicates equivalent uploads within one discovery batch");
        check(!RecordingIdentity.sameRecording(
                        new Track("identityUnknownA", "Midnight City", "M83", 0),
                        new Track("identityUnknownB", "Midnight City Official Audio", "M83", 0)),
                "recording identity does not merge tracks when duration is unknown");
        check(!RecordingIdentity.sameRecording(
                        new Track("identityLongA", "Midnight City", "M83", 240),
                        new Track("identityLongB", "Midnight City Audio", "M83", 270)),
                "recording identity keeps materially different durations separate");
        check(!RecordingIdentity.sameRecording(
                        new Track("identityAlbumA", "Midnight City", "M83", 240,
                                -1, "", "", "Hurry Up, We're Dreaming"),
                        new Track("identityAlbumB", "Midnight City Official Audio", "M83", 241,
                                -1, "", "", "Different Album")),
                "recording identity rejects conflicting known album metadata");
        check(RecordingIdentity.sameRecording(
                        new Track("identityAlbumC", "Midnight City", "M83", 240,
                                -1, "", "", "Hurry Up, We're Dreaming"),
                        new Track("identityAlbumD", "Midnight City Official Audio", "M83 Topic", 241,
                                -1, "", "", "hurry up we're dreaming")),
                "recording identity normalizes matching album metadata");
        check(RecordingIdentity.sameRecording(
                        new Track("identityAlbumE", "Midnight City", "M83", 240,
                                -1, "", "", "Hurry Up, We're Dreaming"),
                        new Track("identityAlbumF", "Midnight City Official Audio", "M83", 241)),
                "missing album metadata remains unknown rather than conflicting");
        Track albumCopy = new Track("albumCopy01", "Track", "Artist", 180).withAlbumTitle("Album");
        check(albumCopy.albumTitle.equals("Album")
                        && new Track("albumCopy02", "Track", "Artist", 180).albumTitle.isEmpty(),
                "album enrichment creates an immutable metadata copy");
        RecordingVariant coverVariant = RecordingVariant.of(
                new Track("variantCover1", "Song Cover", "Artist", 200));
        RecordingVariant remixVariant = RecordingVariant.of(
                new Track("variantRemix1", "Song Remix", "Artist", 200));
        RecordingVariant remasterVariant = RecordingVariant.of(
                new Track("variantMaster1", "Song Remastered", "Artist", 200));
        RecordingVariant editVariant = RecordingVariant.of(
                new Track("variantEdit001", "Song Radio Edit", "Artist", 200));
        RecordingVariant extendedVariant = RecordingVariant.of(
                new Track("variantExt001", "Song Extended Mix", "Artist", 200));
        RecordingVariant demoVariant = RecordingVariant.of(
                new Track("variantDemo001", "Song Demo", "Artist", 200));
        check(coverVariant.isCover() && remixVariant.isRemix() && remasterVariant.isRemaster()
                        && editVariant.isEdited() && extendedVariant.isExtended() && demoVariant.isDemo(),
                "variant classifier exposes cover, remix, remaster, edit, extended and demo evidence");
        check(!editVariant.compatibleWith(extendedVariant),
                "variant classifier separates radio edits from extended mixes");
        check(!RecordingIdentity.sameRecording(
                        new Track("identityRemixA", "Song Remix", "Artist", 200),
                        new Track("identityRemixB", "Song", "Artist", 200)),
                "recording identity never merges an explicitly labelled remix with the base title");
        check(!RecordingIdentity.sameRecording(
                        new Track("identityEditA", "Song Radio Edit", "Artist", 200),
                        new Track("identityEditB", "Song Extended Mix", "Artist", 200)),
                "recording identity keeps radio edits and extended mixes separate");
        check(!RecordingIdentity.sameRecording(
                        new Track("identityCoverA", "Song Cover", "Cover Artist", 200),
                        new Track("identityCoverB", "Song", "Artist", 200)),
                "recording identity never merges an explicitly labelled cover with the original artist cut");
        check(RecordingVariant.of(new Track("variantUnknown1", "Song", "Artist", 200))
                        .compatibleWith(remixVariant),
                "unlabelled variant remains unknown instead of being assumed original");

        // Smart Mix planner: bounded additions, manual priority, diversity and stale pruning.
        String channelA = "UC1234567890123456789012";
        String channelB = "UC2234567890123456789012";
        Track mixA1 = new Track("mixArtistA001", "A one", "Artist A", 180, -1, "", channelA);
        Track mixA2 = new Track("mixArtistA002", "A two", "Artist A", 180, -1, "", channelA);
        Track mixA3 = new Track("mixArtistA003", "A three", "Artist A", 180, -1, "", channelA);
        Track mixB1 = new Track("mixArtistB001", "B one", "Artist B", 180, -1, "", channelB);
        Track manualMix = new Track("manualMix001", "Manual", "Artist M", 180);
        List<Track> planned = new ArrayList<>();
        int plannedCount = SmartMixPlanner.append(planned,
                Arrays.asList(mixA1, mixA2, mixA3, mixB1, manualMix, mixA1),
                playing, Collections.<String>emptyList(), Collections.singletonList(manualMix));
        check(plannedCount == 3 && planned.size() == 3,
                "Smart Mix planner adds only eligible unique candidates");
        check(!planned.contains(manualMix), "Smart Mix planner preserves manual queue priority");
        check(planned.contains(mixA1) && planned.contains(mixA2) && !planned.contains(mixA3),
                "Smart Mix planner caps known channel repetition");
        check(planned.contains(mixB1), "Smart Mix planner retains channel diversity");
        String channelC = "UC3234567890123456789012";
        String channelD = "UC4234567890123456789012";
        Track sameArtistThird = new Track("sameArtistThird", "A three alt", "Artist A", 180,
                -1, "", channelC);
        Track differentArtist = new Track("differentArtist1", "Fresh artist", "Artist C", 180,
                -1, "", channelD);
        List<Track> artistBalanced = new ArrayList<>();
        int artistBalancedCount = SmartMixPlanner.append(artistBalanced,
                Arrays.asList(mixA1, mixA2, sameArtistThird, differentArtist),
                playing, Collections.<String>emptyList(), null);
        int artistACount = 0;
        for (Track item : artistBalanced) if (item.artist.equals("Artist A")) artistACount++;
        check(artistBalancedCount == 3 && artistBalanced.contains(differentArtist)
                        && artistACount <= SmartMixPlanner.MAX_PER_ARTIST,
                "Smart Mix caps known artist repetition when alternative artists exist");

        List<Track> nextCandidates = new ArrayList<>(Arrays.asList(
                alreadyPlayed, playing, mixA1, mixB1, manualMix));
        Track nextMix = SmartMixPlanner.takeNext(nextCandidates, playing,
                Collections.singletonList("playedtrack01"), Collections.singletonList(manualMix));
        check(nextMix != null && nextMix.id.equals("mixArtistB001"),
                "Smart Mix chooses the first eligible different-channel candidate");
        check(nextCandidates.size() == 1 && nextCandidates.get(0).id.equals("mixArtistA001"),
                "Smart Mix removes stale and manually queued candidates");
        List<Track> artistNextCandidates = new ArrayList<>(Arrays.asList(mixA1,
                new Track("sameArtistNext", "Another A", "Artist A", 180), differentArtist));
        Track artistNext = SmartMixPlanner.takeNext(artistNextCandidates, mixA2,
                Collections.<String>emptyList(), null);
        check(artistNext != null && artistNext.id.equals(differentArtist.id),
                "Smart Mix prefers a different known artist at the playback handoff");

        List<Track> bounded = new ArrayList<>();
        List<Track> manyCandidates = new ArrayList<>();
        for (int i = 0; i < SmartMixPlanner.MAX_QUEUE_SIZE + 5; i++) {
            manyCandidates.add(new Track("mixBound" + i, "Track " + i, "Artist " + i, 100));
        }
        check(SmartMixPlanner.append(bounded, manyCandidates, null, null, null)
                        == SmartMixPlanner.MAX_QUEUE_SIZE,
                "Smart Mix planner enforces its queue bound");

        // SmartMixBrain is the single policy entry point used by playback paths.
        Map<String, SmartMixFeedback.Stats> brainFeedback = new HashMap<>();
        brainFeedback.put(mixA1.id, new SmartMixFeedback.Stats(2, 0));
        brainFeedback.put(mixB1.id, new SmartMixFeedback.Stats(0, 5));
        List<Track> brainRanked = SmartMixBrain.rank(playing,
                Arrays.asList(mixA1, mixB1), Collections.<String>emptyList(), brainFeedback);
        check(brainRanked.size() == 2 && brainRanked.get(0).id.equals(mixB1.id),
                "Smart Mix brain applies feedback consistently to ranked fallback candidates");
        List<Track> brainQueue = new ArrayList<>();
        check(SmartMixBrain.refill(brainQueue, Arrays.asList(mixA1, mixB1), playing,
                        Collections.<String>emptyList(), null, brainFeedback) == 2
                        && brainQueue.get(0).id.equals(mixB1.id),
                "Smart Mix brain applies the same feedback when refilling its queue");
        check(SmartMixBrain.takeNext(brainQueue, playing,
                        Collections.<String>emptyList(), null).id.equals(mixB1.id),
                "Smart Mix brain centralizes automatic queue consumption");


        // Rejection-aware Smart Mix: repeated skips suppress a track temporarily,
        // while enough positive outcomes restore its eligibility.
        SmartMixFeedback.Stats rejectedStats =
                new SmartMixFeedback.Stats(3, 0, 0);
        SmartMixFeedback.Stats restoredStats =
                new SmartMixFeedback.Stats(3, 1, 1);
        check(SmartMixFeedback.isRejected(rejectedStats),
                "three net repeated skips temporarily reject a track");
        check(!SmartMixFeedback.isRejected(new SmartMixFeedback.Stats(2, 0, 0)),
                "one or two skips never hard-suppress a track");
        check(!SmartMixFeedback.isRejected(restoredStats),
                "positive listening outcomes can restore a rejected track");

        Track rejectedTrack = new Track(
                "rejectedTrack01", "Rejected song", "Artist R", 180);
        Track acceptedTrack = new Track(
                "acceptedTrack01", "Accepted song", "Artist A", 180);
        Map<String, SmartMixFeedback.Stats> rejectionFeedback = new HashMap<>();
        rejectionFeedback.put(rejectedTrack.id, rejectedStats);
        List<Track> rejectionRanked = RecommendationRanker.rank(
                null, Arrays.asList(rejectedTrack, acceptedTrack),
                Collections.<String>emptyList(), rejectionFeedback);
        check(rejectionRanked.size() == 1
                        && rejectionRanked.get(0).id.equals(acceptedTrack.id),
                "ranker suppresses repeatedly rejected recommendations");

        List<Track> rejectionQueue = new ArrayList<>(
                Arrays.asList(rejectedTrack, acceptedTrack));
        Track rejectionNext = SmartMixBrain.takeNext(
                rejectionQueue, null, Collections.<String>emptyList(),
                null, rejectionFeedback);
        check(rejectionNext != null && rejectionNext.id.equals(acceptedTrack.id),
                "queue handoff prunes rejected tracks before playback");
        check(rejectionQueue.isEmpty(),
                "queue handoff removes rejected and selected entries");

        long queueNow = 2_100_000_000_000L;
        SmartMixFeedback.Stats staleQueueRejection = new SmartMixFeedback.Stats(6, 0, 0,
                queueNow - SmartMixFeedback.DEFAULT_HALF_LIFE_MILLIS * 5L);
        List<Track> recoveredQueue = new ArrayList<>(Collections.singletonList(rejectedTrack));
        Track recoveredNext = SmartMixPlanner.takeNext(recoveredQueue, null,
                Collections.<String>emptyList(), null,
                Collections.singletonMap(rejectedTrack.id, staleQueueRejection), queueNow);
        check(recoveredNext != null && recoveredNext.id.equals(rejectedTrack.id),
                "automatic queue handoff allows tracks back after feedback decays");

        List<Track> restoredQueue = new ArrayList<>(
                Collections.singletonList(rejectedTrack));
        Track restoredNext = SmartMixBrain.takeNext(
                restoredQueue, null, Collections.<String>emptyList(),
                null, Collections.singletonMap(rejectedTrack.id, restoredStats));
        check(restoredNext != null && restoredNext.id.equals(rejectedTrack.id),
                "restored positive feedback makes a track eligible again");

        List<Track> preparationQueue = new ArrayList<>(
                Arrays.asList(rejectedTrack, acceptedTrack));
        Track preparedNext = SmartMixBrain.peekNext(
                preparationQueue, null, Collections.<String>emptyList(),
                null, rejectionFeedback);
        check(preparedNext != null && preparedNext.id.equals(acceptedTrack.id),
                "advance preparation skips tracks rejected by current feedback");
        check(preparationQueue.size() == 2
                        && preparationQueue.get(0).id.equals(rejectedTrack.id)
                        && preparationQueue.get(1).id.equals(acceptedTrack.id),
                "advance preparation peeks without consuming or reordering the queue");

        // Completion callbacks may be delivered repeatedly; claim each item once.
        PlaybackCompletionGuard completionGuard = new PlaybackCompletionGuard();
        check(completionGuard.claim("completedTrack01"),
                "completion guard claims the first ended media item");
        check(!completionGuard.claim("completedTrack01"),
                "completion guard rejects a duplicate completion callback");
        check(completionGuard.claim("completedTrack02"),
                "completion guard accepts a different media item");
        completionGuard.reset();
        check(completionGuard.claim("completedTrack02"),
                "completion guard resets on a new media transition");
        check(!completionGuard.claim(null) && !completionGuard.claim(" "),
                "completion guard rejects empty media identities");
        // Playback recovery policy: identity-bound, bounded retry budgets.
        PlaybackRecoveryPolicy recoveryPolicy = new PlaybackRecoveryPolicy();
        check(recoveryPolicy.adopt("recovery-track-01", 101L),
                "recovery policy adopts its first playback identity");
        long recoveryGeneration = recoveryPolicy.generation();
        check(recoveryPolicy.isCurrent("recovery-track-01", recoveryGeneration, 101L),
                "recovery policy accepts the active media, generation and token");
        check(!recoveryPolicy.isCurrent("recovery-track-02", recoveryGeneration, 101L)
                        && !recoveryPolicy.isCurrent("recovery-track-01",
                        recoveryGeneration + 1L, 101L)
                        && !recoveryPolicy.isCurrent("recovery-track-01",
                        recoveryGeneration, 102L),
                "recovery policy rejects stale media, generation and token identities");
        check(recoveryPolicy.mayRecover(true)
                        && !recoveryPolicy.mayRecover(false),
                "recovery policy blocks retries while playback is paused");
        check(recoveryPolicy.claimTransientRetry()
                        && !recoveryPolicy.claimTransientRetry(),
                "recovery policy allows only one transient retry per identity");
        check(recoveryPolicy.claimExpiredRefresh()
                        && !recoveryPolicy.claimExpiredRefresh(),
                "recovery policy allows only one expired-stream refresh per identity");
        check(!recoveryPolicy.adopt("recovery-track-01", 101L)
                        && recoveryPolicy.generation() == recoveryGeneration,
                "re-adopting the same recovery identity preserves its generation");
        check(!recoveryPolicy.claimTransientRetry()
                        && !recoveryPolicy.claimExpiredRefresh(),
                "re-adopting the same identity preserves exhausted retry budgets");
        check(recoveryPolicy.adopt("recovery-track-01", 102L),
                "a new playback token creates a new recovery identity");
        long nextRecoveryGeneration = recoveryPolicy.generation();
        check(nextRecoveryGeneration != recoveryGeneration
                        && recoveryPolicy.isCurrent("recovery-track-01",
                        nextRecoveryGeneration, 102L),
                "new recovery identity advances generation and becomes current");
        check(recoveryPolicy.claimTransientRetry()
                        && recoveryPolicy.claimExpiredRefresh(),
                "new recovery identity receives fresh bounded retry budgets");
        recoveryPolicy.invalidate();
        check(!recoveryPolicy.isCurrent("recovery-track-01",
                        nextRecoveryGeneration, 102L),
                "recovery invalidation rejects outstanding asynchronous work");

        // Queue consumption is committed by identity after successful playback.
        List<String> transactionalQueue = new ArrayList<>();
        String queuedFirst = new String("duplicate-track");
        String queuedSecond = new String("duplicate-track");
        transactionalQueue.add(queuedFirst);
        transactionalQueue.add(queuedSecond);
        Collections.swap(transactionalQueue, 0, 1);
        check(QueueSelection.commit(transactionalQueue, queuedSecond)
                        && transactionalQueue.size() == 1
                        && transactionalQueue.get(0) == queuedFirst,
                "queue commit removes the exact selected entry after reordering");
        check(!QueueSelection.commit(transactionalQueue, new String("duplicate-track"))
                        && transactionalQueue.size() == 1,
                "queue commit preserves equal but distinct entries");
        check(!QueueSelection.commit(transactionalQueue, queuedSecond)
                        && transactionalQueue.size() == 1,
                "queue commit preserves entries already removed before completion");


        // Playback-confirmed queue transactions.
        PlaybackQueueTransaction<String> playbackTransaction =
                new PlaybackQueueTransaction<>();
        String transactionTrack = new String("queued-track");
        playbackTransaction.begin(transactionTrack, "media-123", 41, false);
        check(playbackTransaction.isPending(),
                "queue transaction remains pending before playback confirmation");
        check(playbackTransaction.confirm(false, 41, "media-123") == null
                        && playbackTransaction.isPending(),
                "paused or merely prepared media cannot commit a queue transaction");
        check(playbackTransaction.confirm(true, 41, "other-media") == null
                        && playbackTransaction.isPending(),
                "a different media item cannot commit a pending queue transaction");
        check(playbackTransaction.confirm(true, 40, "media-123") == null
                        && playbackTransaction.isPending(),
                "a stale playback request cannot commit a newer transaction");
        PlaybackQueueTransaction.Confirmation<String> transactionConfirmation =
                playbackTransaction.confirm(true, 41, "media-123");
        check(transactionConfirmation != null
                        && transactionConfirmation.selected == transactionTrack
                        && !transactionConfirmation.automatic
                        && !playbackTransaction.isPending(),
                "matching actual playback confirms the exact manual queue transaction once");
        check(playbackTransaction.confirm(true, 41, "media-123") == null,
                "a confirmed queue transaction cannot be committed twice");
        playbackTransaction.begin("automatic-track", "media-456", 42, true);
        PlaybackQueueTransaction.Confirmation<String> automaticConfirmation =
                playbackTransaction.confirm(true, 42, "media-456");
        check(automaticConfirmation != null && automaticConfirmation.automatic,
                "automatic queue transaction preserves its automatic-selection flag");
        playbackTransaction.begin("cancelled-track", "media-789", 43, false);
        playbackTransaction.cancel();
        check(!playbackTransaction.isPending()
                        && playbackTransaction.confirm(true, 43, "media-789") == null,
                "cancelled or superseded queue transaction cannot later commit");

        // Smart discovery coordinator: one in-flight request, bounded attempts,
        // stale-result rejection, per-session deduplication and bounded output.
        SmartDiscoveryCoordinator discovery = new SmartDiscoveryCoordinator();
        SmartDiscoveryCoordinator.Request discoveryOne = discovery.begin();
        check(discoveryOne != null && discoveryOne.attempt == 1 && discovery.inFlight(),
                "discovery coordinator starts the first request");
        check(discovery.begin() == null,
                "discovery coordinator rejects overlapping requests");
        List<Track> discoveryBatch = Arrays.asList(
                new Track("discoveryA0001", "A", "Artist", 100),
                new Track("discoveryA0001", "A duplicate", "Artist", 100),
                null,
                new Track("", "Invalid", "Artist", 100),
                new Track("discoveryB0001", "B", "Artist", 100));
        List<Track> acceptedDiscovery = discovery.complete(discoveryOne, discoveryBatch, 10);
        check(acceptedDiscovery.size() == 2
                        && acceptedDiscovery.get(0).id.equals("discoveryA0001")
                        && acceptedDiscovery.get(1).id.equals("discoveryB0001"),
                "discovery coordinator filters invalid and duplicate IDs in stable order");
        check(discovery.rememberedCandidateCount() == 2 && !discovery.inFlight(),
                "discovery coordinator remembers accepted IDs and releases request slot");
        SmartDiscoveryCoordinator.Request discoveryTwo = discovery.begin();
        check(discoveryTwo != null && discoveryTwo.attempt == 2,
                "discovery coordinator permits the configured retry");
        check(discovery.complete(discoveryTwo, Arrays.asList(
                        new Track("discoveryA0001", "Repeated", "Artist", 100),
                        new Track("discoveryC0001", "C", "Artist", 100)), 1).size() == 1,
                "discovery coordinator deduplicates across attempts and enforces result limit");
        check(discovery.begin() == null,
                "discovery coordinator enforces its retry budget");
        discovery.reset();
        check(discovery.attempts() == 0 && discovery.rememberedCandidateCount() == 0,
                "discovery reset clears attempt and candidate state");
        SmartDiscoveryCoordinator.Request staleDiscovery = discovery.begin();
        discovery.reset();
        check(!discovery.isCurrent(staleDiscovery)
                        && discovery.complete(staleDiscovery, discoveryBatch).isEmpty()
                        && !discovery.fail(staleDiscovery),
                "discovery coordinator rejects late completion after cancellation");
        SmartDiscoveryCoordinator.Request failedDiscovery = discovery.begin();
        check(discovery.fail(failedDiscovery) && !discovery.inFlight()
                        && discovery.attempts() == 1,
                "discovery failure releases the slot without resetting retry accounting");

        // V24: intent adaptation is confidence-gated, time-decayed and suggestion-only.
        java.util.Map<SmartMixIntent, SmartMixIntentAdvisor.Stats> intentOutcomes =
                new java.util.EnumMap<>(SmartMixIntent.class);
        long intentNow = 200L * 24L * 60L * 60L * 1000L;
        intentOutcomes.put(SmartMixIntent.SIMILAR_TRACKS,
                new SmartMixIntentAdvisor.Stats(2, 4, intentNow));
        intentOutcomes.put(SmartMixIntent.MORE_FROM_ARTIST,
                new SmartMixIntentAdvisor.Stats(6, 0, intentNow));
        check(SmartMixIntentAdvisor.suggest(SmartMixIntent.SIMILAR_TRACKS,
                        intentOutcomes, intentNow) != null
                        && SmartMixIntentAdvisor.suggest(SmartMixIntent.SIMILAR_TRACKS,
                        intentOutcomes, intentNow).intent == SmartMixIntent.MORE_FROM_ARTIST,
                "intent advisor suggests a clearly better supported direction");
        check(SmartMixIntentAdvisor.suggest(SmartMixIntent.MORE_FROM_ARTIST,
                        intentOutcomes, intentNow) == null,
                "intent advisor never suggests replacing the listener's stronger selection");
        intentOutcomes.put(SmartMixIntent.DISCOVER_ARTISTS,
                new SmartMixIntentAdvisor.Stats(4, 0, intentNow));
        check(SmartMixIntentAdvisor.suggest(SmartMixIntent.SIMILAR_TRACKS,
                        intentOutcomes, intentNow) != null,
                "intent advisor handles competing alternatives deterministically");
        intentOutcomes.remove(SmartMixIntent.DISCOVER_ARTISTS);
        intentOutcomes.put(SmartMixIntent.MORE_FROM_ARTIST,
                new SmartMixIntentAdvisor.Stats(1, 0, intentNow));
        check(SmartMixIntentAdvisor.suggest(SmartMixIntent.SIMILAR_TRACKS,
                        intentOutcomes, intentNow) == null,
                "sparse intent outcomes cannot trigger a suggestion");
        intentOutcomes.remove(SmartMixIntent.DISCOVER_ARTISTS);
        intentOutcomes.put(SmartMixIntent.MORE_FROM_ARTIST,
                new SmartMixIntentAdvisor.Stats(6, 0, intentNow - 120L * 24L * 60L * 60L * 1000L));
        check(SmartMixIntentAdvisor.suggest(SmartMixIntent.SIMILAR_TRACKS,
                        intentOutcomes, intentNow) == null,
                "old intent evidence decays before it can steer suggestions");
        check(SmartMixIntentAdvisor.score(null, intentNow) == 0.5
                        && SmartMixIntentAdvisor.confidence(null, intentNow) == 0.0,
                "intent advisor starts neutral with no stored outcomes");

        // V17: SmartMixSession owns bounded lifecycle state and delegates queue policy.
        SmartMixSession session = new SmartMixSession();
        session.restore(true, Arrays.asList("sessionOld", "sessionCurrent"),
                Arrays.asList(mixA1, mixB1), Arrays.asList(mixA2, mixA3));
        check(session.isActive() && session.playedIds().size() == 2
                        && session.playedIds().get(0).equals("sessionOld")
                        && session.relatedTracks().size() == 2 && session.queue().size() == 2,
                "Smart Mix session restores independent state in persisted order");
        session.setIntent(SmartMixIntent.DISCOVER_ARTISTS);
        check(session.intent() == SmartMixIntent.DISCOVER_ARTISTS,
                "Smart Mix session retains the explicit discovery intent");
        session.rememberPlayed("sessionOld");
        check(session.playedIds().get(0).equals("sessionOld")
                        && session.playedIds().size() == 2,
                "Smart Mix session moves repeated history IDs to the front");
        check(session.peekNext(playing, null, null) != null && session.queue().size() == 2,
                "Smart Mix session preparation peek does not consume queue");
        Track sessionNext = session.takeNext(playing, null, null);
        check(sessionNext != null && session.queue().size() == 1,
                "Smart Mix session handoff consumes one eligible item");
        check(session.intent() == SmartMixIntent.DISCOVER_ARTISTS,
                "automatic queue handoff preserves the selected discovery intent");
        int relatedBefore = session.relatedTracks().size();
        check(session.appendRelated(Arrays.asList(mixA1, mixA2)) == 1
                        && session.relatedTracks().size() == relatedBefore + 1
                        && session.appendRelated(Arrays.asList(mixA2)) == 0,
                "Smart Mix session related aggregation deduplicates IDs");
        session.setActive(false);
        check(!session.isActive() && session.queue().isEmpty()
                        && session.relatedTracks().isEmpty()
                        && session.playedIds().contains("sessionOld"),
                "Leaving Smart Mix clears recommendations but retains recent history");
        session.setActive(true);
        check(session.isActive(), "Smart Mix session can be reactivated");

        // V25: asynchronous discovery tokens are bound to one playback/session context.
        SmartMixLifecycle lifecycle = new SmartMixLifecycle();
        SmartMixLifecycle.Token lifecycleToken = lifecycle.begin(
                41, "lifecycleTrack", SmartMixIntent.SIMILAR_TRACKS);
        check(lifecycle.isCurrent(lifecycleToken, 41, "lifecycleTrack",
                        SmartMixIntent.SIMILAR_TRACKS, true, true),
                "Smart Mix lifecycle accepts the original active playback context");
        check(!lifecycle.isCurrent(lifecycleToken, 42, "lifecycleTrack",
                        SmartMixIntent.SIMILAR_TRACKS, true, true),
                "Smart Mix lifecycle rejects results from an older playback request");
        check(!lifecycle.isCurrent(lifecycleToken, 41, "differentTrack",
                        SmartMixIntent.SIMILAR_TRACKS, true, true),
                "Smart Mix lifecycle rejects results for a different source track");
        check(!lifecycle.isCurrent(lifecycleToken, 41, "lifecycleTrack",
                        SmartMixIntent.MORE_FROM_ARTIST, true, true),
                "Smart Mix lifecycle rejects results after an explicit intent change");
        check(!lifecycle.isCurrent(lifecycleToken, 41, "lifecycleTrack",
                        SmartMixIntent.SIMILAR_TRACKS, false, true),
                "Smart Mix lifecycle rejects results after the session ends");
        check(!lifecycle.isCurrent(lifecycleToken, 41, "lifecycleTrack",
                        SmartMixIntent.SIMILAR_TRACKS, true, false),
                "Smart Mix lifecycle rejects results when Smart Music Autoplay is disabled");
        lifecycle.invalidate();
        check(!lifecycle.isCurrent(lifecycleToken, 41, "lifecycleTrack",
                        SmartMixIntent.SIMILAR_TRACKS, true, true),
                "Smart Mix lifecycle invalidation cancels outstanding discovery tokens");
        SmartMixLifecycle.Token nextLifecycleToken = lifecycle.begin(
                43, "nextTrack", SmartMixIntent.DISCOVER_ARTISTS);
        check(lifecycle.isCurrent(nextLifecycleToken, 43, "nextTrack",
                        SmartMixIntent.DISCOVER_ARTISTS, true, true),
                "Smart Mix lifecycle starts cleanly after invalidation");

        System.out.println("PASS " + checks + " checks" + (url != null ? " (with live Setu bridge)" : ""));
    }
}
