package android.content;
public class Context {
 public static boolean radioGranted=true;
 public int checkCallingOrSelfPermission(String permission){return radioGranted && permission.equals("com.hkmc.permission.ACCESS_RADIO")?0:-1;}
 public Object getSystemService(String name){return "audio".equals(name)?new android.media.AudioManager():null;}
 public android.database.Cursor query(android.net.Uri u,String[] p,String cond,String[] args,String order){return new android.database.Cursor();}
 public Context getApplicationContext(){return this;}
 public Context getContentResolver(){return this;}
 public java.io.InputStream openInputStream(android.net.Uri u){return null;}
}
