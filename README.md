<p align="center">
  <img src="assets/my_au_nas_icon.png" width="110" height="110" alt="my_au_nas icon" />
</p>

<h1 align="center">my_au_nas</h1>

<p align="center">
  <b>把闲置安卓手机变成 24×7 企业级纯 Rust 家庭微服 · 轻 NAS + 零 Tailscale IPv6 TLS 1.3 直连 + 在线 Office + 桌面翻页时钟 + 蓝牙灯带中枢</b><br/>
  零常驻 Python · 纯静态 `aarch64` Rust 中枢 (~4.5 MB) · 7 层企业级公网安全网关 + 白名单 `ip6tables` · Android 12–17 双端独立架构（`Hub` + `Client`）· 100× 秒开在线 Office · Windows 自动挂载 Z 盘
</p>

<p align="center">
  <a href="https://github.com/luojiayiainioooo/my_au_nas/releases"><img src="https://img.shields.io/github/v/release/luojiayiainioooo/my_au_nas?style=flat-square&color=38bdf8" alt="Release" /></a>
  <img src="https://img.shields.io/badge/Server-Pure%20Static%20Rust-f97316?style=flat-square&logo=rust&logoColor=white" alt="Pure Rust Server" />
  <img src="https://img.shields.io/badge/Android-12--17%20(API%2031--37)-3ddc84?style=flat-square&logo=android&logoColor=white" alt="Android 12-17" />
  <a href="LICENSE"><img src="https://img.shields.io/github/license/luojiayiainioooo/my_au_nas?style=flat-square&color=6366f1" alt="License GPL-3.0" /></a>
</p>

<p align="center">
  <b>简体中文</b> | <a href="./README_EN.md">English</a> | <a href="./docs/DEPLOY_GUIDE.md">📘 零基础保姆部署教程（国内直连）</a> | <a href="./AGENT_DEPLOY.md">🤖 AI Agent 协助部署</a> | <a href="./CHANGELOG.md">更新日志 (CHANGELOG)</a>
</p>

<p align="center">
  <img src="assets/screenshots/preview_showcase.png" width="100%" alt="my_au_nas 液态玻璃界面预览：主控仪表盘、网盘视图、开源自配中心" />
</p>

---

## v2.4.0 重大架构演进：为什么移除语音助手与常驻 Python？

自 `v2.4.0` 起，项目正式确立为**极致轻量、零冗余的 24×7 家庭微服终极架构**，做出了两项核心减法与重构：

### 1. 为什么彻底删除语音助手与 PC 语音引擎？
- **回归高频核心刚需**：闲置手机作为家庭微服，真正每天 24×7 高频使用的是「NAS 网盘、全屋/外出 DNS 去广告、远程唤醒/睡眠电脑、离线视频/磁力下载与蓝牙灯带控制」，语音对话属于重资源、低频附加功能。
- **彻底归零 PC 与手机开销**：移除 `Sherpa-ONNX` / `3D-Speaker` 端侧模型与 `pc-voice-engine/` 后：
  - **Windows PC 彻底回归 0 常驻进程 / 0 内存 / 0 显存**；
  - **Android 安装包体积暴瘦 94%+**：Hub 服务端从 `79.4 MB` 降至 **`2.91 MB`**，Client 客户端从 `56.9 MB` 降至 **`5.16 MB`**；
  - **彻底移除 `RECORD_AUDIO` 与后台麦克风常驻权限**，更省电、也更保护家庭隐私。
