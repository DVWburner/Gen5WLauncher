#!/usr/bin/env bash
set -eu
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac --release 8 -d "$out" svc/java/com/gen5w/launcher/svc/{BootStrikeGuard,SwitcherStateStore}.java tests/home/BootStrikeTest.java
java -ea -cp "$out" com.gen5w.launcher.svc.BootStrikeTest "$out"
