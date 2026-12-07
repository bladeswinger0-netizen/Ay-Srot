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
