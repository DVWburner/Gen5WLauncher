package com.gen5w.launcher.ipc;
import java.util.*;
public final class SwitcherClient {
 public static final List<String> keys=new ArrayList<>();
 public interface SimpleCallback {void onResult(boolean ok,String message);}
 public static void sendCarCommandAsync(String cmd,String arg,SimpleCallback cb){
  keys.add(cmd); if(cb!=null)cb.onResult(true,"");
 }
}
