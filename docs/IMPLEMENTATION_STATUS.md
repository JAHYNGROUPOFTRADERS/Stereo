# Stereo Implementation Status

- [x] Foundation & Gradle configuration (`com.gungun.music`, Kotlin 2.3.20, AGP 9.1.0, Media3 1.11.0, Room 2.8.5)
- [x] Liquid Glass Design System (Dark/Light/System, 7 accents, glass components, floating nav + mini player)
- [x] Custom App Icon & About Logo (from `Gungun/logo.png`)
- [x] Local Music Discovery (`MediaStoreScanner` + Room persistence)
- [x] Media3 Audio Engine (`ExoPlayer` + `GungunPlaybackService` + `GungunPlayerManager`)
- [x] Playlists, Favorites, Queue Management & Smart Shuffle (Pure / Smart / Discovery + JUnit tests)
- [x] Third-party online music extensions: extension interface, package installer (+ button in Explore), extension storage table, merged trending/search, per-track stream resolution
- [x] Audius integration and its stored data removed (Room migration 1 → 2)
- [x] Zero Ads / Zero Trackers / No Forced Login
- [~] Physical device verification & live listening QA
- [x] Extension security: consent dialog, signer pinning, unsigned-downgrade block, legacy no-pin quarantine, hash-verified native libraries
- [x] Extension settings UI (text/switch/list/slider/multiple-choice/action) for Echo sources, e.g. Spotify Client ID
- [x] Echo Raw stream support in the player (stereo-raw:// DataSource)
- [x] Local backup export/import (playlists, favorites, non-sensitive settings; no credentials)
- [x] GPL-3.0 LICENSE added (legal review still advisable for the Echo UPL dependency)
- [ ] Trusted-publisher allow-list fingerprints for official sources (empty until official signer certs are published)
- [ ] Extension process isolation/sandbox (extensions still run in-process after consent)
