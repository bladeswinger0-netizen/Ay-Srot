# AY+ Srot V12 source changes

V12 is based on the verified V11 source archive. V11 itself is unchanged.

## Changes
- Kept Picture-in-Picture explicitly user-triggered; explicitly disables automatic PiP entry on Android 12+.
- Supplies the visible player-stage rectangle as the PiP source rectangle when available.
- Moved the Smart Music Autoplay setting label into Android string resources without changing its visible wording or default.
- Added legacy full-backup exclusions matching the existing Android 12+ data-extraction exclusions; app backup remains disabled.

## Validation performed
- `bash test.sh`: licensing checks passed (72 first-party source files), 20 Python bridge tests passed, and 290 core checks passed with live Setu bridge.
- ZIP integrity checked after packaging.

## Not claimed
- Android Gradle build and Android Lint were not run in this packaging environment; no APK is included.
- No physical-device playback, PiP animation, or UI validation is claimed.
