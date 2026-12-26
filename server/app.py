#!/usr/bin/env python3
"""坚果 O1 Pro 网页遥控器 · 后端（Python 3 标准库，零第三方依赖）

用法：python3 server/app.py            # 默认 0.0.0.0:8765
环境变量：PROJECTOR_HOST（可选，写死投影仪 IP）、PORT（默认 8765）、PROJECTOR_PORT（默认 5555）
"""
import concurrent.futures
import json
import os
import re
import socket
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "src"))
from adb import Adb  # noqa: E402

WEB_INDEX = ROOT / "web" / "index.html"

# 蓝牙模式键码表（docs/06-按键抓取.md）
KEYS = {
    "up": 19, "down": 20, "left": 21, "right": 22, "ok": 23,
    "back": 4, "home": 3, "menu": 82, "settings": 605, "quick": 608,
    "vol_up": 24, "vol_down": 25,
    "focus_up": 601, "focus_down": 602,
    "theme": 704,   # 模式切换·短按：两个主题来回切
    "power": 704,   # 模式切换（长按语义见下：不用 keyevent，改发 POWER_DOWN 广播）
}
LONG_NAMES = {"power"}
ALLOWED_CODES = set(KEYS.values()) | {609}

# —— 两个 input keyevent 模拟不了的键（2026-12-26 用原装遥控器真实按键抓 logcat 定位）——
# 1) 长按模式切换 → 厂商 PhoneWindowManager 按住 500ms 打 "jmgoPowerLongPress show shutdown menu"，
#    然后给 SystemUI 发广播 jmgo.intent.action.POWER_DOWN → ShutdownDialog（带约 15 秒倒计时，
#    倒计时结束会自动关机；按确定立即关机，按返回取消）。input keyevent --longpress 只有 3ms 假长按，
#    触发不了这个计时，所以直接发同一条广播。
# 2) 语音键 → 系统广播 com.jmgo.action.AI_VOICE，operate=NEAR_START（按下/开始拾音）
#    / NEAR_STOP（松手/结束拾音），com.jmgo.ai.voice 收到后弹语音面板。
#    【实测结论】近场拾音的音频源是原装遥控器的麦克风（蓝牙 HID → vr_bee_hidraw_daemon →
#    vf_audio_hw 虚拟输入），网页广播没有音频数据，NEAR_START 一旦起效（start record）约 1 秒后
#    必报 20006「record audio error」并播报"我走神了"；即使 0.1~0.2 秒内补 NEAR_STOP 也拦不住。
#    只有原装遥控器按住语音键才能真正拾音 → 前端语音键已改为「点一下外放播放唤醒词『坚果坚果』
#    走远场 CAE 真唤醒 + 长按 0.6 秒录自己的唤醒词」，不再调用本分支（voice/voice_start/voice_stop 仅留作调试）。
#    voice / voice_start / voice_stop 仅保留作调试/逆向复现用，正常使用不要调用。
POWER_DOWN_ACTION = "jmgo.intent.action.POWER_DOWN"
VOICE_ACTION = "com.jmgo.action.AI_VOICE"
VOICE_OPS = {"voice": "NEAR_START", "voice_start": "NEAR_START", "voice_stop": "NEAR_STOP"}


def log(*a):
    print(time.strftime("%H:%M:%S"), *a, flush=True)


class Projector:
    def __init__(self):
        self.host = os.environ.get("PROJECTOR_HOST") or None
        self.port = int(os.environ.get("PROJECTOR_PORT", "5555"))
        self.adb = None
        self.lock = threading.RLock()
        self.last_error = ""

    # ---------- 发现 ----------
    def _local_ip(self):
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            s.connect(("10.10.10.1", 80))
            return s.getsockname()[0]
        except OSError:
            return "127.0.0.1"
        finally:
            s.close()

    def _is_projector(self, host, timeout=0.35):
        s = socket.socket()
        s.settimeout(timeout)
        try:
            if s.connect_ex((host, self.port)) != 0:
                return False
        finally:
            s.close()
        try:
            a = Adb(host, self.port, timeout=2.0)
            banner = a.banner
            a.close()
            return "jmgo" in banner.lower()
        except Exception:
            return False

    def discover(self):
        """返回投影仪 IP：优先环境变量，否则扫本网段 5555 端口并用 ADB banner 校验 JmGO。"""
        if self.host and self._is_projector(self.host):
            return self.host
        ip = self._local_ip()
        prefix = ip.rsplit(".", 1)[0]
        candidates = [f"{prefix}.{i}" for i in range(1, 255) if f"{prefix}.{i}" != ip]
        with concurrent.futures.ThreadPoolExecutor(max_workers=256) as ex:
            for host, ok in zip(candidates, ex.map(self._is_projector, candidates)):
                if ok:
                    self.host = host
                    log("发现投影仪:", host)
                    return host
        self.last_error = "未发现投影仪（检查是否开机 / 是否同一 WiFi）"
        return None

    # ---------- 连接 ----------
    def _ensure(self):
        if self.adb is not None:
            try:
                self.adb.shell("echo ping", timeout=2.0)
                return self.adb
            except Exception:
                self._drop()
        if not self.host:
            self.discover()
        if not self.host:
            raise ConnectionError(self.last_error or "未发现投影仪")
        self.adb = Adb(self.host, self.port, timeout=5.0)
        self.last_error = ""
        return self.adb

    def _drop(self):
        if self.adb is not None:
            try:
                self.adb.close()
            except Exception:
                pass
        self.adb = None

    # ---------- 对外 ----------
    def send(self, code, long=False):
        with self.lock:
            cmd = f"input keyevent {'--longpress ' if long else ''}{code}"
            try:
                self._ensure().shell(cmd, timeout=6.0)
            except Exception:
                self._drop()
                self._ensure().shell(cmd, timeout=6.0)  # 重连一次
            return code

    def broadcast(self, action, operate=None):
        """给投影仪发系统广播（长按关机菜单 / 语音键用，见文件顶部注释）。"""
        cmd = f"am broadcast -a {action}"
        if operate:
            cmd += f" --es operate {operate}"
        with self.lock:
            try:
                out = self._ensure().shell(cmd, timeout=8.0)
            except Exception:
                self._drop()
                out = self._ensure().shell(cmd, timeout=8.0)  # 重连一次
            if "Broadcast completed" not in out:
                raise RuntimeError((out or "broadcast failed").strip()[:120])
            return cmd

    def status(self):
        with self.lock:
            try:
                a = self._ensure()
                focus = ""
                out = a.shell("dumpsys activity activities | grep mResumedActivity | head -1", timeout=4.0)
                if "/" in out:
                    focus = out.strip()
                return {"ok": True, "host": self.host, "connected": True, "focus": focus}
            except Exception as e:
                self.last_error = str(e)
                return {"ok": True, "host": self.host, "connected": False, "focus": "", "error": self.last_error}

    def rediscover(self):
        with self.lock:
            self._drop()
            self.host = None
            host = self.discover()
            return {"ok": bool(host), "host": host, "error": self.last_error}


