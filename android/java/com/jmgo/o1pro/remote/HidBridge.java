package com.jmgo.o1pro.remote;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothProfile;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.webkit.JavascriptInterface;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 手机蓝牙 HID 桥：把本机注册成一个蓝牙 HID 设备（键盘 + 媒体键），
 * 使用原装遥控器（RemoteControl，vendor 0x005d / product 0x0001）的 Report Descriptor，
 * 直接向投影仪发送与实体遥控器相同的 HID 报文。
 * 不走 WiFi，不需要任何后端服务。
 */
public class HidBridge {

    private final Activity act;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private BluetoothAdapter adapter;
    private BluetoothHidDevice hid;
    private volatile BluetoothDevice peer;
    private volatile boolean registered = false;
    private volatile String lastMsg = "";
    private boolean inited = false;
    private boolean pendingSetup = false;   // 等权限授予后自动继续「发起连接」
    private boolean renamed = false;        // 是否已把本机蓝牙名临时改成「坚果遥控器」
    private String origName = null;

    // 原装遥控器 HID Report Descriptor（131 字节，从投影仪 /sys/.../report_descriptor 读出）
    // Report 1：键盘 8 字节数组（modifier + 6 key usage）
    // Report 2：Consumer 32 位位图（媒体键/标准键/厂商定制键，见下）
    // Report 3：Button 页 8 位位图（按钮 1~8）。实测（第七轮 logcat）按钮 1~8 到投影仪只变成
    //           195~202（KEYCODE_BUTTON_1..8，多数被 fallback 成 23），从未产生 601/602/605/608/704，
    //           所以 Button 页对坚果厂商键**无效**，5 个厂商键的正确通道是 Consumer 页 Report 2 位图：
    //           0x84→601 调焦+ / 0xBD→602 调焦- / 0xBE→605 设置 / 0xBF→608 快捷菜单 / 704 待定（候选 0xC1）。
    // Report 0x5A：厂商自定义 255 字节（原装遥控器语音音频流，App 不用）
    private static final String DESC_HEX =
            "05010906a10105070906a101850195087508150025ff190029ff8100c0050c0901a1018502"
            + "1500250175019520093009400942094309440945098409bc09bd09be09bf09e209e909ea"
            + "0a8a010a92010a94010a21020a23020a24020a25020a26020a27020a2a0209c18102c0"
            + "0600ff0900a101855a95ff7508150025ff190029ff8100c0"
            + "05090901a10185031901290815002501750195088102c0"
            + "c0";
    private static final byte[] DESCRIPTOR = hex(DESC_HEX);

    private static final int R_KB = 1;   // 键盘 report
    private static final int R_CON = 2;  // consumer 位图 report
    private static final int R_BTN = 3;  // Button 页位图 report（按钮 1..8 → bit0..bit7）

    // Consumer 位图里各 usage 的 bit 序号（按 descriptor 中 usage 的列出顺序，LSB 起）
    private static final int B_POWER = 0;    // 0x0C0030 Power
    private static final int B_MENU = 1;     // 0x0C0040 Menu
    private static final int B_MUP = 2;      // 0x0C0042 Menu Up
    private static final int B_MDOWN = 3;    // 0x0C0043 Menu Down
    private static final int B_MLEFT = 4;    // 0x0C0044 Menu Left
    private static final int B_MRIGHT = 5;   // 0x0C0045 Menu Right
    private static final int B_U84 = 6;      // 0x0C0084 未标准 -> 厂商定制键
    private static final int B_UBC = 7;      // 0x0C00BC 未标准 -> 厂商定制键
    private static final int B_UBD = 8;      // 0x0C00BD 未标准 -> 厂商定制键
    private static final int B_UBE = 9;      // 0x0C00BE 未标准 -> 厂商定制键
    private static final int B_UBF = 10;     // 0x0C00BF 未标准 -> 厂商定制键
    private static final int B_MUTE = 11;    // 0x0C00E2 Mute
    private static final int B_VOLUP = 12;   // 0x0C00E9 Volume Up
    private static final int B_VOLDN = 13;   // 0x0C00EA Volume Down
    private static final int B_U18A = 14;    // 0x0C018A 未标准 -> 厂商定制键
    private static final int B_U192 = 15;    // 0x0C0192 Calculator
    private static final int B_U194 = 16;    // 0x0C0194 File Browser
    private static final int B_U221 = 17;    // 0x0C0221 AC Search
    private static final int B_HOME = 18;    // 0x0C0223 AC Home
    private static final int B_BACK = 19;    // 0x0C0224 AC Back
    private static final int B_FWD = 20;     // 0x0C0225 AC Forward
    private static final int B_STOP = 21;    // 0x0C0226 AC Stop
    private static final int B_REFRESH = 22; // 0x0C0227 AC Refresh
    private static final int B_BOOKMARK = 23;// 0x0C022A AC Bookmarks
    private static final int B_UC1 = 24;     // 0x0C00C1 未标准 -> 厂商定制键

