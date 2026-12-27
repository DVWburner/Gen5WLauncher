# Build the Gen5W launcher

Run `npm ci` in the checkout before you use these commands. Studio can edit and export themes without Java or the Android SDK.

## Change the release version

1. Edit `version` in the root `package.json`. Use three numbers such as `0.6.6`, without a `v` prefix.
2. Increase `androidVersionCode` in the same file. For example, use `34` after `33`.
3. Run `npm run version:sync` to update `package-lock.json`, `AndroidManifest.xml`, and `HomeSwitcher.java`.
4. Run `npm run version:check` and commit the updated files together.

Studio uses the package version for its version button, AI authoring context, catalog, exported `studioVersion`, and ZIP filename. Each theme keeps its own version and revision. The Android build uses the same release version for the launcher and NEMESIS package.

For GitHub tags that start with `v`, the check requires an exact match such as `v0.6.6`. The check leaves the working tree unchanged. It does not create a tag or publish a release.

For a new launcher version, supply the OEM resources and signing key described below and run `npm run release`. This bundles the freshly built installer with Studio. The published installer has its own version and SHA-256 pin. Changing the project version does not change which upstream binary is trusted.

## Get the published installer

Run `npm run installer` to get the original signed [v0.6.5 release](https://github.com/DVWburner/Gen5WLauncher/releases/tag/v0.6.5). The command checks the SHA-256 digest, caches the download under `.build-tools/`, and writes two files.

- `dist/gen5w-launcher-0.6.5-nemesis.zip` contains the USB installer that Studio uses.
- `dist/gen5w-launcher-0.6.5-nemesis-package.zip` contains the APK, HomeSwitcher service, and NEMESIS scripts.

The command refuses to replace different files at those paths. Move local builds aside before switching to published files.

Run `npm run package` to bundle the verified upstream installer with Studio. This command needs no signing key or Android SDK.

## Set up the Android build

1. Set `JAVA_HOME` to a JDK with Java 8 compilation support. Use JDK 17 to match the published release.
2. Install Android SDK Platform 28 and Build Tools 35.0.1. Set `ANDROID_HOME` to the SDK directory.
3. To reproduce the upstream DEX files, also install Build Tools 28.0.3. Set `GEN5W_D8_VERSION` to `28.0.3` to use its Java compiler for DEX. Keep `GEN5W_BUILD_TOOLS` at `35.0.1` for native Apple Silicon tools. By default the build selects the newest installed version for both.

### When you need the Gen5W framework

In [the manifest](../android/app/AndroidManifest.xml), `SS` means split screen. Both the launcher and theme manager request the full display width with `android:disableSS="true"`. On compatible Gen5W systems, this tells the head unit to hide its right-hand split-screen panel. The status bar has a separate setting.

The standard Android SDK lacks this attribute. The resource compiler reads its numeric ID from the stock Gen5W `framework-res.apk` when it compiles the manifest. This APK contains Android system resources. The build uses it only at compile time and leaves it out of the installer.

For a new Android version, put a matching copy at `oem/framework-res.apk` or set `GEN5W_FRAMEWORK_RES` to its path. Both development and release builds can reuse the compiled manifest from the verified v0.6.5 installer when the source manifest and compiled resource table still match. Even a version change edits the manifest.

## Build a development installer

Run `npm run build:android`. The build runs the host tests, compiles both Java programs, and checks the APK signature, alignment, and manifest. Find the two NEMESIS archives in `dist/development/`.

The first build creates `keys/development/gen5w-launcher-app.p12` and `keys/development/gen5w-launcher-app.pass`. Keep both files private. Development builds ignore the publisher's keystore and password. [Android requires the same signing certificate](https://developer.android.com/studio/publish/app-signing#considerations) for in-place updates on Gen5W.

If you previously generated a development key under `keys/`, move that development key and its matching password file into `keys/development/` to keep your test installations updatable. If the old development build took its password from the environment, save it in the matching `.pass` file with restricted permissions. Leave the publisher's key in its original location.

For unchanged v0.6.5 sources, run `npm run compare:android` to compare the development archives with the published installer. The comparison excludes the APK certificate, signature, and ZIP container metadata.

## Build a publisher release

1. Complete the Android setup and [update the version](#change-the-release-version).
2. Keep the original publisher keystore at `keys/gen5w-launcher-app.p12`. The original build uses the same path and PKCS12 format.
3. Supply its password through the `GEN5W_KEYSTORE_PASS` environment variable using your secret manager.
4. Run `npm run release`. The command writes the USB installer, NEMESIS package, and Studio ZIP to `dist/`. It does not publish them.

The release build never generates a key. It verifies the signed APK with `apksigner` and requires a single signer whose SHA-256 certificate fingerprint matches the [v0.6.5 publisher](https://github.com/DVWburner/Gen5WLauncher/releases/tag/v0.6.5). A missing key, missing password, or different certificate stops the build before it writes release archives. Studio embeds the USB installer built from that verified APK.

## Other build commands

| Command | Result |
| --- | --- |
| `npm run test:host` | Runs the Java store, hybrid economy, and visibility suites with a JDK and a loopback HTTP mock. |
| `npm run build:map` | Builds `dist/Gen5W-Map-Probe-USB.zip`. |
| `npm run build:sensor` | Builds `dist/Gen5W-Sensor-Diagnostic-USB.zip`. |

Both diagnostic builds require the Android SDK. Neither executes the diagnostics.
