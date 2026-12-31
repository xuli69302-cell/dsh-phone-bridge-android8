package com.dsh.phonebridge27;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.BroadcastReceiver;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.media.projection.MediaProjectionManager;

public class MainActivity extends Activity {
    private static final int REQ_CAPTURE = 1001;
    private static final int REQ_PERMS = 1002;
    private final Handler main = new Handler();
    private EditText hostEdit;
    private EditText portEdit;
    private EditText codeEdit;
    private TextView statusView;
    private TextView logView;
    private Runnable poller;
    private final BroadcastReceiver codeConsumer = new BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent i) {
            codeEdit.setText("");
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        registerReceiver(codeConsumer, new IntentFilter("com.dsh.phonebridge27.CODE_CONSUMED"));
        askPermissions();
        poller = new Runnable() {
            @Override public void run() {
                BridgeService svc = BridgeService.instance;
                if (svc != null) {
                    String s = svc.statusText();
                    statusView.setText(s);
                    statusView.setTextColor(s.startsWith("已连接") ? Color.parseColor("#34C759") : Color.parseColor("#FF3B30"));
                    if (s.startsWith("已连接") && codeEdit.getText().length() > 0) {
                        codeEdit.setText("");
                    }
                    String text = svc.logsText();
                    if (!text.equals(logView.getText().toString())) {
                        logView.setText(text);
                    }
                }
                main.postDelayed(this, 1000);
            }
        };
        main.post(poller);
    }

    @Override protected void onDestroy() {
        if (poller != null) main.removeCallbacks(poller);
        try { unregisterReceiver(codeConsumer); } catch (Exception ignored) {}
        super.onDestroy();
    }

    private void askPermissions() {
        if (Build.VERSION.SDK_INT >= 23) {
            String[] perms = new String[]{
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    Manifest.permission.READ_CALENDAR,
                    Manifest.permission.WRITE_CALENDAR};
            requestPermissions(perms, REQ_PERMS);
        }
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundResource(R.drawable.card_bg);
        int pad = dp(16);
        c.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        c.setLayoutParams(lp);
        return c;
    }

    private TextView title(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(Color.parseColor("#1D1D1F"));
        t.setTextSize(18);
        t.setTypeface(null, Typeface.BOLD);
        t.setPadding(0, 0, 0, dp(10));
        return t;
    }

    private EditText field(String hint, String value) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setTextColor(Color.parseColor("#1D1D1F"));
        e.setHintTextColor(Color.parseColor("#8E8E93"));
        e.setTextSize(15);
        e.setSingleLine(true);
        e.setBackgroundResource(R.drawable.card_bg);
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        e.setLayoutParams(lp);
        return e;
    }

    private Button button(String label, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setBackgroundResource(primary ? R.drawable.btn_blue : R.drawable.btn_gray);
        if (!primary) b.setTextColor(Color.parseColor("#1D1D1F"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        b.setLayoutParams(lp);
        return b;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return r;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#F5F5F7"));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(24), dp(16), dp(24));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(scroll);

        LinearLayout top = card();
        TextView heading = new TextView(this);
        heading.setText("DSH 手机桥 · 安卓 8 · v1.0.8");
        heading.setTextColor(Color.parseColor("#1D1D1F"));
        heading.setTextSize(22);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setPadding(0, 0, 0, dp(4));
        top.addView(heading);
        TextView sub = new TextView(this);
        sub.setText("给 Android 8.1 / API 27 准备的兼容端");
        sub.setTextColor(Color.parseColor("#8E8E93"));
        sub.setTextSize(13);
        sub.setPadding(0, 0, 0, dp(10));
        top.addView(sub);
        statusView = new TextView(this);
        statusView.setText("未连接");
        statusView.setTextColor(Color.parseColor("#FF3B30"));
        statusView.setTextSize(15);
        statusView.setTypeface(null, Typeface.BOLD);
        top.addView(statusView);
        root.addView(top);

        LinearLayout conn = card();
        conn.addView(title("连接"));
        hostEdit = field("电脑 IP", Store.get(this, "host", "192.168.10.10"));
        portEdit = field("端口", Store.get(this, "port", "8526"));
        codeEdit = field("8 位配对码（留空则用已保存凭证重连）", "");
        conn.addView(hostEdit);
        conn.addView(portEdit);
        conn.addView(codeEdit);
        LinearLayout r1 = row();
        Button connect = button("配对并连接", true);
        connect.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) { doConnect(); }
        });
        Button disconnect = button("断开", false);
        disconnect.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) {
                BridgeService svc = BridgeService.instance;
                if (svc != null) svc.disconnect();
            }
        });
        r1.addView(connect);
        r1.addView(disconnect);
        conn.addView(r1);
        root.addView(conn);

        LinearLayout perm = card();
        perm.addView(title("权限与能力"));
        LinearLayout r2 = row();
        Button cap = button("授予截图权限", true);
        cap.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) {
                MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                if (mpm != null) startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
            }
        });
        r2.addView(cap);
        perm.addView(r2);

        LinearLayout r3 = row();
        Button accBtn = button("打开无障碍设置", false);
        accBtn.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) {
                try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                catch (Exception ignored) {}
            }
        });
        Button notifBtn = button("打开通知监听", false);
        notifBtn.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) {
                try { startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")); }
                catch (Exception ignored) {}
            }
        });
        r3.addView(accBtn);
        r3.addView(notifBtn);
        perm.addView(r3);

        LinearLayout r4 = row();
        Button permBtn = button("授予存储 / 日历权限", false);
        permBtn.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) { askPermissions(); }
        });
        r4.addView(permBtn);
        perm.addView(r4);
        root.addView(perm);

        LinearLayout logCard = card();
        logCard.addView(title("连接日志"));
        logView = new TextView(this);
        logView.setTextColor(Color.parseColor("#3A3A3C"));
        logView.setTextSize(12);
        logView.setGravity(Gravity.TOP);
        logCard.addView(logView);
        root.addView(logCard);
    }

    private void doConnect() {
        String host = hostEdit.getText().toString().trim();
        String portStr = portEdit.getText().toString().trim();
        String code = codeEdit.getText().toString().trim();
        if (host.length() == 0) host = "192.168.10.10";
        int port = 8526;
        try { port = Integer.parseInt(portStr); } catch (Exception ignored) {}
        Store.put(this, "host", host);
        Store.put(this, "port", String.valueOf(port));
        if (code.length() > 0 && !code.matches("\\d{8}")) {
            codeEdit.setError("配对码是 8 位数字");
            return;
        }
        startService(new Intent(this, BridgeService.class));
        final String h = host;
        final int p = port;
        final String c = code;
        main.postDelayed(new Runnable() {
            @Override public void run() {
                BridgeService svc = BridgeService.instance;
                if (svc == null) {
                    main.postDelayed(this, 200);
                } else {
                    svc.startConnecting(h, p, c);
                }
            }
        }, 200);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_CAPTURE) {
            BridgeService svc = BridgeService.instance;
            if (svc != null) svc.setProjection(resultCode, data);
        }
    }
}
