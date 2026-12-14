# Changelog

## Consolidated playback and discovery reliability pass
- Reconciled Setu's legacy 5-field and 7-field track formats with validation and decoding, with regression tests.
- Separated recommendation discovery from playback and browsing executors; cancelled stale discovery tasks and retained valid playback recommendations when the visible browse screen changes.
- Added automatic handoff retry when recommendations arrive after a track has ended, with idempotent listening-outcome recording and restored-session refill.
- Persisted the cleared Smart Mix queue when Smart Music Autoplay is disabled; kept manual queue priority and the independent video-autoplay preference.
- Made Audio only fail clearly when no separate audio source exists, including during expired-stream refresh.
- Kept identified channels visible when a source omits their display name.
- See `AUDIT_REPORT.md` for verification boundaries and remaining limitations.

## Smart Mix discovery metadata enrichment (V27)
- Duplicate candidates returned by separate discovery probes now fill missing descriptive metadata from later results sharing the exact provider track ID.
- First-known values win; conflicting known values are preserved rather than silently overwritten.
- Added deterministic regression coverage; views and upload dates do not affect Smart Mix relevance.


## Smart Mix explicit intent continuity and calibrated discovery (V23)
- Added a listener-selected Smart Mix intent: Similar Tracks (default), More from This Artist, or Discover New Artists.
- Persisted the choice locally and carried it through Activity restoration, background discovery and automatic queue handoffs; changing intent cancels stale discovery and rebuilds only the automatic Mix recommendations.
- Calibrated corroboration by independent evidence family and family strength. Repeated weak fallbacks cannot accumulate extra votes or outweigh a precise match.
- Kept all three intent modes deterministic and metadata-safe; no mood/focus inference, popularity scoring or raw listening-history upload.

## Smart Mix confidence-aware feedback and queue recovery (V22)
- Dampened sparse feedback until three listening outcomes accumulate, preventing one save or skip from exerting disproportionate ranking influence.
- Kept the evidence scale bounded and deterministic; repeated outcomes reach full confidence without making feedback permanent.
- Made automatic queue handoff apply the same 30-day feedback decay as recommendation ranking, so stale rejections can recover instead of remaining trapped in an already-filled queue.
- Added a clock-injected queue-selection path and regression coverage for sparse evidence, confidence growth and stale queue recovery.

## Smart Mix discovery evidence and controlled exploration (V19)
- Discovery probes are classified by evidence family; precise title/artist probes outweigh broad related-song, artist and title fallbacks.
- Corroboration is counted across distinct probe families rather than superficial query-string variations.
- Smart Mix periodically promotes an already quality-ranked candidate from a new channel, preserving bounded relevance-led exploration without using popularity as relevance.
- Added deterministic regression coverage for probe weighting, source classification and exploration cadence.

## Smart Mix discovery engine
- Added `SmartMixDiscoveryPlan` to produce deterministic, complementary search probes from available title/artist metadata.
- Smart Mix now explores precise title+artist matches, similar-song results, artist catalog results and title-related results without issuing blank or duplicate probes.
- Initial recommendations and queue refill use the same query plan; each probe is best-effort, so one unavailable search path does not interrupt playback or suppress the remaining paths.
- Bounded discovery work per pass and added tests for full, artist-only, title-only and missing metadata.

# Changelog

## Smart Mix recording-variant intelligence
- Added conservative title-based variant detection for live/studio, slowed/sped-up, instrumental/vocal, cover, remix, acoustic, karaoke, 8D and lo-fi labels.
- Smart Mix ranking now rejects only explicit contradictory labels (live vs studio, slowed vs sped-up, instrumental vs vocal). Missing labels remain unknown and are not treated as a mismatch.
- Added regression checks for explicit conflicts and unlabelled candidates so covers/remixes and other variants are not silently collapsed into an assumed original recording.

## Playback completion guard
- Added a pure Java completion guard that permits one automatic queue advance per ended media item.
- Wired Media3 completion callbacks through the guard and reset it on media-item transitions to prevent duplicate next-track actions.
- Added deterministic tests for duplicate callbacks, new media identities, reset behaviour and invalid IDs.


## Smart Mix queue policy extraction
- Added a dependency-free `SmartMixPlanner` in `core` to own candidate eligibility, bounded queue filling, duplicate exclusion, manual-queue priority, per-channel diversity, stale-entry pruning and next-item selection.
- Routed Android Smart Mix queue filling and selection through the tested planner while keeping playback, persistence and discovery orchestration in the app layer.
- Persist Smart Mix state when a manual queue item removes a duplicate from the automatic queue.
- Added deterministic tests for manual priority, channel diversity, stale candidate removal and the 20-item queue bound.


