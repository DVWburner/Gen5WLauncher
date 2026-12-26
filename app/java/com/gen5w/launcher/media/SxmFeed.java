package com.gen5w.launcher.media;

import com.hkmc.media.sxm65h.ChannelArt;
import com.hkmc.media.sxm65h.Channel;
import com.hkmc.media.sxm65h.Listener;
import com.hkmc.media.sxm65h.Manager;

public final class SxmFeed implements RadioFeed, SatelliteControl {
    private final java.util.concurrent.ConcurrentHashMap<Integer,String> paths =
        new java.util.concurrent.ConcurrentHashMap<Integer,String>();
    private long lastListMs = -30000L;
    public int currentChannel(){return manager.getLastTunedChannelID();}
    public int tuneTo(int n){return manager.tuneDirect(n,true);}
    private Manager manager;
    private Listener listener;
    private int channel;
    private Sink sink;

    public void open(android.content.Context ctx) { manager = new Manager(ctx); }

    public void listen(final Station station, final Sink target) {
        channel = station.number;
        sink = target;
        String cached=paths.get(channel);
        if(cached!=null)target.image(Station.LOGO,null,cached,"sxm-directory");
        listener = new Listener() {
            private void check(Channel row) {
                try {
                    if(row==null || row.mChannelID<=0)return;
                    String path=row.mImageName;
                    if(path==null || !path.startsWith("/") || path.length()>1024)return;
                    if(paths.size()<768 || paths.containsKey(row.mChannelID))paths.put(row.mChannelID,path);
                    if(station.accepts(row.mChannelID))
                        target.image(Station.LOGO,null,path,"sxm-directory");
                } catch(LinkageError e) {target.status("SXM channel fields unavailable");}
            }
            private void accept(Channel[] rows) {
                if(rows!=null)for(Channel row:rows)check(row);
            }
            @Override public void onCurrentChannelUpdated(Channel row){check(row);}
            @Override public void onAllAvailableChannelsImgReceived(Channel[] rows,int count){accept(rows);}
            @Override public void onAllAvailableChannelsReceived(Channel[] rows,int count){accept(rows);}
            @Override public void onUpdatedChannelsReceived(Channel[] rows){accept(rows);}
            @Override public void onChannelArtsReceived(int n, ChannelArt[] items) {
                if (station.accepts(n)) deliver(items, Station.LOGO, target);
            }
            @Override public void onAlbumArtsReceived(int n, ChannelArt[] items) {
                if (station.accepts(n)) deliver(items, Station.ALBUM, target);
            }
        };
        try {manager.addListener(listener);target.status("listener=OK");}
        catch(RuntimeException | LinkageError e){listener=null;target.status("listener="+reason(e));}
    }

    private static void deliver(ChannelArt[] items, int kind, Sink target) {
        if (items == null || items.length == 0) { target.status("SXM empty response"); return; }
        try {
            ChannelArt selected = null;
            for (ChannelArt a : items) {
                if (a == null || a.mFilename == null || !a.mFilename.startsWith("/")) continue;
                if (selected == null || a.mImageType == 0) selected = a;
                if (a.mImageType == 0) break;
            }
            if (selected != null) target.image(kind, null, selected.mFilename,
                    kind == Station.LOGO ? "sxm-channel" : "sxm-album");
            else target.status("SXM missing file path");
        } catch (LinkageError ignored) { target.status("SXM art fields unavailable"); }
    }

    private static String reason(Throwable e){
        return e instanceof SecurityException ? "denied" : e.getClass().getSimpleName();
    }
    public void request() {
        long now=android.os.SystemClock.elapsedRealtime();
        if(now-lastListMs>=10000L){
            lastListMs=now;
            String query="sent";
            try{manager.requestAllAvailableChannels();}catch(LinkageError | RuntimeException e){query=reason(e);}
            try{manager.requestAllAvailableChannelsImg();sink.status("list="+query+"/sent");}
            catch(LinkageError | RuntimeException e){sink.status("list="+query+"/"+reason(e));}
        }
        try{sink.status("logo=result "+manager.requestChannelArt(channel));}
        catch(LinkageError | RuntimeException e){sink.status("logo="+reason(e));}
        try{
            String file=manager.requestAlbumArt(channel);
            if(file!=null && file.startsWith("/")){
                sink.status("album=file");
                sink.image(Station.ALBUM,null,file,"sxm-album");
            }else sink.status("album=no file");
        }catch(LinkageError | RuntimeException e){sink.status("album="+reason(e));}
    }
    public void detach() {
        Listener old = listener;
        listener = null;
        sink = null;
        if (old != null) manager.removeListener(old);
    }
}
