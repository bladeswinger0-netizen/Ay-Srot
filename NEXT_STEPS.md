# Next steps

1. Push the `player-repair` release-readiness commit and confirm both CI jobs pass, including `:app:assembleRelease` and `:app:lintRelease`.
2. If lint fails, download the `ay-srot-release-lint` artifact, inspect the reported findings, and fix confirmed issues before treating the release gate as clear.
3. Install the CI debug APK on a physical device and complete the current checklist in `KNOWN_ISSUES.md`.
4. When preparing an actual distributable release, sign the release APK with a privately managed keystore. Never commit the keystore or passwords.
5. Increment `versionCode` and update `versionName` for each subsequent public release.

Do not merge this branch into `main` without explicit approval.

6. Validate the Smart Mix session recovery change through GitHub Actions and physical Activity recreation while music is playing. Confirm the Mix list and upcoming queue restore, manual queue priority remains unchanged, and video autoplay remains independent.
7. Extract the remaining Mix session lifecycle and playback feedback state from `MainActivity` into independently testable components.
8. Expand recording identity using source metadata where available (artist/channel/album/duration), keeping title-only labels as weak evidence and never merging covers, remixes, live cuts or edits into one recording identity.
9. Add discovery-source quality signals and controlled exploration so Smart Mix can balance relevance, freshness, channel diversity and user skips without overfitting title tokens.
10. Add explicit skip/complete feedback signals with bounded local persistence and privacy-conscious retention; do not infer dislike from a single skip.
11. Validate Smart Mix discovery cancellation and refill on-device: switch tracks while a search is running, disable Smart Music Autoplay during a refill, close the player during discovery, and verify no stale results repopulate the queue.
12. Reconcile this v7 source snapshot with the latest `player-repair` branch before applying or pushing it; then run GitHub Actions Android debug/release builds and lint.

## Next after Smart Mix Discovery Quality v8

- Reconcile this incremental snapshot against the latest `player-repair` branch before applying or pushing.
- Run GitHub Actions for Android debug/release compilation and lint.
- On-device validate music session restoration, Smart Mix refill, manual queue precedence, and stale discovery cancellation.
- Consider provider-specific query quality only after collecting explicit, bounded local diagnostics; do not silently treat popularity as relevance.

## Next after Smart Mix Recommendation Intelligence v9

- Reconcile this v9 increment with the latest `player-repair` branch before applying or pushing it.
- Run GitHub Actions Android debug/release compilation and lint; resolve all failures before treating the batch as build-verified.
- On-device validate artist/channel diversity, manual queue priority, Smart Music Autoplay default-on behaviour, and the separate video autoplay setting.
- Evaluate freshness using reliable upload-date metadata only when available; do not let unknown dates or view counts distort musical relevance.
- Investigate crossfade/gapless feasibility as a separate Media3 playback-engine change with explicit audio-focus, seek, pause, route-change and failure tests.


## Next after Smart Mix Discovery Evidence and Exploration v19

- Reconcile this complete V19 source archive against the latest `player-repair` commit before importing; do not overwrite unrelated app or user changes.
- Run `git diff --check`, `bash test.sh`, and GitHub Actions Android debug/release builds plus release lint.
- On-device validate that exploration cadence is not disruptive, strong precise matches remain prominent, manual queue priority is unchanged, and stale discovery cancellation still works.
- Collect only bounded, local aggregate diagnostics if needed; do not persist raw search histories or use view counts as relevance.
- Tune exploration cadence only from explicit listening feedback and measured queue outcomes, not popularity.

## Next after Smart Mix Adaptive Feedback Decay v20

- Verify V20 offline tests and GitHub Actions Android debug/release builds plus release lint.
- On-device validate that recent repeated skips still lower a track, older evidence recovers naturally, likes/completions remain positive, and manual queue priority is unchanged.
- Consider artist/genre-level learning only after the app has reliable structured genre metadata; do not infer genre from title tokens or persist raw search history.


