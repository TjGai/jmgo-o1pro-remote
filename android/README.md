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
存在就走蓝牙桥（`sendKey / sendCon / sendKb / sendBtn / holdCon / holdKb / holdBtn / startMic / stopMic / requestRecordPermission / getStatus / openBluetoothSetup / vibrate`），不存在就走原来的 HTTP 后端。
所以同一份 HTML 在浏览器里仍是网页版，在 App 里就是蓝牙版。

## 原理

- 手机用系统 `BluetoothHidDevice`（API 28+，安卓 9 及以上）把自己注册成蓝牙 HID 外设。
- Report Descriptor（156 字节，含已证伪的 Button 页 Report 3，仅留作调试）：
  - Report 1：键盘 8 字节数组（方向/确定/返回等）
  - Report 2：Consumer 32 位位图（主页/菜单/音量± **以及 0x84/0xBD/0xBE/0xBF/0xC1 厂商键**）
  - Report 3：Button 页 8 位位图（按钮 1~8）—— **实测无效**：投影仪只收到 195~202，从未出现 601/602/605/608/704
  - Report 0x5A：厂商自定义 255 字节（原装遥控器的语音音频流，App 未用）
- **v1.0.0 的 Button 页结论是错的**：第七轮 logcat 实测，投影仪收到的 Button 1~8 = keyCode 195~202（`BTN_1..BTN_9 → KEYCODE_BUTTON_1..9`，多数又被 fallback 成 23 确定），从无厂商键。正确的是 **Consumer 页 Report 2 位图**：`0x221 语音`、`0xBC→601 调焦+`、`0xBD→602 调焦−`、`0xBE→605 设置`、`0xBF→608 快捷菜单`、`0x30→704 模式切换（长按=关机）`（均为录入面板实测确认）。

## 构建

依赖：JDK 11+、Android SDK（`platforms/android-34`、`build-tools/34.0.0`）。

```bash
bash android/build.sh
# 产物：android/build/JMGO-Remote-Android.apk（约 41 KB，v1.1.0-debug）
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
| 语音 | 无 keyCode | Consumer `0x221` | 已确定；**按住语音键**：发 0x221 + 手机话筒录音（`MediaRecorder`，存 App 缓存目录），松手停止；不外放任何声音 |
| 调焦+ / 调焦− | 601/602 | Report 2 Consumer `0xBC / 0xBD` | 实测确定；可按住连发 |
| 设置 | 605 | Report 2 Consumer `0xBE` | 实测确定；**长按 ≥850ms → 自动对焦** |
| 快捷菜单 | 608 | Report 2 Consumer `0xBF` | 实测确定 |
| 模式切换 | 704 | Report 2 Consumer `0x30` | 实测确定；**长按 ≥500ms → `POWER_DOWN` 关机确认** |
| 关机 | 704 长按 | 按住 650ms | 同上 |

长按统一由 `holdCon / holdKb`（按下 → 持续 ms → 松开）实现，投影仪自己靠内核重复次数或 500ms 定时器判长按，不需要额外键码。

`localStorage["jmgo_keymap_v1"]` 里的**录入覆盖表优先于代码默认表**——如果手机里还留着 v1.0.0 时期录入的 `Button n` 绑定，「全部恢复默认映射」即可清掉；录入面板顶部新增「当前实际生效」自检行（★ = 已录入覆盖），一眼可看出是否被旧绑定挡住。

## 已知限制

- 需要手机系统支持蓝牙 HID Device（安卓 9+；部分厂商 ROM 可能阉割）。
- 投影仪端需在蓝牙设置里主动配对一次（HID 外设不能主动连主机）。
- 语音键**按住**：发 Consumer 0x221 并开启手机话筒录音（首次会申请「麦克风」权限），松手停止；**不外放任何声音**。
  原装遥控器的语音音频走 Report 0x5A 厂商通道，手机 HID 没有该通道 → 投影仪近场拾音可能只识别按键、
  报 20006 不拾音；此时录音留在手机里（存 App 缓存目录），识别请直接对着投影仪说「坚果坚果 + 指令」（内置 CAE 远场唤醒）。
