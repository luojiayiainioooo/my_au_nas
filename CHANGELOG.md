# 更新日志 / Changelog

本文件记录 `my_au_nas` 自 `v2.1.0` 演进至 `v6.0.0` 最新版的完整架构变化与优化细节。

---

## [v6.0.0] - 2026-12-28 — 全仓架构重构 · 限时分享与匿名收件箱 · SHA-256 秒传 · 只读 MCP · 桌搭控制台 · 白盒红队清零

### 中文更新与修复说明
- **🏗️ 全仓可维护性重构与中文注释补全**：
  - **Rust 服务端（`hub-rs`）**：将 2,343 行 `nas_ops.rs` 精简为 303 行并拆分为 `nas_ops/{privacy,archive,media,offline}.rs`，从 `main.rs` 拆出 `paths.rs`、`auth.rs`、`proxy.rs`、`backup.rs`、`process.rs` 等独立模块，53 项单测全绿，全部核心模块补齐中文头注释与不变式说明；
  - **Android 客户端（`FilesScreen.kt`）**：由 4,061 行精简至 575 行（-85.8%），拆出 `FilesScreenHelpers.kt`、`FilesScreenComponents.kt`、`FilesScreenDialogs.kt`；
  - **三大开源信任文档**：新增 `docs/SECURITY-REVIEW.md`、`docs/PERMISSIONS.md`、`docs/ARCHITECTURE.md` 及 `docs/MCP.md`，双语 README 顶部补充零遥测与信任导航。
- **🚀 4 大全场景核心能力上线**：
  - **限时/限次/口令临时外链分享（`/api/share/*` + `/s/:id`）**：192-bit 随机能力凭据仅存摘要、PBKDF2-SHA256 口令校验、扣次落盘防并发超发、口令错误计入 IP 防爆破封禁；
  - **匿名只写收件箱 Drop-box（`/api/drop/*` + `/d/:id`）**：独立隔离暂存区单向投递、配额预留与断连回滚、15s chunk 超时防慢速 DoS，管理员审核后安全入库；
  - **SHA-256 真内容查重秒传（`/api/nas/upload/probe` & `/reuse` + `ContentHashUploader`）**：异路径安全复制不硬链、隐私目录永不参与，兼容 Android FUSE 的 `O_CREAT | O_EXCL` 独占创建安全回退；
  - **只读 AI MCP Server（`POST /api/mcp` + `pc-tools/mcp_bridge.py`）**：默认 Fail-Closed（需显式开启 `HUB_MCP_ENABLED=1`），提供 5 个只读工具并严格隔离隐私目录与角色权限。
- **🔐 纵深安全加固与白盒红队清零**：
  - 全站最外层 `outer_net_guard` 统一覆盖受保护路由与公开短链（`/s/:id`、`/d/:id`），支持 `Admin` / `Viewer` 只读访客角色（`HUB_VIEWER_TOKEN`）；
  - 阻断 OpenList `/nas/api/admin/*` 与 WebDAV `COPY/MOVE` 隐私 `Destination` 绕过；修复 `/api/fs/search` `parent` 字段隐私绕过；新增 `/suite/adguard/*` 仅 Admin 反代与 WebView 一次性路径受限 `HttpOnly` Cookie；
  - 配置备份导出/导入（`/api/hub/backup/export|restore` + SAF `.myaunas-cfg` 加密备份 `ConfigBackupCodec`，14 项 JVM 单测通过）强制严格 `SignedAdmin` HMAC-SHA256 验签；
  - `BleLedBridge` 空 Token 绝对 Fail-Closed；进程管理补齐 `SIGINT/SIGTERM` 优雅退出与 `PR_SET_PDEATHSIG` 子进程清理。
- **🖥️ Hub 服务端体验与运维升级**：
  - 新增第 4 页 **桌搭控制台（`HubDeskMacroPage`）**（一键唤醒/休眠电脑、蓝牙灯带快捷切色与存储/温度状态）、局域网 mDNS 广播（`HubNsdPublisher`）与客户端扫描（`NasDiscovery`）、免 Termux 引擎底座（`HubEngineService`）；
  - 彻底修复 Hub 时钟左右滑动高度跳动问题，优化桌宠底部避让并在桌搭控制台页自动隐藏防遮挡；
  - 升级 `server/root/battery-guard.sh` 新增连续停充异常检测（`charging_stalled` / `critical_drain`）与防抖告警；修复 `auto-setup-android.sh` / `install-noroot.sh` 幂等部署与防火墙规则。
- **🎨 客户端视觉细节打磨**：
  - `IosGroupedSection` 分组标题新增轻量毛玻璃胶囊底衬，适配任意亮/暗壁纸；优化设置页「缓存占用」单行排版与看板「冷白」灯珠深色描边。

### English Summary
- **Full-Repo Maintainability Refactor & Trust Docs**: Split `nas_ops.rs` (2,343 → 303 lines), `main.rs`, and `FilesScreen.kt` (4,061 → 575 lines) into focused modules with comprehensive inline documentation; added `docs/SECURITY-REVIEW.md`, `docs/PERMISSIONS.md`, `docs/ARCHITECTURE.md`, and `docs/MCP.md`.
- **4 Major New Capabilities**: Time/download/password-limited share links (`/api/share/*`, `/s/:id`), anonymous write-only drop-box (`/api/drop/*`, `/d/:id`), SHA-256 content-verified dedup upload with Android FUSE `O_CREAT|O_EXCL` fallback (`/api/nas/upload/probe|reuse`), and Fail-Closed read-only JSON-RPC MCP server (`/api/mcp` + `pc-tools/mcp_bridge.py`).
- **Defense-in-Depth Security Hardening**: Added `outer_net_guard` across protected and public routes, `Admin`/`Viewer` roles, OpenList admin & WebDAV `Destination` privacy blocking, strict HMAC-signed backup export/restore + encrypted SAF `.myaunas-cfg` backups (14 JVM tests), Admin-only `/suite/adguard/*` proxy with scoped ephemeral WebView cookies, and Fail-Closed BLE token enforcement.
- **Hub Desk Console & UI Polish**: Added Desk Macro Console page, optional LAN mDNS discovery, battery-guard stall anomaly detection, fixed Hub pager height jumps and desk-pet overlap, and refined client grouped-section contrast, cache-row layout, and LED swatch borders.

