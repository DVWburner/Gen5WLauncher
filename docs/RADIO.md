# FM, HD Radio and SiriusXM

On compatible head units the existing Now Playing widget can display a station or channel logo supplied by the tuner. The APK requests `com.hkmc.permission.ACCESS_RADIO`. The firmware determines availability. Logos take priority over album covers. Source changes invalidate pending artwork. A theme may expose the optional `sxm_info` action to display radio status.

The FM arrows use the radio remote. SiriusXM arrows use the ordered saved presets when available, with a media key fallback when a preset cannot be selected. Radio Play/Pause toggles mute. Track sources still use Play/Pause.

If the firmware has no user mute setter, the fallback can set a recognized active radio stream to zero. A second tap restores the previous level only for the same stream at zero. Switching sources or restarting can discard the saved level. Use the volume knob to restore sound in that case. No volume is restored automatically at boot.

## Development

Run `bash scripts/test-radio.sh` with JDK 17 and `ANDROID_JAR` set to an Android 28 platform JAR. The script compiles the launcher and service and exercises the media controller with simulated dependencies. The HKMC classes in `stubs/` are compile-time fixtures only. They must remain outside the APK.

For a parked device check, switch between analog FM, HD subchannels, SiriusXM and a playback source. Check that old logos disappear, each tap changes only one preset, and repeated mute restores the original level. Confirm USB and projection playback can pause and resume. Also test a unit without SiriusXM or radio permission.
