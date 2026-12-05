# Known issues / unverified items
- Android code was syntax-checked only; it has never been compiled or run in this milestone. Two spots depend on library APIs checked from memory:
  - MainActivity: the player's own gear is found by resource name `exo_settings` (media3-ui 1.11.1). If absent, a single fallback gear is added instead, so there is still exactly one.
  - DharaBackend: `StreamInfoItem/StreamInfo.getViewCount()`, `getUploadDate()` (DateWrapper: `isApproximation()`, `offsetDateTime()`), `getTextualUploadDate()` in NewPipeExtractor v0.27.1.
- On-device checklist: one gear only, beside full screen, menu has Quality/Speed/Autoplay; X closes and silences; swipe app away -> no sound, no notification; dismiss pop-out -> stops; back button while playing -> keeps playing (intended background playback); title/channel/views/date shown, blank when unknown.
- Search results from NewPipe/yt-dlp often lack an upload date; it fills in once the video is opened. Nothing is estimated.
- Existing, unchanged: the full-screen icon can lag after leaving full screen with the back button.