## Smart Mix session recovery foundation
- Persist the active music-session flag, browsable related-track list, and upcoming Smart Mix queue independently from the user's manual queue.
- Restore Smart Mix state when the Activity reconnects to an existing MediaSession, preserving the separate Smart Music Autoplay mode across Activity recreation.
- Clear persisted Mix state when playback is explicitly closed or the user starts a non-music playback session.
- Bound persisted Mix collections through the existing Library track-storage limit and preserve the existing local-only storage model.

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

## Smart Mix Learning v5

- Added bounded, on-device listening feedback for Smart Mix candidates.
- Explicit Next actions record a skip; completed playback records a completion.
- A single skip is intentionally neutral. Repeated skips lower candidate relevance gradually, while repeated completions provide a small positive signal.
- Feedback is persisted locally, capped at 100 recording IDs, and its ranking influence is bounded.
- Both queue filling and the final related-track fallback use the same feedback-aware ranker.

## Smart Mix Brain v6

- Added a single core policy facade for Smart Mix ranking, refill, and automatic queue selection.
- Routed MainActivity's Smart Mix decision paths through the facade.
- Ensured prepared-next ranking uses the same local feedback as refill and final next-track selection.
- Added deterministic regression coverage for policy consistency.

## Smart Mix discovery lifecycle coordinator
- Added `SmartDiscoveryCoordinator` as a dependency-free, thread-safe owner of discovery request generations, in-flight exclusion, bounded retry accounting, cancellation and per-session candidate deduplication.
- Routed `MainActivity` refill orchestration through coordinator request tokens. Late results from cancelled generations are rejected; executor rejection releases the active slot without resetting the retry budget.
- Kept search execution, Android main-thread delivery, playback-request validation, ranking and queue policy outside the coordinator so the core component remains deterministic and independently testable.
- Added regression coverage for overlapping requests, stable candidate aggregation, invalid/duplicate IDs, result bounds, retry exhaustion, failure release and stale completion after reset.

## Smart Mix Discovery Quality v8

- Added `SmartDiscoveryQualityRanker` to aggregate per-query results using search relevance, cross-probe corroboration, metadata confidence, stable ordering, and known-channel diversity.
- Integrated per-probe result batches into the Smart Mix refill path.
- Fixed cross-probe evidence loss: repeated candidates are now retained across independent probe batches while current/recently played tracks remain excluded.
- Added regression tests for corroboration, channel caps, current-track exclusion, null inputs, and zero result limits.

## Smart Mix recommendation intelligence v9

- Tightened discovery corroboration: only distinct normalized search queries contribute independent-probe confidence; repeating the same query with different whitespace/casing no longer manufactures agreement.
- Metadata confidence now uses the strongest observed candidate metadata rather than accumulating the same fields repeatedly across duplicate probe results.
- Added a bounded two-per-known-artist queue policy alongside the existing two-per-known-channel policy. Unknown/placeholder artist metadata does not consume an artist slot.
- Improved automatic handoff to prefer a candidate that differs from the current track by both known artist and known channel, then fall back to either diversity signal without discarding eligible tracks.
- Added deterministic regression coverage for duplicate-query corroboration, artist diversity and artist-aware next-item selection.

## V20 — Adaptive feedback decay

Smart Mix now timestamps explicit local listening outcomes and gradually decays their influence with a 30-day half-life. Repeated-skip suppression can recover naturally rather than becoming permanent, while legacy records remain compatible and existing bounded local storage is preserved.

## V21 — Intent-aware Smart Mix feedback

- Early deliberate skips now carry stronger negative evidence than mid-track skips; one skip alone never rejects a track.
- Feedback remains local, bounded, time-decayed, and compatible with V20 records.

## V24

- Added privacy-conscious adaptive Smart Mix intent suggestions based on bounded local outcomes from automatic Mix selections.
- Intent suggestions are confidence-gated and time-decayed; the selected intent is never changed automatically.


## V25 — Smart Mix Lifecycle Intelligence

See `V25_CHANGELOG.md` for the lifecycle guard, stale-result protections, and deterministic tests.


## V26 — Smart Mix Recording Intelligence

See `V26_CHANGELOG.md` for album-aware recording identity, explicit variant evidence, and backward-compatible metadata persistence.

## V28 — Transactional playback queue

- Queue entries are retained until playback is accepted.
- Automatic and user-selected queue playback share deferred consumption.
- Identity-based commits protect duplicate and reordered entries.
- Matching Smart Mix entries are cleaned up only after successful automatic playback.
- Added queue transaction regression tests.


## V29 — Playback-confirmed queue transactions

- Queue selections remain pending until Media3 confirms the matching item is actually playing.
- Paused/prepared media, mismatched media IDs, stale request generations, and playback failures cannot consume queue entries.
- First expired-stream recovery preserves the pending transaction; terminal recovery failures cancel it.
- Quality and caption reloads retain the active transaction.
- Added deterministic tests for confirmation, stale requests, cancellation, and automatic/manual metadata.
