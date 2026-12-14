# Known issues / unverified items

## Runtime validation

- Android Gradle assembly and `lintRelease` must pass in GitHub Actions after the consolidated patch is applied.
- Physical-device verification remains outstanding. A green CI build does not prove runtime behaviour on every device.
- Test playback with network changes, stream expiry, pause/resume, seek, screen-off, PiP, Activity recreation and rapid track changes.

## Playback and discovery limitations

- **Background queue ownership:** `MainActivity` currently owns manual queue and Smart Mix orchestration. `PlaybackService` can keep the current item playing after the Activity task is removed, but automatic next-item handoff and Smart Mix refill are not guaranteed after the Activity itself is destroyed. A service-owned queue is a separate architectural project.
- **Live/DASH/OTF streams:** the current Dhara-to-Media3 path accepts progressive HTTP streams. DASH/OTF and live-stream playback are not implemented in this pipeline.
- **Fullscreen control:** the fullscreen icon can lag after leaving fullscreen with the Back button.
- **Audio only:** selecting it now fails clearly when a separate audio source is unavailable; it no longer silently plays video.
- The Setu web player does not currently provide captions.

## On-device checklist

- Exactly one player settings gear, beside fullscreen; menu contains Quality, Speed and Autoplay.
- Highest available quality is selected by default; manual quality choices and audio-only selection behave as labelled.
- X closes and silences playback.
- Active playback continues after dismissing the app from Recents; explicit Close stops and clears it.
- Verify manual queue and Smart Mix handoff while the Activity remains alive, after Activity recreation, and after task removal.
- Dismissing the picture-in-picture window stops playback.
- Back navigation while playing preserves intended background playback.
- Title, channel, views and upload date display when available and remain blank when unknown.
- Captions appear after selecting a supported caption track.
- Queue, saved queue, local playlists, channel uploads and channel playlists work.
- Smart Music Autoplay defaults to on and is independent from ordinary video autoplay.

## Other notes

- Android channel uploads and channel playlists use NewPipe/Dhara directly; Setu remains an optional backup service. The web channel pages use Setu.
- Search results may not contain upload dates. The app fills them in after opening a video when the source provides the information; it does not estimate dates.
- Dependencies remain pinned: Media3 1.11.1, Android Gradle Plugin 9.5.3, NewPipeExtractor v0.27.1 and yt-dlp 2026.11.23.
- Material 3 was not adopted; the existing view system remains in use.
- CI release APKs are unsigned by design for this development workflow. A privately signed build is needed only before a distributable release.
