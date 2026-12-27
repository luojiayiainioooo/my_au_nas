# my_au_nas

<div align="center">

<img src="assets/screenshots/preview_showcase.png" width="720" alt="my_au_nas 预览"/>

**在 Android 上跑一个自己的私人 NAS —— 5G 直连，零 Tailscale，全程 TLS 1.3。**

[![Release](https://img.shields.io/badge/release-v6.0.0-2f81f7?style=flat-square)](https://github.com/luojiayiainioooo/my_au_nas/releases)
[![Bilibili](https://img.shields.io/badge/Bilibili-v4.1.0%20演示视频-fb7299?style=flat-square&logo=bilibili&logoColor=white)](https://www.bilibili.com/video/BV1vUmfzhENU/)
[![Platform](https://img.shields.io/badge/Android-12--17%20(API%2031--37)-3ddc84?style=flat-square)](https://github.com/luojiayiainioooo/my_au_nas)
[![Rust Hub](https://img.shields.io/badge/hub-Rust%20%2B%20TLS%201.3-dea584?style=flat-square)](server/hub-rs/)
[![License](https://img.shields.io/badge/License-GPL--3.0-6366f1?style=flat-square)](LICENSE)

[**🚀 3 分钟傻瓜部署教程（免 Termux）**](./docs/EASY-DEPLOY.md) · [🎬 B站演示视频](https://www.bilibili.com/video/BV1vUmfzhENU/) · [进阶部署指南](./docs/DEPLOY_GUIDE.md) · [更新日志](./CHANGELOG.md)

[安全审查](./docs/SECURITY-REVIEW.md) · [权限与隐私](./docs/PERMISSIONS.md) · [双端架构](./docs/ARCHITECTURE.md)

**零遥测**：不向开发者上报使用统计、崩溃日志或私人文件。安装更新、DDNS 与主动启用的联网功能会访问对应服务。

</div>

---

## 演示视频（Bilibili）

<div align="center">

[![点击观看 my_au_nas v4.1.0 演示视频](assets/screenshots/bilibili_v41_cover.jpg)](https://www.bilibili.com/video/BV1vUmfzhENU/)

**▶ [前往 Bilibili 观看完整 30 秒宣传片（BV1vUmfzhENU）](https://www.bilibili.com/video/BV1vUmfzhENU/)**

</div>

---

## 简介

`my_au_nas` 是一套以 Android 手机为宿主的轻量私人 NAS 方案：手机端跑 Hub 与 Client，公网侧用一个纯静态 Rust 中枢承担 TLS 1.3 + HTTP/2 网关与自动 DDNS。**95% 功能免 Root**，全品牌 ROM 通用，主打 **5G 零 Tailscale IPv6 直连**、全能学习办公与影音内置阅读体验、企业级安全加固与跨设备阅读同步。

### v4.1.0 实测版本数据

| 组件 | 包名 / 位置 | 实测体积 | 本版关键增量 |
| --- | --- | --- | --- |
| Client APK | `io.github.auconputer.app` | **`14.08 MB`** | 学习资料配对视图 · 文件标签与 7 色目录标色 · 网盘治理中心（回收站 7/30/90 天预览清理、版本库空间统计、只读空间分析、7/30/90 天健康趋势折线图）· 全能学习办公与影音一体 |
| Hub APK | `io.github.auconputer.hub` | **`3.68 MB`** | Apple StandBy 纯净象牙白时钟 & 单行无边框世界时钟 · 默认静默纯中转 · 原生 6 态 Q 版桌宠 · BLE 300ms 秒连 |
| Rust 中枢 | `server/hub-rs/` | 纯静态二进制 | 只读空间分析（`space_analyzer.rs`）· 90 天健康趋势与缺口提醒（`health_history.rs`）· 全文检索 · 历史版本去重 · 跨设备阅读同步与回收站治理 |
| PC 离线 & 备份 | `tools/nas_offline_sync_win.py` / `nas_backup_d_drive.py` | 纯 Python 标准库 | Windows D 盘学习资料单向离线保留（保护本地修改绝不覆盖）· D 盘单向增量备份与 SHA-256 校验恢复 |
| PC 原生守护 | `pc-tools/ai-agent-hub.c` | **476 行 / 118 KB** | 5 合 1 纯 Win32 C（`ReadDirectoryChangesW` + `WinHTTP` + COM `IUIAutomation`）· 常驻私有内存 **`2.53 MB`** · 触发 **`11 ms`** |

> 体积以 `v4.1.0` Release 安装包为准；中枢与 PC 守护均为零外部运行时依赖的原生编译产物。

---

## 核心亮点：v2.8.0 企业级零 Tailscale IPv6 直连 + 21 项安全加固

**告别国产 ROM 杀 VPN / Tailscale 掉 `tun0` 的老问题。** 客户端不再依赖任何隧道内核态，改用手机原生 IPv6 直接打穿 NAT 与本机公网栈 —— 纯 5G 跨网直连实测 **`39–45 ms`**、零丢包、断网重连自愈。

### 七层企业级防护链

| 层级 | 措施 |
| --- | --- |
| L1 · 传输 | 单端口 `29443` TLS 1.3 + HTTP/2，禁用降级协议 |
| L2 · 身份 | ECDSA P-256 严格 SHA-256 证书钉扎，**零 CA 回退** |
| L3 · 鉴权 | Fail-Closed 强 Token（禁 URL `?token=` 泄漏） |
| L4 · 防重放 | HMAC-SHA256 含 Query 签名校验，带时间窗 |
| L5 · 网络 | IPv6 `/64` 前缀封禁 + 隐身 `404` 响应 |
| L6 · 抗压 | 128 并发连接上限，防 Slowloris 慢速攻击 |
| L7 · 系统 | 白名单内核 `ip6tables`（`NAS_V6_GUARD`）· PBKDF2-HMAC-SHA256 (100k) 服务端隐私锁 · DNS 解析级 SSRF / ZipBomb 防护 · 客户端 Android Keystore AES-256-GCM + `allowBackup="false"` |

以上是 **21 项加固** 的设计概览。Root 防火墙需要显式启用，部署后请按[安全审查](./docs/SECURITY-REVIEW.md)核对实际监听和配置。

---

## 免 Root vs Root 权限说明

**95% 核心功能完全免 Root**，开机即用，无需刷机、无需 Magisk、无需 Xposed：

- ✅ 纯 5G 零 Tailscale IPv6 TLS 1.3 直连
- ✅ Dynv6 自动 DDNS（120s 心跳）
- ✅ 100× 秒开在线 Office（HTTP 206 Range 远程 ZIP）
- ✅ 5G 5 维极速视频 Seek 引擎
- ✅ Hub 桌面翻页时钟 & 60fps 3D 桌宠
- ✅ 远程开机（Wake-on-LAN）
- ✅ 蓝牙控灯、设备管理、文件浏览

以下为**可选 Root 增强**，不装也不影响主体体验：

- ⚠️ `AdGuardHome` 系统级 `:53` DNS 接管
- ⚠️ `45%–60%` 硬件停充守护（仅操作普通充电开关，保留内核温控）
- ⚠️ 内核 `ip6tables` 白名单（`NAS_V6_GUARD`，全局防火墙强制）

---

## 核心特性

<details open>
<summary><b>📄 100× 秒开全屏在线 Office 办公套件</b></summary>

- HTTP `206 Range` 远程 ZIP 直读，百兆 Word / Excel / PPT **`<100ms`** 打开
- 纸白 / 暗黑双主题，双指画面缩放，全屏沉浸
- 在线编辑直接回传覆盖原文件，无需下载再上传
- 服务端流式解压 + 客户端按需拉取，弱网下依旧秒开

</details>

<details open>
<summary><b>🎬 纯 5G 5 维极速视频 Seek 引擎</b></summary>

- `CLOSEST_SYNC` 就近关键帧定位，避免误跳
- `200ms / 300ms` 双档起播策略，滑动进度条无卡顿
- `10s` 后向零网回跳，弱网下不卡死
- `128MB SimpleCache` LRU 磁盘缓存，重复片段零拉流
- 5 个维度（关键帧 / 起播 / 回跳 / 缓存 / 预取）综合调度

</details>

<details open>
<summary><b>🖥️ Hub 智能桌面翻页时钟 + 60fps 3D 桌宠</b></summary>

- 秒级翻页动画，OLED 防烧屏（像素位移）已内置
- 60fps Three.js 3D 桌宠，支持导入 `.vrm / .glb` 自定义模型
- 环境光亮度自适应，夜间自动柔和
- `38.5°C` 温控阈值，触达即降频保护硬件

</details>

<details>
<summary><b>⚡ 其他核心能力（点击展开）</b></summary>

- **远程开机**：局域网 WoL 一键唤醒，配合 DDNS 可在公网触发
- **蓝牙控灯**：BLE 智能灯带 / 灯具接入 Hub 控制
- **Hub / Client 双端**：Hub 做服务、Client 做桌面壳，包名分离互不干扰
- **独立 `:ble` 进程**：蓝牙栈崩溃隔离，不影响主服务
- **严格 WebView CSP**：内嵌页面仅加载本地资源，杜绝注入

</details>

---

## 快速开始

### Termux 兼容模式（aarch64，免 Root）

在 Termux 中进入已审阅的仓库根目录，选择一个入口运行。使用内置引擎时无需再运行安装脚本。

```bash
bash server/install-noroot.sh
# 或使用完整入口：bash server/auto-setup-android.sh
```

安装器部署服务端程序，不代装 APK。默认保留已有配置与网盘数据；自检失败返回非零。客户端 JSON 默认脱敏，只有在可信终端追加 `--show-secrets` 才显示明文。需要轮换凭据时，先备份配置、停止服务，再显式使用 `--reset`。旧密码未托管时请手动填写。

### 下载安装包

- Hub：`my_au_nas-hub-v4.1.0.apk`
- Client：`my_au_nas-client-v4.1.0.apk`

请在 [Releases](../../releases) 页面按需下载对应版本。

### 保姆级教程

遇到卡点或希望手动精细控制？请跳转完整部署文档：

👉 **[docs/DEPLOY_GUIDE.md](./docs/DEPLOY_GUIDE.md)**

内容涵盖：

- 全品牌 ROM 免 Root 防杀后台配置（小米 / OPPO / vivo / 华为 / 荣耀 / 三星 / 一加…）
- 免费 Dynv6 域名申请与 IPv6 绑定
- 光猫 / 路由器 IPv6 放行与防火墙放通
- **5G + Clash / v2rayNG 梯子分应用绕过避坑**（避免 VPN 劫持 IPv6 出站）

---

## 架构一图流

```
随身手机                             宿主手机（内置引擎或 Termux）
Client APK ── TLS 1.3 :29443 ──▶ Rust 网关 ── 回环 :5244 ──▶ OpenList ──▶ NAS
                                     ▲
                              Hub APK / 看门狗
```

**中枢 `hub-rs` 特性**：纯静态编译、零外部运行时、单端口多协议、内建 DDNS 心跳，自带 `NAS_V6_GUARD` 内核护栏可选项。

---

## 编译

```bash
# 1. 编译 Rust 中枢（静态二进制，无需运行时）
cd server/hub-rs
cargo build --release --target x86_64-unknown-linux-musl

# 2. 编译 Android 端（Hub / Client 各自独立）
cd android/hub    && ./gradlew assembleRelease
cd android/client && ./gradlew assembleRelease
```

产物位置：中枢 → `server/hub-rs/target/.../hub-rs`；APK → 各模块 `build/outputs/apk/release/`。

---

## 安全声明

- 不要提交私人域名、地址、Token、密码或配对 JSON
- 默认开启 TLS 1.3 强加密 + 证书钉扎，不提供 CA 回退路径
- 隐私锁由服务端 PBKDF2-HMAC-SHA256 (100k) 强制校验
- 客户端 `allowBackup="false"`，凭据加密存储于 Android Keystore（AES-256-GCM）

如发现安全问题，请通过仓库 Security 页的私密渠道反馈（如已启用），勿公开传播 PoC。

---

## 许可

[GNU General Public License v3.0 (GPL-3.0)](./LICENSE) © my_au_nas contributors

<div align="center">
<a href="./docs/DEPLOY_GUIDE.md">部署指南</a> · <a href="./AGENT_DEPLOY.md">Agent 部署</a> · <a href="./CHANGELOG.md">更新日志</a>
</div>
