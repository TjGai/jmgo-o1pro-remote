# 缺陷台账 · ISSUES

> Debug（DBG）｜ 维护人：Debug ｜ 状态：OPEN / FIXING / FIXED / WONTFIX

| 编号 | 现象 | 原因 | 处理 | 状态 |
|------|------|------|------|------|
| D-001 | 连续执行多条 shell 命令时，返回内容会串到下一条（如查询焦点时拿到上一条的输出） | `src/adb.py` 的 `shell()` 固定 `local_id=1`，旧连接的 WRTE 包被下一次调用读到；且 OKAY 包字段校验写反 | 改为自增 `local_id`，严格校验 `a1 == local_id`，OKAY 取 `a0` 为 remote_id | FIXED（commit 72fc094） |
| D-002 | 首页按方向键"看起来没反应" | 坚果桌面 `JGHomeActivity` 对方向键返回 `Unhandled key`，首页本身没有可移动焦点 | 非缺陷，记录为已知行为（进设置/列表等界面即可见效果） | WONTFIX（说明） |
| D-003 | `screencap -p` 直接管道到 base64 只拿到 4096 字节 | 管道被提前关闭 | 改为先写 `/sdcard/s.png` 再 `base64` 读回 | FIXED（验收手段） |
