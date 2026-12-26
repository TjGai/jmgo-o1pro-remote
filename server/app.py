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
    "voice": 609,
    "theme": 704,   # 模式切换·短按：两个主题来回切
    "power": 704,   # 模式切换·长按（配合 long=True）：弹关机确认菜单
}
LONG_NAMES = {"power"}
ALLOWED_CODES = set(KEYS.values())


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