---

## [v5.0.0] - 2026-12-16 — 200MB 大 PDF 户外 5G 秒开 · 三端瘦身提速 · 透明液态玻璃视觉升级

### 中文更新与修复说明
- **⚡ 200MB 级大 PDF 户外 5G 云端按页秒开与流畅滑屏**：
  - **Rust 服务端（`hub-rs`）**：新增 `GET /api/nas/pdf/meta` 与 `GET /api/nas/pdf/page`（基于 `poppler` 按页渲染 900p/1080p/1600p 分级 JPEG + 内存/150MB 磁盘 LRU 缓存 + 后台 3 页预热与总页数边界截断 + 恢复 `thumb_sem=4` / `max_blocking_threads=8` 并发吞吐），严格继承 Token + 隐私目录 + 公网 TLS 1.3 HMAC 安全门禁；
  - **Android 客户端（`PdfPreviewDialog`）**：对 ≥4 MB 远端 PDF 自动启用 `CloudPdfSource` 云端按页流式加载（不支持时无缝回退本地下载），内置入场 4 路并发 6 页预加载缓冲、视口跟随 3 路 8 页预取、滚动即取消（`suspendCancellableCoroutine` + `call.cancel()`）防请求堆积、80 MB 内存 + 80 MB 本地磁盘分页缓存与双指缩放 1600p 高清切换。
- **🚀 户外 5G HTTP/1.1 大文件提速与连接稳定性修复**：
  - 修复跨运营商 5G 下 HTTP/2 单流窗口限速瓶颈：`SharedHttpPool` 新增 `forceHttp1` 模式并在大文件传输（`TransferService`）、Office/PDF 读取（`OfficeDocumentCodec` / `PdfPreviewDialog`）中启用 HTTP/1.1 并发传输，实测户外 5G 吞吐提升 10 倍以上；
  - 设置页保存立即刷新 `SmartEndpointResolver` 缓存，「测试连接」强制重探线路。
- **🪶 三端架构瘦身与隔离**：
  - 按 `client` / `hub` 风味拆分网盘与后台服务模块，精简冗余依赖与混淆配置，客户端 Release APK 压至 **9.15 MB**。
- **🎨 透明液态玻璃卡片与 `/de-slop` 视觉打磨**：
  - 卡片全面升级为 36%–42% 透明液态玻璃材质以透出自定义背景壁纸，并固化至 `DESIGN.md`；
  - 提升亮背景文字对比度、加深底部悬浮 Dock（68%/78%）消除叠字、将高饱和绿块主按钮升级为半透明墨色烟熏玻璃胶囊、精简仪表盘 BLE 状态文案与网盘目录冗余 `"文件夹"` 副标题。

### English Summary
- **Instant-Open 200MB+ PDF over Outdoor 5G**: Added server-side on-demand PDF page streaming (`/api/nas/pdf/meta`, `/api/nas/pdf/page` via `poppler` with tiered JPEG quality, memory+disk LRU cache, and bounds-safe background prefetch) and client-side `CloudPdfSource` (6-page concurrent preload, 3-way 8-page viewport prefetch, scroll-cancellable OkHttp calls, 80 MB RAM + 80 MB disk page cache).
- **Outdoor 5G Throughput & Endpoint Fixes**: Forced `HTTP/1.1` for bulk transfers and cloud PDF streams to bypass cross-ISP HTTP/2 single-stream throttling (>10x faster); invalidated `SmartEndpointResolver` on settings save.
- **Slimming & Liquid Glass UI Polish**: Split client/hub flavor sources (9.15 MB client release APK), switched cards to translucent liquid glass over custom wallpapers, and completed `/de-slop` contrast, Dock anti-overlap, and ink-glass capsule refinements.

---

## [v4.1.1] - 2026-12-15 — iOS 26 液态玻璃客户端升级 · 回收站策略修复 · 防 429 误封全链路加固

### 中文更新与修复说明
- **🎨 客户端 iOS 26 液态玻璃（Liquid Glass）视觉升级**：
  - 新增并默认启用 **iOS 26 曜石黑**（可在设置一键切换 **iOS 26 空气白**），落地双层分离材质（0.94 不透明高可读实体卡片 + 顶部 0.5dp 高光描边 + 悬浮液态玻璃控栏）、严格同心圆角（26dp / 14dp / 12dp）与 44dp 圆形玻璃按钮；
  - 退休廉价大蓝块主按钮，升级为墨色烟熏玻璃胶囊与翡翠绿正向状态强调；
  - 同步将 Markdown/纯文本与 Office 编辑器升级为 iOS 26 风格，并修复 Office 浅色模式底栏“白字白底”与文本编辑器窄屏底栏按钮拥挤截断问题。
- **🛠️ 网盘治理与回收站清理修复**：
  - 修复客户端治理页硬编码 `lanHost` 导致 5G 直连/切换线路失败的问题，改为统一走 `SmartEndpointResolver` 多线路容错；
  - 修复 `/api/nas/trash/policy` 客户端发送 `auto_cleanup_enabled` 而服务端要求 `enabled` 导致 422 无法保存的问题（服务端同步增加 `serde(alias)` 双兼容）；
  - 修复切换 7/30/90 天保留天数未持久化、首次打开未回显服务端策略、以及断网/失败未回滚的问题。
- **🛡️ 防 HTTP 429 误封与全链路稳定性加固（P0 + P1）**：
  - **客户端熔断与同步**：`ServerConfigStore` 读取配置时立即同步 `hubToken` 与全部信任主机至 `SharedHttpPool`；首页轮询（`DashboardScreen`）、后台 AI 推送（`AiPushService`）、离线下载弹窗（`OfflineDownloadDialog`）与治理页遇 `401 / 403 / 404 / 429` 立即停止重试，避免 Token 失效时短时间触发防爆破拉黑；
  - **空响应体防护**：`HomeHubClient` 与 `OpenListClient` 在解析 JSON 前优先拦截 `401 / 429` 与空响应体，消除 `JSONException` 掩盖真实错误；
  - **文件页状态保护**：`FilesScreen` 改为仅监听连接相关字段变化（修改电脑名等无关设置不再踢回根目录），`closeReaders()` 补全清理 HTML / EPUB / 压缩包预览态；
  - **Rust 服务端加固（`hub-rs`）**：修复 `get_ai_events` 与 `get_stream` 客户端断连后未释放 SSE 信号量（`ai_sse_sem` / `sse_sem`）导致 8 次断连后永久 429 的泄漏；LAN 防爆破中间件排除 `/api/ping` 防止绕过；`SecurityGuard` 豁免回环地址并在鉴权成功后重置 `ban_counts`；
  - **无 Root 部署脚本修复**：`server/install-noroot.sh` 补全自动生成 36 位独立 `HUB_HMAC_SECRET`，并更新 `server/termux/nas.env.example` 说明。