    private static final Map<String, Object[]> KEYS = new HashMap<>();

    static {
        // 标准键：投影仪内核 hid-input 直接映射到 keylayout（Generic.kl 里已带厂商定制键名）
        KEYS.put("up", new Object[]{R_KB, kb(0x52)});          // HID Up -> KEY_UP(103) -> DPAD_UP(19)
        KEYS.put("down", new Object[]{R_KB, kb(0x51)});        // -> KEY_DOWN(108) -> DPAD_DOWN(20)
        KEYS.put("left", new Object[]{R_KB, kb(0x50)});        // -> KEY_LEFT(105) -> DPAD_LEFT(21)
        KEYS.put("right", new Object[]{R_KB, kb(0x4F)});       // -> KEY_RIGHT(106) -> DPAD_RIGHT(22)
        KEYS.put("ok", new Object[]{R_KB, kb(0x28)});          // Enter -> KEY_ENTER(28) -> DPAD_CENTER(23)
        KEYS.put("back", new Object[]{R_KB, kb(0x29)});        // Esc -> KEY_ESC(1) -> BACK(4)
        KEYS.put("home", new Object[]{R_CON, con(B_HOME)});    // AC Home -> KEY_HOMEPAGE(172) -> HOME(3)
        KEYS.put("menu", new Object[]{R_CON, con(B_MENU)});    // Menu -> KEY_MENU(139) -> MENU(82)
        KEYS.put("vol_up", new Object[]{R_CON, con(B_VOLUP)}); // -> KEY_VOLUMEUP(115) -> 24
        KEYS.put("vol_down", new Object[]{R_CON, con(B_VOLDN)}); // -> KEY_VOLUMEDOWN(114) -> 25

        // 厂商定制键：走 Consumer 页 Report 2 位图（不是 Button 页！Button 页实测只出 195~202）。
        // 实测（第七轮 logcat + 用户录入确认）：0x221→语音、0xBC→601 调焦+、0xBD→602 调焦-、
        // 0xBE→605 设置、0xBF→608 快捷菜单、0x30→704 模式切换（长按=关机）。
        KEYS.put("voice", new Object[]{R_CON, con(B_U221)});    // 语音(原装=外放唤醒词) <- 0x221 用户确认
        KEYS.put("focus_up", new Object[]{R_CON, con(B_UBC)});  // 调焦+ 601 <- 0xBC
        KEYS.put("focus_down", new Object[]{R_CON, con(B_UBD)}); // 调焦- 602 <- 0xBD
        KEYS.put("settings", new Object[]{R_CON, con(B_UBE)});   // 设置 605 <- 0xBE
        KEYS.put("quick", new Object[]{R_CON, con(B_UBF)});      // 快捷菜单 608 <- 0xBF
        KEYS.put("theme", new Object[]{R_CON, con(B_POWER)});   // 模式切换 704 <- 0x30
        KEYS.put("power", new Object[]{R_CON, con(B_POWER)});   // 关机 = 长按 704（由 JS 传 hold 时长）
    }

