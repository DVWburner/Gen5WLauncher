// SPDX-License-Identifier: Apache-2.0
// Compile-only hidden Android framework stub; never packaged into HomeMap.dex.
package android.os;

public final class SystemProperties {
    private SystemProperties() {}
    public static String get(String key) { return ""; }
    public static String get(String key, String def) { return def; }
    public static int getInt(String key, int def) { return def; }
    public static void set(String key, String val) {}
}
