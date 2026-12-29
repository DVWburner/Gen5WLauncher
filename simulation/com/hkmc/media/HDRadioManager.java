package com.hkmc.media;

public class HDRadioManager {
    public static boolean denyListen;

    public HDRadioManager(android.content.Context ctx) {}

    public void addListener(HDRadioListener listener) {
        if (denyListen) {
            throw new SecurityException("denied");
        }
    }

    public void removeListener(HDRadioListener listener) {}

    public void requestHDAlbumArt() {}
}