### English Summary
- **iOS 26 Liquid Glass UI**: Added obsidian dark (default) and air light presets with dual-layer plinth cards, concentric radii, ink-glass primary capsules, and upgraded Markdown/Text & Office editors (fixing light-mode bottom-bar contrast and narrow-screen button overflow).
- **Storage Governance & Trash Policy Fixes**: Switched client governance calls to `SmartEndpointResolver` failover; fixed `/api/nas/trash/policy` JSON field mismatch (`enabled` + serde alias), retention-day persistence/hydration, and failure rollback.
- **HTTP 429 Prevention & Server Hardening**: Synced `hubToken`/trusted hosts to `SharedHttpPool` on config load; added 401/429 circuit-breakers in `AiPushService`, `DashboardScreen`, and `OfflineDownloadDialog`; guarded empty-body 429 JSON parsing; fixed `FilesScreen` unnecessary root resets; fixed Rust `get_ai_events`/`get_stream` SSE semaphore leaks on disconnect, `/api/ping` rate-limit bypass, loopback exemption & `ban_counts` reset, and `HUB_HMAC_SECRET` generation in `install-noroot.sh`.

---

## [v4.1.0] - 2026-12-14 — 学习资料配对视图 · 文件标签与目录标色 · 网盘治理与健康趋势中心 · 只读空间分析 · Windows D 盘离线保留

### 中文更新说明
- **📖 学习资料配对视图（B06）**：文件页顶栏新增可选「学习配对」视图开关，自动将同目录唯一同名的 Markdown + PDF 合成一张学习配对卡，保留各自独立打开入口；关闭时 100% 沿用原列表与批量操作逻辑。
- **🏷️ 文件标签与目录标色（D1）**：新增本机标签（每文件最多 6 个）与 7 色苹果风格目录标色，按账号隔离并严格拦截私密/受保护目录与路径穿越，支持顶栏一键按标签筛选。
- **🛠️ 网盘治理与健康趋势中心（C01 / C03 / D2 / D3）**：
  - 设置页新增「网盘治理与健康趋势」分组，集成 4 大独立管理弹窗：
    - **回收站过期清理（C01）**：支持 7/30/90 天预览清理数量与释放空间，默认关闭自动清理，需二次确认才执行。
    - **历史版本空间占用（C03）**：只读展示版本库总占用、跟踪文件数与按文件占用排行，明确不因超额自动删除旧版。
    - **空间分析与整理（D2，`space_analyzer.rs`）**：只读扫描大文件排行、SHA-256 精确复核的重复文件候选与空目录清单，内置软链接 TOCTOU 二次防护、私密目录跳过与 50k 文件 / 512 MB 哈希预算上限。
    - **设备健康趋势与提醒（D3，`health_history.rs`）**：OPPO 服务端每 30 分钟自动采集容量与温度历史（最长保留 90 天），客户端原生 Canvas 绘制 7/30/90 天温度与剩余空间折线图，并展示过热、低空间与 `>3 小时` 采样缺口去重提醒。
- **💻 Windows 离线保留工具（D4，`tools/nas_offline_sync_win.py`）**：纯 Python 3 标准库实现指定 NAS 目录单向拉取到 D 盘离线阅读，保护本地修改绝不覆盖、源端删除保留离线副本、绝不写回 NAS，并拦截大小写隐藏目录与嵌套路径。

### English Summary
- **Study Pair Card View (B06)**: Optional file-bar toggle pairing unique same-stem Markdown + PDF files in eligible directories while keeping standard list/batch operations untouched.
- **File Tags & Folder Colors (D1)**: Account-scoped local file tags (up to 6/file) and 7-color folder markers with top-bar tag filtering and strict protected/private path blocking.
- **Storage Governance & Health Insights (C01 / C03 / D2 / D3)**: Added Settings governance section with 4 dialogs — cross-device trash retention preview/cleanup (7/30/90d, off by default, two-step confirm), read-only version storage summary, read-only Rust space analyzer (`space_analyzer.rs` with symlink TOCTOU guard, private-path exclusion & 512 MB hash cap), and 7/30/90-day temperature/free-space trend charts (`health_history.rs`) with deduplicated alerts & gap detection.
- **Windows Offline Retention CLI (D4, `tools/nas_offline_sync_win.py`)**: Standalone stdlib-only one-way pull tool to D: drive that never overwrites locally modified copies, preserves offline files when removed at source, and skips hidden/protected dirs case-insensitively.

---

## [v4.0.0] - 2026-12-14 — 全能学习办公与影音一体网盘 · 平板双文档对照与全文检索 · 历史版本与跨设备阅读同步 · 独立 D 盘备份工具 · 红队与 Web Gemini 双重安全加固

### 中文更新说明
- **📚 一站式学习办公与多格式内置阅读（手机 + 平板自适应）**：
  - **Markdown / 纯文本与数理化公式**：内置离线 KaTeX + `mhchem` 渲染引擎，完整支持高数、物理、化学公式；支持新建 `.txt`/`.md`（绝不覆盖同名文件）与从剪贴板新建；编辑器支持 1.5 秒自动草稿保存、异常恢复与远端修改冲突保护。
  - **PDF / Office / EPUB / 压缩包内置预览**：PDF 新增书签备注管理、文件版本变更提醒与越界拦截；Office（Word/Excel/PPT）只读预览与平板双栏浏览；EPUB 进度记忆、压缩包安全浏览（防 Zip Slip）；电脑更新同名资料后手机自动刷新缓存。
  - **平板双文档对照 & 同名文档快切**：平板端支持左右分屏对照阅读（如一边看题、一边看解析）及同名 Markdown / PDF 一键切换。
