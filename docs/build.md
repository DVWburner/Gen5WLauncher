# Build Studio and the Gen5W launcher

Run `npm ci` in the checkout before you use these commands. Studio can edit and export themes without Java or the Android SDK.

## Change the release version

1. Edit `version` in the root `package.json`. Use three numbers such as `0.6.6`, without a `v` prefix.
2. Increase `androidVersionCode` in the same file. For example, use `34` after `33`.
3. Run `npm run version:sync` to update `package-lock.json`, `AndroidManifest.xml`, and `HomeSwitcher.java`.
4. Run `npm run version:check` and commit the updated files together.

Studio uses the package version for its version button, AI authoring context, catalog, exported `studioVersion`, and download filenames. Each theme keeps its own version and revision. The Android build uses the same release version for the launcher and NEMESIS package.

For GitHub tags that start with `v`, the check requires an exact match such as `v0.6.6`. The check leaves the working tree unchanged. It does not create a tag or publish a release.

## Set up the Android build

1. Set `JAVA_HOME` to JDK 17.
2. Set `ANDROID_HOME` to an SDK with Build Tools 35.0.x and Android Platform 28 or 19. The build prefers Platform 28 if both are installed.
3. To select specific installed tool versions, set `GEN5W_BUILD_TOOLS` and optionally `GEN5W_D8_VERSION`. By default the build uses the newest installed Build Tools with D8.

### Supply the required Gen5W framework

The [launcher manifest](../android/app/AndroidManifest.xml) sets `android:disableSS="true"` on the launcher and theme manager. On compatible Gen5W systems, this requests the full display width by hiding the right-hand split-screen panel.

