# Production Release Signing Guide

## Current Status (2026-12-27)
- **No production release keystore exists yet** on the local machine or in GitHub Actions Secrets (`gh secret list` returned empty).
- Only the local Android debug keystore exists (`/home/killusingh/.android/debug.keystore`, cert SHA-256 `83b9ed13fa15c865d8e84c6d86cbb3fef45bec546d82ac9605d31ce069ce3387`), which signed `v2.5.3` and must **not** be used as a production identity.
- Do **not** generate, replace, or commit a production keystore without explicit repository-owner approval.

## Required GitHub Actions Secrets
Configure all four secrets under **Repository Settings → Secrets and variables → Actions**:

| Secret | Description |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | Base64-encoded production keystore (`.jks` or `.p12`, single line) |
| `ANDROID_KEYSTORE_PASSWORD` | Password for the keystore |
| `ANDROID_KEY_ALIAS` | Alias of the release signing key inside the keystore |
| `ANDROID_KEY_PASSWORD` | Password for the signing key |

The workflow `.github/workflows/release.yml` fails immediately if any secret is missing and **refuses** to fall back to `app-debug.apk`.

## Generating a Production Keystore (Owner Action Only)
Run once on a trusted offline machine and back up the file + passwords securely in a password manager (losing the key prevents future in-place updates):

```bash
keytool -genkeypair -v \
  -keystore stereo-release.jks \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -alias stereo-release
```

Encode for `ANDROID_KEYSTORE_BASE64` (never commit the output or keystore):

```bash
base64 -w 0 stereo-release.jks
```

## Local Signed Release Verification
```bash
cd Android-project
export ANDROID_KEYSTORE_PATH=/secure/path/to/stereo-release.jks
export ANDROID_KEYSTORE_PASSWORD='...'
export ANDROID_KEY_ALIAS='stereo-release'
export ANDROID_KEY_PASSWORD='...'

./gradlew assembleRelease

BT="$HOME/Android/Sdk/build-tools/37.0.0"
APK="app/build/outputs/apk/release/app-release.apk"
"$BT/apksigner" verify --verbose --print-certs "$APK"
"$BT/aapt2" dump xmltree "$APK" --file AndroidManifest.xml | grep debuggable || echo "debuggable=false (OK)"
sha256sum "$APK"
```

## Upgrade Warning (Debug-Signed → Production Signed)
Builds up to `v2.7.1` were signed with debug certificates (`CN=Android Debug`). Android blocks in-place upgrades when signing certificates change (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). Users upgrading to the first production-signed release must uninstall the debug-signed build once after noting/backing up any local playlists or preferences.
