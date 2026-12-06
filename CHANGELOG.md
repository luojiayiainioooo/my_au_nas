# 更新日志 / Changelog

本文件记录 `my_au_nas` 自 `v2.1.0` 演进至 `v2.6.0` 最新版的完整架构变化与优化细节。

---

## [v2.6.0] - 2026-12-07 — 18ms 服务端中继远程控灯 · 照片浏览百倍极速引擎 · 按天精准相册时间轴

### 中文更新说明
- **💡 客户端远程灯光控制（经服务端蓝牙中继 · 18ms 热连接极速切色）**：
  - 服务端 Rust Hub 新增 5 个受 `X-Hub-Token` 保护的代理路由（`/api/ble/state|scan|bind|ctrl|led`），零新增依赖直连本机 `127.0.0.1:5248`，并内置国产 ROM 墓碑冻结自动解冻与断联自愈。
  - 服务端 Hub `:ble` 升级 **GATT 长连接热复用**（60 秒空闲自动释放 + `CONNECTION_PRIORITY_HIGH` + `WRITE_NO_RESPONSE` 极速直写），连续切色/调亮从 ~1.5 秒暴降至 **~18 ms（提速近 90 倍）**。
  - 客户端「终端」首页新增 **「家庭灯光控制」** 液态玻璃卡片，**客户端零蓝牙权限**即可在局域网或外出 Tailscale 下零阻塞连点开关灯、切换 7 种氛围色、调节 25%/60%/100% 亮度、开启流萤呼吸模式，并可远程触发服务端扫描附近 BLE 设备与点选切换绑定。
- **⚡ 照片浏览极速引擎（EXIF 0.5ms 秒提 · 内存缓存 3.5ms · 全屏滑动相册）**：
  - **服务端**：纯 Rust 零解码提取 JPEG 内嵌 EXIF 缩略图（仅读前 64 KB，~0.5ms 直出）；新增 200 张热点内存 LRU 缓存（实测 **3.5ms** 命中）；新增 `?w=1600` 屏幕级高清预览档（150KB 级，体积为原图 1/40）与 `POST /api/nas/thumb/warmup` 目录后台异步预热，并发信号量翻倍至 6，返回 `immutable` 强缓存头。
  - **客户端**：OkHttp 单主机并发提升至 **16**、磁盘缓存扩至 160 MB；点击照片跳过 OpenList 延迟 **0ms 直开 `HorizontalPager` 全屏滑动相册**（缩略图无缝占位零黑屏 → 瞬间覆盖 1600px 高清流 → 顶部按需「查看原图」），自动静默预加载前后各 2 张高清图，支持未放大 1× 单指流畅滑切、双击 2.5× 放大/还原与双指缩放。
- **📅 系统相册级「按天」精准时间轴**：
  - 自动解析文件名中的 13 位毫秒时间戳 / `YYYYMMDD` 拍摄日期与服务端 ISO 时间，精确到天 + 时分；
  - 时间轴按天倒序展示人性化标题（`今天 · 12月7日`、`昨天 · 12月6日`、`9月18日 周五 · 14 项`），支持一键 **「全选当天」**；
  - 进入照片占比 ≥ 70% 的相册目录自动优先切换时间轴按天展示，全屏看图顶部同步显示精确拍摄日期时间。

### English Summary
- **Remote Ambient Light Control on Client (~18 ms Hot GATT Relay)**: Added `X-Hub-Token`-authenticated `/api/ble/*` proxy routes in Rust Hub with automatic ROM freezer wake/recovery, upgraded Hub `:ble` to persistent GATT hot-connection reuse (60s idle release + `CONNECTION_PRIORITY_HIGH` + `WRITE_NO_RESPONSE`, cutting consecutive switch latency from ~1.5 s to **~18 ms**), and added a zero-Bluetooth-permission **Home Light Control** card on the Client dashboard (works over both LAN and Tailscale).
- **Ultra-Fast Photo Browsing Engine**: Added zero-decode EXIF thumbnail extraction (~0.5 ms), a 200-entry in-memory LRU thumb cache (**3.5 ms** hit), `1600px` screen-preview stream (`?w=1600`), background directory warmup (`/api/nas/thumb/warmup`), 16x OkHttp per-host concurrency, and a `HorizontalPager` full-screen swipeable gallery with 0 ms thumbnail placeholder, ±2 neighbor prefetching, double-tap 2.5× zoom, and on-demand original image loading.
- **Day-Level Album Timeline**: Smart timestamp parsing (13-digit epoch / `YYYYMMDD` filenames + ISO modified time), human-friendly day headers (`Today`, `Yesterday`, weekday + count) with one-tap "Select Day", auto-timeline mode for photo folders, and exact date/time in the full-screen viewer.

---

## [v2.5.0] - 2026-12-07 — 全自定义皮肤工作室 · 免 Root 完整兼容 · 统一单仓版

