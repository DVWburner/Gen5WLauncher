import com.gen5w.launcher.ipc.*;
public class RadioLevelTest {
    public static class Param {public String mName="FM";public int mVolumeGroup=5;}
    public static class Mock {
        int st=8,v=7,writes;boolean muted=false;
        final Param p=new Param();
        public boolean getUserMuteState(){return muted;}
        public int getCurrentStreamType(){return st;}
        public int getVolume(int s){if(s!=st)throw new AssertionError();return v;}
        public Param getStreamTypeParameter(int s){return p;}
        public String getUserVolumeGroupName(int g,int i){return "VOLUMEGROUP_MEDIA";}
        public void muteAV(){throw new AssertionError();}
    }
    public static class Two extends Mock {
        public void setVolume(int s,int value){if(s!=st)throw new AssertionError();v=value;writes++;}
    }
    public static class Three extends Mock {
        public boolean setVolume(int s,int value,int flag){if(s!=st || flag!=0)throw new AssertionError();v=value;writes++;return true;}
    }
    public static class Denied extends Two {
        public void setVolume(int s,int v){writes++;throw new SecurityException();}
    }
    public static class Ignored extends Two {public void setVolume(int s,int v){writes++;}}
    static RadioLevel l=new RadioLevel();
    static boolean tap(Mock a,String source){return l.tap(a,source,()->true).ok;}
    public static void main(String[] args){
        Two a=new Two();
        assert tap(a,"radio") && a.v==0 && l.held("radio");
        assert tap(a,"radio") && a.v==7 && !l.held("radio") && a.writes==2;
        Three b=new Three();b.p.mName="SXM";
        assert tap(b,"sxm") && b.v==0;
        b.st=9;assert !tap(b,"sxm") && b.writes==1;
        b.st=8;assert tap(b,"sxm") && b.v==7 && b.writes==2;
        for(String n:new String[]{"NAVI","TTS","PHONE","GSA","AVOFF","MIC","SXM",""}){a.p.mName=n;assert !tap(a,"radio");}
        a.p.mName="RADIO";
        assert !tap(a,"android_auto") && !tap(a,"usb_music");
        a.muted=true;assert !tap(a,"radio");a.muted=false;
        for(int i:new int[]{-1,0,46}){a.v=i;assert !tap(a,"radio");}
        a.v=4;int[] cnt={0};assert !l.tap(a,"radio",()->++cnt[0]<2).ok && a.writes==2;
        assert tap(a,"radio");a.v=3;l.observe(a);assert !l.held("radio");
        assert tap(a,"radio");l.forget();assert !tap(a,"radio") && a.v==0;
        Denied d=new Denied();assert !tap(d,"radio") && d.writes==1;
        Ignored x=new Ignored();assert !tap(x,"radio") && x.writes==1 && !l.held("radio");
        assert !tap(new Mock(),"radio");
        System.out.println("Radio volume tests passed: FM, SXM, wheel, knob, source, rejected writes, no retries");
    }
}