    public HidBridge(Activity a) {
        this.act = a;
    }

    // ---------- 对外（JS 桥）----------

    /** 页面加载后调用：初始化蓝牙 HID（会自动申请权限） */
    @JavascriptInterface
    public void init() {
        ui.post(new Runnable() {
            public void run() {
                if (!hasPerms()) { ensurePermission(); return; }
                startHid();
                if (hid != null && !registered) registerApp();   // 回到前台时若注册掉了，自动补注册
            }
        });
    }

    /**
     * 点右上角「蓝牙连接」：申请权限 + 打开蓝牙 + 注册 HID + 让本机可被发现。
     * 注意方向：手机当「蓝牙外设（遥控器）」，必须由投影仪来搜索并连接手机；
     * 不能用手机系统蓝牙去连投影仪（那只会连成播放设备，发不了按键）。
     */
    @JavascriptInterface
    public void openBluetoothSetup() {
        ui.post(new Runnable() {
            public void run() {
                lastMsg = "";
                if (!hasPerms()) { pendingSetup = true; ensurePermission(); return; }
                doSetup();
            }
        });
    }

    /** 权限弹窗结果回来：授权通过则继续初始化 / 继续发起连接 */
    public void onPermissionsResult(int requestCode) {
        if (requestCode != 1001) return;
        ui.post(new Runnable() {
            public void run() {
                if (!hasPerms()) {
                    pendingSetup = false;
                    lastMsg = "未授予「附近设备」权限，蓝牙不可用";
                    return;
                }
                if (pendingSetup) { pendingSetup = false; doSetup(); } else { startHid(); }
            }
        });
    }

    /** App 退出时恢复手机原来的蓝牙名称 */
    public void release() {
        ui.post(new Runnable() {
            public void run() {
                restoreName();
            }
        });
    }

    private void restoreName() {
        try {
            if (renamed && adapter != null && origName != null) {
                adapter.setName(origName);
                act.getSharedPreferences("jmgo", Activity.MODE_PRIVATE).edit().remove("orig_bt_name").apply();
            }
        } catch (Exception ignored) {}
        renamed = false;
    }

