<p align="center">
  <img src="assets/my_au_nas_icon.png" width="110" height="110" alt="my_au_nas icon" />
</p>

<h1 align="center">my_au_nas</h1>

<p align="center">
  <b>No Root Required · Turn an Idle Android Phone into a 24×7 Self-Hosted Mini NAS, On-Device Voice AI Hub &amp; PC Power Controller</b><br/>
  Dual-Edition Android 12–17 Architecture (`Hub` Server + `Client` Companion) · On-Device Sherpa-ONNX ASR &amp; 3D-Speaker Owner Voiceprint Lock · Auto Outdoor Tailscale · Windows Z: Drive
</p>

<p align="center">
  <a href="https://github.com/luojiayiainioooo/my_au_nas/releases"><img src="https://img.shields.io/github/v/release/luojiayiainioooo/my_au_nas?style=flat-square&color=38bdf8" alt="Release" /></a>
  <img src="https://img.shields.io/badge/Android-12--17%20(API%2031--37)-3ddc84?style=flat-square&logo=android&logoColor=white" alt="Android 12-17" />
  <img src="https://img.shields.io/badge/Server-No%20Root%20Required-10b981?style=flat-square" alt="No Root Required" />
  <a href="LICENSE"><img src="https://img.shields.io/github/license/luojiayiainioooo/my_au_nas?style=flat-square&color=6366f1" alt="License GPL-3.0" /></a>
</p>

<p align="center">
  <a href="./README.md">简体中文</a> | <b>English</b>
</p>

<p align="center">
  <img src="assets/screenshots/preview_showcase.png" width="100%" alt="my_au_nas Liquid Glass UI Showcase: Dashboard, NAS File Manager, and Privacy-First Settings" />
</p>

---

## What's New in v2.1.0 — Dual-Edition & On-Device Voice AI

Starting from `v2.1.0`, the Android app builds into two cleanly isolated flavors via Gradle `productFlavors`:

| Edition | Application ID | Target Device | Exclusive Capabilities |
| :--- | :--- | :--- | :--- |
| **Hub Server (`hub`)** | `io.github.auconputer.hub` | Always-on home Android server | **On-device offline streaming ASR (`zh-14M int8`) + 3D-Speaker 512-d owner voiceprint lock** (works 24×7 even when your PC is powered off, fail-closed bystander rejection), direct local BLE LED strip scan/control, optional Root dynamic battery guard, automatic local Android TTS fallback when PC is offline |
| **Client Companion (`client`)** | `io.github.auconputer.app` | Daily carry smartphone | Embedded offline streaming ASR + **hands-free continuous voice call** (live subtitles, Bluetooth headset, tap-to-interrupt), **automatic outdoor Tailscale VPN activation** (no Location permission required + optional background guard), home-LAN auto-yield to prevent double replies, zero BLE/overlay permissions |

> **Optional PC Voice Accelerator (`pc-voice-engine/`)**: Ultra-light windowless Rust gateway (`~6 MB RAM / 0 VRAM`) + on-demand CUDA/FP16 streaming TTS with **3-minute idle auto-exit** and automatic 3A game zero-VRAM yield.

---

## Key Features

### 1. Native Android Client (`android-app/` · Android 12–17)
- **Liquid-Glass UI**: Aurora mesh background, translucent glass cards, and a floating dock. Zero hardcoded private credentials—supports manual setup or **one-tap JSON import**.
- **Customizable PC & Terminal Names**: Tap the edit icon right on the dashboard (or in Settings) to **customize your PC display name** (e.g., `Gaming Rig`, `Home Workstation`) and terminal name. Includes a **visual installed-app picker** to bind your favorite remote desktop client (Moonlight, Parsec, RustDesk, ToDesk, etc.) and auto-launch once your PC wakes up.
- **Closed-Loop PC Remote Power Control**: One-tap Wake-on-LAN (WoL) and Sleep (S3 Standby) with real-time NIC online/offline monitoring over Server-Sent Events (SSE).
- **Dual-Network Auto-Routing & Privacy**: Configure both local LAN IP and Tailscale remote IP; automatically benchmarks and selects the fastest route. **Explicit IP addresses are masked by default** across the UI, with built-in **Android 17 `ACCESS_LOCAL_NETWORK` permission detection & quick-fix banner**.
- **Transfer Performance Optimizations**:
  - **LAN-First Full-Speed Direct Routing**: Automatically saturates local Wi-Fi/LAN bandwidth at home and seamlessly falls back to encrypted Tailscale tunneling when away;
  - **64 KB Streaming Upload Pipeline**: Custom OkHttp streaming `RequestBody` pushes directly to OpenList `/api/fs/put` (`As-Task: false`) without buffering entire files in RAM—preventing OOM on multi-GB videos and archives;
  - **Dedicated Foreground Transfer Service + Live Telemetry**: `TransferService` keeps uploads/downloads alive with screen off, calculating real-time throughput (`MB/s`) and ETA with 350ms throttled UI updates. External share-to-upload tasks safely stage via private cache and auto-clean on completion;
  - **Server-Side FFmpeg Thumbnail Disk Cache**: Image and video thumbnails are generated once on the server and cached on disk for millisecond-level subsequent loads.
