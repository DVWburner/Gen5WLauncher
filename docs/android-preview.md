# Preview a theme on Android

Open **Settings → Android preview** to mirror your theme to the launcher's Java renderer on an Android emulator. Ordinary Studio editing and export work without Android tools.

## Set up a downloaded Studio app

Studio includes the preview APK. You can skip installing a JDK, Android SDK Build Tools, OEM resources and signing keys.

1. Install [Android Studio](https://developer.android.com/studio). In [SDK Manager](https://developer.android.com/studio/intro/update), open **SDK Tools** and install **Android SDK Platform-Tools** and **Android Emulator**.
2. In [Device Manager](https://developer.android.com/studio/run/managing-avds), create a virtual device with an Android 9 (API 28) or newer system image matching your CPU. A landscape display at 1920 × 720 and 160 dpi is closest to the car. Other screen sizes work with letterboxing.
3. Name the device **Gen5W** for automatic startup. Otherwise, start it in Device Manager first and wait for Android to boot.
4. Open Studio and click the gear on the start screen or editor toolbar. Start Android preview in Settings. Open a project or choose **Start with template**. Change a color, select a different page or try Undo to check the connection.

Only one preview can run at a time across Studio profiles. Stop the preview in Settings before starting it in another window. Stopping ends the preview activity. You can keep the emulator open for the next session.

## Troubleshooting

- **SDK missing**. Studio checks the standard Android Studio SDK location. For a custom installation, set [`ANDROID_HOME`](https://developer.android.com/tools/variables) to the absolute SDK directory shown in SDK Manager and restart Studio with that environment. The SDK directory contains `platform-tools`.
- **No emulator**. Check that Device Manager shows a running virtual device. Studio refuses physical devices. If several emulators are running, close the extras or set `ANDROID_SERIAL` to the desired serial from `adb devices` before launching Studio.
- **Signature mismatch**. Another build may have signed the preview with a different debug key. On the emulator, uninstall **Gen5W Studio Preview**, then retry. This removes its cached data on the emulator. Studio keeps the project folder on your computer.

## Run from a source checkout

Install Node.js 22.14 or later, JDK 17 or later, Android SDK Platform 35 and Build Tools 35.0.0 in addition to the emulator tools. Set `JAVA_HOME` or put JDK tools on `PATH`. Set `ANDROID_HOME` to the SDK directory. The project also accepts a local SDK at `.build-tools/android-sdk`.

Run `npm ci` and `npm start`, then use Settings. Studio compiles the APK when preview starts. For automatic startup, run `npm run preview:android` instead of `npm start`. To choose a specific emulator, run `npm run preview:android -- emulator-5554`.

## What the preview shows

The separate debug app uses the launcher's `LayoutEngine`, `BackgroundHostView` and `AssetResolver`. It draws at 1920 × 720, reserving 90 pixels for a placeholder when the theme enables the system bar. Studio supplies simulated data. Page navigation works locally. Vehicle commands, other app launches, live album art, service overlays and the actual OEM system bar are outside this preview. Fonts and graphics can differ between a modern Android image and a KitKat head unit.

Sync is one-way. Studio sends the active layout, page selections and readings via ADB to the app's private storage. Switching packs or importing assets also sends a theme ZIP. The preview app needs no network permission. Its last copy remains on the virtual device. To remove the app and its copy, run `adb -s emulator-5554 uninstall com.gen5w.preview`.

`npm run build:preview-apk` writes `build/preview/Gen5WPreview.apk` using a locally generated debug key under `keys/development/`. The car APK and NEMESIS packages exclude the preview activity.

## Verify the live connection

Run the smoke test with the same Android SDK and virtual device. Keep the preview activity in the foreground on the emulator.

```sh
npm run test:preview
```

To select a running emulator, use `npm run test:preview -- emulator-5554`. The test opens Studio with a temporary profile and imports a disposable theme. It compares pixels on the Studio canvas and in emulator screenshots after import, a CLI color change, an editor change and undo. The test enables CLI access only for its temporary profile.
