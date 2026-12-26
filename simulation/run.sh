#!/bin/bash
set -eu
b=$1
mkdir -p "$b/test"
javac --release 8 -cp "$b/classes:$ANDROID_JAR" -encoding UTF-8 -d "$b/test" $(find simulation stubs -name '*.java') \
    app/java/com/gen5w/launcher/media/{RadioArtwork,Station,RadioFeed,HdFeed,SxmFeed,SatelliteControl,SatellitePresets}.java
java -cp "$b/test" com.gen5w.launcher.media.RadioTestHost
java -cp "$b/test:$b/classes:$ANDROID_JAR" com.gen5w.launcher.media.SourceSwitchTest
java -cp "$b/test:$b/classes" UserMuteTest
java -cp "$b/test:$b/classes:$ANDROID_JAR" com.gen5w.launcher.media.MediaRemoteTest
java -ea -cp "$b/test:$b/classes" RadioLevelTest
