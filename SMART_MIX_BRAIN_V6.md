# Smart Mix Brain v6

## Scope

This increment introduces `SmartMixBrain`, a small core-layer policy facade for Smart Mix decisions. It does not replace discovery, persistence, or playback orchestration. It gives those layers one entry point for ranking, queue refill, and automatic queue consumption.

## Changes

- Added `core/.../SmartMixBrain.java` with `rank`, `refill`, and `takeNext` operations.
- Routed all four Smart Mix decision sites in `MainActivity` through the facade.
- Fixed a consistency gap: the prepared-next fallback now receives the same persisted listening-feedback snapshot as queue refill and the actual next-track fallback.
- Added tests proving feedback affects both ranked fallback candidates and queue refill consistently, and that automatic queue consumption is routed through the facade.

## Validation

- `bash test.sh`: passed.
- Licensing scan: 68 first-party source files checked.
- Python bridge tests: 20 passed.
- Java/core plus live Setu bridge: 261 checks passed.
- Android Gradle build and device playback tests: not run in this environment.

## Boundaries

This archive is an incremental continuation of the supplied Smart Mix Learning v5 source snapshot. It is not reconciled against the latest remote `player-repair` branch and must not be blindly overlaid onto an active checkout. No claim of Android build or device validation is made.