- **🔍 全文检索（FTS）、文件历史版本与跨设备阅读同步**：
  - **全库全文检索（`fts.rs`）**：Rust 服务端内置增量索引与单路径移除接口（含 PDF 解压防炸弹上限与隐藏目录过滤），TXT/MD 命中结果直接定位到对应行并高亮。
  - **文件历史版本（`versions.rs`）**：编辑覆盖自动留存历史快照（单文件 200 MB / 总量 2 GB 上限 + SHA-256 去重），支持查看历史、直接下载至系统 `Downloads`（Scoped Storage 合规）及另存为副本恢复，新增版本库空间占用统计接口。
  - **跨设备阅读同步（`reading_sync.rs`）**：手机与平板无缝接力 PDF 页码、EPUB/影音进度、定位锚点与书签，带时间戳冲突检测与异常未来时间戳钳制。
- **🎬 内置影音娱乐体验**：
  - **全内置视频与音乐播放器**：视频支持手势调节进度/亮度/音量、精准进度拖动、字幕与画中画（PiP）；音乐支持后台播放、LRC 歌词同步、通知栏控制及 HyperOS 灵动岛适配。
- **🗂️ 文件管理、离线隔离、回收站与自动备份升级**：
  - **精细文件管理**：每目录独立记忆排序与视图模式（按账号+目录隔离）；收藏置顶与失效条目定位/移除；批量重命名（真实执行 + 失败重试 + 安全撤销）；批量复制路径与批量取消收藏；「最近打开」仅在加载成功后记录。
  - **物理隔离离线存储 & 持久化传输队列**：主动「固定离线」文件（`filesDir/nas_pinned_offline`）与临时缓存（`cacheDir/nas_offline_cache`）物理分离；支持持久化队列与断点续传；OpenList 上传诚实展示「重传」状态。
  - **跨设备回收站治理 & 相册备份过滤**：回收站移动带异常回滚保护，服务端新增跨设备回收站元数据与 7/30/90 天过期清理接口；手机相册自动备份支持排除截图、仅充电备份、相册白名单、定时时间窗与防重复上传。
  - **PC 端 D 盘独立备份工具（`tools/nas_backup_d_drive.py`）**：纯 Python 3 标准库实现单向增量备份、断点续传与 SHA-256 逐文件校验恢复。
- **🛡️ 红队 + Web Gemini 独立交叉审计全链路加固**：
  - 修复全部 6 项 Critical + 10 项 High + 5 项复审项：大小写/空格/软链接/路径穿越归一化拦截、私密目录全链路 Fail-Closed 隔离（覆盖缓存/收藏/历史版本/FTS/剪贴板/回收站）、Rust 服务端 64 KB 流式下载与 POST 请求体限流、备份清单元数据路径穿越防护。

### English Summary
- **All-in-One Study, Office & Reader Suite (Phone + Tablet)**: Bundled offline KaTeX + `mhchem` for math/physics/chemistry formulas; no-overwrite TXT/MD creation, clipboard-to-text, 1.5s auto-draft recovery & remote conflict guard; PDF bookmark notes & version-mismatch alerts; read-only Office dual-pane & tablet side-by-side split viewer with companion MD/PDF quick switch; automatic cache refresh when files change on PC.
- **Full-Text Search, Version History & Cross-Device Reading Sync**: Rust FTS engine (`fts.rs`, PDF decompression bomb caps, incremental path removal) with line-number jump/highlight; deduplicated file version history (`versions.rs`, 200 MB/file, 2 GB cap) with Scoped Storage direct download & usage summary; cross-device reading sync (`reading_sync.rs`) with anchor/bookmarks & conflict detection.
- **Built-In Media Players**: Video player with seek/brightness/volume gestures, subtitles & PiP; background music player with LRC lyrics & HyperOS Dynamic Island integration.
- **File Ops, Physical Offline Separation, Backup & Security Hardening**: Per-directory remembered sort/view, batch rename with retry & safe undo, physical separation of pinned offline files vs temp cache, persistent resumable transfer queue, cross-device trash metadata/retention APIs (`trash_meta.rs`), filtered photo auto-backup, and standalone Python D-drive incremental backup/restore CLI (`tools/nas_backup_d_drive.py`), hardened across red-team and independent Web Gemini audits.

---

## [v3.0.0] - 2026-12-13 — Apple iOS 26 最高档位 AGSL 液态玻璃 · 仿酷安滑动底栏与原生可预测返回 · K80U 单槽位点完即焚远程审批 · PC 端 5 合 1 纯原生 Win32 C（63× 内存压降 / 130× 提速）

### 中文更新说明
- **💎 Apple iOS 26 最高档位 AGSL 液态玻璃引擎（`AppleLiquidGlassShader.kt` + `DESIGN.md`）**：
  - **原生 Android 13+ AGSL `RuntimeShader` 光学着色器**：基于圆角矩形 SDF 距离场实时绘制菲涅尔厚玻璃折射景深、内层微暗影凹陷、顶部穹顶反光、随页面与手指位置实时流动的双极镜面高光弧线及 0.6px 极克制棱镜光学微色散（Draw 阶段零 GC 分配，120Hz 满帧稳跑；API 31–32 自动优雅回退）。
  - **苹果同心大圆角体系 & 全端去 AI 味（`/de-slop`）**：按硬件屏幕物理大 R 角（实测 `48dp`）严格同心换算全 App 圆角（悬浮 Dock `32dp` / 水滴滑块 `26dp` / 主卡片与弹窗 `28dp` / 按钮 `22dp` 或全胶囊 `CircleShape` / 输入框 `20dp`）；清除全端 emoji、晃动光球、多余渐变与 AI 自吹文案，固化 [DESIGN.md](./DESIGN.md) 长期规范；文件列表保留高辨识度原生文件夹与文件图标。
  - **OPPO 时钟极简回归**：默认关闭时钟侧 AI 弹窗与顶部胶囊（保留设置页开关），默认数字升级为 Apple StandBy 纯净象牙白 `#F5F5F7`，底部 4 个独立黑框世界时钟合并为无边框单行极简文字条，双翻页卡片补上克制顶部镜面高光折射边。
