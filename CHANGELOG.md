# Changelog

## Player repair milestone (on top of c21d875)
- Android player: exactly one settings gear (the player's own, bottom bar beside full screen) opening one menu with Quality, Playback speed and Autoplay. Removed the floating top-right gear.
- Android player: X inside the player stops playback, clears the media and closes the video. Removed the external "Close" action.
- Lifecycle: task removal always stops, clears and ends PlaybackService (it used to keep playing); finishing the app stops and clears even when playing; dismissing the pop-out window ends playback; closing from full screen exits full screen first.
- Metadata: Track gains viewCount and uploadDate (unknown = -1 / ""). Setu `T` rows carry two optional trailing fields (old 5-field rows still parse); `/api/search` and `/api/watch` return `views` and `uploadDate` (null when unknown). Dhara maps NewPipe's view count and upload date. Android and web show channel · views · date wherever known.
- Fixed speed label (1.25x was shown as 1.3x).
- Tests: 36 offline checks pass (was 32).
