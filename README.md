# 坚果 O1 Pro 免登录遥控器 · 安卓手机版

不登录任何账号、不依赖官方云端。**只保留安卓手机版**：装一个 APK，手机直接当蓝牙 HID 遥控器连投影仪，**不走 WiFi、不需要电脑、不需要后端服务、不需要 Docker**。

## 目录

| 路径 | 说明 |
|------|------|
| `android/` | **安卓手机版**：WebView 壳 + 蓝牙 HID 桥（`BluetoothHidDevice`），`bash android/build.sh` 一键出 APK |
| `android/assets/index.html` | App 内遥控器界面（单文件；唯一一份页面，无网页版） |
| `docs/` | PRD、策划、UI、系统设计、协议文档、按键抓取台账、审计/验收 |
| `docs/team/DECISIONS.md` | G0 逐题澄清的裁决台账（Q1–Q13） |
| `docs/team/ROSTER.md` | 9 角色团队编制与流程 |

> 历史说明：早期还有「网页版 + Python 后端 + Docker 部署到 NAS」这套（`server/`、`src/`、`web/`、`Dockerfile`、`docker-compose.yml`、`启动遥控器.command`），已随 v1.5.0 从仓库删除，只保留安卓手机版。

## 构建

```bash
bash android/build.sh        # 产物 android/build/JMGO-Remote-Android.apk（约 29KB，已签名）
```

依赖：JDK 11+、Android SDK（`platforms/android-34`、`build-tools/34.0.0`，用 `aapt2`/`d8`/`zipalign`/`apksigner`，不用 Gradle）。

## 下载

**最新版 APK 直接在 GitHub Releases 下载**：https://github.com/TjGai/jmgo-o1pro-remote/releases/latest

## 安装与连接

安装后：打开 App → 右上角「蓝牙连接」→ 允许手机被附近设备发现（此时手机蓝牙名会临时显示为「坚果遥控器」）→ **在投影仪**「设置 → 蓝牙」里搜索「坚果遥控器」并连接 → 顶部显示「蓝牙已连接」即可按键。
注意方向：必须由投影仪连手机；用手机系统蓝牙去连投影仪只会连成「播放设备」，发不了按键（旧配对要先在两边都删掉）。
原理：手机用系统 `BluetoothHidDevice` 注册成蓝牙 HID 外设。标准键走键盘 Report 1 / Consumer 页 Report 2；厂商键走 **Consumer 页 Report 2 位图**：`0xBC→601 调焦+`、`0xBD→602 调焦−`、`0xBE→605 设置`、`0xBF→608 快捷菜单`、`0x30→704 模式切换（长按=关机）`（Button 页 Report 3 已被实测证伪，仅留作调试）。

## 按键（蓝牙模式键码，见 docs/06-按键抓取.md 第六轮）

方向 19/20/21/22 · 确定 23 · 返回 4 · 主页 3（长按 ≥700ms = 多任务切换/关闭画面） · 更多操作/菜单 82 · 设置 605（长按 ≥850ms = 自动对焦） · 快捷菜单 608 · 音量± 24/25 · 调焦± 601/602 · 模式切换 704（长按 ≥500ms = 广播 `POWER_DOWN` 弹关机确认）

> **语音键已去掉**：用户确认不要语音（调试按钮与调试录入面板也一并移除），App 不再申请 `RECORD_AUDIO` 权限，不外放任何声音。

## 版本沿革

- v1.1.0-debug：按录入面板确认写死最终映射（语音 0x221、调焦±/设置/快捷菜单/模式切换=Consumer 页）
- v1.2.0-debug：语音键改为静默发送 Consumer 0x221，删除外放唤醒词
- v1.3.0-debug：语音键改「按住说话」手机话筒录音
- v1.4.0-debug：修语音键松手误触（去 pointerleave）
- v1.5.0：去掉语音按钮、按住说话录音、录制权限与调试录入面板；只保留手机版（删网页版/后端/Docker）
- **v1.6.0（本版）**：界面去掉底部全部说明文字，只保留遥控器上的「调焦」二字；画面锁定竖屏不旋转；调焦键上移避让方向键；模式切换/关机不再弹中文提示
- **v1.6.1（本版）**：修复方向键按下时的高亮反馈错位（点「上/下/左/右」时高亮块跑到左上角）；「调焦」二字不再显示；中央「确定」改为「OK」

## 边界

- 仅家庭局域网自用；不破解账号、不改固件、不刷机
- 投影仪关机后 ADB 不存在 → 不做远程开机（Boss 裁决 Q7）
- 不依赖 WiFi / 电脑 / 服务 / Docker，只要手机蓝牙连投影仪
