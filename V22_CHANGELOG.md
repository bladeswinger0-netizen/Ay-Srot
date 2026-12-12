# V22 — Confidence-aware Smart Mix feedback

- Sparse feedback is confidence-damped; one save or skip cannot exert disproportionate influence.
- Confidence reaches full strength after three explicit listening outcomes.
- Automatic queue handoff now applies the same 30-day feedback decay as recommendation ranking, allowing stale queue rejections to recover.
- Added deterministic clock-injected queue selection and regression tests for confidence growth and queue recovery.
- No mood, focus or genre is inferred; feedback remains local and bounded, and popularity/view counts remain outside relevance scoring.
