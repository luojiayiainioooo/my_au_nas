<p align="center">
  <img src="assets/my_au_nas_icon.png" width="110" height="110" alt="my_au_nas icon" />
</p>

<h1 align="center">my_au_nas</h1>

<p align="center">
  <b>Turn any spare Android phone into a 24×7 enterprise-hardened pure-Rust home micro-server: Light NAS + Zero-Tailscale IPv6 TLS 1.3 Direct + Online Office + Smart Flip Clock + BLE LED Hub</b><br/>
  Zero Resident Python · Static `aarch64` Rust Hub · 7-Layer TLS 1.3 / HMAC / Whitelist `ip6tables` Gateway · Dual-Edition Android 12–17 Apps (`Hub` & `Client`) · 100× Instant Online Office · Windows Z: Mount
</p>

<p align="center">
  <a href="https://github.com/luojiayiainioooo/my_au_nas/releases"><img src="https://img.shields.io/github/v/release/luojiayiainioooo/my_au_nas?style=flat-square&color=38bdf8" alt="Release" /></a>
  <img src="https://img.shields.io/badge/Server-Pure%20Static%20Rust-f97316?style=flat-square&logo=rust&logoColor=white" alt="Pure Rust Server" />
  <img src="https://img.shields.io/badge/Android-12--17%20(API%2031--37)-3ddc84?style=flat-square&logo=android&logoColor=white" alt="Android 12-17" />
  <a href="LICENSE"><img src="https://img.shields.io/github/license/luojiayiainioooo/my_au_nas?style=flat-square&color=6366f1" alt="License GPL-3.0" /></a>
</p>

<p align="center">
  <a href="./README.md">简体中文</a> | <b>English</b> | <a href="./docs/DEPLOY_GUIDE.md">📘 Beginner Deploy Guide (CN Mirrors)</a> | <a href="./AGENT_DEPLOY.md">🤖 AI Agent Deploy Guide</a> | <a href="./CHANGELOG.md">Changelog</a>
</p>

<p align="center">
  <img src="assets/screenshots/preview_showcase.png" width="100%" alt="my_au_nas Liquid Glass UI Showcase" />
</p>

---

## v2.4.0 Architecture Milestone: Why Voice Assistant & Resident Python Were Removed

Starting with `v2.4.0`, `my_au_nas` refocused on being an **ultra-lean, zero-bloat 24×7 home micro-server**, making two major architectural simplifications:

### 1. Why the Voice Assistant & PC Voice Engine Were Removed
- **Focus on daily 24×7 essentials**: What actually gets used every day on a spare-phone server is private NAS storage, whole-home/outdoor DNS ad-blocking, remote PC Wake-on-LAN/Sleep, offline downloads, and BLE ambient light control. Voice chat was heavy and low-frequency.
- **Zero PC overhead & 94%+ smaller APKs**: After removing `Sherpa-ONNX` / `3D-Speaker` models and `pc-voice-engine/`:
  - **Windows PC returns to 0 background processes / 0 MB RAM / 0 MB VRAM**;
  - **Hub APK shrank from `79.4 MB` → `2.91 MB`** and **Client APK shrank from `56.9 MB` → `5.16 MB`**;
  - **`RECORD_AUDIO` and background microphone permissions were completely removed**, improving standby battery life and home privacy.
