package android.util;

public class LruCache<K, V> extends java.util.LinkedHashMap<K, V> {
    public LruCache(int limit) {}
    protected int sizeOf(K key, V value) { return 1; }
    public void evictAll() { clear(); }
}