- **🌊 仿酷安跟手滑动底栏 · 舒展 iOS 果冻弹簧 · Android 原生可预测返回**：
  - **可滑动底栏 + `HorizontalPager`**：主页面切换由硬切升级为 `HorizontalPager(beyondViewportPageCount = 1)`，底部悬浮 `LiquidGlassDock` 支持**直接手指左右拖动与轻甩切页**，液态水滴滑块与 AGSL 镜面高光随手势实时流淌。
  - **舒展苹果果冻阻尼**：全端页面进出、网盘目录切换与 5 大文件预览层（图片 / 文本 / PDF / Office / 音视频播放器）统一采用 `iosBouncySpring(stiffness = 195f, dampingRatio = 0.76f)` 物理弹簧，告别僵硬闪切与急促回弹。
  - **原生可预测返回手势（Predictive Back）**：开启 `android:enableOnBackInvokedCallback="true"`，在网盘子目录、5 大全屏预览层与主 Tab 全面接入 `PredictiveBackHandler`，边缘侧滑实时跟手缩放（`1f → 0.91f`）+ 圆角渐显（`24–28dp`）+ 顺手位移。
- **🔔 K80U 原生系统通知单槽位「点完即焚」与隔空遥控 PC**：
  - **后台常驻 SSE 服务（`AiPushService.kt`）**：低存在感 `IMPORTANCE_MIN` 折叠保活 + `ConnectivityManager.NetworkCallback` Wi-Fi/5G 切网秒重连；采用**固定单槽位 `ALERT_NOTIF_ID = 20001`** 彻底杜绝通知堆积与系统分组折叠，下拉 `BigTextStyle` 展示完整长正文，点击通知本体弹出液态玻璃全文阅读大窗。
  - **通知栏一键隔空审批 & 自动撤回**：审批类通知自带「批准 / 拒绝 / 已完成」原生按钮（点完瞬间消通知，服务端 `/api/ai/decide` 广播 `decided` 遥控电脑后同步删除记录并广播 `deleted` 零堆积）；电脑端手动点掉确认框后，PC 侧自动调 `/api/ai/delete` 按 `dedupe_key` 撤回手机通知。
- **⚡ PC 端 5 合 1 纯原生 Win32 C 守护进程（`pc-tools/ai-agent-hub.c`，476 行）**：
  - 将原 5 个分散的 AI PowerShell 脚本（1,254 行 / 双进程 162.56 MB 私有内存 / 2s 全目录轮询）彻底合并为单个零依赖 Win32 C 源码并清理旧脚本：**代码削减 62%**、**私有常驻内存降至 `2.53 MB`（压降 63.7×）**、`ReadDirectoryChangesW` 事件驱动触发延迟降至 **`11 ms`（提速 >130×）**、`-mwindows` 原生零黑框、`--install` 免提权注册表自启，并内置原生 COM `IUIAutomation` 倒序点击底部确认按钮。
  - **DeepSeek 独立白盒安全加固**：针对 `ai-agent-hub.c` 补齐 HTTP 头 CRLF 控制字符拦截、`Antigravity.exe` 受信任安装路径白名单、`FILE_NOTIFY_INFORMATION` 缓冲区边界校验及 UTF-8 续字节/代理对防护；同步为 `mount-nas.ps1` 补齐 UTF-8 BOM 兼容全版本 PowerShell。

### English Summary
- **Top-Tier Apple iOS 26 AGSL Liquid Glass Engine**: Added native Android 13+ AGSL `RuntimeShader` (`AppleLiquidGlassShader.kt`) with rounded-rect SDF Fresnel depth, inner rim shadow, interactive gesture-tracking specular highlights, and subtle 0.6px chromatic dispersion at 120Hz zero-GC draw; aligned concentric corner radii across all buttons/cards/dock to Redmi K80 Ultra's 48dp physical screen radius (`DESIGN.md`) while stripping emoji/neon slop; OPPO StandBy clock defaults to ivory white `#F5F5F7` with borderless single-line world clocks and silenced AI overlay.
- **Coolapk-Style Swipeable Dock, Relaxed iOS Spring & Native Predictive Back**: Upgraded main navigation to `HorizontalPager` with draggable/flingable `LiquidGlassDock`, relaxed `iosBouncySpring(195f, 0.76f)` across navigation and all 5 file previewers, and Android `PredictiveBackHandler` (`enableOnBackInvokedCallback="true"`).
- **Single-Slot Burn-on-Action K80U Push & Remote PC Approval**: Added `AiPushService` (Wi-Fi/5G auto-reconnect, fixed `ALERT_NOTIF_ID = 20001` anti-stacking, full `BigTextStyle` + in-app full-text reader dialog, notification bar Approve/Deny/Done actions, and server burn-on-decide + PC manual-approval auto-revoke).
- **5-in-1 Native Win32 C PC Daemon (`pc-tools/ai-agent-hub.c`, 476 LOC)**: Replaced 5 PowerShell scripts (1,254 LOC, 162.56 MB private RAM, 2s polling) with a single zero-dependency Win32 C binary (`ReadDirectoryChangesW` + `WinHTTP` + COM `IUIAutomation`): **62% less code**, **2.53 MB private RAM (63.7× reduction)**, **11 ms latency (>130× faster)**, windowless `-mwindows`, hardened via DeepSeek white-box audit (CRLF, trusted path whitelist, buffer bounds, UTF-8 validation).

---

## [v2.9.0] - 2026-12-13 — iOS 26 Liquid Glass 全端重塑 · 四大 AI 助手实时监控中心 · 原生 Q 版多态桌宠 · BLE 秒连与 Root 电池瞬切 · 全栈四门禁安全加固

### 中文更新说明
- **🍎 iOS 26 Liquid Glass × Apple StandBy × `emil-design-eng` 全端视觉与动效重塑**：
  - **Hub 桌面翻页时钟一体化重塑**：顶栏全面升级为 `36dp` 等高 iOS 26 Liquid Glass 胶囊控制栏（设置 / 世界 / 中枢 + AI 灵动岛 + 电量胶囊）并紧贴双巨无霸 3D 翻页卡正上方；双翻页卡采用 `fontFeatureSettings = "tnum"` 等宽数字、`CubicBezierEasing(0.23f, 1f, 0.32f, 1f)` `260ms` 快出缓停 3D 翻页与 `1dp` 精致中缝；时钟设置页全面重构为 `IosGroupedSection` + `IosHairlineDivider` + `IosSwitch` 苹果分组表单。
  - **全端 iOS 26 双主题（深色 / 浅色，默认深色）**：客户端与 Hub 同步引入 `IOS26_LIQUID_DARK` / `IOS26_LIQUID_LIGHT` 语义色板、浮动玻璃底栏与 `iosPressScale(0.96f)` 即时弹簧按压反馈；文件列表保留高辨识度原版文件/目录图标。
