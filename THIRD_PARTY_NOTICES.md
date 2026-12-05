# Third-party notices — A² presents AY+ Srot (स्रोत)

AY+ Srot contains original components and integrates third-party software. This file
is an inventory aid, not a replacement for the licence and notice files supplied by
upstream projects. Each dependency keeps its own copyright, trademarks and licence.

## Android application (`app/` and `dhara/`)

| Component | Version / source | Licence | Notes |
|---|---|---|---|
| NewPipeExtractor | `com.github.teamnewpipe:NewPipeExtractor:v0.27.1` | GPL-3.0-or-later | Used by Dhara; upstream project and notices remain authoritative. |
| AndroidX Media3 (`media3-exoplayer`, `media3-session`, `media3-ui`) | `1.11.1` | Apache-2.0 | Used by the native playback app. |
| NewPipeExtractor transitive dependencies | Resolved by Gradle | Per-upstream | Includes upstream projects such as protobuf and jsoup; exact resolved versions are determined by Gradle. Preserve each dependency's licence and NOTICE resources. |
| Media3 transitive dependencies | Resolved by Gradle | Per-upstream | AndroidX and other transitive artifacts retain their own notices. The Android packaging configuration merges `META-INF/LICENSE*` and `META-INF/NOTICE*` resources into the APK instead of excluding them. |

The app also bundles the complete project GPL-3.0-or-later text and Apache-2.0 text
under `app/src/main/assets/licenses/`; the Settings screen provides access to them.

## Setu Python service (`setu/`)

`setu/requirements.txt` pins `yt-dlp[default]==2026.11.23`. The `default` extra for
that release includes the packages below (platform markers may select only the
applicable alternative):

| Package | Licence identifier / expression | Upstream |
|---|---|---|
| yt-dlp | Unlicense | https://github.com/yt-dlp/yt-dlp |
| brotli | MIT | https://github.com/google/brotli |
| brotlicffi (non-CPython alternative) | MIT | https://github.com/python-hyper/brotlicffi |
| certifi | MPL-2.0 | https://github.com/certifi/python-certifi |
| mutagen | GPL-2.0-or-later | https://github.com/quodlibet/mutagen |
| pycryptodomex | BSD-2-Clause | https://github.com/Legrandin/pycryptodome |
| requests | Apache-2.0 | https://github.com/psf/requests |
| charset-normalizer (requests dependency) | MIT | https://github.com/jawah/charset_normalizer |
| idna (requests dependency) | BSD-3-Clause | https://github.com/kjd/idna |
| urllib3 | MIT | https://github.com/urllib3/urllib3 |
| websockets | BSD-3-Clause | https://github.com/python-websockets/websockets |
| yt-dlp-ejs | Unlicense AND MIT AND ISC | https://github.com/yt-dlp/ejs |

`yt-dlp-ejs`'s prebuilt wheels include `meriyah` (ISC) and `astring` (MIT).
Other transitive dependencies may be installed by package metadata and can vary by
platform and resolver. When redistributing an environment or bundled Python runtime,
produce a fresh inventory from the exact installed environment and retain all
applicable upstream licence and notice texts. The table above is not a claim that
AY+ Srot vendors or owns these packages.

## Build-time and test tools

Gradle, Android Gradle Plugin, Java, Python, and CI actions are build/test tools, not
part of the AY+ Srot application source by virtue of being used to build it. Their
own licences apply if separately redistributed.

## Important

- The root [`LICENSE`](LICENSE) applies to original AY+ Srot components identified by
  the project notices; it does not relicense third-party components.
- Do not remove upstream copyright, licence, patent, trademark, or NOTICE statements
  that an applicable licence requires to be retained.
- For Android APK builds, `META-INF/LICENSE*` and `META-INF/NOTICE*` resources are
  merged into the APK. The project licence texts are also available in app assets.
- For Python installations, dependencies are installed by pip at runtime/setup time;
  this repository does not copy their source into the Setu package.
