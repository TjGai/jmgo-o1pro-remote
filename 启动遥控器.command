#!/bin/bash
# 双击本文件即可在 Mac 上启动遥控器后端（关闭终端窗口即停止）
cd "$(dirname "$0")" || exit 1
echo "正在启动 坚果 O1 Pro 网页遥控器 后端..."
echo "本机访问: http://localhost:8765"
echo "手机访问: http://$(ipconfig getifaddr en0 2>/dev/null || ipconfig getifaddr en13):8765"
exec /usr/bin/python3 server/app.py
