package android.database;

public interface Cursor {
    int getColumnIndexOrThrow(String k);
    boolean moveToNext();
    int getInt(int column);
    String getString(int c);
    void close();
}
