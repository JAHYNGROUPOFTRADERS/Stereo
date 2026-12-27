# Stereo License Recommendations & Dependency Summary

> **Status:** Recommendation only — **no root `LICENSE` file has been added** pending explicit repository-owner approval and optional IP/legal review.

## Key Dependency Licenses
| Dependency | Version | License | Notes |
|---|---|---|---|
| AndroidX / Jetpack Compose / Media3 / Room / DataStore / Navigation | various | Apache License 2.0 | Permissive; compatible with Apache-2.0, MIT, GPL-3.0 |
| Kotlin / Coroutines / Serialization | 2.3.20 / 1.11.0 / 1.9.0 | Apache License 2.0 | Permissive |
| Coil 3 / OkHttp / Gson | 3.7.0 / 5.1.0 / 2.13.1 | Apache License 2.0 | Permissive |
| `dev.brahmkshatriya.echo:common-android` | 1.0.0 | **Unabandon Public License (UPL)** | Copyleft / source-availability considerations — review exact text at `https://github.com/brahmkshatriya/echo/blob/main/LICENSE.md` |
| JUnit 4 (test only) | 4.13.2 | EPL 1.0 | Test scope only; not shipped in APK |

## Removed Unused Dependencies (Part 3)
- `androidx.work:work-runtime-ktx` (removed)
- `com.squareup.retrofit2:retrofit` & `converter-gson` (removed; `gson:2.13.1` declared explicitly)
- `androidx.media3:media3-ui` & `media3-ui-compose-material3` (removed)

## Root `LICENSE` Options (Owner Decision Required)
1. **GPL-3.0-or-later** — strong copyleft matching privacy-first open music players; verify UPL compatibility with Echo `common-android`.
2. **Apache-2.0** — permissive, explicit patent grant; requires legal check on whether linking `echo:common-android` imposes UPL terms.
3. **Decouple Echo `common-android` first** — removes UPL ambiguity completely, letting Stereo choose MIT/Apache-2.0/proprietary freely while keeping Stereo's own `GungunMusicExtension` interface.

## Large Root Assets Identified for Owner Cleanup/Archiving
- `Sitch/gungun.zip` (~44 MB) and `stitch_gungun_music_player_ui.zip` (~44 MB) — design archives; consider moving out of main git tree or Git LFS.
- `echodown-arm64-v8a-release.eapk` (~9.4 MB) and `Youtube_music-ba0fa73.eapk` (~5.1 MB) — third-party extension binaries at repo root; not bundled in the app APK.
- `logo.png` (~1.7 MB) — README banner; can be resized/WebP-optimized separately without affecting app mipmaps.
- `Gungun_APK_Analysis_Report.pdf` (~514 KB) — historical audit report; candidate for `docs/archive/`.
