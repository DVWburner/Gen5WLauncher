package android.content;

import android.database.Cursor;

public class ContentResolver {
    public Cursor query(android.net.Uri u, String[] p, String cond, String[] args, String order) {
        return new Cursor() {
            int i = -1;
            final int[][] values = {
                    { 6, 3, 341 },
                    { 4, 3, 340 },
                    { 1, 2, 9370 },
                    { 3, 3, 51 },
                    { 5, 1, 720 }
            };

            @Override
            public int getColumnIndexOrThrow(String k) {
                return k.equals("preset_no") ? 0 : (k.equals("band") ? 1 : 2);
            }

            @Override
            public boolean moveToNext() {
                return ++i < values.length;
            }

            @Override
            public int getInt(int column) {
                return values[i][column];
            }

            @Override
            public String getString(int c) {
                return String.valueOf(getInt(c));
            }

            @Override
            public void close() {}
        };
    }

    public java.io.InputStream openInputStream(android.net.Uri u) {
        return null;
    }
}
