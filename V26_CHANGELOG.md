# V26 — Smart Mix Recording Intelligence

- Extended the core Track model with optional album metadata while keeping every existing constructor source-compatible.
- Persisted album metadata locally with backward-compatible Library JSON reads; older records without an album remain valid.
- Captured album metadata from Media3 playback metadata and carried it through Activity restoration and resolved playback without replacing provider metadata.
- Strengthened cross-upload identity: conflicting known albums prevent a duplicate merge, matching album names are normalized, and missing album data remains unknown rather than negative evidence.
- Expanded explicit variant evidence for covers, remixes, remasters, radio edits, extended mixes and demos; title version descriptors remain part of recording identity.
- Added album metadata to discovery metadata-confidence scoring without using views, popularity or inferred genre.
- Added deterministic tests for album conflicts, unknown metadata, immutable album enrichment and recording-variant labels.
- No raw listening history or new remote telemetry is introduced; manual queue priority, lifecycle guards and separate video autoplay remain unchanged.

## Metadata boundary

V26 uses album metadata only when a source explicitly provides it (currently the active Media3 item or previously saved local metadata). Search providers that do not expose an album continue to produce an empty album field. No album is guessed from a title, channel name or search query.
