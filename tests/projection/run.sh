#!/usr/bin/env bash
# Run from the repository root with JDK 17.
set -eu
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac --release 8 -encoding UTF-8 -d "$out" \
  shared/java/com/gen5w/launcher/ipc/{DriverProfileNormalizer,ProjectionState}.java \
  app/java/com/gen5w/launcher/ProjectionSwitch.java \
  svc/java/com/gen5w/launcher/svc/ProjectionWidth.java tests/projection/*.java
java -ea -cp "$out" com.gen5w.launcher.svc.ProjectionWidthTest
java -ea -cp "$out" com.gen5w.launcher.ProjectionSwitchTest
