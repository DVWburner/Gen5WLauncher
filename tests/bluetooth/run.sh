#!/usr/bin/env bash
# Run from the repository root with JDK 17 and the same android.jar used for the app.
set -eu
: "${ANDROID_JAR:?Set ANDROID_JAR to the Android SDK platform android.jar}"
case "$(uname -s)" in
    MINGW*|CYGWIN*|MSYS*) SEP=';'; norm() { cygpath -m "$1"; } ;;
    *) SEP=':'; norm() { printf '%s' "$1"; } ;;
esac
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
mkdir "$out/api" "$out/app" "$out/test"
OUT=$(norm "$out")
AJAR=$(norm "$ANDROID_JAR")
javac --release 8 -encoding UTF-8 -cp "$AJAR" -d "$OUT/api" $(find stubs -name '*.java')
# Compile production sources against the Android API before shadowing it with host fakes.
javac --release 8 -encoding UTF-8 -cp "$AJAR${SEP}$OUT/api" -d "$OUT/app" \
    -sourcepath "app/java${SEP}shared/java" \
    app/java/com/gen5w/launcher/media/NowPlayingController.java \
    app/java/com/gen5w/launcher/media/HdFeed.java \
    app/java/com/gen5w/launcher/media/SxmFeed.java
javac --release 8 -encoding UTF-8 -cp "$OUT/app${SEP}$OUT/api${SEP}$AJAR" -d "$OUT/test" \
    $(find simulation tests/bluetooth -name '*.java')
for test in Gen5wBluetoothTest BluetoothControlsTest MediaRemoteTest; do
    java -ea -cp "$OUT/test${SEP}$OUT/app${SEP}$OUT/api${SEP}$AJAR" "com.gen5w.launcher.media.$test"
done
