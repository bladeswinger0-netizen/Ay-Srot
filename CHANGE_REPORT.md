> Historical summary from an earlier player-repair milestone. Some lifecycle behaviour has since changed; use `AUDIT_REPORT.md`, `DEVELOPMENT_STATUS.md` and `KNOWN_ISSUES.md` for the current source state.\n\n# Change report - AY+ Srot player repair

## Root causes found
| Symptom | Cause |
|---|---|
| Two gears | MainActivity overlaid its own floating gear (top-right) on a PlayerView that already has a gear in its bottom bar. |
| Audio kept playing after swiping the app away | PlaybackService.onTaskRemoved only stopped when nothing was playing. |
| Audio kept playing after leaving the app | MainActivity.onDestroy only stopped when NOT playing. |
| Pop-out dismissed but sound continues | onStop did nothing for a dismissed pop-out window. |
| Close was an external chip, not in the player | Close lived in the action row; closing from full screen would have left the UI stuck in full screen. |
| No views / upload date | Track, the Setu wire row, /api/* and the Dhara mapping carried only id, title, channel, duration. |
| Pop-out window shows half the video (reported from a phone screenshot) | `playerStage` kept a fixed height of full-screen-width x 9/16 while only the inner view was resized; the pop-out had no aspect ratio. |
| "1.3x" shown for 1.25x | `%.2g` rounding in the settings label. |

## Changes (14 files, no unrelated edits)
Android: MainActivity, PlaybackService, Library, Meta (new). Core: Track, SetuBackend, CoreTest. Dhara: DharaBackend. Setu: server.py, tests, fake yt_dlp. Web: app.js, index.html, app.css (metadata line only; web UI otherwise unchanged).

## Verification
See test-results.txt. APK: not built (no Android SDK or network here). See KNOWN_ISSUES.md.
