package com.hkmc.media.sxm65h;

public class Listener {
    public void onAllAvailableChannelsReceived(Channel[] rows, int count) {}
    public void onAllAvailableChannelsImgReceived(Channel[] rows, int count) {}
    public void onUpdatedChannelsReceived(Channel[] rows) {}
    public void onCurrentChannelUpdated(Channel channel) {}
    public void onChannelArtsReceived(int channel, ChannelArt[] images) {}
    public void onAlbumArtsReceived(int channel, ChannelArt[] images) {}
}
