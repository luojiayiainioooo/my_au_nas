<p align="center">
  <img src="assets/my_au_nas_icon.png" width="110" height="110" alt="my_au_nas icon" />
</p>

<h1 align="center">my_au_nas</h1>

<p align="center">
  <b>把闲置安卓手机变成 24×7 家庭轻 NAS + 电脑远程电源闭环中枢</b><br/>
  原生 Android 17 (API 37) 液态玻璃客户端 · 服务端全套脚本 · Windows 自动挂载 Z 盘
</p>

---

## 核心特性

### 1. 手机原生客户端（`android-app/` · Android 12–17）
- **iOS 液态玻璃质感界面**：极光网格背景、半透明毛玻璃卡片与悬浮 Dock，零硬编码私人凭据，安装后直接在「设置」页填写自己的服务器信息即可使用。
- **双网自动择优 & 隐私保护**：同时配置家庭局域网 IP 与 Tailscale 远程 IP，自动测速优选直连或加密穿透；主界面与测速结果全程**隐藏具体 IP 地址**，设置页默认掩码保护。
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

### 2. 闲置手机服务端（`server/` · Termux + OpenList + Home Hub）
- **OpenList (`:5244`)**：轻量高速网盘与 WebDAV 服务。
- **Home Hub (`:5245`)**：Python 轻量中枢，提供 Token 鉴权、SSE 实时电源事件流、Aria2 离线下载调度、FFmpeg 图片/视频缩略图磁盘缓存、服务端在线解压缩与全盘秒搜。
- **电池防鼓包守护（`server/root/battery-guard.sh`，Root 可选）**：24×7 插电运行时自动将电量维持在 45%–60% 区间，高温自动停充。

### 3. Windows PC 挂载工具（`pc-tools/`）
- 基于 `rclone` + `WinFsp` 通过 SFTP 将手机 NAS 挂载为 Windows 本地 `Z:` 盘，支持开机无感自动挂载。

---

## 仓库目录结构

```text
my_au_nas/
├── android-app/          # Android 17 原生客户端源码 (Kotlin + Jetpack Compose + Media3)
├── server/
│   ├── termux/           # 手机端控制中枢 (home-hub.py, nas_ops.py, pc-power-ctl.py, watchdog)
│   └── root/             # 电池 45%-60% 停充与保活守护脚本 (可选)
├── pc-tools/             # Windows 自动挂载 Z 盘脚本 (rclone SFTP)
├── assets/               # 应用图标资源
├── LICENSE               # GNU GPL v3.0 License
└── README.md
```

---

## 快速开始

### 一、安装手机客户端
1. 前往本仓库右侧 **Releases** 下载最新 `my_au_nas-v1.0.0.apk` 并安装到你的 Android 12–17 手机或平板。
2. 打开 App → 切换到 **「设置」** 页，填写：
   - 终端显示名称 & 电脑显示名称
   - 局域网 IP（以及可选的 Tailscale 远程 IP）
   - 控制中枢端口（默认 `5245`）与 `HUB_API_TOKEN`
   - OpenList 端口（默认 `5244`）、用户名与密码
   - 点击 **「选择本机 App」** 选定你的远控软件
3. 点击 **「测试连通」**，看到控制中枢与网盘均显示正常即可使用！

### 二、部署闲置手机服务端（Termux）
1. 在闲置安卓手机安装 Termux、Tailscale 与 OpenList，创建 `/storage/emulated/0/NAS` 作为网盘根目录。
2. 安装依赖：
   ```bash
   pkg update && pkg install -y python openssh aria2 ffmpeg
   ```
3. 将 `server/termux/` 下的脚本放入 `~/nas-service/`，复制 `nas.env.example` 为 `nas.env` 并填入你自己的随机 `HUB_API_TOKEN`、电脑局域网 IP 与 MAC 地址。
4. 启动 OpenList（`:5244`）与 `python ~/nas-service/home-hub.py`（`:5245`），配合 `nas-watchdog.sh` 实现开机自启与断线拉起。

### 三、从源码编译 Android 客户端
要求：JDK 21、Android SDK `platforms;android-37.0`、Gradle 9.5.0+。
```bash
cd android-app
gradle assembleRelease
```

---

## 安全与开源说明
- 本仓库**不包含任何硬编码 IP、MAC 地址、密码、Token 或私钥**。
- 所有个人凭据仅加密保存在用户设备本地（Android `DataStore` / 服务端 `nas.env`）。
- 基于 **GNU GPL v3.0 License** 开源，欢迎 Star、Fork 与 PR！
