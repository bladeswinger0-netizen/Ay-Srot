# V18 — Conservative recording identity

- Added `RecordingIdentity` to identify likely duplicate uploads using normalized title, normalized artist, and a tight duration tolerance.
- Removes only common distribution wrappers such as Official Audio/Video, lyrics-video labels, visualizers, and quality tags.
- Keeps musical-version descriptors in the identity, preserving live, cover, remix, remaster, acoustic, slowed, sped-up, and edit variants as distinct recordings.
- Unknown durations never establish cross-upload identity; materially different durations remain separate.
- Smart Mix ranking now removes high-confidence duplicate uploads against the current recording and within a discovery batch when publication-date metadata also agrees.
- Preserves stable discovery order, existing variant compatibility, feedback/rejection behavior, and manual queue priority.
- Added regression coverage for upload wrappers, cross-batch duplicates, remasters, live versions, covers, unknown durations, and duration mismatches.