- **🤖 四大 AI 助手实时任务与审批监控中心（Codex / Antigravity / Claude Code / dsh）**：
  - **Rust 服务端事件中心（`ai_events.rs` + `/api/ai/*`）**：新增 5 个 Header-only 鉴权接口（`POST /api/ai/notify` `16KB` 限流、`GET /api/ai/events` SSE 实时推送带 `15s` 保活与 `8` 路并发信号量、`GET /api/ai/list`、`POST /api/ai/ack`、`POST /api/ai/delete`），内置 `50` 条环形缓冲与 `3s` 防抖去重。
  - **PC 端混合采集套件（`pc-tools/`）**：新增 `ai-notify.ps1`、`ai-watcher.ps1` 与幂等安装器 `install-ai-hooks.ps1`（自动备份原配置，一键接入 Claude Code 钩子与后台监控 Antigravity / dsh）。
  - **Hub 时钟 5s 顶对齐大弹窗 + 灵动岛 + K80U 同步卡片**：AI 完成任务或发起审批请求时，时钟顶部齐平控制栏弹出 `5s` 毛玻璃倒计时卡片（支持夜间 `23:00–07:00` 静音），到点自动优雅收回电量左侧灵动岛胶囊——点击展开居中通知中心一键「已处理」，右滑即可弹性删除；Client 端首页同步展示「AI 助手动态」分组卡片（局域网 / 5G 均可用）。
- **✨ 原生 Compose Q 版多态桌宠引擎（`HubChibiPetStage.kt`）**：
  - 全新硬件加速 Q 版桌宠组件（0 WebGL 显存开销，彻底远离高温停充线），支持 **6 套动作状态机**（待机呼吸 / 点击挥手 / 开心笑 / 歪头眨眼 / 30min 捧杯提醒喝水 / 收到 AI 通知星星眼欢呼联动），支持多套本地自定义 Q 版皮肤包一键切换（强制白名单 + `canonicalPath` 防路径穿越），并完整保留 `.vrm / .glb` 3D 模型模式随时切换。
- **⚡ BLE 蓝牙灯光秒连 & Root 电池策略瞬时生效**：
  - **BLE GATT 超时根治**：优化 `BleLedBridge.kt`（`reason=62` / `status=133` 快速重试 + `SCAN_MODE_LOW_LATENCY` 预热 + `CONNECTION_PRIORITY_HIGH` + 5 分钟热连接保活），实测冷连降至 **`269–302ms`**、热复用 **`2–5ms`**。
  - **Root 电池守护瞬切修复**：策略文件迁至 `/data/local/tmp/my_au_nas/oppo_battery_policy.json` 原子替换并向守护进程发送 `SIGUSR1` 立即唤醒（`~100ms` 生效，告别 60s 回弹）；守护脚本移除 `awk` 改用纯 POSIX 整数温度算术并回收旧 `sleep` 子进程。
- **🛡️ 11+3+4 项全栈安全红队与双模型（DeepSeek + Gemini）交叉审计加固**：
  - 补齐 LAN `:5245/nas/*` 强制 Header 鉴权、7 个 NAS 接口与 `/dav/` + `File-Path` 隐私目录归一化拦截、公网 Body-SHA256 HMAC Fail-Closed 独立密钥（禁止回退复用 Token）、`:5248` 本机 BLE 桥令牌与有界线程池、取消 `BleBridgeService` 导出、全仓移除 URL `?token=`、`HubChibiPetStage` 皮肤路径白名单与 `battery-guard.sh` 防 symlink 劫持。

### English Summary
- **iOS 26 Liquid Glass × Apple StandBy × `emil-design-eng` Redesign**: Unified 36dp Liquid Glass control bar right above dual 3D StandBy flip cards (`tnum` tabular digits, `260ms` custom ease-out `CubicBezierEasing(0.23, 1, 0.32, 1)`), Apple-style inset grouped settings dialogs, dark/light iOS 26 themes across Hub and Client, and spring `iosPressScale` micro-interactions.
- **Real-Time AI Assistant Monitor (Codex / Antigravity / Claude Code / dsh)**: Rust SSE event hub (`/api/ai/*`, header-auth only, 16KB limit, 8-slot SSE semaphore, 50-event ring buffer), Windows PC hook/watcher toolkit (`pc-tools/install-ai-hooks.ps1`), 5s top-aligned alert modal → Dynamic Island pill (tap to expand centered sheet, swipe right to delete), plus synced Client dashboard card.
- **Native Compose Chibi Desk Pet Engine**: Hardware-accelerated 6-state interactive desk pet (idle, wave, smile, tilt, 30m water reminder, AI alert reaction) with local multi-skin switching and full `.vrm/.glb` 3D fallback.
- **BLE GATT Fast-Connect & Instant Root Battery Policy Sync**: Cold BLE connect reduced to `269–302ms` (hot reuse `2–5ms`); Root battery guard reloads in `~100ms` via `SIGUSR1` with symlink protection.
- **Dual-Model (DeepSeek + Gemini) Security Hardening**: Enforced LAN `/nas/*` auth, Vault isolation across 7 endpoints + WebDAV/`File-Path`, Fail-Closed Body-SHA256 HMAC, non-exported `BleBridgeService` with `:5248` auth token, skin canonical-path whitelist, and symlink-safe root scripts.

---

## [v2.8.0] - 2026-12-10 — 企业级零 Tailscale IPv6 TLS 1.3 直连 · 100× 秒开全屏在线 Office · Hub 桌面翻页时钟 & 3D 桌宠 · 21 项安全红队加固