### 中文更新说明
- **✨ 首次启动皮肤向导 & 全维度外观自定义工作室（双端通用）**：
  - 首次打开 App 自动弹出皮肤欢迎向导，随时可在双端「设置 → 外观与皮肤自定义」中二次修改。
  - **5 套内置液态玻璃皮肤**：`星海极光`（默认）、`曜黑省电`（AMOLED 纯黑）、`樱落暮霞`、`赛博霓虹`、`晴空浅玻璃`（浅色高对比磨砂模式）。
  - **最大自由度本地导入（零 Coil 重依赖）**：支持从相册导入任意本地图片替换 **App 背景壁纸**（自动下采样缓存至私有目录 + 可调暗度遮罩）和 **主页/中枢左上角品牌图标**。
  - **全色域自由定制**：提供预设色板 + 任意 `#RRGGBB` 十六进制输入，独立修改**主题强调色、主字体颜色、次字体颜色**及**卡片毛玻璃浓度**，并支持一键重置默认。
- **🔓 免 Root 全套方案同步与代码级降级**：
  - `server/hub-rs/src/suite.rs` 启动 AdGuard Home 时自动检测 `su` 权限：有 Root 监听标准 `:53` 端口；**无 Root 自动降级监听非特权 `:5353` 端口**并以普通 Termux 进程运行，绝不报错卡死。
  - 在 `README.md` / `README_EN.md` 中新增「免 Root vs 可选 Root 权限对照表」，明确 90% 核心功能零 Root 开箱即用。
- **🧩 统一代码真源**：彻底合并私人与开源版本，源码零硬编码私人信息，个人化完全通过运行期配置与皮肤自定义实现。
- **🔒 0 秒隐私文件夹锁 & 压缩包 AES-256 加密（带实时速率进度条）**：
  - **隐私文件夹（无需压缩、输密直进）**：新增 `private/list|lock|verify|unlock` 纯 Rust 接口（随机盐哈希存盘），任意目录 0 秒设为隐私文件夹，点击直接输密码即可进入浏览原图原视频，支持一键重新锁定与凭密解除。
  - **压缩包体 AES-256 加密 + 实时速率进度条**：启用纯 Rust `zip` `aes-crypto` + `-O3` 加速 + 媒体文件智能 `Stored` + 512 KB FUSE 大缓冲，新增 `GET /api/nas/archive/progress` 在客户端实时显示百分比进度条、吞吐速率（`MB/s`）与当前处理文件，解压加密包自动弹出密码输入框。

### English Summary
- **0ms Private Folder Lock & AES-256 Archives with Live Speed Progress Bar**: Added instant salted-hash password protection for NAS folders (no compression; enter password to browse directly), AES-256 password-protected ZIP compression/extraction with `-O3` + smart `Stored` + 512 KB buffers, and a real-time progress bar showing percentage and `MB/s` throughput.
- **First-Launch Skin Wizard & Full Appearance Studio**: Added 5 built-in presets (*Aurora Teal*, *AMOLED Obsidian*, *Sakura Dawn*, *Cyber Violet*, *Frosted Daylight*), zero-Coil local photo import for **custom wallpaper** (with scrim slider) and **custom home icon**, plus free customization of **accent/primary/secondary font colors** (`#RRGGBB`) and glass card opacity.
- **Complete No-Root Compatibility**: Auto-detects `su` in `suite.rs` (falls back to non-privileged DNS port `:5353` without root) and documents the full No-Root vs. optional Root matrix in `README`.
- **Single Unified Codebase**: Merged personal and public tracks into one zero-secret repository.

---

## [v2.4.1] - 2026-12-06 — Clash 第三方 VPN 防抢占修复 · AI Agent 协助部署指南

### 中文更新说明
- **🛡️ 修复客户端 `TailscaleAutoManager` 与 Clash / Mihomo 等第三方 VPN 冲突**：
  - **精准识别 Tailscale**：只将持有 **`100.64.0.0/10`（CGNAT）** 隧道地址的 VPN 识别为 Tailscale，不再误把 Clash/v2rayNG 识别为 Tailscale。
  - **第三方 VPN 严禁发广播**：检测到第三方 VPN 运行时，在逻辑层与广播入口双重拦截，**严禁发送 `CONNECT_VPN` / `DISCONNECT_VPN`**，彻底告别抢占 Android 唯一 VPN 槽位。
  - **修复开 VPN 时的 Wi-Fi 误判**：改为遍历 `cm.allNetworks` 中的底层非 VPN 网络检测 `TRANSPORT_WIFI` / `TRANSPORT_CELLULAR`，开着 Clash 连家里 Wi-Fi 也能正常走局域网直连。
- **🤖 新增 AI Agent 全自动协助部署手册（`AGENT_DEPLOY.md`）**：
  - 公开鼓励并引导用户直接用自己的本地 AI Agent（Antigravity / Claude Code / Cursor / Codex / Cline 等）通过 ADB / SSH / Termux 协助一键部署、双端预配与排障。

