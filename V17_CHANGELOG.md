# V17 — Smart Mix session ownership extraction

## Changes
- Added `SmartMixSession` as the main-thread-confined owner of Smart Mix active state, recent listening IDs, related discoveries, and the automatic queue.
- Moved bounded/deduplicated recent-history updates, related-result aggregation, queue refill, non-mutating advance peek, and feedback-aware queue handoff behind the session API.
- Updated `MainActivity` to delegate session collections and queue policy to the core owner while leaving Android persistence, discovery I/O, playback requests, and the explicit manual queue in the app layer.
- Preserved the independent default-on Smart Music Autoplay setting and manual queue priority.

## Validation boundary
- `bash test.sh` validates licensing, Python bridge tests, Java core tests, and the live Setu bridge.
- Android Gradle build, GitHub Actions, and physical-device playback must still be validated after import into the active checkout.
