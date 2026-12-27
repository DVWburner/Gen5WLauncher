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

## Compile the launcher and service

A source build replaces both files in `dist/` with locally signed output. It never writes to a vehicle or a USB drive.

1. Set `JAVA_HOME` to a JDK with Java 8 compilation support. Use JDK 17 to match the published release.
2. Install Android SDK Platform 28 and Build Tools 35.0.1. Set `ANDROID_HOME` to the SDK directory.
3. To reproduce the upstream DEX files, also install Build Tools 28.0.3. Set `GEN5W_D8_VERSION` to `28.0.3` to use its Java compiler for DEX. Keep `GEN5W_BUILD_TOOLS` at `35.0.1` for native Apple Silicon tools. By default the build selects the newest installed version for both.
4. Run `npm run build:android`. The command runs the host tests, compiles both Java programs, signs the APK, and checks its signature, alignment, and manifest.
5. For unchanged v0.6.5 sources, run `npm run compare:android`. This command compares all nested payloads against the published installer. It excludes the APK signer certificate, signature, and ZIP container metadata.

The OEM attribute `android:disableSS` requires the vehicle's Android resource definitions. Supply `oem/framework-res.apk` or set `GEN5W_FRAMEWORK_RES` to its path to compile the manifest. Without that file, the build reuses the compiled manifest from the verified v0.6.5 installer. It checks the source XML digest and compiled resource table first. Changes to either require the OEM file.

The first local build generates a development key and random password in the ignored `keys/` directory. Keep both private. Set `GEN5W_KEYSTORE_PASS` to supply a password for an existing `keys/gen5w-launcher-app.p12`. A locally signed APK has a different identity from the publisher's APK. Use the published installer to retain the publisher's signature.

## Other build commands

| Command | Result |
| --- | --- |
| `npm run test:host` | Runs the Java store, hybrid economy, and visibility suites with a JDK and a loopback HTTP mock. |
| `npm run build:map` | Builds `dist/Gen5W-Map-Probe-USB.zip`. |
| `npm run build:sensor` | Builds `dist/Gen5W-Sensor-Diagnostic-USB.zip`. |
| `npm run release` | Builds the Android archives and packages Studio locally. |

Both diagnostic builds require the Android SDK. Neither executes the diagnostics.