### 中文更新说明
- **🛡️ 企业级零 Tailscale IPv6 TLS 1.3 直连架构（告别 VPN 掉线）**：
  - **单端口公网安全网关（`[::]:29443`）**：纯 Rust 中枢内置 `axum-server` (`rustls` TLS 1.3 + HTTP/2) 与 ECDSA P-256 自签名证书自动生成（`chmod 600`），流式反代 `/nas/*` 至本地 `127.0.0.1:5244` OpenList；客户端 `SharedHttpPool` 升级 `X509ExtendedTrustManager` 强制严格 SHA-256 证书指纹钉扎（不匹配直接拒连，零回退系统 CA）。
  - **内置 120s IPv6 DDNS 自动同步（`ddns.rs`）**：自动读取 `/proc/net/if_inet6` 稳定公网 IPv6，原生支持 Dynv6 / Cloudflare / 自定义 Webhook，错误日志自动脱敏。
  - **全栈 21 项红队对抗 + 双模型交叉安全加固**：
    - `nas-watchdog.sh` 升级严格白名单内核防火墙 `NAS_V6_GUARD`（公网仅放行 `29443`，封死 `:53 / :3000 / :5244 / :5245` 等全部其他入站）；
    - Fail-Closed 强 Token 校验（空 Token 拒绝，公网禁用 URL `?token=`）+ HMAC-SHA256 签名覆盖 `path_and_query` + `±60s` 时间戳与 Nonce 防重放 + IPv6 `/64` 前缀聚合封禁 + 隐身 `404` + 128 全局并发闸门防 Slowloris；
    - 隐私文件夹密码升级 PBKDF2-HMAC-SHA256（100,000 轮）+ `/dev/urandom` 真随机盐 + 5 次锁定 5 分钟，并在服务端拦截 `/nas/d/`、`/nas/p/`、`/nas/api/fs/*`（含 `.` / `..` 与双重编码归一化校验）及 `/api/nas/thumb|search`；
    - 离线下载增加真实 DNS 解析 IP 级 SSRF 防护（拦截回环/内网/IPv4-mapped/十进制 IP）与 `--` 防参数注入；解压增加 `.tar` 绝对路径与符号链接拦截及 20,000 条目防 Zip 炸弹上限；
    - Android 客户端关闭 `allowBackup`，敏感凭据（Token / HMAC / 网盘密码）升级 **Android Keystore AES-256-GCM** 硬件级加密存储，并按信任主机白名单严格限定凭据头注入。
- **📘 100× 秒开全屏在线 Office 办公套件（阅读 + 编辑 + 回传 NAS）**：
  - 全新纯 Kotlin HTTP 206 Range 远程 ZIP 读取引擎（`OfficeDocumentCodec.kt`），百兆 `.docx / .xlsx / .pptx` 仅拉取 `<80 KB` 关键 XML 即可 `<100ms` 秒开；`.txt / .csv` 分段流式秒开；百兆 `.pdf` 采用 4 线程 Range 分片加载并实时展示进度，内置 16MB 单条目防 Zip 炸弹与 XML 禁用 DOCTYPE/XXE 防护。
  - 全新全屏高对比度阅读器（默认纸白护眼底色 / 一键切换暗黑模式）、紧凑底部黑色工具栏防状态栏遮挡、双指画面缩放（1.0x–4.0x 固定字号不重排）、在线编辑并覆盖保存回 NAS。
- **🎬 纯 5G 5 维极速视频 Seek 引擎（`MediaPlaybackService`）**：
  - 音视频流式播放接入 `SharedOkHttpDataSource`（继承 TLS 1.3 证书钉扎 + HMAC 签名 + 全局 `Authorization` 自动注入 + `call.cancel()` 换进度即时断流防打满上行）；
  - 启用 `SeekParameters.CLOSEST_SYNC` 秒跳关键帧、`200ms / 300ms` 极速起播缓冲、`10s` 后向内存零网回跳、以及 `128 MB` 本地 LRU `SimpleCache` 磁盘分片缓存，彻底解决纯 5G 拖动进度条卡顿。
- **🕰️ Hub 服务端智能桌面翻页时钟 + 60fps 3D 半身桌宠**：
  - 新增桌面全屏翻页时钟（时分秒、日期、电量、自定义背景图、字重/缩放调节、多城市世界时间、30 分钟喝水提醒、OLED 防烧屏位移、环境光自适应亮度与 `38.5°C` 温控降频保护）；
  - 左下角内嵌 Three.js 3D 半身可交互桌宠并支持用户导入自定义 `.vrm / .glb` 模型；完成全部 15 项 P0/P1/P2 审计修复（GPU 显存 `dispose` 释放、`onRenderProcessGone` 崩溃兜底降级纯时钟、严格 WebView CSP 防外联、返回键安全回到中枢等）。

### English Summary
- **Zero-Tailscale Enterprise IPv6 TLS 1.3 Direct Architecture**: Added single-port dual-stack TLS 1.3 + HTTP/2 gateway (`[::]:29443`) with auto-generated ECDSA P-256 certs, strict SHA-256 cert pinning (`X509ExtendedTrustManager` with zero CA fallback), built-in 120s IPv6 DDNS (`ddns.rs`), kernel whitelist `ip6tables` (`NAS_V6_GUARD`), Fail-Closed Token + HMAC-SHA256 (covering `path_and_query`) + IPv6 `/64` ban + 128 concurrency cap, PBKDF2-HMAC-SHA256 (100k) server-enforced vault sessions with path-traversal normalization, DNS-resolved SSRF & `--` arg-injection guards, and Android Keystore AES-256-GCM credential encryption (`allowBackup="false"`).
- **100× Instant Fullscreen Online Office Suite**: Pure-Kotlin HTTP 206 Range remote ZIP reader opens 100 MB+ `.docx/.xlsx/.pptx` in `<100ms` with paper-white/dark high-contrast UI, pinch canvas zoom, Zip-bomb/XXE defenses, and inline editing saved directly back to NAS.
- **5-Layer Pure-5G Fast Video Seek Engine**: Migrated ExoPlayer to `SharedOkHttpDataSource` (TLS pinning + HMAC + instant `call.cancel()`), `SeekParameters.CLOSEST_SYNC`, `200ms/300ms` fast playback buffers, 10s back-buffer, and 128 MB LRU `SimpleCache`.
- **Hub Smart Flip Clock & 3D Interactive Desk Pet**: Fullscreen OLED-safe flip clock with world clocks, adaptive brightness, thermal guard (`38.5°C`), custom `.vrm/.glb` 3D pet support, WebGL GPU disposal, `onRenderProcessGone` crash fallback, and strict WebView CSP.

