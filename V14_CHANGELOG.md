# V14 — Explicit preference learning

## Changes

- Smart Mix now treats deliberately saved tracks during a music session as positive preference evidence.
- Saved-track preference is persisted locally alongside existing skip/completion feedback; existing records without a `likes` field remain compatible.
- Recommendation scoring gives likes a small bounded positive weight, while repeated skips retain their bounded penalty and completions retain their gentle credit.
- Saving a video outside a music session does not influence Smart Mix. Removing a saved track does not create negative feedback.
- No genre or mood is guessed from view counts or incomplete metadata.

## Validation

- Core tests cover explicit preference credit, its cap, and legacy feedback compatibility.
- Android build, release lint, and device behavior require CI/device validation after applying this patch.
