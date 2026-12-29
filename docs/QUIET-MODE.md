# Quiet Mode

**Car Controls → Audio → Quiet Mode** moves the front/rear sound position to the front. Tap again to restore the previous position for the active driver. The control leaves left/right balance, volume, mute, source and EQ unchanged. How much sound reaches the rear seats depends on the amplifier.

The default **Quiet Mode** tile and the `quiet_mode` and `quiet` widget presets still open the factory Rear Care activity where available. If that activity is missing, they use the same fader control as Car Controls. No theme update is required.

- **ON** means fully forward. If you set that position manually and no earlier position is stored, tapping returns the fader to center.
- **OFF** means the last confirmed position was elsewhere.
- **—** means the driver profile is unavailable.
- **Check** means the launcher could not verify the position. An interrupted change can leave the fader partway through its travel. Check **Sound → Position** before trying again.

Opening Car Controls reads the position. Only a tap changes it. The launcher saves the restore position locally for each driver and checks the amplifier after each step. Verify operation at low volume while parked. Restore the position before clearing app data or uninstalling.

Run `bash tests/quiet/run.sh` from the repository root for the simulated amplifier checks.
