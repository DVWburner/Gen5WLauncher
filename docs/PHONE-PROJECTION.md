# Phone Projection Full Screen

While parked, disconnect the phone or wireless adapter. Open **Home Failsafe → Phone Projection** in the default theme, or **Gen5W Themes → Failsafe → Phone Projection**. The dialog reads the current driver and both factory settings. Opening it and tapping **Refresh** leave the settings unchanged.

- **ON** means Android Auto and Apple CarPlay can both use the full display width.
- **OFF** means at least one allows the vehicle side panel. A tap enables full width for both. A second tap allows the panel for both.
- **—** means the current state could not be verified. Select the intended driver and refresh.

Wait for confirmation, then reconnect the phone. This controls the vehicle's side panel. Android Auto and CarPlay still manage their own dashboard layouts.

## Compatibility and recovery

The service requires the Gen5W left/right layout, step of specification 105, an empty useppsettings property, and existing binary androidauto_ss_osd and carplay_ss_osd flags. It checks the active driver before changing either setting and enforces a fail-closed Park and stationary check before writing (because CarPlay observes live setting changes). Driver 1 and Driver 2 use the _dr1 and _dr2 suffixes. Guest uses the unsuffixed keys.

The launcher verifies both values and attempts rollback after failed writes while the same driver remains active. If the change was interrupted or the profile changed, return to the original profile and refresh before reconnecting. Settings persist after switching launchers. To restore a previously mixed configuration, use the individual factory options if available.

Run the host checks with `bash tests/projection/run.sh` from the repository root.
