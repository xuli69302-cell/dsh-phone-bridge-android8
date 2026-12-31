package com.dsh.phonebridge27;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

public class BridgeAccessibility extends AccessibilityService {
    public static volatile BridgeAccessibility instance = null;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile String currentPackage = "";

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
    }

    @Override public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        CharSequence pkg = event.getPackageName();
        if (pkg != null && pkg.length() > 0) currentPackage = pkg.toString();
    }

    @Override public void onInterrupt() {}

    private DisplayMetrics metrics() {
        return getResources().getDisplayMetrics();
    }

    private float imageScale() {
        return 720f / metrics().widthPixels;
    }

    private float toScreenX(double x, String space) {
        return "screen".equals(space) ? (float) x : (float) (x * metrics().widthPixels / 720.0);
    }

    private float toScreenY(double y, String space) {
        return "screen".equals(space) ? (float) y : (float) (y * metrics().widthPixels / 720.0);
    }

    private AccessibilityNodeInfo rootNode() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null) return root;
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows != null) {
            for (AccessibilityWindowInfo w : windows) {
                if (w == null || w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r != null) return r;
            }
        }
        return null;
    }

    private void collect(AccessibilityNodeInfo node, JSONArray out, int depth, int maxDepth,
                         int maxNodes, boolean includeInvisible, float s) {
        if (node == null || out.length() >= maxNodes || depth > maxDepth) return;
        if (!includeInvisible && !node.isVisibleToUser()) return;
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        JSONObject o = new JSONObject();
        try {
            CharSequence text = node.getText();
            CharSequence desc = node.getContentDescription();
            CharSequence vid = node.getViewIdResourceName();
            o.put("text", text == null ? "" : text.toString());
            o.put("contentDescription", desc == null ? "" : desc.toString());
            o.put("viewId", vid == null ? "" : vid.toString());
            o.put("className", node.getClassName() == null ? "" : node.getClassName().toString());
            o.put("bounds", new JSONArray(new double[]{
                    Math.round(r.left * s), Math.round(r.top * s),
                    Math.round(r.width() * s), Math.round(r.height() * s)}));
            o.put("clickable", node.isClickable());
            o.put("editable", node.isEditable());
            o.put("focused", node.isFocused());
            o.put("scrollable", node.isScrollable());
            o.put("enabled", node.isEnabled());
            out.put(o);
        } catch (Exception ignored) {}
        int n = node.getChildCount();
        for (int i = 0; i < n && out.length() < maxNodes; i++) {
            collect(node.getChild(i), out, depth + 1, maxDepth, maxNodes, includeInvisible, s);
        }
    }

    JSONObject uiDump(int maxDepth, int maxNodes, boolean includeInvisible, String space) throws CmdException {
        AccessibilityNodeInfo root = rootNode();
        DisplayMetrics dm = metrics();
        JSONObject res = new JSONObject();
        try {
            boolean image = !"screen".equals(space);
            float s = image ? imageScale() : 1f;
            res.put("space", image ? "image" : "screen");
            res.put("width", image ? 720 : dm.widthPixels);
            res.put("height", image ? Math.round(dm.heightPixels * imageScale()) : dm.heightPixels);
            res.put("screenWidth", dm.widthPixels);
            res.put("screenHeight", dm.heightPixels);
            JSONArray arr = new JSONArray();
            if (root == null) {
                res.put("note", "无障碍读取不到当前窗口控件树（可能是游戏或自绘界面）");
            } else {
                try {
                    collect(root, arr, 0, maxDepth, maxNodes, includeInvisible, s);
                } finally {
                    root.recycle();
                }
            }
            res.put("nodes", arr);
            res.put("note", root == null ? "无障碍读取不到当前窗口控件树（可能是游戏或自绘界面）" : "");
            return res;
        } catch (Exception e) {
            throw new CmdException("UI_DUMP_ERROR", e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private boolean gesture(Path path, long duration) throws CmdException {
        final boolean[] ok = {false};
        final String[] err = {""};
        final CountDownLatch latch = new CountDownLatch(1);
        GestureDescription gd = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, duration))
                .build();
        main.post(new Runnable() {
            @Override public void run() {
                boolean sent = dispatchGesture(gd, new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription d) {
                        ok[0] = true;
                        latch.countDown();
                    }
                    @Override public void onCancelled(GestureDescription d) {
                        err[0] = "gesture cancelled";
                        latch.countDown();
                    }
                }, null);
                if (!sent) {
                    err[0] = "dispatchGesture returned false";
                    latch.countDown();
                }
            }
        });
        try {
            if (!latch.await(6, TimeUnit.SECONDS)) {
                throw new CmdException("GESTURE_TIMEOUT", "手势等待超时");
            }
            if (!ok[0]) throw new CmdException("GESTURE_FAILED", err[0].isEmpty() ? "手势执行失败" : err[0]);
            return true;
        } catch (InterruptedException ie) {
            throw new CmdException("GESTURE_INTERRUPTED", "手势被中断");
        }
    }

    JSONObject tap(double x, double y, String space) throws CmdException {
        Path p = new Path();
        float sx = toScreenX(x, space);
        float sy = toScreenY(y, space);
        p.moveTo(sx, sy);
        p.lineTo(sx + 0.1f, sy + 0.1f);
        gesture(p, 60);
        return okJson();
    }

    JSONObject longPress(double x, double y, long durationMs, String space) throws CmdException {
        Path p = new Path();
        float sx = toScreenX(x, space);
        float sy = toScreenY(y, space);
        p.moveTo(sx, sy);
        p.lineTo(sx + 0.1f, sy + 0.1f);
        gesture(p, Math.max(100, Math.min(10000, durationMs)));
        return okJson();
    }

    JSONObject swipe(double x1, double y1, double x2, double y2, long durationMs, String space) throws CmdException {
        Path p = new Path();
        p.moveTo(toScreenX(x1, space), toScreenY(y1, space));
        p.lineTo(toScreenX(x2, space), toScreenY(y2, space));
        gesture(p, Math.max(50, Math.min(10000, durationMs)));
        return okJson();
    }

    JSONObject key(String key) throws CmdException {
        int action = -1;
        if ("back".equals(key)) action = GLOBAL_ACTION_BACK;
        else if ("home".equals(key)) action = GLOBAL_ACTION_HOME;
        else if ("recents".equals(key)) action = GLOBAL_ACTION_RECENTS;
        else if ("notifications".equals(key)) action = GLOBAL_ACTION_NOTIFICATIONS;
        if (action < 0) throw new CmdException("KEY_UNSUPPORTED", "unsupported key: " + key);
        final int a = action;
        final boolean[] ok = {false};
        final CountDownLatch latch = new CountDownLatch(1);
        main.post(new Runnable() {
            @Override public void run() {
                ok[0] = performGlobalAction(a);
                latch.countDown();
            }
        });
        try {
            latch.await(4, TimeUnit.SECONDS);
            if (!ok[0]) throw new CmdException("KEY_FAILED", "performGlobalAction failed");
            return okJson();
        } catch (InterruptedException ie) {
            throw new CmdException("KEY_INTERRUPTED", "key action interrupted");
        }
    }

    private JSONObject okJson() {
        try { return new JSONObject().put("ok", true); }
        catch (Exception e) { return new JSONObject(); }
    }

    private List<AccessibilityNodeInfo> matchNodes(String text, boolean exact) {
        List<AccessibilityNodeInfo> found = new ArrayList<AccessibilityNodeInfo>();
        AccessibilityNodeInfo root = rootNode();
        if (root == null) return found;
        dfsMatch(root, text, exact, found);
        return found;
    }

    private void dfsMatch(AccessibilityNodeInfo node, String text, boolean exact,
                          List<AccessibilityNodeInfo> out) {
        if (node == null || out.size() > 60) return;
        String t = node.getText() == null ? "" : node.getText().toString();
        String d = node.getContentDescription() == null ? "" : node.getContentDescription().toString();
        String v = node.getViewIdResourceName() == null ? "" : node.getViewIdResourceName();
        boolean hit = equalsOrContains(t, text, exact) || equalsOrContains(d, text, exact)
                || equalsOrContains(v, text, exact);
        if (hit) out.add(node);
        int n = node.getChildCount();
        for (int i = 0; i < n && out.size() <= 60; i++) {
            dfsMatch(node.getChild(i), text, exact, out);
        }
    }

    private static boolean equalsOrContains(String s, String needle, boolean exact) {
        if (s == null || needle == null || s.length() == 0) return false;
        return exact ? s.equals(needle) : s.toLowerCase().contains(needle.toLowerCase());
    }

    JSONObject tapText(String text, boolean exact, int index) throws CmdException {
        List<AccessibilityNodeInfo> list = matchNodes(text, exact);
        if (list.isEmpty()) throw new CmdException("TEXT_NOT_FOUND", "屏幕上找不到: " + text);
        java.util.Collections.sort(list, new Comparator<AccessibilityNodeInfo>() {
            @Override public int compare(AccessibilityNodeInfo a, AccessibilityNodeInfo b) {
                return Boolean.compare(b.isClickable(), a.isClickable());
            }
        });
        int i = Math.max(0, Math.min(index, list.size() - 1));
        AccessibilityNodeInfo target = list.get(i);
        try {
            Rect r = new Rect();
            target.getBoundsInScreen(r);
            if (target.isClickable() && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return okJson();
            }
            float scale = imageScale();
            return tap(r.centerX() * scale, r.centerY() * scale, "image");
        } catch (CmdException ce) {
            throw ce;
        } catch (Exception e) {
            throw new CmdException("CLICK_FAILED", e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private AccessibilityNodeInfo findInput(String target) {
        AccessibilityNodeInfo focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (target == null || target.length() == 0) return focused;
        List<AccessibilityNodeInfo> list = matchNodes(target, false);
        for (AccessibilityNodeInfo n : list) {
            if (n.isEditable()) return n;
        }
        for (AccessibilityNodeInfo n : list) {
            if (n.isFocused()) return n;
        }
        return focused;
    }

    JSONObject setText(String text, String target) throws CmdException {
        AccessibilityNodeInfo node = findInput(target);
        if (node == null) throw new CmdException("NOT_EDITABLE", "找不到可编辑的输入框");
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        boolean ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
        if (!ok) throw new CmdException("NOT_EDITABLE", "该输入框不支持直接设置文字，请改用 phone_input");
        return okJson();
    }

    JSONObject currentApp() {
        String pkg = currentPackage;
        AccessibilityNodeInfo root = rootNode();
        if (root != null) {
            if (root.getPackageName() != null) pkg = root.getPackageName().toString();
            root.recycle();
        }
        try { return new JSONObject().put("package", pkg); }
        catch (Exception e) { return new JSONObject(); }
    }

    JSONObject listApps() throws CmdException {
        PackageManager pm = getPackageManager();
        try {
            List<PackageInfo> infos = pm.getInstalledPackages(0);
            JSONArray apps = new JSONArray();
            for (PackageInfo pi : infos) {
                ApplicationInfo ai = pi.applicationInfo;
                if (ai == null) continue;
                boolean launcher = (ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0
                        || pm.getLaunchIntentForPackage(pi.packageName) != null;
                if (!launcher) continue;
                JSONObject o = new JSONObject();
                o.put("package", pi.packageName);
                o.put("label", ai.loadLabel(pm).toString());
                apps.put(o);
            }
            return new JSONObject().put("apps", apps);
        } catch (Exception e) {
            throw new CmdException("APPS_ERROR", e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    JSONObject openApp(String pkg) throws CmdException {
        Intent intent = getPackageManager().getLaunchIntentForPackage(pkg);
        if (intent == null) throw new CmdException("APP_NOT_FOUND", "找不到应用: " + pkg);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
        return okJson();
    }
}