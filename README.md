# 坚果 O1 Pro 免登录网页遥控器

不登录任何账号、不依赖官方云端：手机浏览器打开网页，就是坚果 O1 Pro 的遥控器。

原理：投影仪 `10.10.10.117:5555` 开放无认证网络 ADB，后端把网页按键翻译成 `input keyevent <键码>` 发给投影仪。

## 目录

| 路径 | 说明 |
|------|------|
| `web/index.html` | 手机网页遥控器（单文件，16 键） |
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

## 按键（蓝牙模式键码，见 docs/06-按键抓取.md）

方向 19/20/21/22 · 确定 23 · 返回 4 · 主页 3 · 菜单 82 · 设置 605 · 快捷菜单 608 · 音量± 24/25 · 调焦± 601/602 · 模式切换（短按切主题）704 · 语音=点一下外放播放唤醒词「坚果坚果」让投影仪真唤醒（长按 0.6 秒录自己的唤醒词存本机；网页无法软件唤醒，唤醒由投影仪内置 CAE 引擎检测唤醒词触发）· 长按关机=广播 POWER_DOWN（弹关机确认菜单，约 15 秒倒计时）

## 边界

- 仅家庭局域网自用；不破解账号、不改固件、不刷机；不发送白名单以外的指令
- 投影仪关机后 ADB 不存在 → 不做远程开机（Boss 裁决 Q7）
- 安卓蓝牙兜底客户端 = 二期
