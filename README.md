<div align="center">

<img src="logo.png" alt="Stereo Logo" width="160" style="border-radius: 28px;" />

# Stereo

**Your Music. Your Mood. Your Rules.**

A privacy-first Android music player with a frosted **liquid-glass UI**, built
with **Kotlin + Jetpack Compose + Media3 (ExoPlayer)**. Stereo plays your
on-device library offline and runs user-installed **Echo-format `.eapk`
extensions** for online sources — JioSaavn installs automatically as the default source on first launch
(YouTube too); no ads, and no trackers.

![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B%20(API%2026)-D8B77A?style=flat-square&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.3.20-7F52FF?style=flat-square&logo=kotlin&logoColor=white)
![Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)
![Media3](https://img.shields.io/badge/Media3%20ExoPlayer-1.11.0-34A853?style=flat-square)
![License](https://img.shields.io/badge/License-GPL--3.0-2E7D32?style=flat-square)

</div>

---

## Screenshots

20 real captures from Stereo **2.10.0** running in an Android 12 (API 31)
emulator during release testing — no mockups. The emulator had no internet,
so the default-source auto-install failure/retry state is shown honestly;
JioSaavn/YouTube were then installed from the official packages to capture
the installed/default and login screens.

<img src="docs/screenshots/01-onboarding.svg" alt="Onboarding" width="180" /> <img src="docs/screenshots/02-home.svg" alt="Home" width="180" /> <img src="docs/screenshots/03-explore-default-source.svg" alt="Explore — default source status" width="180" /> <img src="docs/screenshots/04-add-source.svg" alt="Add source" width="180" />

<img src="docs/screenshots/05-source-consent.svg" alt="Source consent" width="180" /> <img src="docs/screenshots/06-explore-jiosaavn.svg" alt="Explore — JioSaavn" width="180" /> <img src="docs/screenshots/07-add-source-installed.svg" alt="JioSaavn Installed" width="180" /> <img src="docs/screenshots/08-youtube-consent.svg" alt="YouTube consent" width="180" />

<img src="docs/screenshots/09-explore-youtube-signin.svg" alt="YouTube sign-in" width="180" /> <img src="docs/screenshots/10-sources-list.svg" alt="Sources list" width="180" /> <img src="docs/screenshots/11-youtube-login.svg" alt="YouTube login" width="180" /> <img src="docs/screenshots/12-cookie-paste-login.svg" alt="Cookie paste login" width="180" />

<img src="docs/screenshots/13-search.svg" alt="Search" width="180" /> <img src="docs/screenshots/14-library.svg" alt="Library" width="180" /> <img src="docs/screenshots/15-settings.svg" alt="Settings" width="180" /> <img src="docs/screenshots/16-settings-appearance.svg" alt="Settings appearance" width="180" />

<img src="docs/screenshots/17-settings-more.svg" alt="Settings more" width="180" /> <img src="docs/screenshots/18-explore-default-ready.svg" alt="Default sources ready" width="180" /> <img src="docs/screenshots/19-explore-menu.svg" alt="Explore menu" width="180" /> <img src="docs/screenshots/20-source-settings.svg" alt="Source settings" width="180" />

---

## Features

### Player & library
- **Local library** — fast MediaStore indexing into Room, offline playback,
  albums/artists/folders, favorites, playlists, recently played, most played.
- **Media3 playback** — background foreground service, lock-screen/media
  session controls, audio focus, gapless playback, crossfade, playback speed,
  sleep timer, queue reorder, Smart Shuffle (Pure / Smart / Discovery).
- **Liquid-glass UI** — frosted-glass mini player, Now Playing screen and
  cards with accent-tinted edges, dark/light/system themes, 7 accent presets,
  glass intensity/style controls, dynamic album tint, reduced-motion option.

### Online extensions (Echo `.eapk`)
- **Echo extension host** — Stereo loads Echo-format `.eapk` / `.apk`
  extension packages at runtime (DexClassLoader) against the official
  `dev.brahmkshatriya.echo:common-android` API, so Echo music extensions run
  inside Stereo. Extensions are untrusted code: Stereo shows package details
  and asks for explicit consent before loading, verifies signatures/trust,
  and quarantines packages that fail to load with a clear reason.
- **Supported Echo clients** — Home/Library/Search feeds, Track/Album/
  Artist/Playlist, WebView login, extension settings, stream resolution with
  headers and raw streams, downloads, **lyrics** (timed lines highlighted in
  Now Playing), **radio/related tracks**, **quick-search suggestions**,
  **like/save on source**, **share links**, and **track chapters** (tap a
  chapter to seek).
- **Clear failure reasons** — when an extension cannot do something (no
  lyrics support, sign-in required, source returned nothing), Stereo says
  exactly that instead of a generic error.

### Official sources
Published from
[JAHYNGROUPOFTRADERS/Stereo-Sources](https://github.com/JAHYNGROUPOFTRADERS/Stereo-Sources).
**JioSaavn auto-installs on first launch and is the default source**;
**YouTube auto-installs too**. Both go through the same signature/trust
verification as a manual install, show as Installed in the Sources list,
and retry on the next launch if the first download fails (e.g. offline).

| Source | Package |
|---|---|
| JioSaavn source (default, auto-installed) | `jiosaavn-source.eapk` |
| YouTube source (auto-installed) | `youtube-source.eapk` |
| Download source | `download-source.eapk` |

You can also install any compatible Echo `.eapk` from a file or URL.

### Privacy
- No ads, no tracking SDKs, no forced accounts.
- Listening history, playlists, favorites and extension credentials stay
  on-device (credentials in encrypted storage).
- Backup export/import for your library data.

---

## Installation

1. Download the latest signed `Stereo-vX.Y.Z.apk` from
   [Releases](https://github.com/JAHYNGROUPOFTRADERS/Stereo/releases).
2. Allow "install unknown apps" for your browser/file manager if Android asks.
3. Open Stereo, grant the audio permission for your local library.
4. JioSaavn (default) and YouTube sources install automatically on first
   launch. Go to **Explore** for more sources (your own `.eapk` file/URL)
   and approve the install consent screen for those.

> The Android package name remains `com.gungun.music` for update
> compatibility with earlier installs; the app is Stereo.

## Using extensions

- **Add a source:** Explore → pick an official source, or install from
  file/URL. Review the package name, version and signer on the consent
  screen before approving.
- **Sign in (YouTube):** tap Sign in on the YouTube source and complete
  Google sign-in in the in-app page. If Google blocks the in-app page,
  Stereo offers a **cookie-paste** route with step-by-step instructions
  (Firefox + Cookie-Editor on phone, or PC browser) so login still
  completes.
- **Lyrics / Radio / Share:** open Now Playing and use the glass dock —
  Lyrics shows timed lines when the source provides them, Radio queues
  related tracks, Share sends the source's share link.
- **Remove a source:** Explore/Settings → the source → uninstall. Its
  credentials and cookies are cleared with it.

## Build from source

Requirements: JDK 17, Android SDK (API 36), Gradle 9.3.1 (wrapper included).

```bash
git clone https://github.com/JAHYNGROUPOFTRADERS/Stereo.git
cd Stereo/Android-project
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :app:lintDebug
```

Signed release build (keystore stays outside the repo):

```bash
export ANDROID_KEYSTORE_PATH=/path/to/your-release.jks
export ANDROID_KEYSTORE_PASSWORD=...
export ANDROID_KEY_ALIAS=...
export ANDROID_KEY_PASSWORD=...
./gradlew :app:assembleRelease
```

Release builds keep the Echo common API and host libraries unobfuscated
(see `app/proguard-rules.pro`) so runtime-loaded extensions keep linking.

## Testing status (2.10.0)

- Verified: unit tests, lint, signed release build, and
  install/launch/navigation in an Android 12 (API 31) emulator with logcat
  checked for crashes (screenshots above are from that run), including
  first-launch JioSaavn/YouTube auto-install.
- Still needs a real phone: YouTube Google sign-in with a real account
  (in-app page and cookie-paste route), online playback end-to-end, and
  final visual check. Emulator results are not a substitute for
  on-device testing.

## License

GPL-3.0 — see [LICENSE](LICENSE). Echo extension API:
`dev.brahmkshatriya.echo:common-android` (used as a library dependency).
