package com.dsh.phonebridge27;

import android.app.Application;

public class BridgeApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        Store.deviceId(this);
        Store.deviceKey(this);
    }
}