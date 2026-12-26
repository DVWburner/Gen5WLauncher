package android.media;
public class AudioManager {
 public static final java.util.List<String> events=new java.util.ArrayList<String>();
 public void dispatchMediaKeyEvent(android.view.KeyEvent e){events.add(e.key+"/"+e.action);}
}
