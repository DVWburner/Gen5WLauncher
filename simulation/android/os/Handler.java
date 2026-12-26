package android.os;
import java.util.*;
public class Handler {
 public static List<Runnable> ready=Collections.synchronizedList(new ArrayList<Runnable>()), delayed=new ArrayList<>();
 public Handler(Looper l){}
 public boolean post(Runnable r){ready.add(r);return true;}
 public boolean postDelayed(Runnable r,long t){delayed.add(r);return true;}
 public static void flush(){while (!ready.isEmpty()) ready.remove(0).run();}
 public static void tick(){flush();ready.addAll(delayed);delayed.clear();flush();}
}
