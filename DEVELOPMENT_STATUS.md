# AY+ Srot development status

## Current source baseline

- Branch: `player-repair`
- Audited base commit: `9fe61c4` — `Preserve playback positions when duration is unknown`
- Current pass: consolidated playback, Setu protocol and Smart Mix reliability fixes.
- Product scope remains streaming-first: no downloads and no Cobalt integration.

## Architecture

- `app/`: Android application, Media3 playback service, UI, local library and token vault.
- `core/`: dependency-free Java engine, routing/cache policies, Smart Mix and playback policies.
- `dhara/`: NewPipeExtractor integration.
- `setu/`: optional authenticated loopback Python/yt-dlp service and web UI.

## Verified in the consolidated patch workspace

- `git diff --check` passed.
- Full `bash test.sh`: **PASS 398 checks with the live Setu bridge**.
- Standalone core Java compilation with `javac --release 11 -Xlint:all` passed; standalone CoreTest passed 381 checks.
- Setu Python tests: 20 passed.
- Licensing audit: 87 first-party source files passed.
- The patch applied cleanly to a fresh extraction of the supplied archive.

These checks validate the source-level patch. They do **not** establish Android APK build success, release lint success or physical-device behaviour.

## Required final gates

1. Apply the single consolidated patch to the clean `player-repair` worktree.
2. Run `git diff --check` and `bash test.sh` in Termux.
3. Push the intended files once and require both GitHub Actions jobs to pass, including Android debug/release assembly and `lintRelease`.
4. Complete the device checklist in `KNOWN_ISSUES.md` when a device is available.

The repository owner has no ADB/emulator workflow available; CI is the build authority, while runtime behaviour remains explicitly unverified until tested on hardware.

## Product invariants

- Smart Music Autoplay defaults to on and remains separate from ordinary video autoplay.
- Manual queue has priority over Smart Mix candidates.
- Playback recovery is bounded and stale recovery requests are rejected.
- Unknown playback duration must not erase a saved resume position.
- Listening feedback and Mix state remain local to the device.
- CI release APKs remain unsigned; signing is only needed when preparing a distributable release.
