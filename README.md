# AY+ Srot (स्रोत) · A² presents

AY+ Srot (स्रोत) is the complete video discovery and playback application, powered by a resilient audio/video source engine over two independent extractors.

![AY+ Srot playing a generated test clip](docs/drishya.png)

| Part | What it is |
|---|---|
| `core/` | Original Java engine, no dependencies: routing, hedging, circuit breaker, expiry-aware cache, strict input parsing |
| `dhara/` | Adapter over NewPipeExtractor, runs in-process (Android or JVM) |
| `setu/` | Small authenticated Python service over yt-dlp; `core` includes its client |
| `setu/srot_setu/web/` | **AY+ Srot** web app, served by Setu; Drishya is its visual/interface component |
| `app/` | **AY+ Srot** native Android app: Dhara inside, Setu as optional backup |

## AY+ Srot for Android

**Product identity:** AY+ Srot is the whole application. Drishya is the visual/interface organ; Setu is the connectivity/service organ.
Search, Trending discovery, topic-based Explore, local Library and Settings, video and audio-only playback,
quality and speed, background playback with media controls, queue, resume, save, follow,
history, full screen and pop out. Smart Music Autoplay is on by default and remains separate from ordinary video autoplay. Android 8.0+.
No Termux is needed. To add the backup, run Setu and paste its token in Settings.

Build locally: `gradle :core:jar :dhara:jar :app:assembleDebug :app:assembleRelease :app:lintRelease --no-daemon` (JDK 21, Gradle 9.6, Android SDK). CI publishes three artifacts:

- `ay-srot-apk`: debug APK for device testing.
- `ay-srot-release-unsigned`: unsigned release APK for release-build validation; it must be privately signed before installation or distribution.
- `ay-srot-release-lint`: release lint report.

CI uses Gradle 9.6.0 and JDK 21. No signing keys or credentials are stored in this repository. Debug APKs from separate CI runs use different signing keys, so installing a newer debug build may require uninstalling the previous one and will erase its saved library.

## Copyright, attribution and licences

Original project identity: **A² presents AY+ Srot (स्रोत)**. Original AY+ Srot
components are licensed under **GPL-3.0-or-later**; third-party components retain
their own licences and notices. See [`ATTRIBUTION.md`](ATTRIBUTION.md),
[`NOTICE.md`](NOTICE.md), and [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).
The Android app exposes its open-source licence information in Settings. These
notices apply to the source distribution and any privately distributed builds,
where applicable.

## AY+ Srot web app
Start Setu (below) and open the private link it prints, on the same device.

- True-black interface with its own player; installable to the home screen
- Home, Trending discovery (clearly labelled as search discovery, not an official chart), Explore topics, Library and Settings
- Search with recent suggestions, quality and speed, audio-only, loop, sleep timer, full screen, pop out
- Double-tap to skip 10 seconds; mini player while browsing
- Queue, autoplay, resume where you left off
- Follow channels, save videos, history, backup and restore, all kept in your browser
- Repeat searches and videos load from a 5-minute memory cache
- Keyboard: space/K play, J/L skip, F full screen, M mute
- Higher resolutions play picture and sound as two synchronised streams
- No sign-in, comments, likes or uploads
- The web app uses Setu (yt-dlp) only; the two-backend failover is in the Android app and Java library

## How a request flows
1. The input is reduced to a validated 11-character id.
2. A fresh cached result is returned if there is one; identical requests in flight are merged.
3. The healthiest backend starts. If it fails, or is silent for 2.5 s, the next one joins.
4. First success wins. Three failures in a row rest a backend (30 s, doubling to 15 min).
5. Cached URLs are dropped 5 minutes before they expire.

## Use
```java
SrotEngine srot = new SrotEngine(Arrays.asList(
        new DharaBackend(),
        new SetuBackend("http://127.0.0.1:8765", token)));   // optional second backend

// Off the main thread:
List<Track> hits = srot.search("kabir bhajan", 10);
Resolved r = srot.resolve(hits.get(0).id);
AudioSource audio = r.best(160);        // send audio.headers with the playback request
// On HTTP 403/410 from the player: srot.invalidate(id), then resolve again.
```

## Run Setu (Linux, or Termux on Android)
In Termux, first: `pkg install python nodejs git`, and set `SROT_JS_RUNTIME=node`.
Needs Python 3.11+ and a JavaScript runtime (Deno by default; Node or QuickJS also work).
```bash
pip install -r setu/requirements.txt
export SROT_JS_RUNTIME=node          # only if not using Deno
PYTHONPATH=setu python -m srot_setu.server
```
A private token is created on first run in `~/.config/ay-srot/token` (or set `SROT_TOKEN`).
The Java client needs the same token. Setu listens on 127.0.0.1 only and has no TLS. Do not expose it to a network as it is.

## Android notes
- `minSdk` below 33: enable core library desugaring with `desugar_jdk_libs_nio`.
- With R8: `-keep class org.mozilla.javascript.** { *; }`,
  `-keep class org.mozilla.classfile.ClassFileWriter`, `-dontwarn org.mozilla.javascript.tools.**`
- Cleartext HTTP is permitted only for 127.0.0.1 by the app network security configuration, for optional local Setu access. Other cleartext destinations remain blocked.

## Test
`bash test.sh` runs offline tests with a stand-in for yt-dlp.

## Verification status
- Offline regression suite and licensing audit are run with `bash test.sh`.
- The Android project is built by the GitHub Actions CI workflow; use its `ay-srot-apk` artifact.
- Live online-source availability varies by provider, region and time; search results are not an official trending chart.
- The Trending page is explicitly a discovery search, not a claim of official platform-wide rankings.

## Licence and responsible use
GPL-3.0-or-later; see `LICENSE` and `NOTICE.md`. Apps that include Dhara must comply
with the applicable GPL terms. Accessing a streaming service this way may break its terms of service. Use it only
for content you are allowed to access.
