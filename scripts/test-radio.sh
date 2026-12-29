#!/usr/bin/env bash
# Host checks only. No signing keys, vendor firmware or device required.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_JAR:?Set ANDROID_JAR to the Android 28 platform jar}"
case "$(uname -s)" in
    MINGW*|CYGWIN*|MSYS*) SEP=';'; norm() { cygpath -m "$1"; } ;;
    *) SEP=':'; norm() { printf '%s' "$1"; } ;;
esac
b=$(mktemp -d "${TMPDIR:-/tmp}/gen5w-radio.XXXXXX")
trap 'rm -rf "$b"' EXIT
mkdir -p "$b/api" "$b/classes" "$b/service" "$b/host"
B=$(norm "$b")
AJAR=$(norm "$ANDROID_JAR")
# Only these two generated resource IDs are referenced by the launcher.
cat > "$b/R.java" <<'JAVA'
package com.gen5w.launcher;
public final class R {
    public static final class style {
        public static final int LauncherTheme=1, LauncherTheme_Fullscreen=2;
    }
}
JAVA
find stubs -name '*.java' > "$b/api.list"
find shared/java app/java -name '*.java' > "$b/app.list"
find shared/java svc/java -name '*.java' > "$b/service.list"
compile() { javac --release 8 -encoding UTF-8 "$@"; }
compile -cp "$AJAR" -d "$B/api" @"$B/api.list"
compile -cp "$AJAR${SEP}$B/api" -d "$B/classes" "$B/R.java" @"$B/app.list"
compile -cp "$AJAR" -d "$B/service" @"$B/service.list"
test ! -d "$b/classes/com/hkmc"
compile -cp "$B/classes" -d "$B/host" tests/host/{HybridEconomyTest,VisibilityRuleEvaluatorTest}.java
for suite in com.gen5w.launcher.ipc.HybridEconomyTest VisibilityRuleEvaluatorTest; do
    java -ea -cp "$B/host${SEP}$B/classes" "$suite"
done
bash simulation/run.sh "$b"
