package com.broadcom.bt.avrcp;

import android.os.IBinder;

public interface IBluetoothAvrcpController {
    boolean sendBTAudioCommand(int cmd, int arg);

    final class Stub {
        public static IBluetoothAvrcpController service;

        public static IBluetoothAvrcpController asInterface(IBinder binder) {
            return service;
        }
    }
}