PROJECTOR = Projector()


class Handler(BaseHTTPRequestHandler):
    server_version = "JmgoRemote/1.0"

    def log_message(self, fmt, *args):  # 静音访问日志
        pass

    def _cors(self):
        """允许本机/局域网来源跨域调用（例如右侧预览面板静态打开的页面连本机后端）。
        只放行 localhost / 127.0.0.1 / file://(null) / 私有网段，公网网页一律不给头。"""
        o = self.headers.get("Origin")
        if not o:
            return
        ok = (
            o == "null"
            or o.startswith("file://")
            or o.startswith("http://localhost")
            or o.startswith("https://localhost")
            or o.startswith("http://127.0.0.1")
            or re.match(r"^https?://(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)", o) is not None
        )
        if ok:
            self.send_header("Access-Control-Allow-Origin", o)
            self.send_header("Vary", "Origin")
            self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            self.send_header("Access-Control-Allow-Headers", "Content-Type")
            self.send_header("Access-Control-Max-Age", "600")

    def do_OPTIONS(self):
        self.send_response(204)
        self._cors()
        self.send_header("Content-Length", "0")
        self.end_headers()

    def _json(self, obj, status=200):
        body = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self._cors()
        self.end_headers()
        self.wfile.write(body)

    def _html(self, path):
        data = Path(path).read_bytes()
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-cache")
        self._cors()
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        p = self.path.split("?", 1)[0]
        if p in ("/", "/index.html"):
            self._html(WEB_INDEX)
        elif p == "/api/status":
            self._json(PROJECTOR.status())
        elif p == "/api/discover":
            self._json(PROJECTOR.rediscover())
        elif p == "/favicon.ico":
            self.send_response(204)
            self.end_headers()
        else:
            self._json({"ok": False, "error": "not found"}, 404)

    def do_POST(self):
        p = self.path.split("?", 1)[0]
        if p != "/api/key":
            return self._json({"ok": False, "error": "not found"}, 404)
        try:
            n = int(self.headers.get("Content-Length", "0"))
            body = json.loads(self.rfile.read(n) or b"{}")
        except Exception:
            return self._json({"ok": False, "error": "bad json"}, 400)
        name = body.get("name")
        code = body.get("code")
        # 语音键：广播 AI_VOICE（按住说话，见文件顶部注释）
        if name in VOICE_OPS:
            try:
                PROJECTOR.broadcast(VOICE_ACTION, VOICE_OPS[name])
                if name == "voice":   # 调试用瞬时唤起：START 后 120ms 补 STOP（注意：仍可能触发 20006）
                    time.sleep(0.12)
                    PROJECTOR.broadcast(VOICE_ACTION, "NEAR_STOP")
                return self._json({"ok": True, "action": name})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)}, 502)
        # 长按关机：广播 POWER_DOWN → SystemUI 弹关机确认菜单（带倒计时）
        if name == "power" and body.get("long"):
            try:
                PROJECTOR.broadcast(POWER_DOWN_ACTION)
                return self._json({"ok": True, "action": "power_menu"})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)}, 502)
        if name is not None:
            if name not in KEYS:
                return self._json({"ok": False, "error": f"unknown key: {name}"}, 400)
            code = KEYS[name]
            long = bool(body.get("long")) and name in LONG_NAMES
        elif code is not None:
            if code not in ALLOWED_CODES:
                return self._json({"ok": False, "error": f"code not allowed: {code}"}, 400)
            long = bool(body.get("long"))
        else:
            return self._json({"ok": False, "error": "need name or code"}, 400)
        try:
            PROJECTOR.send(int(code), long=long)
            self._json({"ok": True, "sent": int(code), "long": long})
        except Exception as e:
            self._json({"ok": False, "error": str(e)}, 502)


def main():
    port = int(os.environ.get("PORT", "8765"))
    host = os.environ.get("BIND", "0.0.0.0")
    log(f"坚果遥控器后端启动: http://{host}:{port}")
    PROJECTOR.discover()
    srv = ThreadingHTTPServer((host, port), Handler)
    srv.daemon_threads = True
    srv.serve_forever()


if __name__ == "__main__":
    main()
