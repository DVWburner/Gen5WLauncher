#!/bin/bash
set -eu
b=$1
case "$(uname -s)" in
    MINGW*|CYGWIN*|MSYS*) SEP=';'; norm() { cygpath -m "$1"; } ;;
    *) SEP=':'; norm() { printf '%s' "$1"; } ;;
esac
mkdir -p "$b/test"
B=$(norm "$b")
AJAR=$(norm "$ANDROID_JAR")
javac --release 8 -cp "$B/classes${SEP}$B/api${SEP}$AJAR" -encoding UTF-8 -d "$B/test" $(find simulation -name '*.java')
java -ea -cp "$B/test${SEP}$B/classes${SEP}$B/api${SEP}$AJAR" com.gen5w.launcher.media.RadioTestHost
java -ea -cp "$B/test${SEP}$B/classes${SEP}$B/api${SEP}$AJAR" com.gen5w.launcher.media.SourceSwitchTest
java -ea -cp "$B/test${SEP}$B/classes" UserMuteTest
java -ea -cp "$B/test${SEP}$B/classes${SEP}$B/api${SEP}$AJAR" com.gen5w.launcher.media.MediaRemoteTest
java -ea -cp "$B/test${SEP}$B/classes" RadioLevelTest
