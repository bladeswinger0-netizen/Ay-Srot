# V19 — Discovery evidence and controlled exploration

- Added explicit discovery probe families: precise, related-song, artist fallback, title fallback, and other.
- Precise evidence carries more weight than broad fallback evidence; corroboration counts distinct probe families rather than superficial query-string variations.
- Kept metadata confidence, stable tie ordering, current/recent exclusions, and channel caps; view counts are never used as musical relevance.
- Added deterministic, bounded exploration that periodically promotes an already quality-ranked candidate from a new channel (or a new artist when channel metadata is unavailable).
- Integrated exploration after quality ranking in Smart Mix refill; it does not bypass candidate eligibility, feedback rejection, recording identity, or manual queue priority.
- Added regression tests for probe weighting, family classification, deterministic exploration, and result limits.
