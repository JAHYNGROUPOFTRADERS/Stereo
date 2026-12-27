# Stereo release signing

Stereo must ship a **properly signed release APK** (`app-release.apk`), never the
debug build (`app-debug.apk`, debug-signed, `debuggable=true`).

The Gradle side is already wired: `Android-project/app/build.gradle.kts` reads
signing values only from environment variables and applies the `release`
signing config only when all of them are present. With no values set,
`assembleRelease` still builds (unsigned), so CI and local builds keep working.

| Environment variable (Gradle) | Purpose |
| --- | --- |
| `STEREO_KEYSTORE_PATH` | Path to the decoded keystore file on the build machine |
| `STEREO_KEYSTORE_PASSWORD` | Keystore password |
| `STEREO_KEY_ALIAS` | Key alias inside the keystore |
| `STEREO_KEY_PASSWORD` | Key password |

## Owner-only setup (Yathartha, once)

Never send the keystore or any password in chat, and never commit them to the
repository. Create the keystore on your own machine, back it up offline in two
places (losing it means future updates cannot be signed with the same key),
then store it in GitHub Secrets.

```bash
keytool -genkeypair -v \
  -keystore stereo-release.keystore \
  -alias stereo \
  -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 stereo-release.keystore > stereo-release.keystore.b64
```

In GitHub: **Stereo repo → Settings → Secrets and variables → Actions → New
repository secret**, add exactly these four secrets:

| GitHub Secret | Value |
| --- | --- |
| `STEREO_KEYSTORE_BASE64` | Contents of `stereo-release.keystore.b64` |
| `STEREO_KEYSTORE_PASSWORD` | Keystore password you chose |
| `STEREO_KEY_ALIAS` | `stereo` (or the alias you chose) |
| `STEREO_KEY_PASSWORD` | Key password you chose |

Delete the `.b64` file after adding the secret; keep the original keystore
only in your offline backup.

## Required `.github/workflows/release.yml` change

The GitHub App used by Muse does not have `workflows` permission, so this
patch must be applied by the owner (GitHub web editor or local git). Replace
the steps from **"Build installable APK"** through **"Create GitHub Release"**
with:

```yaml
      - name: Decode release keystore
        env:
          STEREO_KEYSTORE_BASE64: ${{ secrets.STEREO_KEYSTORE_BASE64 }}
        run: |
          if [ -z "$STEREO_KEYSTORE_BASE64" ]; then
            echo "::error::STEREO_KEYSTORE_BASE64 secret is missing; refusing to publish an unsigned/debug APK."
            exit 1
          fi
          echo "$STEREO_KEYSTORE_BASE64" | base64 -d > "$RUNNER_TEMP/stereo-release.keystore"

      - name: Build signed release APK
        env:
          STEREO_KEYSTORE_PATH: ${{ runner.temp }}/stereo-release.keystore
          STEREO_KEYSTORE_PASSWORD: ${{ secrets.STEREO_KEYSTORE_PASSWORD }}
          STEREO_KEY_ALIAS: ${{ secrets.STEREO_KEY_ALIAS }}
          STEREO_KEY_PASSWORD: ${{ secrets.STEREO_KEY_PASSWORD }}
        run: ./gradlew assembleRelease --stacktrace

      - name: Prepare and verify release asset
        id: asset
        run: |
          cp app/build/outputs/apk/release/app-release.apk \
             "Stereo-v${{ steps.version.outputs.version }}.apk"
          APKSIGNER=$(find "$ANDROID_HOME/build-tools" -name apksigner | sort -V | tail -1)
          "$APKSIGNER" verify --verbose --print-certs \
            "Stereo-v${{ steps.version.outputs.version }}.apk"
          AAPT2=$(find "$ANDROID_HOME/build-tools" -name aapt2 | sort -V | tail -1)
          if "$AAPT2" dump xmltree \
              "Stereo-v${{ steps.version.outputs.version }}.apk" \
              --file AndroidManifest.xml | grep -q 'debuggable.*=true'; then
            echo "::error::APK is debuggable; refusing to publish."
            exit 1
          fi
          SHA=$(sha256sum "Stereo-v${{ steps.version.outputs.version }}.apk" | cut -d' ' -f1)
          echo "sha256=$SHA" >> "$GITHUB_OUTPUT"
          ls -lh Stereo-*.apk

      - name: Upload R8 mapping file
        uses: actions/upload-artifact@v4
        with:
          name: r8-mapping-v${{ steps.version.outputs.version }}
          path: Android-project/app/build/outputs/mapping/release/mapping.txt
          if-no-files-found: warn

      - name: Create GitHub Release
        uses: softprops/action-gh-release@v2
        with:
          tag_name: v${{ steps.version.outputs.version }}
          name: Stereo v${{ steps.version.outputs.version }}
          generate_release_notes: true
          files: Android-project/Stereo-v${{ steps.version.outputs.version }}.apk
          body: |
            ## Stereo v${{ steps.version.outputs.version }}

            Privacy-first Android music player with Liquid Glass UI.

            **Install:** download the APK below and install it (allow
            "install from unknown sources" if Android asks).

            **SHA-256:** `${{ steps.asset.outputs.sha256 }}`

            **Upgrading from v2.7.1 or earlier:** those builds were
            debug-signed, so Android cannot update them in place with this
            properly signed build. Uninstall the old Stereo first, then
            install this APK. Playlists/history stored only in the old app
            will be removed with it, so export anything you need first.
```

Notes:

- The workflow must **fail** when secrets are missing. Silently falling back
  to a debug APK is how v2.7.1 shipped debuggable.
- `assembleDebug` is no longer needed in the release workflow; CI already
  builds debug + release on every PR.
- Keep the R8 `mapping.txt` for every release so crash stack traces from
  that version can be de-obfuscated later.

## Verification checklist for every release

1. `apksigner verify --verbose --print-certs` shows the release certificate
   (not `CN=Android Debug`) and v2/v3 signing schemes verify.
2. Manifest `debuggable` is absent/false.
3. SHA-256 of the published asset matches the release notes.
4. APK installs over the previous **signed** release without uninstalling.
5. On-device smoke test: play/pause, queue next/previous, online source
   resolve, notification controls, restart app and resume.
6. Mapping file artifact saved for that version.

## Signature-change warning

v2.7.1 and earlier were debug-signed. The first properly signed release
cannot upgrade them in place because Android requires the same signing
certificate for updates. Release notes for that version must say so plainly
(uninstall old, then install new), as in the template above. After that one
transition, every future release must use the same release keystore.
