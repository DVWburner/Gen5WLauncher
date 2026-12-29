package android.bluetooth;

public final class BluetoothAdapter {
    public static BluetoothAdapter adapter;

    public static BluetoothAdapter getDefaultAdapter() {
        return adapter;
    }

    public BluetoothProfile.ServiceListener callback;
    public boolean accept, deny;
    public int attempts, closed;

    public boolean getProfileProxy(android.content.Context c, BluetoothProfile.ServiceListener listener, int id) {
        assert id == BluetoothProfile.AVRCP_CONTROLLER;
        attempts++;
        if (deny) {
            throw new SecurityException();
        }
        callback = listener;
        return accept;
    }

    public void closeProfileProxy(int id, BluetoothProfile proxy) {
        closed++;
    }
}
