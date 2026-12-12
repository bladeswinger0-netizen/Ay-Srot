# V24 — Adaptive Smart Mix intent intelligence

- Added local, bounded aggregate outcomes for tracks selected automatically by Smart Mix, attributed to the intent that selected each track.
- Added a confidence-gated intent advisor with smoothed success rates, a 30-day half-life and minimum evidence requirements.
- Settings can suggest a better-supported listening direction, but never changes the listener-selected intent automatically.
- Manual queue selections and ordinary playback are excluded from intent learning; manual queue priority remains unchanged.
- Learning stores only three small per-intent aggregate counters and timestamps locally; no track IDs, raw listening history, mood inference or popularity signals are uploaded.
- Added deterministic tests for evidence thresholds, competing suggestions, neutral defaults and stale-evidence decay.
