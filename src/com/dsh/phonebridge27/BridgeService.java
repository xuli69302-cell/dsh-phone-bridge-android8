package com.dsh.phonebridge27;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import java.nio.ByteBuffer;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONArray;
import org.json.JSONObject;

public class BridgeService extends Service {
    private static final String TAG = "DSHBridge27";
    private static final int NOTIFY_ID = 2701;
    public static volatile BridgeService instance = null;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<String> logs = new ArrayList<String>();
    private volatile boolean shouldRun = false;
    private volatile boolean connected = false;
    private volatile String lastError = "";
    private volatile String host = "192.168.10.10";
    private volatile int port = 8526;
    private volatile String code = "";
    private volatile byte[] sessionKey = null;
    private volatile long outSeq = 0;
    private long inSeq = 0;
    private Socket socket = null;
    private OutputStream out = null;
    private Thread worker = null;
    private final Object sendLock = new Object();
    private final AtomicLong eventSeq = new AtomicLong();
    private final List<JSONObject> pendingEvents = new ArrayList<JSONObject>();

    private MediaProjection projection = null;
    private ImageReader imageReader = null;
    private VirtualDisplay virtualDisplay = null;
    private int screenWidth = 0;
    private int screenHeight = 0;
    private int screenDpi = 0;

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        startForeground(NOTIFY_ID, buildNotification("DSH 手机桥 · 待连接"));
        computeScreen();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NOTIFY_ID, buildNotification("DSH 手机桥 · 待连接"));
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        shouldRun = false;
        connected = false;
        stopCapture();
        closeSocket();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    private Notification buildNotification(String text) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel("dsh_bridge_27",
                    getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
            return new Notification.Builder(this, "dsh_bridge_27")
                    .setContentTitle(getString(R.string.app_name))
                    .setContentText(text)
                    .setSmallIcon(R.drawable.ic_launcher)
                    .build();
        }
        return new Notification.Builder(this)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_launcher)
                .build();
    }

    private void notifyStatus(String text) {
        Notification n = buildNotification(text);
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIFY_ID, n);
        } catch (Exception ignored) {}
    }

    void log(String s) {
        String line = s;
        synchronized (logs) {
            logs.add(line);
            while (logs.size() > 80) logs.remove(0);
        }
        Log.i(TAG, line);
    }

    String logsText() {
        synchronized (logs) {
            StringBuilder sb = new StringBuilder();
            for (String s : logs) sb.append(s).append('\n');
            return sb.toString();
        }
    }

    boolean isConnected() { return connected; }
    String statusText() {
        return connected ? ("已连接 " + host + ":" + port)
                : (lastError.length() > 0 ? ("未连接 · " + lastError) : "未连接");
    }

    void startConnecting(String h, int p, String pairingCode) {
        this.host = h;
        this.port = p;
        this.code = pairingCode == null ? "" : pairingCode.trim();
        this.shouldRun = true;
        this.lastError = "";
        closeSocket();
        if (worker != null && worker.isAlive()) return;
        worker = new Thread(new Runnable() {
            @Override public void run() { runLoop(); }
        }, "dsh-bridge-loop");
        worker.setDaemon(true);
        worker.start();
    }

    void disconnect() {
        shouldRun = false;
        connected = false;
        sessionKey = null;
        closeSocket();
        notifyStatus("已断开");
        log("已手动断开");
    }

    private void closeSocket() {
        synchronized (sendLock) {
            try { if (out != null) out.close(); } catch (Exception ignored) {}
            try { if (socket != null) socket.close(); } catch (Exception ignored) {}
            socket = null;
            out = null;
            outSeq = 0;
            inSeq = 0;
        }
    }

    private void runLoop() {
        boolean first = true;
        while (shouldRun) {
            try {
                runSession();
            } catch (Exception e) {
                lastError = e.getMessage() == null ? e.toString() : e.getMessage();
                log("连接中断: " + lastError);
            }
            connected = false;
            sessionKey = null;
            closeSocket();
            notifyStatus("未连接 · 重连中");
            if (!shouldRun) break;
            if (first && code.length() > 0 && lastError.toLowerCase().contains("code")) {
                first = false;
                break;
            }
            first = false;
            // 配对码失效/锁定时别傻乎乎撞锁：有 token 就立刻改走凭证重连，没有就退久一点
            String err = lastError.toLowerCase();
            boolean badCode = err.contains("code") || err.contains("locked");
            if (badCode && Store.token(this).length() > 0) code = "";
            // 没有凭证又撞了配对码错误：停止自动重试，别在用户输入新码时把次数刷光
            if (badCode && Store.token(this).length() == 0) break;
            long wait = 4000;
            try { Thread.sleep(wait); } catch (InterruptedException ie) { break; }
        }
    }

    private void sendRaw(byte[] frame) throws java.io.IOException {
        synchronized (sendLock) {
            if (out == null) throw new java.io.IOException("socket closed");
            out.write(frame);
            out.flush();
        }
    }

    private void sendPlain(JSONObject obj) throws Exception {
        sendRaw(Protocol.frame(Protocol.utf8(obj.toString()), Protocol.TYPE_HELLO, 0, 0));
    }

    private void sendEncrypted(JSONObject obj, int type) throws Exception {
        byte[] key = sessionKey;
        if (key == null) throw new java.io.IOException("no session");
        byte[] plain = Protocol.utf8(obj.toString());
        long seq;
        byte[] header;
        synchronized (sendLock) {
            seq = ++outSeq;
            // Protocol.frame 返回的是「头 + 载荷」，这里只取 19 字节头；
            // 帧头长度字段写「密文 + 16 字节 GCM tag」，且必须在 seal 前定好（它是 AAD 的一部分）
            header = Protocol.frame(new byte[0], type, Protocol.FLAG_ENCRYPTED, seq);
            java.nio.ByteBuffer.wrap(header).putInt(15, plain.length + 16);
        }
        byte[] body = Protocol.seal(plain, key, header, seq);
        byte[] full = new byte[Protocol.HEADER_LEN + body.length];
        System.arraycopy(header, 0, full, 0, Protocol.HEADER_LEN);
        System.arraycopy(body, 0, full, Protocol.HEADER_LEN, body.length);
        sendRaw(full);
    }

    private void runSession() throws Exception {
        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), 8000);
        s.setTcpNoDelay(true);
        s.setSoTimeout(0);
        socket = s;
        out = s.getOutputStream();
        InputStream in = s.getInputStream();
        log("TCP 已连 " + host + ":" + port);

        String token = Store.token(this);
        boolean useToken = code.length() == 0 && token.length() > 0;
        String nonceC = Protocol.b64u(Protocol.random(16));
        JSONObject hello = new JSONObject();
        hello.put("type", "HELLO");
        hello.put("deviceId", Store.deviceId(this));
        hello.put("nonceC", nonceC);
        hello.put("deviceKey", Protocol.b64u(Store.deviceKey(this)));
        hello.put("app", "dsh-phone-bridge-android8");
        hello.put("model", Build.MODEL);
        hello.put("android", Build.VERSION.RELEASE);
        if (useToken) hello.put("token", token);
        else hello.put("key", code);
        sendPlain(hello);
        log("HELLO 已发 (" + (useToken ? "token" : "key") + ")");

        Protocol.Frame challenge = Protocol.readFrame(in);
        log("收到帧: type=" + challenge.type + " flags=" + challenge.flags + " len=" + challenge.payload.length);
        JSONObject ch = new JSONObject(Protocol.utf8(challenge.payload));
        if ("RESULT".equals(ch.optString("type")) || ch.has("error")) {
            throw new Exception(ch.optString("error", ch.toString()));
        }
        if (!"CHALLENGE".equals(ch.optString("type"))) {
            throw new Exception("expected CHALLENGE, got " + ch.optString("type"));
        }
        String mode = ch.optString("mode", "key");
        String salt = ch.getString("salt");
        String nonceS = ch.getString("nonceS");
        String serverPub = ch.getString("serverPub");
        java.security.KeyPair kp = Protocol.genEcdh();

        byte[] psk;
        if ("key".equals(mode)) {
            psk = Protocol.pbkdf2(code, Protocol.unb64u(salt), 200000, 32);
        } else {
            psk = Protocol.sha256(Protocol.unb64u(token));
        }
        Protocol.Session sess = Protocol.derive(
                Store.deviceId(this), Protocol.unb64u(nonceC), Protocol.unb64u(nonceS),
                psk, Store.deviceKey(this), Protocol.unb64u(salt),
                kp.getPrivate(), Protocol.unb64u(serverPub), mode);

        JSONObject auth = new JSONObject();
        auth.put("type", "AUTH");
        auth.put("clientPub", Protocol.b64u(Protocol.rawPublic(kp)));
        auth.put("proofC", Protocol.b64u(sess.proofC));
        sendPlain(auth);

        Protocol.Frame ok = Protocol.readFrame(in);
        log("收到帧: type=" + ok.type + " flags=" + ok.flags + " len=" + ok.payload.length);
        // 服务端进入 ready 状态后，OK 帧同样是加密帧（flags=1），必须用刚派生的会话密钥解开。
        byte[] okPlain = (ok.flags & Protocol.FLAG_ENCRYPTED) != 0
                ? Protocol.open(ok.payload, ok.header, sess.key, ok.seq)
                : ok.payload;
        String okText = Protocol.utf8(okPlain);
        JSONObject okObj;
        try {
            okObj = new JSONObject(okText);
        } catch (Exception je) {
            throw new Exception("OK 解析失败: " + je.getMessage() + " | raw=" + okText.substring(0, Math.min(60, okText.length())));
        }
        if (!okObj.optBoolean("ok") || !"OK".equals(okObj.optString("type"))) {
            String msg = okObj.optString("error", okObj.toString());
            log("握手失败: " + msg);
            throw new Exception(msg);
        }
        if (!Protocol.b64u(sess.proofS).equals(okObj.optString("proofS"))) {
            throw new Exception("BAD_PROOF: server proofS mismatch");
        }
        if (okObj.has("token") && !okObj.isNull("token")) {
            Store.saveToken(this, okObj.getString("token"));
            log("token 已保存，后续重连免配对码");
            // 配对成功后清掉一次性配对码：后续重连走 token，不再撞过期/锁定
            code = "";
            Intent i = new Intent("com.dsh.phonebridge27.CODE_CONSUMED").setPackage(getPackageName());
            sendBroadcast(i);
        }
        sessionKey = sess.key;
        connected = true;
        // OK 是服务端加密帧 seq=1，后续首条命令从 seq=2 开始；inSeq 必须跟到 OK 的序号。
        inSeq = ok.seq;
        notifyStatus("已连接 " + host + ":" + port);
        log("握手成功，通道已加密");

        flushEvents();
        while (shouldRun && sessionKey != null) {
            Protocol.Frame f = Protocol.readFrame(in);
            if ((f.flags & Protocol.FLAG_ENCRYPTED) == 0) {
                throw new Exception("unexpected plaintext frame");
            }
            if (f.seq != inSeq + 1) {
                throw new Exception("replayed or out-of-order frame: " + f.seq);
            }
            inSeq = f.seq;
            byte[] plain = Protocol.open(f.payload, f.header, sessionKey, f.seq);
            JSONObject msg = new JSONObject(Protocol.utf8(plain));
            if (Protocol.TYPE_EVENT == f.type) continue;
            JSONObject response = new JSONObject();
            response.put("type", "RESULT");
            response.put("id", msg.opt("id"));
            try {
                Object result = CmdHandler.handle(this, msg.optString("cmd", ""), msg.optJSONObject("args"));
                response.put("ok", true);
                response.put("result", result);
            } catch (CmdException ce) {
                JSONObject err = new JSONObject();
                err.put("code", ce.code);
                err.put("message", ce.getMessage());
                response.put("ok", false);
                response.put("error", err);
            } catch (Exception e) {
                JSONObject err = new JSONObject();
                err.put("code", "PHONE_ERROR");
                err.put("message", e.getMessage() == null ? e.toString() : e.getMessage());
                response.put("ok", false);
                response.put("error", err);
            }
            sendEncrypted(response, Protocol.TYPE_RESULT);
            flushEvents();
        }
    }

    void notifyEvent(JSONObject data) {
        synchronized (pendingEvents) {
            pendingEvents.add(data);
            while (pendingEvents.size() > 40) pendingEvents.remove(0);
        }
        flushEvents();
    }

    private void flushEvents() {
        if (!connected || sessionKey == null) return;
        List<JSONObject> batch;
        synchronized (pendingEvents) {
            if (pendingEvents.isEmpty()) return;
            batch = new ArrayList<JSONObject>(pendingEvents);
            pendingEvents.clear();
        }
        for (JSONObject data : batch) {
            try {
                JSONObject ev = new JSONObject();
                ev.put("type", "EVENT");
                ev.put("kind", "notify");
                ev.put("data", data);
                sendEncrypted(ev, Protocol.TYPE_EVENT);
            } catch (Exception e) {
                log("事件发送失败: " + e.getMessage());
                synchronized (pendingEvents) { pendingEvents.add(0, data); }
                break;
            }
        }
    }

    private void computeScreen() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        screenWidth = dm.widthPixels;
        screenHeight = dm.heightPixels;
        screenDpi = dm.densityDpi;
    }

    void setProjection(int resultCode, Intent data) {
        if (resultCode != android.app.Activity.RESULT_OK || data == null) {
            log("截图授权被拒绝");
            return;
        }
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (mpm == null) return;
        stopCapture();
        projection = mpm.getMediaProjection(resultCode, data);
        computeScreen();
        try {
            imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2);
            virtualDisplay = projection.createVirtualDisplay("dsh-phone-bridge-27",
                    screenWidth, screenHeight, screenDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                            | DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(), null, null);
            log("截图授权成功 " + screenWidth + "x" + screenHeight + " flag=PUBLIC|AUTO_MIRROR");
        } catch (Exception e) {
            log("截图初始化失败: " + e.getMessage());
            stopCapture();
        }
    }

    boolean hasProjection() { return projection != null && imageReader != null; }

    private void stopCapture() {
        try { if (virtualDisplay != null) virtualDisplay.release(); } catch (Exception ignored) {}
        try { if (imageReader != null) imageReader.close(); } catch (Exception ignored) {}
        try { if (projection != null) projection.stop(); } catch (Exception ignored) {}
        virtualDisplay = null;
        imageReader = null;
        projection = null;
    }

    JSONObject captureScreen() throws CmdException {
        if (!hasProjection()) {
            throw new CmdException("SCREEN_PERMISSION", "尚未授予截图权限，请在手机 App 里点「授予截图权限」");
        }
        final Image[] holder = new Image[1];
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        imageReader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
            @Override public void onImageAvailable(ImageReader reader) {
                try {
                    Image im = reader.acquireLatestImage();
                    if (im != null) {
                        holder[0] = im;
                        latch.countDown();
                    }
                } catch (Exception ignored) {}
            }
        }, main);
        try {
            if (!latch.await(6, java.util.concurrent.TimeUnit.SECONDS)) {
                log("截图无帧: display=" + (virtualDisplay == null ? "null"
                        : "state=" + (virtualDisplay.getDisplay() == null ? "null"
                        : virtualDisplay.getDisplay().getState())));
                throw new CmdException("SCREEN_TIMEOUT", "截图超时，屏幕可能处于关闭状态");
            }
            Image image = holder[0];
            Image.Plane[] planes = image.getPlanes();
            ByteBuffer buf = planes[0].getBuffer();
            int pixelStride = planes[0].getPixelStride();
            int rowStride = planes[0].getRowStride();
            int rowPadding = rowStride - pixelStride * screenWidth;
            android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                    screenWidth + rowPadding / pixelStride, screenHeight,
                    android.graphics.Bitmap.Config.ARGB_8888);
            bmp.copyPixelsFromBuffer(buf);
            bmp = android.graphics.Bitmap.createBitmap(bmp, 0, 0, screenWidth, screenHeight);
            image.close();
            int outW = 720;
            int outH = Math.max(1, Math.round(screenHeight * (720f / screenWidth)));
            bmp = android.graphics.Bitmap.createScaledBitmap(bmp, outW, outH, true);
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos);
            JSONObject res = new JSONObject();
            res.put("imageB64", android.util.Base64.encodeToString(bos.toByteArray(), android.util.Base64.NO_WRAP));
            res.put("width", outW);
            res.put("height", outH);
            res.put("screenWidth", screenWidth);
            res.put("screenHeight", screenHeight);
            res.put("scale", outW / (float) screenWidth);
            res.put("space", "image");
            res.put("capturedAt", System.currentTimeMillis());
            return res;
        } catch (CmdException ce) {
            throw ce;
        } catch (Exception e) {
            throw new CmdException("SCREEN_ERROR", e.getMessage() == null ? e.toString() : e.getMessage());
        } finally {
            imageReader.setOnImageAvailableListener(null, null);
            if (holder[0] != null) {
                try { holder[0].close(); } catch (Exception ignored) {}
            }
        }
    }
}