- **Legacy version preserved**: If you still want the on-device voice assistant and speaker verification lock, [`v2.1.0`](https://github.com/luojiayiainioooo/my_au_nas/releases/tag/v2.1.0) remains available on GitHub Releases.

### 2. Why Resident Python Was Replaced by Pure Static Rust
- **~2 MB resident footprint**: `server/hub-rs/` compiles to a single static `aarch64-unknown-linux-musl` binary (~`2.0 MB` live RSS) with **0 resident Python processes**.
- **In-process Rust thumbnail engine**: Standard photos (JPG / PNG / WebP / GIF) are decoded and resized natively in Rust via the `image` crate (zero `ffmpeg` process forks, with an automatic **150 MB LRU disk cache**; `ffmpeg` is used only as a fallback for videos/HEIC).
- **Go memory caps**: Managed Go services launch with `GOGC=40` + `GOMEMLIMIT` (`64MiB` for AdGuard Home with Termux `SSL_CERT_FILE` injection, `40MiB` for OpenList) to keep resident peaks tight.

---

## Dual-Edition Android Apps & Measured Memory (`v2.4.0`)

| Edition | Application ID | APK Size | Target Device | Key Highlights & Measured Footprint |
| :--- | :--- | :--- | :--- | :--- |
| **Hub (`hub`)** | `io.github.auconputer.hub` | **`2.91 MB`** | 24×7 Spare Android Server | Headless BLE bridge isolated in **`android:process=":ble"`** (**`7.7 MB` actual PSS, `0 KB` Graphics**); swiping away the UI frees the entire Compose pipeline; zero `coil`/`media3` dependencies via `clientImplementation`; generic BLE LED scanner/binder, AdGuard/MQTT toggle cards, optional Root 45%–60% battery guard |
| **Client (`client`)** | `io.github.auconputer.app` | **`5.16 MB`** | Daily Phone / Tablet | Liquid-glass NAS browser, **Coil 10% heap cache cap + `RGB_565` thumbnail decoding**, **ExoPlayer 24 MB buffer cap + auto idle release**, HyperOS Dynamic Island background playback, remote PC WoL/Sleep, `yt-dlp`+`aria2` offline downloads, automatic outdoor Tailscale VPN |

---

## Root Requirements: What Works Without Root vs. Optional Root Features

> **TL;DR: ~90% of core features require NO Root at all.** Only 3 advanced/hardware-level extras require Root, and each has a non-root alternative.

- **100% No-Root (Works Out of the Box)**:
  - OpenList Light NAS (`:5244`) + Windows `Z:` drive mount
  - Pure static Rust Hub (`:5245`): in-process Rust thumbnails, full-disk search, online ZIP/TAR extract & compress, remote PC Wake-on-LAN & Sleep
  - `yt-dlp` + `aria2` offline downloads, Mosquitto MQTT broker (`:1883`)
  - Headless Hub `:ble` generic BLE LED control (`:5248`) & `Termux:Boot` auto-start
  - All Client app features (NAS browser, photo backup, background playback, outdoor Tailscale with Clash/3rd-party VPN coexistence)

| Optional Feature Requiring Root | Device | Why Root Is Needed | No-Root Alternative |
| :--- | :--- | :--- | :--- |
| **1. AdGuard Home on DNS port `:53`** | Server (spare phone) | Android restricts binding ports `<1024` to root | Run AdGuard on your router/PC, or use NAS without AdGuard |
| **2. Hardware 45%–60% Charge Limit (`battery-guard.sh`)** | Server (spare phone) | Writes to kernel `/sys/class/power_supply/` nodes | Enable built-in "80% battery protection" or use a smart plug timer |
| **3. Client-side IPv6 DNS `fe80::1:53` Block (KernelSU)** | Client (daily phone) | Requires `ip6tables` firewall rules | Disable IPv6 DNS advertisement on your router, or use Tailscale `Override local DNS` |

---

## Full Theme & Appearance Customization (`v2.5.0`)
- **First-Launch Skin Wizard**: Choose from **5 built-in presets** on first launch (*Aurora Teal*, *AMOLED Obsidian*, *Sakura Dawn*, *Cyber Violet*, *Frosted Daylight*) or customize anytime in Settings.
- **Maximum User Freedom (Zero Heavy Dependencies)**: Import any local photo as your **custom wallpaper** (with adjustable scrim darkness) or **custom home avatar/icon**, freely override **accent color, primary font color, secondary font color** via swatches or `#RRGGBB` hex codes, and tune glass card opacity—works identically on both Hub and Client editions.
- **Instant Private Folder Lock & AES-256 Encrypted Archives with Live Progress (`v2.5.0`)**: Lock any NAS folder in **0 ms without compressing** (salted hash stored server-side; tap the locked folder, enter your password, and browse photos/videos directly), plus optional **AES-256 password encryption** for ZIP archives with **real-time progress bar & MB/s throughput**.

## Generic BLE LED Support (Server-Relayed Remote Control)

- **Outdoor NAS Turbo Engine, 4-Thread Range Downloads & <16 ms Zoom HD (`v2.7.0`)**: 45s cached Happy-Eyeballs endpoint resolver, 60-dir 0 ms SWR cache, 0-RTT `sign` direct playlists, 4-thread `HTTP 206` chunked downloads (`+59%` LAN speed), single-frame `<16 ms` pinch-zoom HD switch with zero persistent RAM growth, unified `SharedHttpPool`, halved Coil/ExoPlayer RAM budgets, and universal `server/auto-setup-android.sh` script.
- **Client-side remote light control (`v2.6.0`, ~18 ms Hot GATT Relay)**: The Client dashboard includes a **Home Light Control** card powered by Rust Hub's authenticated `/api/ble/*` proxy (with automatic ROM freezer wake/recovery) to the server's headless `:ble` bridge (`127.0.0.1:5248`). Persistent GATT hot-connection reuse (60s idle release + `WRITE_NO_RESPONSE`) delivers **~18 ms** consecutive switches for power, 7 color presets, brightness steps, breathing mode, and remote BLE scanning/binding over LAN or Tailscale—with **zero Bluetooth permissions** required on the client.
- **Ultra-Fast Photo Browsing & Day-Level Album Timeline (`v2.6.0`)**: Zero-decode EXIF thumbnail extraction (~0.5 ms), 200-entry in-memory LRU thumb cache (**3.5 ms** hit), `1600px` preview stream, 16x OkHttp concurrency, `HorizontalPager` full-screen swipeable gallery (0 ms placeholder, ±2 neighbor prefetch, double-tap 2.5× zoom, on-demand original), and smart day-level timeline grouping with one-tap "Select Day".
- **Zero hardcoded MAC addresses**: Tap **Scan** in either the Hub or Client app to bind your own BLE LED strip (highlights common prefixes such as `ELK`, `BLEDOM`, `MELK`, `LOTUS`, `LED`, `TRIONES`, `LEDNET`, `MAGIC`, `STRIP`, `RGB`).
- **Auto GATT discovery & custom protocol endpoint**: Automatically targets `0000fff0`/`0000fff3` or falls back to the first writable GATT characteristic. Includes dual-compatible `ELK-BLEDDM` / `ELK-BLEDOM` frames plus `POST /api/ble/led` (`{"packets_hex": [...]}`) so you can drive custom BLE strip protocols.
- **Headless `:ble` process**: Runs independently at `7.7 MB` PSS even when the Hub UI is closed.

---

## Quick Start

### Recommended: Deploy With Your Own AI Agent
You are welcome and encouraged to let your own local AI coding/terminal agent (**Antigravity, Claude Code, Cursor, Codex, Cline**, etc.) handle the entire ADB / SSH / Termux setup, dual-APK installation, zero-typing preconfig, and ad-blocking verification for you.  
👉 Copy-paste prompt & full agent runbook: **[AGENT_DEPLOY.md](./AGENT_DEPLOY.md)**

### 1. Manual Setup: Deploy the Pure-Rust Server on a Spare Android Phone (No Root Required)
Install **Termux** (from F-Droid / GitHub Releases) and run:
```bash
curl -fsSL https://raw.githubusercontent.com/luojiayiainioooo/my_au_nas/main/server/install-noroot.sh | bash
```
The script installs OpenList (`:5244`), downloads the static `aarch64` Rust Hub (`:5245`), generates random credentials, and prints a ready-to-paste JSON snippet.

### 2. Install the APKs
Download from [GitHub Releases](https://github.com/luojiayiainioooo/my_au_nas/releases):
- **Server phone**: `my_au_nas-hub-v2.4.0.apk` (`2.91 MB`)
- **Daily phone / tablet**: `my_au_nas-client-v2.4.0.apk` (`5.16 MB`) → Settings → **Paste JSON** to connect instantly.

### 3. Optional Whole-Home & Outdoor Ad-Blocking (AdGuard Home)
- On a rooted server phone, place `AdGuardHome` in `~/nas-service/suite/bin/AdGuardHome` and toggle it on from the Hub dashboard (`:53` DNS + `:3000` Web UI).
- Point your router's LAN DHCP DNS (or individual devices) to the server phone's LAN IP (disable router IPv6 DNS advertisement if your ISP enables IPv6 so devices don't bypass the filter).
- For outdoor cellular ad-blocking, set Tailscale **Global Nameservers** to the server phone's Tailscale IP with **Override local DNS** enabled.

## License

[GNU General Public License v3.0](./LICENSE)
