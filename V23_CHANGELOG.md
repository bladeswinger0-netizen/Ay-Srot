# V23 — Explicit Smart Mix intent and calibrated discovery

- Added three explicit listening intents: Similar Tracks (default), More from This Artist, and Discover New Artists.
- Persisted intent locally and preserved it through Activity restoration, initial discovery, background refill and automatic queue transitions.
- Changing intent cancels stale discovery and clears only automatic Mix recommendations before refilling; manual queue priority remains separate.
- Calibrated corroboration using independent evidence families and family strength; repeated weak fallback probes do not manufacture confidence or outweigh precise matches.
- Added deterministic tests for intent-specific query plans, legacy/default restoration, session continuity, weak-evidence calibration and repeated-family suppression.
- No mood/focus/genre inference, no popularity-based relevance, and no raw listening-history upload.
