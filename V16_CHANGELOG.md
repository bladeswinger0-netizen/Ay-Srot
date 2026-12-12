# V16 — Consistent rejection-aware advance preparation

## Changes

- Added a non-mutating Smart Mix peek operation that delegates to the same eligibility, rejection-pruning, and diversity policy used by playback handoff.
- Routed `MainActivity.prepareNext()` through the shared Smart Mix policy instead of selecting the first raw queue entry.
- Manual queue priority is unchanged.
- Advance preparation does not consume or reorder the persisted Smart Mix queue.
- Added regression tests proving rejected tracks are not selected for preparation and peeking leaves queue order untouched.

## Validation boundaries

- This increment is based on the supplied V15 exact-source archive.
- Core and Python tests must pass before this snapshot is treated as validated.
- Android Gradle CI and physical-device playback validation remain required.
