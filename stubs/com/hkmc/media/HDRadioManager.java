package com.hkmc.media;

public class HDRadioManager {
    public HDRadioManager(android.content.Context ctx) {}
    public native void addListener(HDRadioListener listener);
    public native void removeListener(HDRadioListener listener);
    public native void requestHDAlbumArt();
}