The standard Android SDK lacks this attribute. The compiler needs the stock Gen5W `framework-res.apk`. The build looks for it in the same order as the [original PowerShell build](https://github.com/DVWburner/Gen5WLauncher/blob/v0.6.5/scripts/build.ps1#L92-L96).

1. The file named by `GEN5W_FRAMEWORK_RES`.
2. `oem/framework-res.apk` in the checkout.
3. `../Gen5WThemer/oem-dump/Gen5W_Theme_Dump/04_apks/framework/framework-res.apk` in a sibling project.

If none of these files exists, `npm run build:android` and `npm run release` stop before Android compilation. The framework is only a compiler input. The build leaves it out of the installer and verifies `android:disableSS=true` on both activities in the signed APK.

## Build a development installer

Run `npm run build:android`. The build runs the host tests, compiles both Java programs, and checks the APK signature, alignment, and manifest. Find the two NEMESIS archives in `dist/development/`.

The first build creates `keys/development/gen5w-launcher-app.p12` and `keys/development/gen5w-launcher-app.pass`. Keep both files private. Development builds ignore the publisher's keystore and password. [Android requires the same signing certificate](https://developer.android.com/studio/publish/app-signing#considerations) for in-place updates on Gen5W.

If you previously generated a development key under `keys/`, move that development key and its matching password file into `keys/development/` to keep your test installations updatable. If the old development build took its password from the environment, save it in the matching `.pass` file with restricted permissions. Leave the publisher's key in its original location.

The USB installer `gen5w-launcher-<version>-nemesis.zip` contains the other ZIP, `gen5w-launcher-<version>-nemesis-package.zip`, under the name `packages/gen5w.launcher.zip`. Use the outer installer for USB installation.

To compare with another local build, run `npm run compare:android -- path/to/reference-usb.zip`. Use the same SDK and Build Tools for both builds. The comparison excludes the APK signer certificate, signature, and ZIP container metadata.

## Build and publish Studio

Install JDK 17 or later, Android SDK Platform 35 and Build Tools 35.0.0, then set `ANDROID_HOME` to the SDK directory. Run `npm run package` on the target OS and CPU. It runs `npm run build:preview-apk` to compile a standalone emulator app, then `npm run package:studio` to bundle it as an Electron resource. The first build downloads Electron and packaging tools. The output under `dist/studio/` includes one portable download plus a staging directory. Distribute only the `.exe`, `.AppImage` or Mac ZIP.

Run `npm run test:desktop` after building. Add `-- path/to/theme.zip` to exercise a local ThemePack. Set `STUDIO_EXECUTABLE` to an absolute path to test the staged executable. The test launches Electron with a temporary profile, supplies test folders at the native dialogs and checks the exported layout, manifest, thumbnail and asset hashes.

### Publish Studio manually

Push a tag matching the package version, such as `studio-v0.6.6` for Studio alone or `v0.6.6` for a shared release. The [Studio workflow](../.github/workflows/studio.yml) builds and tests Windows and Linux packages for x64 and arm64. It uploads workflow artifacts and leaves publication to you. Branch pushes, pull requests and manual runs skip packaging.

In each terminal, run `export GH_REPO=OWNER/Gen5WLauncher`, replacing `OWNER` with the account that owns the tag. Confirm the destination with `gh repo view "$GH_REPO" --json nameWithOwner` before downloading or publishing.

1. Wait for the tag run to pass. Check out that tag and use the same GitHub Actions run ID for all downloads.
2. Run these commands on each Mac with native Node.js. If you only have Apple Silicon, build the arm64 ZIP first, then follow the Intel instructions below in a separate checkout. Replace `RUN_ID` with the numeric run ID. Each build bundles the same debug-signed emulator APK as the Windows and Linux packages. The smoke test verifies that the bundled APK matches the downloaded file.

   ```sh
   npm ci
   gh run download RUN_ID -n Android-preview -D build/preview
   npm run package:studio
   dir=mac
   if [ "$(node -p process.arch)" = arm64 ]; then dir=mac-arm64; fi
   STUDIO_EXECUTABLE="$PWD/dist/studio/$dir/Gen5W Studio.app/Contents/MacOS/Gen5W Studio" npm run test:desktop
   ```

3. Run `gh run download RUN_ID -p 'Studio-*' -D dist/artifacts` once. Copy the four extracted executables and both Mac ZIPs from the respective `dist/studio/` directories into an empty `dist/release/` folder. Check that each platform has both architectures for the tagged version. Keep the preview APK inside Studio.
4. Create a draft with `gh release create TAG --verify-tag --draft --generate-notes dist/release/*`. Replace `TAG` with the pushed tag. For an existing release, use `gh release upload TAG dist/release/*`. Verify the two `.exe` files, two `.AppImage` files and two macOS ZIPs on GitHub before publishing the draft.

Studio packaging needs neither the OEM framework APK nor the vehicle launcher's signing key. To include a launcher in a USB export, select **Include NEMESIS launcher installer** and choose an existing outer USB ZIP. Studio never fetches or builds an installer during export.

### Build the Intel ZIP on Apple Silicon

Use a clean checkout of the same tag. Build the renderer with the host tools, then install the locked Intel versions of Sharp and libvips for packaging. Replace `RUN_ID` with the tag run ID.

```sh
set -e
npm ci
gh run download RUN_ID -n Android-preview -D build/preview
npm run build
native=$(mktemp -d)
cp package.json package-lock.json "$native/"
(cd "$native" && npm ci --ignore-scripts --omit=dev --os=darwin --cpu=x64)
mv node_modules/@img/sharp-darwin-arm64 node_modules/@img/sharp-libvips-darwin-arm64 "$native/"
cp -R "$native/node_modules/@img/sharp-darwin-x64" "$native/node_modules/@img/sharp-libvips-darwin-x64" node_modules/@img/
npx --no-install electron-builder --mac zip --x64 --publish never
app="dist/studio/mac/Gen5W Studio.app"
codesign --verify --deep --strict "$app"
lipo "$app/Contents/MacOS/Gen5W Studio" -verify_arch x86_64
lipo "$app"/Contents/Resources/app.asar.unpacked/node_modules/@img/sharp-darwin-x64/lib/*.node -verify_arch x86_64
npm ci
```

The last command restores the host dependencies. Run the packaged desktop test on an Intel Mac or a Mac with Rosetta. The signature and architecture checks alone cannot verify that the app launches.

## Build an Android publisher release

1. Complete the Android setup and [update the version](#change-the-release-version).
2. Keep the original publisher keystore at `keys/gen5w-launcher-app.p12`. The original build uses the same path and PKCS12 format.
3. Supply its password through the `GEN5W_KEYSTORE_PASS` environment variable using your secret manager.
4. Run `npm run release`. The command writes the USB installer and NEMESIS package to `dist/`. It does not publish them.

The release build never generates a key. It verifies the signed APK with `apksigner` and requires a single signer whose SHA-256 certificate fingerprint matches the [v0.6.5 publisher](https://github.com/DVWburner/Gen5WLauncher/releases/tag/v0.6.5). A missing key, missing password, or different certificate stops the build before it writes release archives.

## Other build commands

| Command | Result |
| --- | --- |
| `npm run test:host` | Runs the Java store, hybrid economy, and visibility suites with a JDK and a loopback HTTP mock. |
| `npm run build:map` | Builds `dist/Gen5W-Map-Probe-USB.zip`. |
| `npm run build:sensor` | Builds `dist/Gen5W-Sensor-Diagnostic-USB.zip`. |

Both diagnostic builds require the Android SDK. Neither executes the diagnostics.
