<p align="center">
  <img src="assets/my_au_nas_icon.png" width="110" height="110" alt="my_au_nas icon" />
</p>

<h1 align="center">my_au_nas</h1>

<p align="center">
  <b>无需 Root · 一行命令把闲置安卓手机变成 24×7 家庭轻 NAS + 电脑远程电源闭环中枢</b><br/>
  原生 Android 17 (API 37) 液态玻璃客户端 · 免 Root 服务端一键部署 · Windows 自动挂载 Z 盘
</p>

---

## 核心特性

### 1. 手机原生客户端（`android-app/` · Android 12–17）
- **iOS 液态玻璃质感界面**：极光网格背景、半透明毛玻璃卡片与悬浮 Dock，零硬编码私人凭据，支持手动配置或**一键粘贴 JSON 导入**。
- **双网自动择优 & 隐私保护**：同时配置家庭局域网 IP 与 Tailscale 远程 IP，自动测速优选直连或加密穿透；主界面与测速结果全程**隐藏具体 IP 地址**，设置页默认掩码保护；内置 **Android 17 局域网权限自检与一键引导**。
- **电脑远程电源闭环控制**：
  - 一键唤醒（WoL）/ 一键睡眠（S3 Standby）并实时监测网卡上线/下线；
  - 支持主界面**自定义电脑显示名称**；
  - 支持从本机已安装应用中**可视化自选远控 App**（网易 UU 远程、ToDesk、向日葵、Moonlight、Parsec、RustDesk 等），电脑就绪后自动拉起。
- **完整家用 NAS 文件管理**：
  - 浏览、新建文件夹、重命名、长按/一键**多选**、**复制 / 剪切 / 粘贴 / 移动**、批量转发给其他 App；
  - 开放系统分享入口（`ACTION_SEND` / `ACTION_SEND_MULTIPLE`）与外部自动化 Intent，可在微信、相册、浏览器里直接「分享 → `my_au_nas`」后台上传至 NAS；
  - **回收站（`/.Trash`）防误删保护**：删除先移入回收站，支持一键还原到原目录或清空；
  - **全盘秒级搜索 + 排序 + 类型筛选**（图片/视频/音频/文档）；
  - **服务端在线解压 / 压缩（ZIP / TAR / TGZ）**：直接在服务端完成，不耗手机流量；
  - **后台高速上传 / 下载**：前台服务常驻，实时显示速率（MB/s）与预计剩余时间（ETA）。
- **相册、缩略图与文档阅读**：
  - **图片 & 视频缩略图 + 三视图切换**：列表视图、九宫格缩略图、按日期分组的**相册时间轴**；
  - **手机相册自动增量备份**：按 `年/月` 自动归档至 NAS，签名去重不重复上传，支持仅 Wi-Fi 开关；
  - **原生内嵌阅读器**：内置高清 PDF 分页缩放阅读器、Word (`.docx`) / Excel (`.xlsx`) / PPT (`.pptx`) 离线原生解析阅读器、图片缩放与代码/Markdown 预览。
- **影音流式播放 & HyperOS 超级岛**：
  - 免下载流式播放音视频，支持**横竖屏自由切换**、横屏沉浸全屏、**左右手势滑动调节进度**、倍速（1.0x–2.0x）；
  - **断点续播 + 同目录自动连播下一集**；
  - 接入 Media3 `MediaStyle`，支持**小米 HyperOS 超级岛 / 锁屏媒体大卡片**（可任意拖动进度条、切上一集/下一集、暂停/播放/停止），长时间息屏后台播放不闪退。
- **云端 24h 离线下载**：在 App 内提交 HTTP/HTTPS 直链或 `magnet:?` 磁力链接，由闲置手机服务端（Aria2）后台 24 小时代下。

