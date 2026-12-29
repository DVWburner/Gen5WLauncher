package android.content;
public class Intent {
 private final String action;
 public String pkg;
 public Intent setPackage(String s){pkg=s;return this;}
 private final android.os.Bundle items = new android.os.Bundle();
 public Intent(String action){this.action=action;}
 public String getAction(){return action;}
 public android.os.Bundle getExtras(){return items;}
}
