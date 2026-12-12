# V27 — Smart Mix Discovery Metadata Enrichment

- When the same provider track ID appears in multiple independent discovery probes, the ranker now fills missing descriptive metadata from later results.
- First-known values are preserved; later conflicting title, artist, duration, channel or album metadata cannot silently replace an already-known value.
- Candidate scoring and ordering remain relevance-led and deterministic; corroboration still counts distinct probe families only.
- Views and upload dates are carried only as optional metadata when missing and do not contribute to Smart Mix relevance.
- Added regression tests for sparse-to-rich metadata enrichment and conflicting known album values.
- No new persistence, telemetry, raw listening history, popularity scoring, queue-policy changes or autoplay-setting changes.

## Metadata merge boundary

V27 merges only results sharing the exact same non-empty provider track ID. It fills absent fields; it does not infer album, artist, duration, genre or recording identity, and it does not reconcile contradictory known values.
