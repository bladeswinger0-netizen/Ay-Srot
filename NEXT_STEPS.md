# Next steps

1. Push the `player-repair` release-readiness commit and confirm both CI jobs pass, including `:app:assembleRelease` and `:app:lintRelease`.
2. If lint fails, download the `ay-srot-release-lint` artifact, inspect the reported findings, and fix confirmed issues before treating the release gate as clear.
3. Install the CI debug APK on a physical device and complete the current checklist in `KNOWN_ISSUES.md`.
4. When preparing an actual distributable release, sign the release APK with a privately managed keystore. Never commit the keystore or passwords.
5. Increment `versionCode` and update `versionName` for each subsequent public release.

Do not merge this branch into `main` without explicit approval.