### English Summary
- **Tailscale / Clash VPN Coexistence Fix**: Strictly verifies the `100.64.0.0/10` CGNAT tunnel address, strictly blocks `CONNECT_VPN`/`DISCONNECT_VPN` broadcasts whenever a third-party VPN is active, and fixes `onWifi` detection under active VPNs by inspecting underlying non-VPN networks.
- **AI Agent Deployment Guide (`AGENT_DEPLOY.md`)**: Added a copy-paste prompt and full engineering runbook so users can deploy `my_au_nas` effortlessly using their own AI coding/terminal agents.

---

## [v2.4.0] - 2026-12-06 — 纯静态 Rust 重构 · 极致内存瘦身 · 移除语音与常驻 Python

### 中文更新说明
- **✂️ 为什么彻底移除语音助手、端侧 ASR 与 PC 语音引擎？**
  - **回归高频刚需**：专注 24×7 每天高频使用的核心场景（轻 NAS、全屋/外出 DNS 去广告、远程开关电脑、离线下载、通用蓝牙灯带控制）。
  - **极致轻量化与零 PC 开销**：Windows PC 回到 **0 常驻进程 / 0 内存 / 0 显存**；APK 体积暴瘦 **94%+**（Hub `79.4 MB → 2.91 MB`，Client `56.9 MB → 5.16 MB`）；彻底移除 `RECORD_AUDIO` 与后台麦克风权限，更省电、更重隐私。
  - **历史版本可回溯**：仍需语音助手与 3D-Speaker 声纹锁的用户可继续下载 [`v2.1.0`](https://github.com/luojiayiainioooo/my_au_nas/releases/tag/v2.1.0)。
- **🦀 纯静态 Rust 中枢替换全部常驻 Python（`server/hub-rs/`）**：
  - 单二进制静态 `aarch64-unknown-linux-musl` 常驻仅 **`~2.0 MB` RSS**，**0 常驻 Python 进程**。
  - 内置纯 Rust `image` 进程内缩略图引擎（JPG/PNG/WebP/GIF 零 `ffmpeg` fork + **150 MB 自动 LRU 磁盘缓存淘汰**，视频/HEIC 兜底 `ffmpeg`）。
  - 托管原生微服 **AdGuard Home**（`:53/:3000`，注入 `SSL_CERT_FILE` 解决 Android Go x509 证书问题 + `GOGC=40 GOMEMLIMIT=64MiB`）、**OpenList**（`GOGC=40 GOMEMLIMIT=40MiB`）、**Mosquitto MQTT**（`:1883`）及 `yt-dlp`+`aria2` 离线下载。
- **📱 双端 App 深度内存优化与通用蓝牙灯带**：
  - **Hub 服务端**：BLE 灯光桥拆分为独立无 UI 进程 **`android:process=":ble"`**（实测仅 **`7.7 MB` PSS、`0 KB` Graphics**），划掉主界面即释放 Compose 渲染管线；`coil` / `media3` 全部迁至 `clientImplementation`；零硬编码 MAC，支持扫描绑定用户自己的任意 BLE 灯带并开放 `POST /ble/led` 适配自定义协议。
  - **Client 客户端**：新增 `ClientApplication` 限制 Coil 内存缓存为堆上限 **10%** + 80 MB 磁盘缓存 + 列表/网格 `RGB_565` 小尺寸解码；ExoPlayer 加装 **24 MB / 25s** 缓冲上限与播完/久停自动释放。
- **⚙️ CI 升级**：GitHub Actions 移除语音模型拉取，自动构建双端 APK 与静态 `aarch64` Rust 中枢二进制并附带发布至 Release。

### English Summary
- **Removed Voice Assistant, On-Device ASR/Speaker Models & `pc-voice-engine/`**: Refocused on daily 24×7 micro-server essentials; reduced PC overhead to 0, cut APK sizes by >94% (`2.91 MB` Hub / `5.16 MB` Client), and removed `RECORD_AUDIO` permissions (`v2.1.0` preserved for voice users).
- **Pure Static `aarch64` Rust Hub (~2 MB RSS, 0 Resident Python)**: In-process Rust `image` thumbnail engine (150 MB LRU cache), Go `GOMEMLIMIT` caps + Android `SSL_CERT_FILE` injection for AdGuard Home & OpenList, Mosquitto MQTT, and `yt-dlp`/`aria2` offline downloads.
- **Headless Hub `:ble` Process (`7.7 MB` PSS) & Client Memory Tuning**: Isolated BLE bridge with generic user LED strip binding, stripped `coil`/`media3` from Hub, capped Coil cache at 10% (`RGB_565`), and bounded ExoPlayer buffers (24 MB) with idle auto-release.

---

## [v2.1.0] - 2026-12-06 — 双端分包架构 & 端侧离线语音中枢（旧语音版存档）
- 首次拆分为 `hub` 与 `client` 双发行版，集成 Sherpa-ONNX 端侧流式中文 ASR、3D-Speaker 512 维本人声纹锁与可选无黑框 Rust PC 语音加速引擎。
