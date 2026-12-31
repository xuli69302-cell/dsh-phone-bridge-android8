package com.dsh.phonebridge27;

import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import org.json.JSONObject;

public class BridgeNotifier extends NotificationListenerService {
    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        if (getPackageName().equals(sbn.getPackageName())) return;
        Bundle extras = sbn.getNotification() == null ? null : sbn.getNotification().extras;
        JSONObject data = new JSONObject();
        try {
            data.put("pkg", sbn.getPackageName() == null ? "" : sbn.getPackageName());
            data.put("key", sbn.getKey() == null ? "" : sbn.getKey());
            data.put("time", sbn.getPostTime());
            if (extras != null) {
                CharSequence title = extras.getCharSequence(android.app.Notification.EXTRA_TITLE);
                CharSequence text = extras.getCharSequence(android.app.Notification.EXTRA_TEXT);
                CharSequence big = extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT);
                CharSequence summary = extras.getCharSequence(android.app.Notification.EXTRA_SUMMARY_TEXT);
                data.put("title", title == null ? "" : title.toString());
                data.put("text", text == null ? "" : text.toString());
                data.put("bigText", big == null ? "" : big.toString());
                if (summary != null) data.put("summary", summary.toString());
            } else {
                data.put("title", "");
                data.put("text", "");
                data.put("bigText", "");
            }
            BridgeService svc = BridgeService.instance;
            if (svc != null) svc.notifyEvent(data);
        } catch (Exception ignored) {}
    }

    @Override public void onNotificationRemoved(StatusBarNotification sbn) {}
}