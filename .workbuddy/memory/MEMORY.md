# 坚果 O1 Pro 免登录遥控器 · 项目长期记忆

## 定稿状态（2026-12-27）
- 最终版本 **v1.6.6**（versionCode 21），APK：`android/build/JMGO-Remote-Android-1.6.6.apk`（约 215KB）。
- GitHub 仓库已公开：https://github.com/TjGai/jmgo-o1pro-remote ；Release 附件统一命名 `JMGO-Remote-Android-<版本号>.apk`。
- 用户已真机验证：蓝牙连接投影仪 + 全部按键正常。

## 红线（用户要求，不可破）
- 家庭自用；不破解账号、不绕过付费、不改固件、不刷机；不外放任何声音。

## 工程要点
- 唯一界面：`android/assets/index.html`（WebView 单文件）；原生：`MainActivity.java` / `HidBridge.java`。
- 构建：`bash android/build.sh`（aapt2 + javac + d8 + zip + zipalign + apksigner，产物名读 AndroidManifest versionName）；改版本要同步 versionCode/versionName。
- 键码（v1.5.0 起未变）：上 0x52 下 0x51 左 0x50 右 0x4F OK 0x28 返回 0x29 主页 con 0x223 菜单 0x40 音量± 0xE9/0xEA 调焦± 0xBC/0xBD 设置 0xBE 快捷菜单 0xBF 模式/关机 0x30；长按 home 750ms / settings 950ms / theme 650ms。
- 方向键/OK 四层（自下而上）：方向键按钮(.l-dir) → 方向键高亮(按钮 ::after, z-index:-1) → OK(.l-ok，DOM 在后) → OK 高亮(OK 自身背景)。`.dpad` 加 overflow:hidden 裁圆。
- 踩坑：`.d-ok` 必须写 `.dpad .d-ok`（否则被 `.dpad button{background:transparent}` 的更高优先级覆盖，OK 变透明）；按下反馈不要用 `transform:scale`（会瞬移）；方向键不要监听 `pointerleave`（手指微动就收高亮）；Chrome 无头渲染 SVG 按 svg 的 width/height 而非窗口尺寸。
- 图标：源稿 `preview/icons/b.svg`（遥控器方案），各密度 mipmap + `mipmap-anydpi-v26` 自适应图标。
- 提示条位置/大小用户表示不在乎（保持现状：标题下方、13px）。

## 后续待办（2026-12-27 暂停更新，未开工）
- 议题：投影仪恢复出厂（配对清空）且**原装遥控器**电池坏/充不上电时的死锁（无输入设备→进不了蓝牙设置→手机 App 无法配对）。要点：USB 键鼠直插投影仪 USB 口可走完向导并配对手机；原装遥控器换电池/充电线；另一台手机装官方 App 仅应急；重置后重配流程（投影仪搜「坚果遥控器」，手机先删旧配对）；重置后首次开机向导需输入设备。可选功能：App 内重新配对向导/配对状态自检、README 增「应急操作」章节。
