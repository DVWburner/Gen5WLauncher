package android.database;
public class Cursor{
 int i=-1;
 int[][] values={{6,3,341},{4,3,340},{1,2,9370},{3,3,51},{5,1,720}};
 public int getColumnIndexOrThrow(String k){return k.equals("preset_no")?0:k.equals("band")?1:2;}
 public boolean moveToNext(){return ++i<values.length;}
 public int getInt(int column){return values[i][column];}
 public String getString(int c){return String.valueOf(getInt(c));}
 public void close(){}
}
