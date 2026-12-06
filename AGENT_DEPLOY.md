# 使用你自己的 AI Agent 协助部署 my_au_nas（Agent-Assisted Deployment Guide）

> **核心理念**：本项目完全开放并鼓励你直接使用自己的本地编程/终端 AI Agent（如 **Antigravity、Claude Code、Cursor、Codex、Windsurf、Cline** 等），通过 **ADB / SSH / Termux** 全自动替你完成旧手机服务端部署、双端 APK 编译安装、局域网去广告验证与故障自愈。

---

## 一、快速上手：把下面这段提示词直接发给你的 AI Agent

将你的闲置安卓手机（开启 USB 调试并安装 Termux）连接电脑，然后直接把下面这段指令发给你的 Agent：

```text
请帮我部署开源项目 https://github.com/luojiayiainioooo/my_au_nas（先阅读仓库内的 README.md 和 AGENT_DEPLOY.md）：

1. 检查我的闲置安卓手机 ADB 连接，在 Termux 中部署 v2.4.1 纯静态 Rust 中枢（:5245）+ OpenList（:5244）+ 看门狗自愈守护（下载优先用国内镜像源，零常驻 Python）；
2. 如果这台闲置手机已 Root，帮我部署 AdGuard Home（:53 / :3000，注意注入 SSL_CERT_FILE=/data/data/com.termux/files/usr/etc/tls/cert.pem 与 GOGC=40 GOMEMLIMIT=64MiB）以及可选的 45%–60% 电池停充守护；
3. 从 GitHub Releases 下载（或帮我本地编译）双端 APK：
   - 闲置服务器手机安装 my_au_nas-hub（独立无 UI :ble 进程，支持绑定我自己的蓝牙灯带）
   - 我的主力手机/平板安装 my_au_nas-client，并用一次性 preconfig.json 帮我自动配好连接（导入后立即销毁临时文件）；
4. 全程不要在仓库或日志里硬编码或泄露我的私人 IP、MAC、密码或 Token，每完成一步给我实测验收结果。
```

---

## 二、给 AI Agent 的标准执行规范（Agent Runbook）

如果你是正在替用户部署 `my_au_nas` 的 AI Agent，请遵循以下最佳实践以避开 Android / Termux / 局域网常见坑位：

### 1. 服务端部署要点（闲置安卓手机）
- **文件存储与数据库分层**：
  - 媒体与用户大文件放共享存储 `/storage/emulated/0/NAS/`；
  - OpenList、AdGuard Home、缩略图缓存等 SQLite/高频小文件放 Termux 内部 ext4/f2fs（`~/nas-service/`），避免 Android FUSE 引发 `database is locked`。
- **Android 运行 Go 静态程序（AdGuard Home / OpenList）两大必做项**：
  1. 必须注入 `export SSL_CERT_FILE=/data/data/com.termux/files/usr/etc/tls/cert.pem`，否则 Go 在 Android 上找不到 `/etc/ssl/certs/ca-certificates.crt`，导致 HTTPS 规则列表与 DoH 上游报 `x509: certificate signed by unknown authority`；
  2. 建议注入 `GOGC=40 GOMEMLIMIT=64MiB`（AdGuard Home）与 `GOGC=40 GOMEMLIMIT=40MiB`（OpenList）压低常驻峰值内存。
- **纯静态 Rust 中枢交叉编译（如需从源码编）**：
  - 目标：`aarch64-unknown-linux-musl`；
  - 源码位置：`server/hub-rs/`；
  - 产物部署到 `~/nas-service/grammer-hub-server`，由 `server/termux/nas-watchdog.sh` 守护，验证 `GET http://127.0.0.1:5245/api/ping` 返回 `{"engine":"rust_static_aarch64","ok":true}`。

### 2. 双端 Android App 安装与零手输预配
- **Hub 服务端 (`io.github.auconputer.hub`)**：
  - 装在闲置安卓主机上；其 BLE 蓝牙桥运行于独立无 UI 进程 `android:process=":ble"`（实测 ~7.7 MB PSS），可通过 `am start-foreground-service -n io.github.auconputer.hub/io.github.auconputer.app.service.BleBridgeService` 静默拉起而不启动 UI；
  - 引导用户在 Hub 界面扫描并绑定**用户自己的 BLE 蓝牙灯带**（绝不硬编码任何 MAC）。
- **Client 客户端 (`io.github.auconputer.app`)**：
  - 装在主力手机/平板上；
  - 若需免手输预配，可在本地临时构造符合 `ServerConfig.fromJsonString` 格式的 JSON，通过 `adb push` 推至 `/sdcard/Android/data/io.github.auconputer.app/files/preconfig.json` 后立即拉起 `MainActivity`，App 会自动导入 DataStore 并自我删除该文件；同时立即删除本机临时文件。
- **与 Clash / Mihomo 等第三方 VPN 共存**：
  - 客户端 `TailscaleAutoManager` 仅识别持有 `100.64.0.0/10` 隧道地址的 Tailscale VPN，检测到第三方 VPN 时自动避让、严禁发送 `CONNECT_VPN` / `DISCONNECT_VPN` 广播。

### 3. 全屋免广告验收与 IPv6 避坑
- 部署完 AdGuard Home 后，务必实测 `nslookup doubleclick.net <服务器LAN_IP>` 返回 `0.0.0.0` 且 `curl http://<服务器LAN_IP>:3000/control/filtering/status` 的 `rules_count > 0`。
- 若用户家庭宽带开启 IPv6 且光猫广播了 `fe80::1` IPv6 DNS，设备可能会走 IPv6 绕过 AdGuard：
  - 优先引导在路由器/光猫关闭 IPv6 DNS 分配（或改为服务器本地 IPv6）；
  - 若主力手机已 Root（KernelSU / Magisk），可在 `/data/adb/service.d/` 持久化 `ip6tables -A OUTPUT -d fe80::1/128 -o wlan0 -p udp/tcp --dport 53 -j REJECT --reject-with icmp6-port-unreachable`，让系统 0ms 瞬切局域网 AdGuard。

### 4. 安全与脱敏红线
- 严禁将用户的真实局域网 IP、Tailscale IP、MAC 地址、Token、密码或 SSH 私钥写入任何受 Git 跟踪的文件或提交记录中。
- 涉及刷机、系统只读分区修改、批量删文件或重启路由器等不可逆操作前，必须先停下来向用户确认。