- **保留历史版本**：如果你仍需要旧版端侧离线语音识别与 3D-Speaker 声纹锁，可随时在 [Releases (`v2.1.0`)](https://github.com/luojiayiainioooo/my_au_nas/releases/tag/v2.1.0) 获取完整代码与安装包。

### 2. 为什么移除常驻 Python，全面改用纯静态 Rust？
- **2 MB 级极致常驻**：`server/hub-rs/` 编译为单一静态 `aarch64-unknown-linux-musl` 二进制，实测常驻内存仅 **`~2.0 MB` RSS**，旧手机后台 **0 常驻 Python 进程**。
- **纯 Rust 进程内缩略图引擎**：常规照片（JPG / PNG / WebP / GIF）不再反复 fork 外部 `ffmpeg` 进程，直接通过纯 Rust `image` 库毫秒级生成缩略图并带 **150 MB 自动 LRU 磁盘缓存淘汰**（仅视频与 HEIC 兜底走 `ffmpeg`）。
- **原生 Go 微服内存封顶**：为托管的 **AdGuard Home**（`GOGC=40 GOMEMLIMIT=64MiB` + 自动注入 Termux CA 证书）与 **OpenList**（`GOGC=40 GOMEMLIMIT=40MiB`）注入内存软上限，防止 Go 堆翻倍飙高。

---

## 双端独立架构与真机实测表现（`v2.4.0`）

| 发行版 | 包名 | 安装包体积 | 适用设备 | 核心能力与内存实测 |
| :--- | :--- | :--- | :--- | :--- |
| **中枢服务端 (`hub`)** | `io.github.auconputer.hub` | **`2.91 MB`** | 24×7 留家闲置安卓机 | 独立无 UI 蓝牙进程 **`android:process=":ble"`**（实测仅 **`7.7 MB` 真实物理内存 PSS、`0 KB` Graphics**），划掉主界面即释放 Compose 渲染管线；编译期彻底剥离 `coil` 与 `media3`；本机服务健康监控、AdGuard/MQTT 开关、通用 BLE 灯带扫描绑定、可选 Root 45%–60% 动态停充保护 |
| **随身客户端 (`client`)** | `io.github.auconputer.app` | **`5.16 MB`** | 日常随身手机 / 平板 | 完整液态玻璃轻 NAS、Coil **10% 内存缓存限额 + 网格 `RGB_565` 小尺寸解码**、ExoPlayer **24 MB 缓冲上限 + 空闲自动释放**、HyperOS 超级岛后台播放、远程开关电脑、`yt-dlp`+`aria2` 离线下载、户外自动拉起 Tailscale VPN、家庭服务生态快捷入口 |

---

## 权限说明：哪些功能完全免 Root？哪些需要 Root？

> **结论：核心功能（约 90%）完全不需要 Root！** 只有以下 3 处进阶/硬件级能力需要 Root，且均有免 Root 替代方案。

- **完全不需要 Root（零 Root 满血可用）**：
  - OpenList 轻 NAS（`:5244`）+ Windows 挂载 Z 盘
  - 纯静态 Rust 中枢（`:5245`）：纯 Rust 缩略图、全盘搜索、在线解压缩、电脑远程唤醒/睡眠
  - `yt-dlp` + `aria2` 离线视频/直链/磁力下载、Mosquitto MQTT 智能总线（`:1883`）
  - Hub 独立无 UI `:ble` 通用蓝牙灯带控灯（`:5248`）与 `Termux:Boot` 免 Root 开机自启
  - 客户端全部功能（网盘、相册增量备份、超级岛播放、户外自动 Tailscale 且防 Clash 抢 VPN）

| 仅以下 3 处进阶功能需要 Root | 所在设备 | 原因 | 免 Root 替代方案 |
| :--- | :--- | :--- | :--- |
| **1. AdGuard Home 监听 DNS `:53`** | 服务端（闲置机） | Android 禁止普通应用绑定 `<1024` 特权端口 | 改由路由器/电脑跑 AdGuard，或仅用轻 NAS 不开 AdGuard |
| **2. 硬件级 45%–60% 停充守护（`battery-guard.sh`）** | 服务端（闲置机） | 需写入内核 `/sys/class/power_supply/` 电池节点 | 使用系统自带「80% 充电保护」或配定时智能插座 |
| **3. 客户端拦光猫 IPv6 `fe80::1:53`（KernelSU 脚本）** | 客户端（主力机） | 需写入 `ip6tables` 防火墙规则 | 直接在路由器关闭 IPv6 DNS 广播，或走 Tailscale `Override local DNS` |

---

## 核心特性

### 1. 纯 Rust 家庭微服中枢（`server/hub-rs/` · `:5245`）
- **零常驻 Python**：集成了电脑 WoL 唤醒 / SSH 睡眠闭环（SSE 实时推流）、全盘高速搜索、目录分类统计、在线 ZIP/TAR 解压缩、纯 Rust 进程内缩略图与缓存自动淘汰。
- **原生微服托管与离线下载**：
  - **AdGuard Home（`:53` / `:3000`）**：全屋 Wi-Fi + 户外 Tailscale 去广告 DNS（自动注入 Termux CA 证书，实测稳定加载 ~29.5 万条中英文规则），支持路由器 DHCP 或单设备接入。
  - **Mosquitto MQTT（`:1883`）**：仅占 `~8 MB` 内存，随时在 Hub 看板一键启停，预留智能家居消息总线。
  - **`yt-dlp` + `aria2` 离线下载**：在客户端提交直链、磁力链接或主流视频站分享链接，后台挂机下载至 `/NAS/Inbox` 与 `/NAS/Inbox/Videos`。

### 2. 通用 BLE 蓝牙灯带控制（服务端中继 · 客户端 18ms 极速控灯）
- **客户端零蓝牙权限远程控灯（`v2.6.0`）**：客户端「终端」首页内置 **「家庭灯光控制」** 卡片，通过服务端 Rust Hub（`/api/ble/*`，`X-Hub-Token` 鉴权 + 墓碑冻结自动解冻自愈）中继至服务端本机 `:5248` 无界面 `:ble` 进程直控灯带；服务端支持 **GATT 长连接热复用**（60s 空闲释放 + `WRITE_NO_RESPONSE`，实测连点切色仅 **~18 ms**），支持开/关灯、7 种氛围预设色、亮度档位、流萤呼吸模式及**客户端远程扫描并绑定服务端附近蓝牙设备**，局域网与外出 Tailscale 均可控制。
- **零硬编码设备地址**：打开 Hub 中枢看板或客户端灯光卡 → 点击 **「扫描设备」** → 一键绑定你自己的 BLE 灯带（自动优先高亮 `ELK`/`BLEDOM`/`MELK`/`LOTUS`/`LED`/`TRIONES`/`LEDNET`/`MAGIC`/`STRIP`/`RGB` 等常见灯带）。
- **自动 GATT 特征适配 & 自定义协议扩展**：自动匹配 `0000fff0`/`0000fff3` 或回退发现首个可写 GATT 特征；内置 `ELK-BLEDDM` / `ELK-BLEDOM` 双兼容开/关/调色/调亮/模式控制帧，同时保留 `POST /api/ble/led`（接收 `{"packets_hex": [...]}`），方便极客适配任何私有协议 BLE 灯带。
- **独立无 UI 保活壳**：运行于 `io.github.auconputer.hub:ble` 独立进程，不加载任何 UI 渲染管线（`7.7 MB` PSS），关闭主界面后 `:5248` 照常 24×7 响应。

### 3. 全维度皮肤与外观自定义（`v2.5.0` 双端通用）
- **首次启动皮肤向导**：第一次打开 App 时自动弹出外观选择向导，内置 **5 套精选皮肤**（星海极光 / 曜黑省电 / 樱落暮霞 / 赛博霓虹 / 晴空浅玻璃）。
- **最大自定义权限（零重依赖）**：随时可在设置页「外观与皮肤自定义」中：
  - **导入自定义背景图**：从手机相册任意挑选壁纸（自动下采样缓存至私有目录 + 可调背景暗化遮罩浓度保证文字清晰）；
  - **导入自定义主页图标**：自由替换首页与中枢看板左上角品牌头像；
  - **自由定制颜色**：提供色板 + 任意 `#RRGGBB` 十六进制输入，独立修改**主题强调色、主字体颜色、次字体颜色**与**卡片毛玻璃浓度**，并支持一键重置。

### 4. 客户端极速网盘与影音体验（`android-app/`）
- **双网自动择优**：同时配置局域网与 Tailscale 地址自动测速优选，主界面隐藏真实 IP，支持 JSON 一键导入配置与 **Android 17 `ACCESS_LOCAL_NETWORK`** 自检。
- **64 KB 流式直传 + 独立后台传输服务**：大文件不撑爆内存，支持系统「分享」入口直接上传至 NAS、回收站（`/.Trash`）防误删、三视图相册（列表 / 九宫格 / **按天精准时间轴**）与增量相册备份。
- **照片浏览极速引擎 & 按天精准相册（`v2.6.0`）**：
  - 服务端纯 Rust **0.5ms 零解码 EXIF 缩略图提取** + 200 张热点内存 LRU 缓存（实测 **3.5ms** 命中）+ `1600px` 屏幕级高清预览档 + 目录后台异步预热；
  - 客户端 **16 并发连接池** + 点击照片 **0ms 直开 `HorizontalPager` 全屏滑动相册**（缩略图无缝占位、自动预加载前后各 2 张、双击 2.5× 缩放、按需查看无损原图）+ **系统相册级按天分组**（`今天/昨天/周几` + 一键全选当天）。
- **隐私文件夹（0 秒上锁 · 输密直进）& 压缩包 AES-256 加密（`v2.5.0`）**：
  - **0 秒隐私文件夹锁**：任意文件夹一键设为「隐私文件夹」（无需压缩、不占双倍空间、服务端加盐哈希存盘），列表中显示金色锁标志 🔒，点击直接输入密码即可进入正常看图/看视频，随时支持一键重新锁定或凭原密码取消保护；
  - **压缩包体 AES-256 加密 & 实时速率进度条**：打包压缩可设可选 AES-256 密码（智能跳过已压缩媒体文件走 `Stored` + `-O3` 加密加速 + 512 KB 大缓冲），压缩/解压全程展示 **实时百分比进度条、实时吞吐速率（MB/s）与当前文件名**，解压加密包自动弹密码框。
- **原生多格式预览 & 超级岛播放**：内嵌 PDF / `.docx` / `.xlsx` / `.pptx` / 代码 / 图片缩放阅读器；内置 ExoPlayer 支持横竖屏切换、手势快进、断点续播、自动连播与 **HyperOS 超级岛 / 锁屏进度条控制**。

---

## 仓库目录结构

```text
my_au_nas/
├── android-app/                  # Android 12-17 双端源码 (Kotlin + Jetpack Compose + Media3)
│   └── app/src/
│       ├── hub/                  # 服务端专属 (独立 :ble 进程 / 通用 BLE 控灯 / 中枢看板，零 Media3/Coil)
│       ├── client/               # 客户端专属 (Coil RGB_565 限额 / ExoPlayer 超级岛 / 户外 Tailscale)
│       └── main/                 # 双端共享基础层 (液态玻璃 UI / 配置 / 传输 / 电源控制)
├── server/
│   ├── auto-setup-android.sh     # 【推荐】全品牌主流安卓通用一键自动配置脚本 (国内多镜像 + Root/免 Root 自适应)
│   ├── install-noroot.sh         # 旧版免 Root 一键部署脚本 (保留兼容)
│   ├── hub-rs/                   # 纯静态 aarch64 Rust 控制中枢源码 (:5245)
│   ├── termux/
│   │   ├── nas-watchdog.sh       # 统一看门狗脚本 (含 OpenList GOMEMLIMIT)
│   │   └── nas.env.example       # 服务端环境变量模板
│   └── root/
│       └── battery-guard.sh      # 【可选·需Root】45%–60% 动态停充与 :ble 无 UI 自愈守护
├── pc-tools/                     # Windows rclone + WinFsp 挂载 Z 盘脚本
├── .github/workflows/
│   └── build-apk.yml             # 自动构建双端 APK + aarch64 Rust 中枢二进制并发布 Release
├── CHANGELOG.md
├── LICENSE                       # GNU GPL v3.0
├── README.md
└── README_EN.md
```

---

## 快速开始

### 推荐方式：直接让你自己的 AI Agent 协助全自动部署
本项目完全开放并鼓励你使用自己的本地 AI Agent（**Antigravity / Claude Code / Cursor / Codex / Cline** 等），通过 ADB / SSH / Termux 像搭档一样一键替你完成部署、双端预配、去广告验收与排障。  
👉 完整提示词模板与 Agent 执行避坑规范请直接查看：**[AGENT_DEPLOY.md](./AGENT_DEPLOY.md)**

### 手动方式一：全品牌主流安卓一键自动配置服务端（支持小米/OPPO/一加/vivo/华为/荣耀/三星/原生，约 1–2 分钟）
1. 在闲置手机安装 **Termux**（推荐从清华 TUNA F-Droid 镜像安装；需异地访问再装 **Tailscale**）。
2. 打开 Termux 运行以下**国内高速一键脚本**（自动识别机型 ROM、CPU 架构、Root/免 Root 状态并内置 4 路国内镜像）：
   ```bash
   curl -fsSL https://gh-proxy.com/https://raw.githubusercontent.com/luojiayiainioooo/my_au_nas/main/server/auto-setup-android.sh | bash
   ```
   > 也可使用直连：`curl -fsSL https://raw.githubusercontent.com/luojiayiainioooo/my_au_nas/main/server/auto-setup-android.sh | bash`
3. 脚本会自动配置 OpenList（`:5244` + 低内存限流）、下载纯静态 Rust 中枢（`:5245`）、配置 SFTP（`:8023`）、生成随机高强度 Token 与密码，并输出对应手机品牌的防杀后台指南。

### 第二步：安装双端 App
前往 [GitHub Releases](https://github.com/luojiayiainioooo/my_au_nas/releases) 下载对应安装包：
- **闲置服务器手机**：安装 `my_au_nas-hub-v2.7.0.apk`（约 `3.0 MB`），粘贴配置 JSON；如需控制蓝牙灯带，点一次「扫描附近设备」绑定你自己的灯带后即可划掉界面后台静默运行。
- **日常随身手机 / 平板**：安装 `my_au_nas-client-v2.7.0.apk`（约 `5.3 MB`），打开 **设置 → 粘贴导入** 刚才生成的 JSON 即可秒连。

### 第三步（可选）：全屋与外出免广告 DNS
- 若闲置手机已 Root，将 `AdGuardHome` 放入 `~/nas-service/suite/bin/AdGuardHome` 并在 Hub 看板一键开启，即监听 `:53` DNS 与 `:3000` 管理面板。
- **局域网全屋免广告**：在路由器/光猫的 **LAN DHCP DNS** 填入闲置手机局域网 IP（若宽带开启了 IPv6，建议同步关闭路由器 IPv6 DNS 广播防止设备绕行），或直接在手机/平板 Wi-Fi 静态 DNS 中填入。
- **出门 5G 也免广告**：在 Tailscale 后台 `DNS` → `Global Nameservers` 填入闲置手机的 Tailscale IP 并勾选 `Override local DNS`。

---

## 自行编译

### Android 双端 APK（JDK 21 + Android SDK API 37 + Gradle 9.5.0）
```bash
cd android-app
gradle assembleHubRelease assembleClientRelease --no-daemon
```

### 纯静态 `aarch64` Rust 中枢（`server/hub-rs`）
```bash
cd server/hub-rs
rustup target add aarch64-unknown-linux-musl
CARGO_TARGET_AARCH64_UNKNOWN_LINUX_MUSL_LINKER=aarch64-linux-gnu-gcc \
RUSTFLAGS="-C target-feature=+crt-static" \
cargo build --release --target aarch64-unknown-linux-musl
```

## License

[GNU General Public License v3.0](./LICENSE)
