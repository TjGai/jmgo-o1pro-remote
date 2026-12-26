# 坚果 O1 Pro 遥控器 · 安卓蓝牙版

手机当**蓝牙 HID 设备**直接连投影仪，**不走 WiFi、不需要电脑、不需要后端服务**。

## 结构

```
android/
├── AndroidManifest.xml
├── res/values/strings.xml
├── java/com/jmgo/o1pro/remote/
│   ├── MainActivity.java      WebView 壳：加载 assets/index.html，注入 AndroidRemote 桥
│   └── HidBridge.java         蓝牙 HID：注册 HID 设备 + 按键表 + sendReport
├── assets/index.html          构建时从 ../web/index.html 复制（同一份界面）
├── keystore/debug.jks         调试签名（首次构建自动生成）
└── build.sh                   一键构建（不依赖 Gradle）
```

界面直接复用网页版 `web/index.html`：页面里判断 `window.AndroidRemote` 是否存在——
存在就走蓝牙桥（`sendKey / sendCon / sendKb / sendBtn / holdCon / holdKb / holdBtn / playWake / getStatus / openBluetoothSetup / vibrate`），不存在就走原来的 HTTP 后端。
所以同一份 HTML 在浏览器里仍是网页版，在 App 里就是蓝牙版。

## 原理

- 手机用系统 `BluetoothHidDevice`（API 28+，安卓 9 及以上）把自己注册成蓝牙 HID 外设。
- Report Descriptor 在原装遥控器 133 字节基础上增加 **Button 页（Report 3，共 156 字节）**：
  - Report 1：键盘 8 字节数组（方向/确定/返回等）
  - Report 2：Consumer 32 位位图（主页/菜单/音量±等标准键）
  - Report 3：Button 页 8 位位图（按钮 1~8）
  - Report 0x5A：厂商自定义 255 字节（原装遥控器的语音音频流，App 未用）
- **为什么必须加 Button 页**：投影仪 `/system/usr/keylayout/Generic.kl` 把 Linux 键号 255~261 映射成坚果自定义键（`MIC_KEY / FOUCS_POSITIVE / FOUCS_REVERSE / CUSTOM_KEY / FAST_MENU / CUSTOM_KEY`），对应实测 keyCode 601/602/605/608/704；而内核 `hid-input` 只有 Button 页（Usage Page 0x09）的按钮 1~6 才会映射成 BTN_0..BTN_5 = 256..261。原来的 Consumer 页 usage 怎么换都到不了这些键号，所以设置/快捷菜单/调焦±/模式切换一直无效。详见 `docs/06-按键抓取.md` 第六轮。

## 构建

依赖：JDK 11+、Android SDK（`platforms/android-34`、`build-tools/34.0.0`）。

```bash
bash android/build.sh
# 产物：android/build/JMGO-Remote-Android.apk（约 41 KB，v1.0.0-debug）
```

`*.apk` 在 `.gitignore` 里，不入库；随时可用脚本重建。

## 安装与连接

> **方向很关键**：手机在 App 里注册成蓝牙 HID「外设（遥控器）」，投影仪是主机，所以必须**由投影仪来搜索并连接手机**。
> 千万不要用手机系统蓝牙去连投影仪——手机扫到的投影仪是「播放设备（A2DP 音箱）」，连上只能放歌，发不了按键。
> 手机 App 一旦打开并注册成功，会把本机蓝牙名临时改成「**坚果遥控器**」（退出 App 自动改回），投影仪搜索时按这个名字找。

1. 把 `android/build/JMGO-Remote-Android.apk` 传到手机安装（允许安装未知来源应用）。
2. **先清掉旧配对**：如果之前在手机系统蓝牙里连过投影仪，请两边都解除配对
   （手机：设置 → 蓝牙 → 坚果投影仪 → 取消配对；投影仪：蓝牙列表 → 手机名 → 取消配对/忽略）。
3. 打开 App，授予「附近设备」权限（`BLUETOOTH_CONNECT` / `BLUETOOTH_ADVERTISE`）。
4. 点右上角「**蓝牙连接**」→ 手机弹出「允许被附近设备发现」选**允许**（300 秒）。
5. **在投影仪上**：设置 → 蓝牙 → 搜索设备 → 找到「**坚果遥控器**」→ 点它配对/连接。
6. App 顶部显示「**蓝牙已连接**」后，所有按键直接走蓝牙。

### 投影仪搜不到 / 连上没反应
- 确认手机屏幕停在 App 上且刚点过「蓝牙连接」（可被发现只有 300 秒，且 App 必须在前台保持 HID 注册）。
- 确认手机系统蓝牙里没有残留与投影仪的配对记录（有就先删掉再按上面流程重来）。
- 投影仪蓝牙页面连的是「音频设备」时不会主动找键盘类设备；认准图标是键盘/遥控器、名字是「坚果遥控器」的那一项。
- 仍然不行时在投影仪上抓日志：`adb logcat | grep -iE 'hidhost|btif_hh|InputDevice'`，看是否有 `CONNECTED`。

## 按键表（全 17 键已由原装遥控器逐键复录，docs/06-按键抓取.md 第六轮）

| 键 | 投影仪 keyCode | HID 报文 | 状态 |
|---|---|---|---|
| 上/下/左/右 | 19/20/21/22 | Report 1 键盘 usage `0x52/0x51/0x50/0x4F` | 已确定（标准 HID） |
| 确定 | 23 | Report 1 `0x28` (Enter) | 已确定 |
| 返回 | 4 | Report 1 `0x29` (Esc) | 已确定 |
| 主页 | 3 | Report 2 bit18 (0x0C0223) | 已确定；**长按 ≥700ms → 多任务切换/关闭画面** |
| 更多操作（菜单） | 82 | Report 2 bit1 (0x0C0040) | 已确定 |
| 音量± | 24/25 | Report 2 bit12/13 (0x0C00E9/0x0C00EA) | 已确定 |
| 语音 | 无 keyCode | 手机扬声器外放「坚果坚果」→ CAE `onWakeUp` | 已确定（`playWake`，强制手机扬声器 + 媒体音量拉满） |
| 调焦+ / 调焦− | 601/602 | Report 3 Button 1 / Button 2 | 默认映射，可在「录入」面板试发校准 |
| 设置 | 605 | Report 3 Button 3 | 同上；**长按 ≥850ms → 自动对焦** |
| 快捷菜单 | 608 | Report 3 Button 4 | 同上 |
| 模式切换 | 704 | Report 3 Button 5 | 同上；**长按 ≥500ms → `jmgo.intent.action.POWER_DOWN` 关机确认** |
| 关机 | 704 长按 | Report 3 Button 5 按住 650ms | 同上 |

长按统一由 `holdCon / holdKb / holdBtn`（按下 → 持续 ms → 松开）实现，投影仪自己靠内核重复次数或 500ms 定时器判长按，不需要额外键码。

`Generic.kl` 中 258 与 261 都叫 `CUSTOM_KEY`，因此 Button 3~6 与 605/608/704 的精确对应仍需在右下角「录入」面板逐格试发校准；绑定存 `localStorage["jmgo_keymap_v1"]`，调试版与正式版共用。

## 已知限制

- 需要手机系统支持蓝牙 HID Device（安卓 9+；部分厂商 ROM 可能阉割）。
- 投影仪端需在蓝牙设置里主动配对一次（HID 外设不能主动连主机）。
- 语音键仍是「外放唤醒词」方案（点一下播「坚果坚果」让投影仪真唤醒）；原装遥控器的语音音频走
  Report 0x5A 厂商通道，App 暂未实现音频上传。
