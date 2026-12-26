package com.gen5w.launcher.ipc;

import android.content.Context;

/** Optional public manager on builds with no user-mute setter in the service interface. */
public final class RadioAudio {
    private static volatile Object manager;
    private static boolean tried;
    private RadioAudio(){}
    public static synchronized void prepare(Context context){
        if(tried)return;
        tried=true;
        try {
            manager=Class.forName("com.hkmc.media.MicomAudioManager")
                    .getConstructor(Context.class).newInstance(context.getApplicationContext());
        } catch(Exception ignored){} catch(LinkageError ignored){}
    }
    public static Boolean read(){
        Object m=manager;
        if(m==null)return null;
        try{return UserMute.read(m.getClass(),m);}
        catch(Exception ignored){return null;}catch(LinkageError ignored){return null;}
    }
    private static final RadioLevel level=new RadioLevel();
    public static void forget(){level.forget();}
    public static boolean held(String source){return level.held(source);}
    public static void observe(){level.observe(manager);}
    public static UserMute.Result toggle(String source,RadioLevel.Guard guard){
        Object m=manager;
        if(m==null)return new UserMute.Result(false,"Manager unavailable");
        UserMute.Result nativeResult=UserMute.toggle(m.getClass(),m);
        if(nativeResult.ok || !nativeResult.text.startsWith(UserMute.NO_API))return nativeResult;
        UserMute.Result r=level.tap(m,source,guard);
        if(r.ok)return r;
        try{return new UserMute.Result(false,r.text+"\nMgr "+RadioLevel.signature(m.getClass()));}
        catch(Exception|LinkageError ignored){return r;}
    }
}
