package com.dsh.phonebridge27;

import android.content.Context;
import android.content.SharedPreferences;

final class Store {
    private static final String NAME = "dsh_bridge_27";

    private Store() {}

    static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    static String get(Context c, String key, String def) {
        return prefs(c).getString(key, def);
    }

    static void put(Context c, String key, String value) {
        prefs(c).edit().putString(key, value).apply();
    }

    static String deviceId(Context c) {
        String id = get(c, "deviceId", "");
        if (id.length() == 0) {
            byte[] b = Protocol.random(16);
            StringBuilder sb = new StringBuilder(32);
            for (byte x : b) sb.append(String.format("%02x", x & 0xff));
            id = sb.toString();
            put(c, "deviceId", id);
        }
        return id;
    }

    static byte[] deviceKey(Context c) {
        String s = get(c, "deviceKey", "");
        if (s.length() == 0) {
            s = Protocol.b64u(Protocol.random(32));
            put(c, "deviceKey", s);
        }
        return Protocol.unb64u(s);
    }

    static String token(Context c) {
        return get(c, "token", "");
    }

    static void saveToken(Context c, String token) {
        put(c, "token", token == null ? "" : token);
    }
}