---

## [v2.7.0] - 2026-12-08 — 户外网盘极速引擎 · 4 线程分片下载 · 双指放大 <16ms 瞬切高清 · 全安卓一键脚本

### 中文更新说明
- **⚡ 户外网盘交互提速 15～20 倍（彻底拆除串行瀑布流）**：
  - **并发竞速 + 会话缓存选路（`SmartEndpointResolver`）**：告别户外每次切目录白等 `800ms` 局域网超时；引入 `45s` 端点缓存（缓存命中 `0ms`）与 `350ms` Happy Eyeballs 并发探测，连接失败自动失效重探。
  - **60 目录 SWR 0ms 秒开（`OpenListClient` + `FilesScreen`）**：切进子目录、返回上级、切 Tab 立即 `0ms` 渲染内存缓存，后台静默复用长连接刷新；隐私目录列表同步移至 30s 缓存 + 后台并发，不再阻塞主路径。
  - **0 RTT 直链播放列表**：修复多视频/音频目录逐个串行请求 `/api/fs/get` 的卡顿，直接利用 `item.sign` 本地 `0ms` 拼完播放列表瞬间起播；户外 Tailscale 路由下九宫格缩略图自动切换 `220px` 轻量档并跳过后台全目录预热。
- **🚀 大文件 4 线程 HTTP Range 并发分片下载（`TransferService`）**：
  - 对 `≥ 4 MB` 且支持 `HTTP 206 Partial Content` 的文件自动启用 **4 线程并发分片下载**，通过 `FileChannel` 按偏移直写 `MediaStore`（零双倍磁盘空间、总临时缓冲仅 `256 KB`），局域网 20 MB 实测从 `8.54 MB/s` 提速至 **`13.59 MB/s`（+59.1%）**，户外 5G 跑满家庭宽带上行极限；小文件或不支持 Range 自动回退单线程。
- **🔍 双指放大 `<16ms` 瞬切无损高清（零新增依赖、不涨常驻内存）**：
  - 照片预览停留在当前页 `220ms` 后后台静默预解码“仅当前这一张”高清原图（`2880px / RGB_565`，强制 `CachePolicy.DISABLED` 不入全局常驻缓存），双指放大（`>1.18x`）或双击放大单帧 `<16ms` 无缝瞬切并在顶部实时展示瞬切毫秒，切页/关闭立即释放；PDF 双指放大（`>1.35x`）自动切换 `2200px` 高清重绘并在离开页面时主动 `recycle()`。
- **🪶 全 App 内存与代码深度瘦身**：
  - 新增 `SharedHttpPool` 全局唯一连接池与线程池，收编原分散在 7 处的独立 `OkHttpClient`；Coil 内存上限砍半（`12% → 6%`，磁盘 `160MB → 64MB`），ExoPlayer 缓冲上限砍半（`24MB → 12MB`，起播缓冲 `1500ms → 900ms`）；客户端 APK 稳定维持 **`5.33 MB`**，真机静默常驻 PSS 仅 **`62–67 MB`**。
  - 清理 `HomeHubClient.kt` 中 500+ 行零调用历史死代码并重构公共 JSON 引擎（单文件从 `1,531` 行精简至 `462` 行，`-69.8%`）；OPPO 服务端 `openlist` 内存限流收紧至 `GOGC=30 GOMEMLIMIT=24MiB`。
- **📱 全品牌主流安卓通用一键自动配置脚本 & 小白教程**：
  - 新增 `server/auto-setup-android.sh`（适配小米/HyperOS、OPPO/一加/ColorOS、vivo/OriginOS、华为/荣耀、三星 One UI 与原生 Android），内置清华 TUNA + 4 路国内 GitHub 镜像自动故障转移、自动识别 CPU 架构与 Root/免 Root 状态、Android 12+ 幽灵进程处理与全端口健康自检。
  - 新增零基础保姆级部署教程 `docs/DEPLOY_GUIDE.md`；修复旧版 `wol.py` 无冒号 12 位 MAC 兼容及 `STAGE:WOL_ERROR` 客户端错误提示。

### English Summary
- **15–20x Faster Outdoor NAS Browsing**: Upgraded `SmartEndpointResolver` with 45s endpoint caching (0 ms hit) + 350 ms Happy-Eyeballs concurrent probing; added 60-dir SWR memory cache for instant 0 ms folder navigation; moved private-folder sync off the critical path; switched media playlists and previews to 0-RTT local `item.sign` direct URLs; added adaptive `220px` thumbnails on Tailscale routes.
- **4-Thread HTTP Range Chunked Downloads**: `TransferService` now splits `≥4 MB` HTTP 206 files into 4 concurrent streams writing directly to `MediaStore` via `FileChannel` (256 KB total temp buffer, +59.1% measured LAN throughput from `8.54` to `13.59 MB/s`), with automatic single-stream fallback.
- **<16 ms Pinch-to-Zoom HD Switch (Zero Persistent RAM Growth)**: Silently pre-decodes only the current photo (`2880px / RGB_565`, `CachePolicy.DISABLED`) after 220 ms dwell for single-frame `<16 ms` HD switch on pinch/double-tap zoom, immediately releasing on page change/dismiss; PDF zoom (`>1.35x`) re-renders at `2200px` and recycles bitmaps on exit.
- **Memory & Codebase Slimming**: Unified 7 separate `OkHttpClient` instances into `SharedHttpPool`, halved Coil (`12%→6%`) and ExoPlayer (`24MB→12MB`) memory caps, pruned 1,069 lines of dead/boilerplate code in `HomeHubClient.kt`, and tightened OpenList `GOMEMLIMIT=24MiB`.
- **Universal Android Auto-Setup Script & CN-Mirror Beginner Guide**: Added `server/auto-setup-android.sh` (Xiaomi/OPPO/OnePlus/vivo/Huawei/Honor/Samsung/AOSP, Root/No-Root auto-detect, multi-mirror fallback, Android 12+ phantom-process handling), `docs/DEPLOY_GUIDE.md`, and WoL 12-hex MAC fallback / error notification fixes.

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
