package com.hkmc.media.sxm65h;

public class Manager {
    public Manager(android.content.Context ctx) {}
    public void addListener(Listener listener) {}
    public void removeListener(Listener listener) {}
    public void requestAllAvailableChannels() {}
    public void requestAllAvailableChannelsImg() {}
    public int getLastTunedChannelID() { return 0; }
    public int tuneDirect(int channel, boolean live) { return 0; }
    public int requestChannelArt(int channel) { return 0; }
    public String requestAlbumArt(int channel) { return null; }
}
