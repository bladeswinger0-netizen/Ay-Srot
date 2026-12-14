# AY+ Srot complete source audit

## Audited snapshot

- Source archive: `AY-Srot-complete-audit.tar.gz`
- Archive SHA-256: `8c8fe2aa9cca0094e9660cde3eb8b917c1b45c26b2b735ee2f9f7813f4e4fcab`
- Source commit reported by the repository owner: `9fe61c4` — `Preserve playback positions when duration is unknown`\n- Consolidated patch SHA-256: `3392e6fb59df7991d6bdcb19e3778c260378b36499f611448aac2969a560f415`
- Branch: `player-repair`
- The archive contains the committed source tree, not `.git` metadata or untracked local backups.

## Architecture reviewed

- `app/`: Android UI, Media3 playback service, local library, stream source construction, encrypted optional Setu token.
- `core/`: dependency-free backend routing, request/cache policies, identity validation, Smart Mix ranking/session policies, queue and playback guards.
- `dhara/`: in-process NewPipeExtractor adapter.
- `setu/`: optional authenticated loopback Python service and web app.
- Build targets Android API 36, min API 26, Java 17; CI uses JDK 21 and Gradle 9.6.0.

## Consolidated fixes prepared

1. **Setu wire compatibility**
   - The parser claimed support for legacy 5-field and 7-field track records, but the validator rejected them and the decoder indexed fields that were not present.
   - Validation and decoding now agree on 5-, 7- and 8-field records; omitted metadata remains unknown rather than invented.
   - Added regression coverage for both legacy shapes.

2. **Smart Music Autoplay persistence**
   - Disabling Smart Music Autoplay cleared the in-memory automatic queue but left the persisted queue intact.
   - The cleared queue is now saved while preserving the active music-session flag and related candidates.

3. **Audio-only selection**
   - Audio-only selection could silently fall back to a video stream when no separate audio source existed.
   - Playback now reports that audio-only is unavailable; expired-stream refresh follows the same rule.

4. **Smart Mix discovery and handoff**
   - Initial recommendation searches no longer occupy playback-resolution workers.
   - Discovery has its own bounded executor and cancellable tasks; stale generations are rejected.
   - Recommendation state is retained for playback even when the user browses to another screen, while the visible list remains protected by its own request token.
   - If a track ends before discovery finishes, the newly available candidate can resume automatic handoff without recording the same listening outcome twice.
   - Restoring an already-playing music session explicitly restarts refill; an already-ended session can also discover and hand off.
   - A real media-item transition resets the completion guard; clearing the player to `null` does not.

5. **Library visibility**
   - Followed channels with a valid channel ID but no display name remain visible using the stable channel ID as their label.

## Local validation of this patch workspace

- `git diff --check`: passed.
- Core Java compilation: `javac --release 11 -Xlint:all`: passed.
- Full `bash test.sh`: **PASS 398 checks with the live Setu bridge**.
- The run includes **20 Python Setu tests** and a licensing audit of **87 first-party source files**.
- Standalone dependency-free core run: **381 checks passed**.
- `git diff --check`: passed; the patch also applied cleanly to a fresh extraction of the supplied archive.
- Android Gradle build, release lint and physical-device checks have not yet been run against this patch. GitHub Actions must validate the Android changes after the patch is applied.

## Remaining limitations—not silently treated as fixed

- Queue and Smart Mix orchestration still live in `MainActivity`. `PlaybackService` keeps the current stream playing when the Activity task is removed, but automatic queue handoff/refill is not guaranteed after the Activity itself is destroyed. A service-owned queue is a separate architectural change.
- Dhara currently accepts progressive HTTP streams; DASH/OTF and live-stream handling are not implemented in the current stream pipeline.
- The full-screen icon can lag after exiting fullscreen with Back.
- The Setu web player does not currently provide captions.
- Physical-device behaviour remains unverified. A green build cannot replace device smoke testing.

## Product invariants preserved

- Smart Music Autoplay remains enabled by default and separate from ordinary video autoplay.
- Manual queue entries retain priority over automatic Mix candidates.
- Playback-position records with unknown duration are preserved.
- No downloads, Cobalt integration, raw listening-history upload, or popularity-based Smart Mix relevance were introduced.
- Release signing remains outside this pass; CI release APKs are unsigned.