### 2. 闲置手机服务端（`server/` · **无需 Root**，一行命令全自动部署）
- **全功能免 Root**：OpenList 网盘（`:5244`）、Home Hub 控制中枢（`:5245`，含 Token 鉴权、SSE 电源事件流、Aria2 离线下载、FFmpeg 视频/图片缩略图磁盘缓存、服务端在线解压缩、全盘秒搜）、`Termux:Boot` 开机自启与 `termux-wake-lock` 保活**均无需 Root**。
- **电池防鼓包保护（可选）**：
  - 免 Root 手机：推荐开启系统自带「80% 充电保护」或配合智能定时插座；
  - 已 Root 手机：可选用 `server/root/battery-guard.sh` 实现硬件级 45%–60% 自动停充保护。

### 3. Windows PC 挂载工具（`pc-tools/`）
- 基于 `rclone` + `WinFsp` 通过 SFTP 将手机 NAS 挂载为 Windows 本地 `Z:` 盘，支持开机无感自动挂载。

---

## 仓库目录结构

```text
my_au_nas/
├── android-app/                  # Android 17 原生客户端源码 (Kotlin + Jetpack Compose + Media3)
├── server/
│   ├── install-noroot.sh         # 【推荐】旧手机免 Root 一行命令全自动部署脚本
│   ├── termux/
│   │   ├── home-hub.py           # 控制中枢 HTTP/SSE 服务 (:5245)
│   │   ├── nas_ops.py            # 离线下载 (Aria2) + FFmpeg 缩略图 + 在线解压缩 + 全盘秒搜
│   │   ├── pc-power-ctl.py       # 电脑 WoL 唤醒 / SSH 睡眠闭环控制器
│   │   ├── nas-watchdog.sh       # 服务看门狗脚本
│   │   └── nas.env.example       # 服务端环境变量模板
│   └── root/
│       └── battery-guard.sh      # 【可选·需Root】24×7 硬件级 45%–60% 停充守护脚本
├── pc-tools/
│   ├── mount-nas.ps1             # Windows 挂载 NAS 为 Z 盘脚本
│   ├── unmount-nas.ps1           # Windows 卸载 Z 盘脚本
│   └── config.example.env        # PC 挂载配置模板
├── assets/
│   └── my_au_nas_icon.png        # 原创应用图标
├── LICENSE                       # GNU GPL v3.0 License
└── README.md
```

---

## 快速开始（全程免 Root）

### 第一步：旧手机端一行命令全自动部署（约 1–2 分钟）
1. 在闲置安卓手机上安装 **Termux**（建议从 F-Droid 或 GitHub Release 安装；如需异地访问再装一个 **Tailscale**）。
2. 打开 Termux，粘贴以下一行命令并回车：
   ```bash
   curl -fsSL https://raw.githubusercontent.com/luojiayiainioooo/my_au_nas/main/server/install-noroot.sh | bash
   ```
3. 脚本会自动申请存储权限、安装依赖（Python / Aria2 / FFmpeg）、下载并挂载 OpenList、生成随机强密码与 Token、启动全部服务，并**在最后直接输出一段 JSON 配置**。
4. *(保活建议)* 在旧手机系统设置中将 Termux 电池策略设为「无限制」并锁定后台；如安装了 `Termux:Boot`，手机重启后会自动拉起所有服务。

### 第二步：主力手机 / 平板安装客户端
1. 前往本仓库右侧 **[Releases](https://github.com/luojiayiainioooo/my_au_nas/releases)** 下载最新 `my_au_nas-v1.0.0.apk` 并安装（支持 Android 12–17）。
2. 打开 App → 进入 **「设置」** 页 → 点击 **「粘贴导入」**（粘贴第一步脚本输出的 JSON），再点 **「测试连通」** 即可立即开始使用！

### 第三步：从源码自行编译（可选）
环境要求：JDK 21、Android SDK `platforms;android-37.0`、Gradle 9.5.0+。
```bash
cd android-app
gradle assembleRelease
```

---

## 安全与开源说明
- 本仓库**不包含任何硬编码 IP、MAC 地址、密码、Token 或私钥**。
- 所有个人凭据仅加密保存在用户设备本地（Android `DataStore` / 服务端 `~/nas-service/nas.env`）。
- 基于 **GNU GPL v3.0 License** 开源，欢迎 Star、Fork 与 PR！