## Next after Smart Mix Intent-aware Feedback v21

- Verify offline tests and GitHub Actions Android debug/release builds plus release lint.
- On-device validate early skips, mid-track skips, late skips, natural completion, and unknown-duration tracks.
- Confirm legacy V20 feedback loads unchanged, local feedback remains capped at 100 IDs, and 30-day decay still permits recovery.
- Do not infer genre from title/channel text or use popularity/view counts as musical relevance.


## Next after Smart Mix explicit intent continuity V23

- Run `git diff --check`, `bash test.sh`, and GitHub Actions Android debug/release builds plus release lint.
- On-device verify each explicit intent mode, Activity restoration, intent changes during an in-flight refill, and automatic queue transitions; device testing remains outstanding.
- Confirm changing intent clears only automatic Mix recommendations, leaves the manual queue untouched, and does not alter normal video autoplay.
- Keep intent explicit and locally persisted; do not infer mood, focus or genre, and do not use popularity/view counts as musical relevance.
- Keep feedback local, bounded, confidence-damped and time-decayed; never upload raw listening history.


## Next after Smart Mix adaptive intent intelligence V24

- Verify local tests and GitHub Actions Android debug/release builds plus release lint.
- On-device validate that only automatic Smart Mix picks train intent outcomes; manual queue picks and ordinary playback do not.
- Confirm suggestions require multiple recent outcomes, decay over time, and never change the listener-selected intent without an explicit choice.
- Confirm the only persisted intent-learning data is three bounded aggregate counters and timestamps; no raw track history or search queries.


## Next after Smart Mix Lifecycle Intelligence V25

- Run `git diff --check`, `bash test.sh`, and GitHub Actions Android debug/release builds plus release lint.
- On-device validate Activity recreation during playback, stale discovery after track/intent/session changes, disabled Smart Music Autoplay during refill, and manual queue precedence.
- Confirm ordinary video autoplay remains independent and V24 intent learning still stores only bounded local aggregates.
- Do not claim physical-device validation until tested on hardware; preserve the existing no-raw-history and no-popularity-relevance constraints.


## Next after Smart Mix Recording Intelligence V26

- Run `git diff --check`, `bash test.sh`, and GitHub Actions Android debug/release builds plus release lint.
- On-device validate album metadata restoration, duplicate cross-upload filtering, cover/remix/live/remaster/edit preservation, and unknown-metadata fallback.
- Confirm existing library records without `albumTitle` load unchanged and new album metadata remains local.
- Do not infer albums or genres from title/channel/query text; do not use view counts or popularity as musical relevance.
- Preserve V25 stale-discovery lifecycle guards, manual queue priority, Smart Music Autoplay default-on behavior, and independent video autoplay.


## Next after Smart Mix Discovery Metadata Enrichment V27

- Reconcile this V27 source package against the green V26 commit before importing; apply only the intended files.
- Run `git diff --check`, `bash test.sh`, and GitHub Actions debug/release builds plus release lint.
- Verify duplicate provider IDs enrich only missing metadata and preserve first-known conflicts.
- On-device validate that richer candidate metadata survives automatic queue insertion and playback restoration.
- Keep provider IDs as the merge boundary; do not infer genre or recording identity, use popularity as relevance, or upload raw listening history.


## Next after Playback-confirmed Queue Transactions V29

- Run `git diff --check` and `bash test.sh`.
- Verify GitHub Actions Android debug/release builds and release lint.
- Validate on hardware that prepared-but-paused media does not consume queue entries.
- Validate matching playback confirmation, rapid track changes, duplicate queue entries, 403/410 recovery, quality changes, caption reloads, and Activity destruction.
- Preserve manual queue priority, Smart Mix behavior, the 200-item cap, default-on Smart Music Autoplay, and independent video autoplay.
- Do not claim physical-device validation until tested on hardware.
