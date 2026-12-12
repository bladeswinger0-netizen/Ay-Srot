# V25 — Smart Mix lifecycle intelligence

- Added a thread-safe, independently testable lifecycle guard for asynchronous Smart Mix discovery.
- Every discovery token is bound to the playback request, source track, and explicit listening intent that created it.
- Track/session transitions, explicit intent changes, ended sessions, and disabled Smart Music Autoplay invalidate stale results before they can mutate recommendations or the automatic queue.
- Preserved the existing discovery coordinator's bounded retry and candidate-deduplication policy.
- Preserved manual queue priority, selected intent, local-only feedback, and the separate normal-video autoplay setting.
- Added deterministic tests for original-context acceptance and rejection after playback, track, intent, session, autoplay, and generation changes.
