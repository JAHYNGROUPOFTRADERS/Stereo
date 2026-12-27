# Stereo Physical-Device QA Checklist

Run this checklist across **2–3 physical Android devices** spanning supported API levels before cutting a production release.

## Device Matrix
| Slot | Target OS / API | ABI | Notes |
|---|---|---|---|
| Device A | Android 8.0–10 (API 26–29) | `armeabi-v7a` or `arm64-v8a` | Legacy `READ_EXTERNAL_STORAGE` path, pre-Q MediaStore fallback |
| Device B | Android 12–13 (API 31–33) | `arm64-v8a` | `READ_MEDIA_AUDIO`, `POST_NOTIFICATIONS`, API 31+ D2D backup rules |
| Device C | Android 14–16/17 (API 34–37) | `arm64-v8a` (16 KB page check if available) | Android 14+ read-only DCL, foreground media service, edge-to-edge |

## 1. Install & Upgrade Safety
- [ ] Verify APK SHA-256 and `apksigner verify --verbose --print-certs`.
- [ ] Confirm `android:debuggable=false` for release APK.
- [ ] Clean install succeeds and opens to Splash → Onboarding.
- [ ] In-place upgrade (`adb install -r`) preserves local playlists, favorites, history, queue, and settings.
- [ ] Mismatched-signature upgrade is cleanly rejected by Android (never loses user data automatically).

## 2. Local Library & Permissions
- [ ] Audio permission prompt works on API 26–32 (`READ_EXTERNAL_STORAGE`) and API 33+ (`READ_MEDIA_AUDIO`).
- [ ] Local music scan discovers audio files (≥ 10 s), artwork, album, artist, folder, and storage stats.
- [ ] Rescan refreshes newly added/removed audio files without crashing.

## 3. Gapless Playback & Crossfade
- [ ] **Gapless ON:** two consecutive local tracks transition seamlessly with no artificial silence.
- [ ] **Gapless OFF:** brief boundary pause occurs between consecutive local tracks.
- [ ] **Crossfade = 0 s (Off):** normal instant/gapless transition with full volume.
- [ ] **Crossfade = 3 s / 6 s:** smooth fade-out at track end and fade-in on next track; volume always returns to 100%.
- [ ] **Short tracks (< 2×fade + 2 s):** crossfade safely skips without cutting audio.
- [ ] **Pause/Resume during fade:** cancels fade cleanly and restores full volume on resume.
- [ ] **Skip / Seek / Clear Queue during fade:** cancels pending fade and avoids jumping to wrong track.
- [ ] **Background / Screen Off:** transitions, notifications, lock-screen controls, and Bluetooth headset buttons work reliably.

## 4. Extension Security
- [ ] Installing from `Stereo-Sources` URL works over HTTPS only; `http://` links are rejected.
- [ ] Consent dialog shows trust badge, signer DN & SHA-256, package SHA-256, warnings, and capabilities.
- [ ] Modified/tampered `.eapk` is rejected before any code runs.
- [ ] Signer-change update is blocked with clear message; previous working version remains active.
- [ ] Failed activation rolls back cleanly without deleting the existing extension.
- [ ] Uninstall removes `.pkg`, extracted native libs, opt cache, and trust pin.

## 5. Privacy, Diagnostics & Stability
- [ ] `Settings → Privacy → Export Local Diagnostics (JSON)` saves via SAF; verify JSON has zero cookies, tokens, track titles, history, or profile data.
- [ ] Logcat (`adb logcat -s GungunPerf GungunPlayer ExtensionManager`) contains no track titles, tokens, or URLs.
- [ ] `allowBackup=false` + D2D rules verified (no credentials/library copied).
- [ ] Light, Dark, and System themes + Liquid Glass slider + 7 accents render smoothly without ANR/jank.
- [ ] Zero fatal exceptions in `adb logcat -d -s AndroidRuntime:E`.

## Sign-off
- Tested by: ___________________  Date: ___________
- Device A result: `PASS / FAIL / NOT TESTED`
- Device B result: `PASS / FAIL / NOT TESTED`
- Device C result: `PASS / FAIL / NOT TESTED`