- **Full-Featured Home NAS Manager**:
  - Browse, mkdir, rename, multi-select, **batch download (including recursive folder downloads preserving sub-directories)**, **copy / cut / paste / move**, and batch share;
  - **Folder & File Properties Analytics**: Fast server-side `/api/nas/stats` (with automatic client-side fallback) showing total size, folder/file counts, **exact photo & video counts**, category breakdowns, and top file formats (including camera RAW formats like `.cr2`/`.nef`/`.arw`);
  - **Smart Back-Gesture Navigation**: Swiping back in the Files tab gracefully exits multi-select/search/trash, navigates up parent folders, and returns to the Dashboard instead of accidentally exiting the app;
  - System Share target (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`) to upload files directly from any app;
  - **Recycle Bin (`/.Trash`)** with one-tap restore or empty;
  - **Fast recursive search**, sorting, type filters, and **server-side extract / compress** (ZIP / TAR / TGZ).
- **Gallery, Auto-Backup & Built-In Readers**:
  - **3 View Modes**: List with rounded thumbnails, 3-column Grid, and Date-Grouped Photo Timeline;
  - **Classified Incremental Photo/Video Backup**: Live local photo/video counts, filter by **All / Photos Only / Videos Only**, and optional split archival into `图片/YYYY/MM` & `视频/YYYY/MM` with deduplication and Wi-Fi-only toggle;
  - **Native Offline Readers**: Zoomable PDF (`PdfRenderer`), pure-Kotlin OpenXML Office (`.docx` / `.xlsx` / `.pptx`), image viewer, and code/Markdown preview.
- **Streaming Media Player & HyperOS Dynamic Island**:
  - Stream audio/video without downloading, with rotation toggle, immersive fullscreen, horizontal swipe seek, speed control (`1.0x–2.0x`), resume-from-last-position, and auto-play next;
  - Powered by Media3 `MediaStyle` for lock-screen scrubbable progress bars and **Xiaomi HyperOS Dynamic Island** support.
- **24/7 Cloud Offline Downloads**: Submit HTTP/HTTPS links or `magnet:?` URIs to the phone server's Aria2 engine.

### 2. Idle Android Phone Server (`server/` · **No Root Required**)
- **Zero-Root Automated Setup**: Runs OpenList (`:5244`), Home Hub (`:5245` with token auth, SSE, Aria2, FFmpeg thumbnail cache, archive ops, and fast search), `Termux:Boot`, and `termux-wake-lock` completely without root.
- **Battery Longevity Protection (Optional)**:
  - Non-rooted phones: Use built-in OEM "80% Charge Limit" or a smart timer plug;
  - Rooted phones: Optional `server/root/battery-guard.sh` enforces hardware-level **45%–60% charge cycling** and **41°C thermal cutoff**.

### 3. Windows PC Mount Scripts (`pc-tools/`)
- Mount your phone NAS as a native `Z:` drive on Windows via `rclone` + `WinFsp` over SFTP.

---

## Quick Start (No Root Needed)

### Step 1: One-Line Automated Setup on Your Idle Android Phone (~1–2 min)
1. Install **Termux** (from F-Droid or GitHub Releases) on your spare Android phone (and optionally **Tailscale** for remote access).
2. Open Termux and run:
   ```bash
   curl -fsSL https://raw.githubusercontent.com/luojiayiainioooo/my_au_nas/main/server/install-noroot.sh | bash
   ```
3. The script automatically grants storage access, installs dependencies (Python / Aria2 / FFmpeg), configures OpenList & Home Hub with random strong credentials, starts all services, and **prints a ready-to-paste JSON config**.

### Step 2: Install the Client on Your Daily Phone / Tablet
1. Download the latest APK from **[Releases](https://github.com/luojiayiainioooo/my_au_nas/releases)** (Android 12–17).
2. Open **Settings** → tap **Paste & Import** with the JSON from Step 1 → tap **Test Connection** and you're live!

### Step 3: Build from Source (Optional)
Requires JDK 21, Android SDK `platforms;android-37.0`, and Gradle 9.5.0+.
```bash
cd android-app
gradle assembleRelease
```

---

## Privacy & License
- **Zero real IPs, MAC addresses, passwords, tokens, or private keys** are stored in this repository.
- Licensed under **GNU GPL v3.0** — Stars, Forks, and PRs are warmly welcome!
