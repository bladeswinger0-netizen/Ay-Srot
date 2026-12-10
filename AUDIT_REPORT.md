# AY+ Srot source audit — first pass

## Input snapshot

- Supplied archive: `ay-srot-player-repair (2).zip`
- Archive integrity: ZIP test passed
- Archive entries: 142 (95 files)
- Source modules present: `app/`, `core/`, `dhara/`, `setu/`
- The archive does not contain `.git` metadata. Its `DEVELOPMENT_STATUS.md` identifies `f5271af` as the latest previously CI-verified commit; this cannot be independently verified from the archive alone.

## Baseline verification

`bash test.sh` passed in an isolated extraction:

- Licensing audit: 64 first-party source files checked
- Python bridge: 20 tests passed
- Java core / local Setu bridge: 244 checks passed

Android Gradle build and physical-device testing were not run in this environment. No Android SDK or Gradle executable was configured.

## Architecture observations

- `app/`: native Android application, `MainActivity`, `PlaybackService`, local `Library`, stream construction and token storage.
- `core/`: dependency-light Java backend routing, request hedging, circuit breaker, cache, identity validation, metadata and ranking.
- `dhara/`: in-process NewPipeExtractor adapter.
- `setu/`: optional authenticated Python / yt-dlp service and web application.
- Media3 1.11.1 is the Android playback foundation; NewPipeExtractor v0.27.1 is pinned in the Dhara module.
- The UI and playback orchestration are still concentrated in a nearly 2,000-line `MainActivity.java`.

## Confirmed Smart Mix limitations in the supplied source

- The active `musicSession` flag was an Activity field only and was not restored when the Activity reconnected to an existing MediaSession.
- The browsable `related` candidates and upcoming `smartQueue` were held only in Activity memory.
- Recent music IDs and the explicit manual queue were persisted separately.
- The existing ranker uses title/artist token overlap and a small same-channel penalty; it does not yet infer recording identity, genre, tempo, mood or audio similarity.
- Smart Mix discovery is search-query based; the source does not show a dedicated Mix-session domain model or a persisted Mix cursor.

## First upgrade applied

- Persist the music-session flag.
- Persist related Mix candidates and upcoming Smart Mix queue separately from the manual queue.
- Restore them when the Activity reconnects to an existing playback session.
- Clear Smart Mix state on explicit player close and when starting non-music playback.
- Keep existing local storage limits and default-on Smart Music Autoplay preference.

## Second upgrade applied: deterministic Smart Mix queue policy

- Added `core/SmartMixPlanner` as a pure Java policy component.
- Candidate insertion now ranks and filters candidates against current playback, played IDs, the manual queue and existing Smart Mix entries.
- The automatic queue is bounded to 20 tracks and limits known channels to two entries each.
- Next-item selection prunes stale, played, current and manually queued entries, preferring the first eligible candidate from a different known channel while preserving stable order.
- Android `MainActivity` now delegates automatic queue filling and next-item selection to this core component.
- Manual queue selection persists any corresponding Smart Mix duplicate removal.
- Added tests covering manual priority, channel diversity, stale-entry pruning, duplicate handling and queue bounds.

## Third upgrade applied: exactly-once completion guard

- Added `core/PlaybackCompletionGuard`, a synchronized, dependency-free guard that claims one completion transition per non-empty media ID.
- Media3 `STATE_ENDED` handling now advances only when the guard claims the current track ID.
- The guard resets on Media3 media-item transitions so a subsequent playback item can advance normally.
- Added deterministic tests for repeated callbacks, different IDs, reset behaviour and invalid IDs.

## Next audit targets

1. Extract the remaining Mix session lifecycle and discovery state into pure, independently tested components.
2. Add an exactly-once playback-completion transition guard and tests.
3. Add recording identity / alternate-version classification without collapsing legitimate remixes, covers or live versions.
4. Review playback service lifecycle, media-session commands and stream synchronization on device.
5. Audit network and extractor failure paths, privacy and diagnostics.
6. Evaluate crossfade, gapless transitions, loudness normalization, lyrics and Android integrations against actual source compatibility and licence terms.

## Guardrails

- This project remains streaming-first; no Cobalt and no download feature is introduced.
- Smart Music Autoplay remains separate from ordinary video autoplay and enabled by default.
- Morphe is an engineering reference, not a code or UI template. Any third-party code reuse requires explicit licence and attribution review.
- Do not merge this work into `main` without the user's explicit approval.
