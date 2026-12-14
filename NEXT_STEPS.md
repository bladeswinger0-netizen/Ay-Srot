# Final completion checklist

This is one consolidated completion pass, not a recurring version-by-version patch cycle.

1. Apply the supplied `AY-Srot-completion.patch` to the clean `player-repair` worktree.
2. Run:
   - `git diff --check`
   - `bash test.sh`
3. Review the exact tracked diff; stage only the intended files.
4. Push once and require both GitHub Actions jobs to pass:
   - Tests and bridge validation
   - Android debug/release build, APK validation and `lintRelease`
5. When hardware is available, complete the playback checklist in `KNOWN_ISSUES.md`.

Do not claim physical-device validation from CI alone. Do not add release signing keys to the repository. Do not merge `player-repair` into `main` without explicit approval.

## Separate architectural decision

The current Activity owns manual/automatic queue orchestration. The playback service can keep the current item alive after the Activity task is removed, but the next-item/refill loop is not guaranteed after Activity destruction. Moving queue ownership into `PlaybackService` would require a dedicated design and regression pass; it is deliberately not disguised as complete by this patch.
