#!/usr/bin/env bash
# Run from the repository root with JDK 17 and the same android.jar used for the app.
set -eu
: "${ANDROID_JAR:?Set ANDROID_JAR to the Android SDK platform android.jar}"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
mkdir "$out/app" "$out/test"
# Compile production sources against the Android API before shadowing it with host fakes.
javac --release 8 -encoding UTF-8 -cp "$ANDROID_JAR" -d "$out/app" \
    -sourcepath app/java:shared/java app/java/com/gen5w/launcher/media/NowPlayingController.java
# Also load any shared Android utility fakes provided by the media simulations.
fakes=(tests/bluetooth)
if [[ -d simulation/android/util ]]; then fakes+=(simulation/android/util); fi
javac --release 8 -encoding UTF-8 -cp "$out/app:$ANDROID_JAR" -d "$out/test" \
    $(find "${fakes[@]}" -name '*.java')
for test in Gen5wBluetoothTest BluetoothControlsTest MediaRemoteTest; do
    java -ea -cp "$out/test:$out/app:$ANDROID_JAR" "com.gen5w.launcher.media.$test"
done
