# DSH 手机桥 · 安卓 8 兼容端

给 **Android 8.1 / API 27** 用的 `dsh-phone-control` 客户端，直接对接 DSH 现有手机桥协议（DSHP v1），不用改电脑端插件。

官方 `dsh-phone-bridge-0.0.50.apk` 和 `0.0.73.apk` 的 `minSdkVersion` 都是 **30**（安卓 11 起），在 Android 8.1 的机器上装不上。这个项目把协议按原样实现了一遍，压到 `minSdkVersion 27`，打包成可直接安装的签名 APK。

## 现成 APK

仓库根目录与 Releases 里的 `dsh-phone-bridge-android8-v1.0.6.apk` 是当前可用的包（另有 v1.0.0～v1.0.5 留档）：

- 包名：`com.dsh.phonebridge27`
- 版本：`1.0.6`（versionCode 7），标题直接显示版本号
- `minSdkVersion 27` / `targetSdkVersion 27`
- 签名：v2 + v3（RSA 2048，SHA256withRSA）
- 大小约 41 KB，不依赖任何第三方库

升级时**同签名覆盖安装即可**，不要先卸载，否则手机里保存的长期 token 会清掉、需要重新配对。

用 `python build.py` 可以自己重新构建（签名 keystore 只在本地 `build/release.jks`，不进仓库）。

## 怎么用

1. 电脑端 DSH 打开手机桥，拿到 **8 位配对码**（5 分钟内有效）和电脑在局域网的 IP、端口（默认 `0.0.0.0:8526`，手机填电脑的 LAN IP）。
2. 手机安装上面的 APK，打开「DSH 手机桥 · 安卓 8」。
3. 填 IP、端口、配对码，点「配对并连接」。面板会显示「已连接」和实时日志；配对成功后会拿到长期 token，以后配对码留空就能自动重连。
4. 按需授权：
   - **无障碍设置**：启用「DSH 手机桥 · 安卓 8」，解锁 `ui_dump` / `tap` / `tap_text` / `swipe` / `key` / `input` / `set_text` / `current_app` / `list_apps` / `open_app`。
   - **通知监听**：解锁 `notifyEvent`，把手机通知实时推给电脑端。
   - **授予截图权限**：Android 的 `MediaProjection` 授权，解锁 `screenshot`（输出宽度 720，坐标系与 `ui_dump` 的 `bounds` 一致）。系统限制，重启或权限回收后需要重新点一次。
   - **存储 / 日历权限**：解锁 `fs_*` 与 `calendar_*`。

## 已实现的命令

| 类别 | 命令 |
| --- | --- |
| 连接 | `ping` |
| 界面 | `ui_dump`, `tap`, `tap_text`, `long_press`, `swipe`, `key`, `input`, `set_text`, `current_app`, `list_apps`, `open_app` |
| 通知 | 主动上报 `EVENT / notify`（`pkg`, `title`, `text`, `bigText`, `key`, `time`） |
| 文件 | `fs_list`, `fs_stat`, `fs_read`, `fs_write`, `fs_mkdir`, `fs_rm`（限制在 `/sdcard` 与 `/data/local/tmp`） |
| 截图 | `screenshot`（MediaProjection → PNG → base64，720px 宽） |
| 日历 | `calendar_status`, `calendar_list`, `calendar_add`, `calendar_delete` |

## 协议实现

与 `dsh-phone-control/lib/protocol.js` 完全一致：

- 帧头 19 字节：`DSHP` + version(1) + type(1) + flags(1) + seq(8, BE) + length(4, BE)；`flags=1` 为 AES-256-GCM 加密帧，nonce = 4 字节零 + 8 字节 BE seq，AAD = 该帧 19 字节帧头。
- 握手：`HELLO`（明文）→ `CHALLENGE`（明文）→ `AUTH`（明文）→ `OK`（**加密帧，flags=1，seq=1**），之后全部加密帧，`outSeq` 从 1 起严格递增；客户端入站 `inSeq` 必须跟到 OK 的 seq，否则首条命令会被判乱序。
- 密钥派生：P-256 ECDH shared secret ‖ PBKDF2-HMAC-SHA256(code, salt, 200000, 32) ‖ deviceKey(32B)，HKDF-SHA256(salt2 = SHA256(salt‖nonceC‖nonceS), info=`dsh-phone-v1`, 32B)；proofC / proofS = HMAC(sessionKey, transcript + `|C` / `|S`)，transcript = `dsh-phone-v1|deviceId|nonceC|nonceS|mode`。
- token 重连时 psk = SHA256(token bytes)，`mode='token'`，不再下发新 token。

已用 Java 实现与 Node 原版 `protocol.js` 做交叉验证：`sessionKey`、`proofC`、`proofS` 完全一致，原版加密的 CMD 帧可被 Java 端解出明文 `{"ping":true}`。

## 本地构建

需要 JDK 17 和 Android SDK（`platforms;android-27`、`build-tools;30.0.3`），在 `build.py` 顶部改路径即可：

```powershell
python build.py
```

流程：`aapt2 compile/link` → `javac -source 8 -target 8` → `d8 --min-api 27` → 写入 `classes.dex` → `zipalign` → `apksigner sign` → `apksigner verify` + `aapt2 dump badging`。

## 已知限制

- 旧系统本身不支持的就不硬拗：`MediaProjection` 每次授权要重新点；部分游戏/自绘界面无障碍读不到控件树；`phone_set_text` 遇到不支持 `ACTION_SET_TEXT` 的输入框会返回 `NOT_EDITABLE`。
- v1.0.8 起 `fs_read` 按官方插件的结果形状返回 `dataB64`/`offset`/`bytes`/`size`/`eof`/`nextOffset`，`calendar_list` 补 `timeZone`/`total`/`truncated`，修掉 `phone_fs_read` 与 `phone_calendar_list` 的 `value is not lossless JSON` 校验失败。
- OPPO A5（ColorOS 5.2.1 / Android 8.1）上 `screenshot` 实测不出帧：授权成功、虚拟屏 `Display.STATE_ON`（`state=2`），但 `ImageReader` 6 秒内收不到画面；加了 `VIRTUAL_DISPLAY_FLAG_PUBLIC` 也一样，属于这套系统的限制，不是协议或权限问题。其余命令均正常。
- 本端只实现了协议和命令分发，没有 PC 端守护进程；连接、心跳与重连由 `BridgeService` 前台服务维持。
- 签名密钥是本地生成的自签证书，换机器重新 `build.py` 会生成新证书，那种情况才需要卸载旧版。

MIT License · 给还在用安卓 8 的机器准备的。
