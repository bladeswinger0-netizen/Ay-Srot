# V28 — Transactional playback queue

- Automatic advancement peeks at the manual queue head instead of consuming it before resolution.
- Manual queue entries are committed only after a playable item is accepted by Media3.
- Queue-screen selection and Play now use the same deferred-consumption path.
- Queue commits use object identity, preserving duplicates and respecting reordering.
- Failed or superseded requests do not consume the pending manual queue entry.
- Matching Smart Mix queue entries are removed only after successful automatic manual-queue playback.
- Added regression tests for reordered, duplicate, and already-removed entries.
- Preserved manual queue priority, Smart Mix selection policy, repeat-one, and the 200-item cap.
