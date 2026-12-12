# V21 — Intent-aware Smart Mix feedback

- Distinguishes deliberate early skips from ordinary mid-track skips when duration and playback position are available.
- Gives an early skip 1.5x negative evidence, while a single early skip still cannot reject a track.
- Keeps natural completion and skips near the end positive, and preserves legacy feedback records.
- Persists the new counter locally with the existing 100-record bound and 30-day decay.
- Adds deterministic tests for weighting and rejection thresholds.

No genre is inferred from titles, no raw listening history is uploaded, and popularity/view counts remain outside the relevance model.
