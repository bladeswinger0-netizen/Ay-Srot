# V20 — Adaptive feedback decay

- Added timestamped Smart Mix feedback while preserving compatibility with existing records that have no timestamp.
- Added a 30-day half-life for explicit skip, completion and like evidence so old preferences gradually lose influence.
- Repeated-skip suppression now expires naturally as evidence decays; tracks are not permanently blacklisted.
- Added clock-injected ranking and deterministic regression coverage for decay, recovery and stale rejection.
- Kept feedback local, bounded to the existing 100 recording IDs, and retained existing manual queue and autoplay separation.
