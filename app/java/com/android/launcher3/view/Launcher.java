package com.android.launcher3.view;

import com.gen5w.launcher.MainActivity;

/**
 * The Home activity of Gen5W Launcher, under the class name of the stock Home screen.
 *
 * The car's navigation app draws its home map for any app, but shows the frames only while the
 * activity in front has this class name (it does not look at the package). ModeManagerService uses
 * the same name to tell whether the Home screen is in front.
 */
public final class Launcher extends MainActivity {
}
