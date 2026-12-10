# Development status

## Current milestone

AY+ Srot player repair and R7 reliability work are implemented on the `player-repair` branch.

The latest previously CI-verified application commit is `f5271af` — highest available video quality is the Android default.

## Verification

- GitHub Actions previously passed the Android debug build and project test workflow at `f5271af`.
- The project includes bounded backend and UI executors, playback recovery, persisted queue state, engine lifecycle leases, bounded/deduplicated pagination, cache invalidation protection, and bounded diagnostics.
- Setu's Python test suite and licensing checks have been run during development.
- This release-readiness change adds release APK compilation and blocking release lint to CI. Its result remains pending until the workflow for this commit completes.

## Not yet verified

- Full physical-device regression testing of all playback, lifecycle, quality, captions, queue, and channel features.
- Private release signing and installation of a signed release build.
- Live source availability, which varies by provider, region, and time.

The local Termux Java/Gradle environment has a known JDK native ProtoLogNative abort. Do not treat that local runtime failure as an Android source compilation result. GitHub Actions is the build-validation environment for this project.

## Source-grounded upgrade batch

The supplied source ZIP has passed `bash test.sh` in an isolated workspace: licensing checks (64 first-party source files), 20 Python bridge tests, and 244 Java/core bridge checks. The first batch persists the active music-session flag, related candidates, and upcoming Smart Mix queue so Activity recreation can restore music separately from video autoplay. The second batch extracts deterministic queue policy into `core/SmartMixPlanner`, including candidate filtering, manual-queue priority, channel diversity, stale-entry pruning and bounded queue filling. A third batch adds `PlaybackCompletionGuard` so duplicate Media3 completion callbacks cannot advance the automatic queue more than once for the same media item.

These batches have not yet been validated by Android Gradle compilation or physical-device testing in the isolated workspace. Run the repository CI workflow before treating the modified Android source as build-verified.


## Smart Mix recording-variant batch

The next isolated source batch adds `RecordingVariant`, a conservative title-label classifier. It recognizes live/studio, slowed/sped-up, instrumental/vocal, cover, remix, acoustic, karaoke, 8D and lo-fi labels. The ranker rejects only explicit contradictions for the three mutually exclusive pairs currently considered safe; absent labels remain unknown and are not treated as proof of a mismatch. This is a recommendation filter, not a canonical recording-ID resolver. Offline verification: 65 licensing checks, 20 Python bridge tests, and 248 Java/core bridge checks passed. Android Gradle compilation and physical-device playback validation remain pending.

## Smart Mix discovery lifecycle batch

The v7 increment adds `SmartDiscoveryCoordinator` in the dependency-free core module. It owns request tokens/generations, one-in-flight enforcement, bounded retry accounting, session reset/cancellation and bounded per-session candidate deduplication. `MainActivity` continues to own Android executors, source searches, main-thread delivery and playback-request checks, but now delegates discovery lifecycle state to the coordinator. Regression tests cover overlap, deduplication, bounds, retries, failed submission and stale completion after cancellation. Offline validation on this supplied v6 snapshot: licensing checks (69 first-party source files), 20 Python bridge tests, and 271 Java/core checks with the local Setu bridge passed. Android Gradle compilation and physical-device playback validation remain pending. This ZIP is an incremental source snapshot and is not reconciled against the latest GitHub branch.

## Smart Mix discovery quality batch

The v8 increment adds `SmartDiscoveryQualityRanker`, which combines independent query result batches using the existing query relevance ranker, bounded cross-probe corroboration, metadata completeness, stable ordering, and a known-channel cap. It intentionally avoids popularity as a relevance proxy. Integration also fixes an issue in the previous discovery loop: a single global `seen` set prevented repeated results across independent probes from contributing corroboration evidence. The v8 source workspace passed licensing checks (70 first-party source files), 20 Python bridge tests, and 276 Java/core checks with the local Setu bridge. Android Gradle compilation and physical-device testing remain pending. This archive is based on the supplied v7 ZIP and is not reconciled against the latest GitHub branch.

## Smart Mix recommendation intelligence v9

The v9 increment tightens discovery confidence so only distinct normalized query strings count as independent corroboration, and repeated candidate metadata no longer inflates confidence. The automatic queue now caps known artists at two entries (in addition to the existing two-per-channel cap), while unknown/placeholder artist values remain uncapped. Next-item selection prefers a different known artist and channel when possible, then degrades gracefully to either signal. The v9 source workspace passed licensing checks (70 first-party source files), 20 Python bridge tests, and 279 Java/core checks with the local Setu bridge. Android Gradle compilation and physical-device testing remain pending. This archive is based on the supplied v8 ZIP and is not reconciled against the latest GitHub branch.
