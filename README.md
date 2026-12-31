<div align="center">

<img src="logo.png" alt="Stereo Logo" width="160" style="border-radius: 28px;" />

# Stereo

**Your Music. Your Mood. Your Rules.**

A privacy-first Android music player with a frosted **liquid-glass UI**, built
with **Kotlin + Jetpack Compose + Media3 (ExoPlayer)**. Stereo plays your
on-device library offline and runs user-installed **Echo-format `.eapk`
extensions** for online sources — you choose the sources, Stereo ships with
no bundled scrapers, no ads, and no trackers.

![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B%20(API%2026)-D8B77A?style=flat-square&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.3.20-7F52FF?style=flat-square&logo=kotlin&logoColor=white)
![Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)
![Media3](https://img.shields.io/badge/Media3%20ExoPlayer-1.11.0-34A853?style=flat-square)
![License](https://img.shields.io/badge/License-GPL--3.0-2E7D32?style=flat-square)

</div>

---

## Screenshots

Captured from Stereo **2.9.0** running in an Android 12 (API 31) emulator
during release testing — a real app screen, no mockup. (The emulator's
guest system ANR dialog blocked clean captures of later screens in that
run; the app process stayed alive with no crashes in logcat.)

<img src="docs/screenshots/01-onboarding.png" alt="Stereo onboarding, liquid-glass UI" width="320" />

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

### Four official sources
Installable from the **Explore** tab, published from
[JAHYNGROUPOFTRADERS/Stereo-Sources](https://github.com/JAHYNGROUPOFTRADERS/Stereo-Sources):

| Source | Package |
|---|---|
| Download source | `download-source.eapk` |
| YouTube source | `youtube-source.eapk` |
| JioSaavn source | `jiosaavn-source.eapk` |
| Spotify Connect | `spotify_connect.eapk` (from [echo-spotify-connect-extension](https://github.com/JAHYNGROUPOFTRADERS/echo-spotify-connect-extension), official Spotify Web API, your own Client ID) |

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
4. Go to **Explore** to add online sources (the four official sources above,
   or your own `.eapk` file/URL) and approve the install consent screen.

> The Android package name remains `com.gungun.music` for update
> compatibility with earlier installs; the app is Stereo.

## Using extensions

- **Add a source:** Explore → pick an official source, or install from
  file/URL. Review the package name, version and signer on the consent
  screen before approving.
- **Sign in:** sources that need an account (e.g. Spotify Connect) open
  their own login/settings inside Stereo — enter your own Client ID where
  the source asks for it.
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

## Testing status (2.9.0)

- Verified: debug + signed release builds, 65 unit tests, lint, and
  install/launch/navigation in an Android 12 emulator with logcat checked
  for crashes (screenshots above are from that run).
- Still needs a real phone: Spotify sign-in/Connect playback with a real
  Client ID, online source playback end-to-end, and final visual check.
  Emulator results are not a substitute for on-device testing.

## License

GPL-3.0 — see [LICENSE](LICENSE). Echo extension API:
`dev.brahmkshatriya.echo:common-android` (used as a library dependency).
