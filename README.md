# 坚果 O1 Pro 免登录遥控器（网页版 + 安卓蓝牙版）

不登录任何账号、不依赖官方云端。两种用法：

- **网页版**：手机浏览器打开网页就是遥控器，后端把按键翻译成 `input keyevent <键码>` 经网络 ADB 发给投影仪 `10.10.10.117:5555`。
- **安卓蓝牙版**：装一个 APK，手机直接当蓝牙 HID 遥控器连投影仪，**不走 WiFi、不需要电脑、不需要后端服务**（见 `android/README.md`）。

## 目录

| 路径 | 说明 |
|------|------|
| `web/index.html` | 手机网页遥控器（单文件，16 键；同一份文件也被安卓 App 复用） |
| `android/` | **安卓蓝牙版**：WebView 壳 + 蓝牙 HID 桥（`BluetoothHidDevice`），`bash android/build.sh` 一键出 APK |
| `server/app.py` | 后端（Python 3 标准库，零依赖）：设备发现 + ADB + HTTP API |
| `src/adb.py` | 极简 ADB 客户端（CNXN/OPEN/WRTE/CLSE） |
| `Dockerfile` / `docker-compose.yml` | 部署到 NAS |
| `docs/` | PRD、策划、UI、系统设计、协议文档、按键抓取台账、审计/验收 |
| `docs/team/DECISIONS.md` | G0 逐题澄清的裁决台账（Q1–Q13） |
| `docs/team/ROSTER.md` | 9 角色团队编制与流程 |

## 本机运行（验证用）

```bash
python3 server/app.py                       # 默认 0.0.0.0:8765，自动扫描局域网找投影仪
# 或写死投影仪 IP：
PROJECTOR_HOST=10.10.10.117 python3 server/app.py
```

手机（同一 WiFi）浏览器打开：`http://<这台电脑的IP>:8765`（当前是 `http://10.10.10.113:8765`）

## Docker 部署到 NAS（飞牛 fnOS）

```bash
docker compose up -d --build
# 手机访问 http://<NAS的IP>:8765
```

`docker-compose.yml` 用 `network_mode: host`，方便扫局域网发现投影仪；投影仪固定 IP 时可加 `PROJECTOR_HOST=10.10.10.117`。

## 安卓蓝牙版（不走 WiFi、不需要服务）

```bash
bash android/build.sh        # 产物 android/build/JMGO-Remote-Android.apk（约 41KB，已签名）
```

安装后：打开 App → 右上角「蓝牙连接」→ 允许手机被附近设备发现（此时手机蓝牙名会临时显示为「坚果遥控器」）→ **在投影仪**「设置 → 蓝牙」里搜索「坚果遥控器」并连接 → 顶部显示「蓝牙已连接」即可按键。
注意方向：必须由投影仪连手机；用手机系统蓝牙去连投影仪只会连成「播放设备」，发不了按键（旧配对要先在两边都删掉）。
原理：手机用系统 `BluetoothHidDevice` 注册成蓝牙 HID 外设。标准键走键盘 Report 1 / Consumer 页 Report 2；**v1.0.0 原来的「Button 页 Report 3」方案已被实测证伪**（Button 1~8 到投影仪只变成 195~202，从不出 601/602/605/608/704），v1.1.0 起厂商键改回 **Consumer 页 Report 2 位图**：`0x221 语音`、`0xBC→601 调焦+`、`0xBD→602 调焦−`、`0xBE→605 设置`、`0xBF→608 快捷菜单`、`0x30→704 模式切换（长按=关机）`——全部经录入面板实测确认。
状态（v1.1.0-debug）：原装遥控器 17 键已全部实测复录；长按（主页≥700ms 多任务 / 设置≥850ms 自动对焦 / 模式切换≥500ms 关机确认）已实现；语音键只发 Consumer 0x221、不外放任何声音；全部 6 个厂商键（含语音）的 consumer usage 已由录入面板实测确认并写死进默认映射。

## 按键（蓝牙模式键码，见 docs/06-按键抓取.md 第六轮）

方向 19/20/21/22 · 确定 23 · 返回 4 · 主页 3（长按 ≥700ms = 多任务切换/关闭画面） · 更多操作/菜单 82 · 设置 605（长按 ≥850ms = 自动对焦） · 快捷菜单 608 · 音量± 24/25 · 调焦± 601/602 · 模式切换 704（长按 ≥500ms = 广播 `POWER_DOWN` 弹关机确认） · 语音=Consumer 0x221（原装同码；**按住语音键 = 发送语音键 + 手机话筒开始拾音并录制（松手结束）**；不外放任何声音）

## 边界

- 仅家庭局域网自用；不破解账号、不改固件、不刷机；不发送白名单以外的指令
- 投影仪关机后 ADB 不存在 → 不做远程开机（Boss 裁决 Q7）
- 安卓蓝牙兜底客户端 = 二期
