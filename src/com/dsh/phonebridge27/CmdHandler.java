package com.dsh.phonebridge27;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.provider.CalendarContract;
import org.json.JSONArray;
import org.json.JSONObject;

final class CmdHandler {
    private CmdHandler() {}

    private static String str(JSONObject a, String key, String def) {
        return a == null ? def : a.optString(key, def);
    }

    private static int integer(JSONObject a, String key, int def) {
        return a == null ? def : a.optInt(key, def);
    }

    private static long longVal(JSONObject a, String key, long def) {
        return a == null ? def : a.optLong(key, def);
    }

    private static double doubleVal(JSONObject a, String key, double def) {
        return a == null ? def : a.optDouble(key, def);
    }

    private static boolean bool(JSONObject a, String key, boolean def) {
        return a == null ? def : a.optBoolean(key, def);
    }

    private static BridgeAccessibility acc() throws CmdException {
        BridgeAccessibility a = BridgeAccessibility.instance;
        if (a == null) {
            throw new CmdException("ACCESSIBILITY_OFF", "无障碍服务未开启，请在手机 App 点「打开无障碍设置」后启用");
        }
        return a;
    }

    static Object handle(BridgeService svc, String cmd, JSONObject args) throws CmdException {
        if (args == null) args = new JSONObject();
        if ("ping".equals(cmd)) {
            try { return new JSONObject().put("pong", true); }
            catch (Exception e) { return new JSONObject(); }
        }
        if ("fs_list".equals(cmd)) return FileOps.list(str(args, "path", "/sdcard"), integer(args, "maxEntries", 500));
        if ("fs_stat".equals(cmd)) return FileOps.stat(str(args, "path", ""));
        if ("fs_read".equals(cmd)) {
            return FileOps.read(str(args, "path", ""), longVal(args, "offset", 0),
                    integer(args, "length", 524288), integer(args, "maxChars", 20000),
                    bool(args, "base64", false));
        }
        if ("fs_write".equals(cmd)) {
            return FileOps.write(str(args, "path", ""),
                    args.has("text") ? args.optString("text", null) : null,
                    args.has("dataB64") ? args.optString("dataB64", null) : null,
                    longVal(args, "offset", 0), bool(args, "truncate", true));
        }
        if ("fs_mkdir".equals(cmd)) return FileOps.mkdir(str(args, "path", ""));
        if ("fs_rm".equals(cmd)) return FileOps.rm(str(args, "path", ""), bool(args, "recursive", false));

        if ("screenshot".equals(cmd)) return svc.captureScreen();

        if ("ui_dump".equals(cmd)) {
            return acc().uiDump(integer(args, "maxDepth", 30), integer(args, "maxNodes", 400),
                    bool(args, "includeInvisible", false), str(args, "space", "image"));
        }
        if ("tap".equals(cmd)) {
            return acc().tap(doubleVal(args, "x", 0), doubleVal(args, "y", 0), str(args, "space", "image"));
        }
        if ("long_press".equals(cmd)) {
            return acc().longPress(doubleVal(args, "x", 0), doubleVal(args, "y", 0),
                    longVal(args, "durationMs", 800), str(args, "space", "image"));
        }
        if ("swipe".equals(cmd)) {
            return acc().swipe(doubleVal(args, "x1", 0), doubleVal(args, "y1", 0),
                    doubleVal(args, "x2", 0), doubleVal(args, "y2", 0),
                    longVal(args, "durationMs", 300), str(args, "space", "image"));
        }
        if ("tap_text".equals(cmd)) {
            return acc().tapText(str(args, "text", ""), bool(args, "exact", false), integer(args, "index", 0));
        }
        if ("set_text".equals(cmd)) {
            return acc().setText(str(args, "text", ""), str(args, "target", ""));
        }
        if ("input".equals(cmd)) {
            return acc().setText(str(args, "text", ""), "");
        }
        if ("key".equals(cmd)) return acc().key(str(args, "key", ""));
        if ("current_app".equals(cmd)) return acc().currentApp();
        if ("list_apps".equals(cmd)) return acc().listApps();
        if ("open_app".equals(cmd)) return acc().openApp(str(args, "package", ""));

        if ("calendar_status".equals(cmd)) return calendarStatus(svc);
        if ("calendar_list".equals(cmd)) {
            long now = System.currentTimeMillis();
            return CalendarOps.list(svc, longVal(args, "from", now - 86400000L),
                    longVal(args, "to", now + 7 * 86400000L), integer(args, "maxEvents", 50));
        }
        if ("calendar_add".equals(cmd)) {
            return CalendarOps.add(svc, str(args, "title", ""), longVal(args, "start", 0),
                    longVal(args, "end", 0), str(args, "description", ""),
                    str(args, "location", ""), longVal(args, "calendarId", 0));
        }
        if ("calendar_delete".equals(cmd)) {
            return CalendarOps.delete(svc, longVal(args, "id", 0));
        }
        throw new CmdException("UNSUPPORTED", "unknown cmd " + cmd);
    }

    private static JSONObject calendarStatus(Context c) throws CmdException {
        ContentResolver cr = c.getContentResolver();
        JSONArray arr = new JSONArray();
        Cursor cur = cr.query(CalendarContract.Calendars.CONTENT_URI,
                new String[]{CalendarContract.Calendars._ID, CalendarContract.Calendars.NAME,
                        CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                        CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
                        CalendarContract.Calendars.ACCOUNT_NAME},
                null, null, null);
        if (cur != null) {
            try {
                while (cur.moveToNext()) {
                    JSONObject o = new JSONObject();
                    o.put("id", cur.getLong(0));
                    o.put("name", cur.getString(2) == null ? "" : cur.getString(2));
                    o.put("account", cur.getString(4) == null ? "" : cur.getString(4));
                    o.put("writable", cur.getInt(3) >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR);
                    arr.put(o);
                }
            } catch (Exception e) {
                throw new CmdException("CALENDAR_ERROR", e.getMessage());
            } finally {
                cur.close();
            }
        }
        try {
            return new JSONObject().put("allowed", true).put("permission", "granted").put("calendars", arr);
        } catch (Exception e) {
            return new JSONObject();
        }
    }
}