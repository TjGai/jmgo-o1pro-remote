#!/usr/bin/env python3
"""极简 ADB 客户端（仅局域网直连，用于 JMGO O1 Pro 按键注入）

协议：CNXN 握手 -> OPEN("shell:...") -> 收 WRTE 输出 -> CLSE
不依赖 adb 可执行文件；纯标准库。
"""
import argparse
import socket
import struct
import sys
import time
import zlib

A_CNXN, A_OPEN, A_OKAY, A_CLSE, A_WRTE = b"CNXN", b"OPEN", b"OKAY", b"CLSE", b"WRTE"


def _packet(cmd: bytes, a0: int, a1: int, data: bytes = b"") -> bytes:
    magic = struct.unpack("<I", cmd)[0] ^ 0xFFFFFFFF
    return cmd + struct.pack("<IIII", a0, a1, len(data), zlib.crc32(data) & 0xFFFFFFFF) + struct.pack("<I", magic) + data


class Adb:
    def __init__(self, host: str, port: int = 5555, timeout: float = 5.0):
        self.sock = socket.create_connection((host, port), timeout=timeout)
        self.sock.settimeout(timeout)
        self.banner = ""
        self._connect()

    def _recv_exact(self, n: int) -> bytes:
        buf = b""
        while len(buf) < n:
            chunk = self.sock.recv(n - len(buf))
            if not chunk:
                raise ConnectionError("连接被对端关闭")
            buf += chunk
        return buf

    def _read(self):
        hdr = self._recv_exact(24)
        cmd = hdr[:4]
        a0, a1, ln, _crc = struct.unpack("<IIII", hdr[4:20])
        data = self._recv_exact(ln) if ln else b""
        return cmd, a0, a1, data

    def _connect(self):
        payload = b"host::features=cmd,stat_v2,shell_v2\x00"
        self.sock.sendall(_packet(A_CNXN, 0x01000000, 4096, payload))
        cmd, a0, a1, data = self._read()
        if cmd != A_CNXN:
            raise ConnectionError(f"握手失败，收到 {cmd!r}")
        self.banner = data.rstrip(b"\x00").decode("utf-8", "replace")

    def shell(self, command: str, timeout: float = 5.0) -> str:
        """在设备上执行 shell 命令，返回输出文本。每次用独立 local_id，避免串包。"""
        self._next_id = getattr(self, "_next_id", 1) + 1
        local_id = self._next_id
        remote_id = 0
        self.sock.sendall(_packet(A_OPEN, local_id, 0, ("shell:" + command + "\x00").encode()))
        out = bytearray()
        deadline = time.time() + timeout
        while time.time() < deadline:
            try:
                cmd, a0, a1, data = self._read()
            except socket.timeout:
                break
            if cmd == A_OKAY and a1 == local_id:
                remote_id = a0
            elif cmd == A_WRTE and a1 == local_id:
                out += data
                self.sock.sendall(_packet(A_OKAY, local_id, remote_id))
            elif cmd == A_CLSE and a1 == local_id:
                break
        return out.decode("utf-8", "replace")

    def close(self):
        try:
            self.sock.close()
        except OSError:
            pass


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("host")
    ap.add_argument("--port", type=int, default=5555)
    ap.add_argument("cmd", nargs="+", help="shell 命令，例如: input keyevent 20")
    args = ap.parse_args()
    adb = Adb(args.host, args.port)
    print("BANNER:", adb.banner)
    print(adb.shell(" ".join(args.cmd)))
    adb.close()


if __name__ == "__main__":
    sys.exit(main())
