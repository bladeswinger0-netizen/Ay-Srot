# Changelog

## Player repair milestone (on top of c21d875)
- Android player: exactly one settings gear (the player's own, bottom bar beside full screen) opening one menu with Quality, Playback speed and Autoplay. Removed the floating top-right gear.
- Android player: X inside the player stops playback, clears the media and closes the video. Removed the external "Close" action.
- Lifecycle: task removal always stops, clears and ends PlaybackService (it used to keep playing); finishing the app stops and clears even when playing; dismissing the pop-out window ends playback; closing from full screen exits full screen first.
- Metadata: Track gains viewCount and uploadDate (unknown = -1 / ""). Setu `T` rows carry two optional trailing fields (old 5-field rows still parse); `/api/search` and `/api/watch` return `views` and `uploadDate` (null when unknown). Dhara maps NewPipe's view count and upload date. Android and web show channel · views · date wherever known.
- Pop-out (picture-in-picture) window showed only the lower half of the video: the player stage kept a fixed full-width 16:9 height. It now fills the window, and the window takes the video's own aspect ratio.
- Android: channel page (tap the channel name under the video, or hold a video > Open channel): uploads, playlists, playlist contents, Play all. Web: same, from the channel button. Needs Setu for now (see KNOWN_ISSUES).
- Android: captions (WebVTT, from the source; choose in the player menu), loop and sleep timer in the same single menu.
- Android: queue upgrade (shuffle, clear, move up/down, play next, play now), saved-queue and local playlists (add via hold menu, play all, delete), refreshed rounded-card list styling.
- Setu/Core: channel id on tracks; /channel/videos, /channel/playlists, /playlist, /api/channel, /api/playlist; caption rows; strict id validation. Tests: 19 Python, 51 Java/bridge checks.
- Dhara: views, date, channel and captions are now fail-safe extras that can never stop a video from loading. Load errors now show the real cause in brackets.
- Fixed speed label (1.25x was shown as 1.3x).
- Tests: 36 offline checks pass (was 32).


## UX and channel reliability update
- Settings now prioritizes autoplay and default quality; optional backup-service credentials are tucked under an Advanced disclosure. Clear history remains available.
- Credits screen is shorter and easier to scan while retaining direct component attributions and access to the full GPL-3.0-or-later and Apache-2.0 texts. Bundled upstream notices remain intact.
- Android channel uploads now use NewPipeExtractor through Dhara directly, without requiring Termux/Setu. Setu remains an optional backup and is still used for channel playlists.
- Trending no longer displays the internal discovery disclaimer or repeats it as a status message; the feed uses a cleaner Trending Now heading and a user-facing empty state.
- Default quality labels now use the same honest quality formatter as playback settings.