    private void doSetup() {
        startHid();
        if (adapter == null) { lastMsg = "本机没有蓝牙适配器"; return; }
        if (hid != null && !registered) registerApp();   // 上次注册失败/未完成时重试一次
        if (!adapter.isEnabled()) {
            try {
                act.startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
            } catch (Exception e) {
                lastMsg = "请先打开手机蓝牙";
                return;
            }
        }
        connectTries = 0;
        // 如果手机系统蓝牙里已经配对过投影仪，直接由手机发起 HID 连接（HID 外设可以主动连已配对的主机）
        if (tryConnectBonded()) return;
        try {
            Intent d = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
            d.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300);
            act.startActivity(d);
            lastMsg = "已就绪：请在投影仪「设置 → 蓝牙」里搜索「坚果遥控器」并连接（手机保持 App 在前台）";
        } catch (Exception e) {
            lastMsg = "无法打开可被发现，请到系统蓝牙设置里手动开启";
        }
    }

    private int connectTries = 0;
    private final Runnable retryConnect = new Runnable() {
        public void run() {
            if (peer == null && registered) tryConnectBonded();
        }
    };

    /**
     * 尝试主动连接「已经配对过」的投影仪：遍历已配对设备，名字含 坚果/JMGO/O1/投影 的优先，
     * 否则退而尝试音频类设备（投影仪的 CoD 是音频播放设备）。成功发起返回 true，并自动重试。
     */
    private boolean tryConnectBonded() {
        BluetoothHidDevice h = hid;
        if (h == null || !registered || adapter == null || peer != null) return false;
        try {
            java.util.Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded == null || bonded.isEmpty()) return false;
            BluetoothDevice fallback = null;
            for (BluetoothDevice d : bonded) {
                String n = null;
                try { n = d.getName(); } catch (Exception ignored) {}
                if (n != null) {
                    String ln = n.toLowerCase();
                    if (ln.contains("坚果") || ln.contains("jmgo") || ln.contains("o1") || ln.contains("投影")) {
                        if (h.connect(d)) {
                            lastMsg = "正在连接已配对的投影仪：" + n;
                            scheduleRetry();
                            return true;
                        }
                    }
                }
                try {
                    if (fallback == null && d.getBluetoothClass() != null
                            && d.getBluetoothClass().getMajorDeviceClass() == android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO) {
                        fallback = d;
                    }
                } catch (Exception ignored) {}
            }
            if (fallback != null && h.connect(fallback)) {
                lastMsg = "正在尝试连接已配对的音频类设备…";
                scheduleRetry();
                return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    private void scheduleRetry() {
        connectTries++;
        if (connectTries < 5) ui.postDelayed(retryConnect, 3500);
    }

    /* 已移除：playWake（手机外放「坚果坚果」）——用户明确不要外放喊声；语音键改为静默发 Consumer 0x221。 */

    /* ---------------- 麦克风：按住语音键期间用手机话筒拾音（权限 RECORD_AUDIO，AndroidManifest 已声明） ---------------- */
    static final int REQ_RECORD = 1002;
    private android.media.MediaRecorder rec = null;
    private volatile boolean recBusy = false;
    private volatile String recPath = "";
    private volatile long recStartAt = 0;

    private boolean hasRecordPerm() {
        if (Build.VERSION.SDK_INT < 23) return true;
        return act.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    /** 网页在语音键按下时调用：缺录音权限则申请；结果经 window.__jmgoRecPerm(0|‑1) 回调网页 */
    @JavascriptInterface
    public void requestRecordPermission() {
        if (hasRecordPerm()) { reportPerm(0); return; }
        ui.post(new Runnable() { public void run() {
            act.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD);
        }});
    }

    private void reportPerm(int r) {
        final String js = "window.__jmgoRecPerm && window.__jmgoRecPerm(" + r + ")";
        ui.post(new Runnable() { public void run() {
            try { if (act instanceof MainActivity) ((MainActivity) act).evalJs(js); } catch (Exception ignored) {}
        }});
    }

    /** 权限回调（MainActivity 转发） */
    public void onRecordPermissionResult(boolean granted) {
        reportPerm(granted ? 0 : -1);
    }

    /** 开始录音（按住语音键时）：MediaRecorder 存到 App 缓存目录 */
    @JavascriptInterface
    public boolean startMic() {
        if (!hasRecordPerm()) { requestRecordPermission(); return false; }
        if (recBusy) return true;
        try {
            java.io.File f = new java.io.File(act.getCacheDir(), "mic_" + System.currentTimeMillis() + ".m4a");
            android.media.MediaRecorder r = new android.media.MediaRecorder();
            r.setAudioSource(android.media.MediaRecorder.AudioSource.MIC);
            r.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4);
            r.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC);
            r.setAudioSamplingRate(16000);
            r.setAudioEncodingBitRate(32000);
            r.setOutputFile(f.getAbsolutePath());
            r.prepare();
            r.start();
            rec = r; recPath = f.getAbsolutePath(); recStartAt = System.currentTimeMillis(); recBusy = true;
            android.util.Log.i("JMGO_MIC", "START " + recPath);
            return true;
        } catch (Exception e) {
            recBusy = false; rec = null;
            lastMsg = "麦克风启动失败：" + e.getMessage();
            return false;
        }
    }

    /** 停止录音：返回录音秒数（"0.0" = 没录到） */
    @JavascriptInterface
    public String stopMic() {
        if (!recBusy || rec == null) return "0.0";
        double secs = Math.max(0, (System.currentTimeMillis() - recStartAt) / 1000.0);
        try { rec.stop(); } catch (Exception ignored) {}
        try { rec.release(); } catch (Exception ignored) {}
        rec = null; recBusy = false;
        android.util.Log.i("JMGO_MIC", "STOP len=" + secs + " file=" + recPath);
        return String.format(java.util.Locale.US, "%.1f", secs);
    }

    /** 调试录入版开关：true 时网页会显示「按键录入」面板，可逐个按钮试发/重绑 HID usage */
    public static final boolean DEBUG_ENROLL = true;

    /** 发一个 Report（按下→40ms 后发全 0 释放） */
    private boolean send(int id, byte[] data) {
        final BluetoothHidDevice h = hid;
        final BluetoothDevice dev = peer;
        if (h == null || dev == null || !registered || data == null) return false;
        try {
            boolean ok = h.sendReport(dev, id, data);
            if (!ok) return false;
            final byte[] up = new byte[data.length];
            ui.postDelayed(new Runnable() {
                public void run() {
                    try { h.sendReport(dev, id, up); } catch (Exception ignored) {}
                }
            }, 40);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 长按专用：按下后持续 ms 毫秒再发送全 0 释放，让投影仪收到内核自动重复/长按定时器 */
    private boolean sendHold(int id, byte[] data, int ms) {
        final BluetoothHidDevice h = hid;
        final BluetoothDevice dev = peer;
        if (h == null || dev == null || !registered || data == null) return false;
        try {
            if (!h.sendReport(dev, id, data)) return false;
            final byte[] up = new byte[data.length];
            ui.postDelayed(new Runnable() {
                public void run() {
                    try { h.sendReport(dev, id, up); } catch (Exception ignored) {}
                }
            }, Math.max(60, ms));
            return true;
        } catch (Exception e) {
            return false;
        }
    }
    @JavascriptInterface
    public boolean sendCon(int bit) {
        if (bit < 0 || bit > 24) return false;
        android.util.Log.i("JMGO_KEY", "SEND con bit=" + bit + " usage=0x" + Integer.toHexString(bit < USAGES.length ? USAGES[bit] : 0).toUpperCase());
        return send(R_CON, con(bit));
    }

    /** 调试录入用：直接发键盘 Report 1 的某个 HID usage（如 0x52=方向键上） */
    @JavascriptInterface
    public boolean sendKb(int usage) {
        android.util.Log.i("JMGO_KEY", "SEND kb usage=0x" + Integer.toHexString(usage & 0xff).toUpperCase());
        return send(R_KB, kb(usage & 0xff));
    }

    /** Report 3 Button 页：直接发按钮 1..8（命中投影仪 Generic.kl 256..263 的坚果自定义键） */
    @JavascriptInterface
    public boolean sendBtn(int n) {
        if (n < 1 || n > 8) return false;
        android.util.Log.i("JMGO_KEY", "SEND btn=" + n);
        return send(R_BTN, btn(n));
    }

    /** 长按能力：按住 Consumer 位 ms 毫秒后松开（主页 3 ≥700ms → 多任务） */
    @JavascriptInterface
    public boolean holdCon(int bit, int ms) {
        if (bit < 0 || bit > 24) return false;
        android.util.Log.i("JMGO_KEY", "HOLD con bit=" + bit + " ms=" + ms);
        return sendHold(R_CON, con(bit), ms);
    }

    /** 长按能力：按住键盘 usage ms 毫秒后松开 */
    @JavascriptInterface
    public boolean holdKb(int usage, int ms) {
        android.util.Log.i("JMGO_KEY", "HOLD kb usage=0x" + Integer.toHexString(usage & 0xff).toUpperCase() + " ms=" + ms);
        return sendHold(R_KB, kb(usage & 0xff), ms);
    }

    /** 长按能力：按住 Button 页按钮 ms 毫秒后松开（设置 605 ≥850ms → 自动对焦；模式切换 704 ≥500ms → 关机确认） */
    @JavascriptInterface
    public boolean holdBtn(int n, int ms) {
        if (n < 1 || n > 8) return false;
        android.util.Log.i("JMGO_KEY", "HOLD btn=" + n + " ms=" + ms);
        return sendHold(R_BTN, btn(n), ms);
    }

    /** 网页每次点按钮时记一条日志（供电脑端 adb logcat -s JMGO_KEY 读取，按时间顺序对齐） */
    @JavascriptInterface
    public void logTap(String name, String binding) {
        android.util.Log.i("JMGO_KEY", "TAP " + name + " | " + binding);
    }

    private static final int[] USAGES = {0x30,0x40,0x42,0x43,0x44,0x45,0x84,0xBC,0xBD,0xBE,0xBF,0xE2,0xE9,0xEA,0x18A,0x192,0x194,0x221,0x223,0x224,0x225,0x226,0x227,0x22A,0xC1};

    /** JS 发送按键：name 与网页版 data-key 一致 */
    @JavascriptInterface
    public boolean sendKey(String name) {
        Object[] k = KEYS.get(name);
        if (k == null) return false;
        return send((Integer) k[0], (byte[]) k[1]);
    }

    /** 调试自检：返回默认映射表（name → {con:"84"} 或 {kb:"52"}），录入面板拿它跟本机覆盖表对比 */
    @JavascriptInterface
    public String getMapInfo() {
        JSONObject o = new JSONObject();
        try {
            for (String n : KEYS.keySet()) {
                Object[] k = KEYS.get(n);
                byte[] d = (byte[]) k[1];
                JSONObject b = new JSONObject();
                if ((Integer) k[0] == R_CON) {
                    int v = (d[0] & 0xff) | ((d[1] & 0xff) << 8) | ((d[2] & 0xff) << 16) | ((d[3] & 0xff) << 24);
                    int bit = Integer.numberOfTrailingZeros(v);
                    b.put("con", bit >= 0 && bit < USAGES.length ? Integer.toHexString(USAGES[bit]).toUpperCase() : "?");
                } else {
                    b.put("kb", Integer.toHexString(d[2] & 0xff).toUpperCase());
                }
                o.put(n, b);
            }
        } catch (Exception ignored) {}
        return o.toString();
    }

    /** JS 轮询状态：返回 JSON 字符串 */
    @JavascriptInterface
    public String getStatus() {
        JSONObject o = new JSONObject();
        try {
            boolean bt = adapter != null && adapter.isEnabled();
            BluetoothDevice d = peer;
            o.put("bt", bt);
            o.put("registered", registered);
            o.put("connected", d != null);
            o.put("peer", d != null && d.getName() != null ? d.getName() : "");
            o.put("name", adapter != null ? String.valueOf(adapter.getName()) : "");
            try {
                StringBuilder sb = new StringBuilder();
                if (adapter != null && adapter.getBondedDevices() != null) {
                    for (BluetoothDevice b : adapter.getBondedDevices()) {
                        if (sb.length() > 0) sb.append(",");
                        sb.append(b.getName());
                    }
                }
                o.put("bonded", sb.toString());
            } catch (Exception ignored) {}
            o.put("msg", lastMsg);
            o.put("debug", DEBUG_ENROLL);
        } catch (Exception ignored) {}
        return o.toString();
    }

    @JavascriptInterface
    public void vibrate() {
        try {
            Vibrator v = (Vibrator) act.getSystemService(Activity.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= 26) {
                    v.vibrate(VibrationEffect.createOneShot(12, VibrationEffect.DEFAULT_AMPLITUDE));
                } else {
                    v.vibrate(12);
                }
            }
        } catch (Exception ignored) {}
    }

    // ---------- 内部 ----------

    private boolean hasPerms() {
        if (Build.VERSION.SDK_INT < 31) return true;
        return act.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private void ensurePermission() {
        if (Build.VERSION.SDK_INT >= 31 && !hasPerms()) {
            act.requestPermissions(new String[]{
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_ADVERTISE}, 1001);
        }
    }

    /** HID 就绪后把手机蓝牙名临时改成「坚果遥控器」，方便在投影仪的搜索列表里一眼认出 */
    private void renameAdapter() {
        if (adapter == null || renamed) return;
        try {
            origName = adapter.getName();
            if (origName == null || "坚果遥控器".equals(origName)) return;
            act.getSharedPreferences("jmgo", Activity.MODE_PRIVATE).edit().putString("orig_bt_name", origName).apply();
            renamed = adapter.setName("坚果遥控器");
        } catch (Exception ignored) {}
    }

    private void startHid() {
        if (inited) return;
        if (!hasPerms()) return;
        adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) { lastMsg = "本机没有蓝牙适配器"; return; }
        inited = true;
        adapter.getProfileProxy(act, new BluetoothProfile.ServiceListener() {
            public void onServiceConnected(int profile, BluetoothProfile proxy) {
                if (profile == BluetoothProfile.HID_DEVICE) {
                    hid = (BluetoothHidDevice) proxy;
                    registerApp();
                }
            }
            public void onServiceDisconnected(int profile) {
                if (profile == BluetoothProfile.HID_DEVICE) { hid = null; registered = false; }
            }
        }, BluetoothProfile.HID_DEVICE);
    }

    private void registerApp() {
        BluetoothHidDevice h = hid;
        if (h == null) return;
        try {
            BluetoothHidDeviceAppSdpSettings sdp = new BluetoothHidDeviceAppSdpSettings(
                    "坚果遥控器", "JMGO O1 Pro 蓝牙遥控器", "WorkBuddy",
                    BluetoothHidDevice.SUBCLASS1_COMBO, DESCRIPTOR);
            boolean ok;
            if (Build.VERSION.SDK_INT >= 33) {
                ok = h.registerApp(sdp, null, null, act.getMainExecutor(), callback);
            } else {
                // API 28~32 只有 4 参数重载（编译期 android-34 已隐藏，走反射）
                java.lang.reflect.Method m = BluetoothHidDevice.class.getMethod("registerApp",
                        BluetoothHidDeviceAppSdpSettings.class,
                        android.bluetooth.BluetoothHidDeviceAppQosSettings.class,
                        android.bluetooth.BluetoothHidDeviceAppQosSettings.class,
                        BluetoothHidDevice.Callback.class);
                ok = (Boolean) m.invoke(h, sdp, null, null, callback);
            }
            if (!ok) lastMsg = "HID 注册失败（手机系统可能不支持蓝牙 HID）";
        } catch (Exception e) {
            lastMsg = "HID 注册异常：" + e.getMessage();
        }
    }

    private final BluetoothHidDevice.Callback callback = new BluetoothHidDevice.Callback() {
        @Override
        public void onAppStatusChanged(BluetoothDevice pluggedDevice, boolean isRegistered) {
            registered = isRegistered;
            if (isRegistered) {
                renameAdapter();
                lastMsg = "已就绪：请在投影仪「设置 → 蓝牙」里搜索「坚果遥控器」并连接";
                if (pluggedDevice != null) peer = pluggedDevice;
                try {
                    List<BluetoothDevice> devs = hid != null ? hid.getConnectedDevices() : null;
                    if (devs != null && !devs.isEmpty()) peer = devs.get(0);
                } catch (Exception ignored) {}
                if (peer == null) tryConnectBonded();
            } else {
                restoreName();
                lastMsg = "HID 应用已注销";
            }
        }

        @Override
        public void onConnectionStateChanged(BluetoothDevice device, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED) {
                peer = device;
                connectTries = 0;
                ui.removeCallbacks(retryConnect);
                lastMsg = "已连接投影仪";
            } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                if (peer != null && peer.equals(device)) peer = null;
                lastMsg = "投影仪已断开，点「蓝牙连接」重连";
            }
        }
    };

    private static byte[] kb(int usage) {
        return new byte[]{0, 0, (byte) usage, 0, 0, 0, 0, 0};
    }

    private static byte[] btn(int n) {
        return new byte[]{(byte) (1 << (n - 1))};
    }

    private static byte[] con(int bit) {
        int v = 1 << bit;
        return new byte[]{(byte) (v & 0xff), (byte) ((v >> 8) & 0xff),
                (byte) ((v >> 16) & 0xff), (byte) ((v >> 24) & 0xff)};
    }

    private static byte[] hex(String s) {
        int n = s.length() / 2;
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}
