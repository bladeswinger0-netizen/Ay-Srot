# Smart Mix Discovery Quality v8

## Purpose

Combine independent search probes into one stable candidate list using relevance, cross-probe corroboration, metadata confidence, and channel diversity. Popularity is intentionally not used as a proxy for musical relevance.

## Implementation

- Added `SmartDiscoveryQualityRanker` to the dependency-free `core` module.
- Added immutable-input `ProbeBatch` snapshots (query plus provider candidates).
- Each probe is ranked with the existing `DiscoveryRanker.rankSearch` policy.
- Candidate relevance uses its best within-probe position; appearances in independent probes add bounded corroboration confidence.
- Metadata confidence rewards a non-empty title, artist, known duration, and valid channel ID.
- Results are deduplicated, exclude the current and recently played IDs, obey a result limit, and apply a configurable cap to known channels. Unknown channel IDs do not consume diversity slots.
- Popularity/view counts are not used in Smart Mix quality ranking.
- `MainActivity` now retains per-query batches and submits their combined results to the quality ranker before completing the discovery request.

## Important correction found during integration

The prior discovery loop used one `seen` set across all search probes. That prevented a track returned by multiple independent queries from receiving any corroboration benefit. v8 replaces that with a fixed exclusion set for current/recent IDs while preserving duplicate appearances across probe batches for the ranker to measure.

## Validation

`bash test.sh` passed in the isolated source workspace:
- Licensing checks: 70 first-party source files.
- Python bridge tests: 20 passed.
- Java/core + local Setu bridge: 276 checks passed.

Whitespace validation and ZIP integrity are checked separately when packaging. Android Gradle compilation and physical-device playback validation have not been performed in this environment.

## Scope and limitations

This is a deterministic metadata-based quality heuristic, not a trained model or a claim of semantic music understanding. It does not infer a user's taste beyond the existing Smart Mix feedback/ranking system. The v8 archive is based on the supplied v7 ZIP and is not reconciled against the latest GitHub `player-repair` branch.
