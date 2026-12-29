#!/usr/bin/env bash
# Run from the repository root with JDK 17.
set -eu
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac --release 8 -encoding UTF-8 -d "$out" \
    app/java/com/gen5w/launcher/ipc/QuietFader.java tests/quiet/QuietTest.java
java -ea -cp "$out" QuietTest
