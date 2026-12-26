package com.hkmc.media.sxm65h;
public class Manager {
    public static boolean denyAlbum,denyLogo,denyTune;
    public void requestAllAvailableChannelsImg() {}
    public void requestAllAvailableChannels() {}
    public int getLastTunedChannelID(){return last;}
    public static int last; public int tuneDirect(int channel,boolean live){if(denyTune)throw new SecurityException();last=channel;return 0;}
    public Manager(android.content.Context ctx) {}
    public void addListener(Listener listener) {}
    public void removeListener(Listener listener) {}
    public int requestChannelArt(int channel){if(denyLogo)throw new SecurityException();return 0;}
    public String requestAlbumArt(int channel){if(denyAlbum)throw new SecurityException();return null;}
}
