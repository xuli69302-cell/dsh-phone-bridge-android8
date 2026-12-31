package com.dsh.phonebridge27;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;
import org.json.JSONArray;
import org.json.JSONObject;

final class CalendarOps {
    private CalendarOps() {}

    private static Uri eventsUri() {
        return CalendarContract.Events.CONTENT_URI;
    }

    static JSONObject list(Context c, long from, long to, int maxEvents) throws CmdException {
        ContentResolver cr = c.getContentResolver();
        String[] proj = new String[]{
                CalendarContract.Events._ID, CalendarContract.Events.TITLE,
                CalendarContract.Events.DTSTART, CalendarContract.Events.DTEND,
                CalendarContract.Events.EVENT_LOCATION, CalendarContract.Events.DESCRIPTION,
                CalendarContract.Events.CALENDAR_ID};
        String sel = CalendarContract.Events.DTEND + " >= ? AND " + CalendarContract.Events.DTSTART + " <= ?";
        String[] args = new String[]{String.valueOf(from), String.valueOf(to)};
        Cursor cur;
        try {
            cur = cr.query(eventsUri(), proj, sel, args, CalendarContract.Events.DTSTART + " ASC");
        } catch (SecurityException e) {
            throw new CmdException("CALENDAR_PERMISSION", "没有日历读写权限，请在 App 里授予");
        }
        if (cur == null) throw new CmdException("CALENDAR_ERROR", "系统日历查询失败");
        JSONArray arr = new JSONArray();
        int cap = Math.max(1, Math.min(500, maxEvents));
        try {
            while (cur.moveToNext() && arr.length() < cap) {
                JSONObject o = new JSONObject();
                o.put("id", cur.getLong(0));
                o.put("title", cur.getString(1) == null ? "" : cur.getString(1));
                o.put("start", cur.getLong(2));
                o.put("end", cur.getLong(3));
                o.put("location", cur.getString(4) == null ? "" : cur.getString(4));
                o.put("description", cur.getString(5) == null ? "" : cur.getString(5));
                o.put("calendarId", cur.getLong(6));
                arr.put(o);
            }
        } catch (Exception e) {
            throw new CmdException("CALENDAR_ERROR", e.getMessage());
        } finally {
            cur.close();
        }
        try {
            return new JSONObject()
                    .put("events", arr)
                    .put("total", arr.length())
                    .put("truncated", false)
                    .put("timeZone", java.util.TimeZone.getDefault().getID());
        }
        catch (Exception e) { return new JSONObject(); }
    }

    static JSONObject add(Context c, String title, long start, long end, String desc,
                          String location, long calendarId) throws CmdException {
        ContentResolver cr = c.getContentResolver();
        if (calendarId <= 0) {
            Cursor cur = cr.query(CalendarContract.Calendars.CONTENT_URI,
                    new String[]{CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL},
                    null, null, null);
            if (cur != null) {
                while (cur.moveToNext()) {
                    if (cur.getInt(1) >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) {
                        calendarId = cur.getLong(0);
                        break;
                    }
                }
                cur.close();
            }
        }
        if (calendarId <= 0) throw new CmdException("CALENDAR_ERROR", "找不到可写日历");
        ContentValues v = new ContentValues();
        v.put(CalendarContract.Events.CALENDAR_ID, calendarId);
        v.put(CalendarContract.Events.TITLE, title);
        v.put(CalendarContract.Events.DTSTART, start);
        v.put(CalendarContract.Events.DTEND, end > start ? end : start + 3600000L);
        v.put(CalendarContract.Events.EVENT_TIMEZONE, java.util.TimeZone.getDefault().getID());
        if (desc != null) v.put(CalendarContract.Events.DESCRIPTION, desc);
        if (location != null) v.put(CalendarContract.Events.EVENT_LOCATION, location);
        try {
            Uri uri = cr.insert(eventsUri(), v);
            if (uri == null) throw new CmdException("CALENDAR_ERROR", "插入日程失败");
            long id = Long.parseLong(uri.getLastPathSegment());
            try { return new JSONObject().put("ok", true).put("id", id); }
            catch (Exception e) { return new JSONObject(); }
        } catch (SecurityException e) {
            throw new CmdException("CALENDAR_PERMISSION", "没有日历写入权限");
        }
    }

    static JSONObject delete(Context c, long id) throws CmdException {
        ContentResolver cr = c.getContentResolver();
        try {
            int n = cr.delete(ContentUris.withAppendedId(eventsUri(), id), null, null);
            if (n <= 0) throw new CmdException("NOT_FOUND", "日程不存在: " + id);
            try { return new JSONObject().put("ok", true).put("id", id); }
            catch (Exception e) { return new JSONObject(); }
        } catch (SecurityException e) {
            throw new CmdException("CALENDAR_PERMISSION", "没有日历删除权限");
        }
    }
}
