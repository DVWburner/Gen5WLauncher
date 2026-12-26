#!/usr/bin/env bash
# Host checks only. No signing keys, vendor firmware or device required.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_JAR:?Set ANDROID_JAR to the Android 28 platform jar}"
b=$(mktemp -d "${TMPDIR:-/tmp}/gen5w-radio.XXXXXX")
trap 'rm -rf "$b"' EXIT
mkdir -p "$b/api" "$b/classes" "$b/service" "$b/host"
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
compile -cp "$ANDROID_JAR" -d "$b/api" @"$b/api.list"
compile -cp "$ANDROID_JAR:$b/api" -d "$b/classes" "$b/R.java" @"$b/app.list"
compile -cp "$ANDROID_JAR" -d "$b/service" @"$b/service.list"
test ! -d "$b/classes/com/hkmc"
compile -cp "$b/classes" -d "$b/host" tests/host/{HybridEconomyTest,VisibilityRuleEvaluatorTest}.java
for suite in com.gen5w.launcher.ipc.HybridEconomyTest VisibilityRuleEvaluatorTest; do
    java -ea -cp "$b/host:$b/classes" "$suite"
done
bash simulation/run.sh "$b"
