package android.bluetooth;

public interface BluetoothProfile {
    int AVRCP_CONTROLLER = 12;

    interface ServiceListener {
        void onServiceConnected(int id, BluetoothProfile proxy);
        void onServiceDisconnected(int id);
    }
}
