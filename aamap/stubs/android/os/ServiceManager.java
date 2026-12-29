// SPDX-License-Identifier: Apache-2.0
// Compile-only hidden Android framework stub; never packaged into HomeMap.dex.
package android.os;

public final class ServiceManager {
    private ServiceManager() {}
    public static void addService(String name, IBinder service) {}
    public static IBinder checkService(String name) { return null; }
    public static IBinder getService(String name) { return null; }
}
