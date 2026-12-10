# Smart Mix Learning v5

## Behaviour

- Smart Mix records a completion when a music track reaches the player-ended state.
- Pressing Next during a music session records a skip, except when playback has reached at least 80% of known duration; that is treated as a near-completion.
- One skip is neutral evidence. Repeated skips lower ranking progressively, with a hard penalty cap. Completions add a small capped positive signal.
- Signals are keyed by source track ID and stored only in local SharedPreferences (`mix.feedback`). The feedback table is bounded to 100 IDs; counters are bounded to 1,000.
- Existing manual queue priority, Smart Music Autoplay default, and separation from video autoplay are unchanged.

## Validation

`bash test.sh` passes licensing checks, Python bridge tests, and the Java/core suite with the live Setu bridge. Android Gradle compilation and device playback validation are not available in this environment and remain required before release.

## Deliberate limitations

- Feedback is local to this installation; it is not uploaded or synchronized.
- A skip is only a weak preference signal, not a dislike. One skip has no ranking effect.
- This version does not infer mood, genre, or personal taste from metadata alone.
