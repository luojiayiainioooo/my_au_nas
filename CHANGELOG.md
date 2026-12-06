# Changelog

## [v2.5.0] - 2026-12-07

### Added
- **First-Launch Skin Wizard & Full Appearance Customization Studio (`ThemeStudioDialog`)**:
  - 5 built-in responsive presets: *Aurora Teal*, *AMOLED Obsidian*, *Sakura Dawn*, *Cyber Violet*, and *Frosted Daylight* (light glass mode).
  - Native lightweight image importer (zero Coil dependency, works on both `Hub` and `Client`) allowing users to import any local photo as a **custom background wallpaper** (with adjustable scrim opacity) and **custom home icon/avatar**.
  - Free customization of **accent color, primary font color, secondary font color** (preset swatches + arbitrary `#RRGGBB` hex input) and **glass card opacity**, with one-tap reset.
- **Complete No-Root Compatibility**:
  - `server/hub-rs/src/suite.rs` now auto-detects `su` availability: uses port `:53` when rooted and gracefully falls back to non-privileged port `:5353` on non-rooted devices without errors.
  - Unified personal and public codebases into the single zero-secret `my_au_nas` repository.

## [v2.4.1] - 2026-12-06

### Fixed & Added
- **Client `TailscaleAutoManager` Coexistence With Clash / Third-Party VPNs**:
  - Strictly detects Tailscale by verifying the `100.64.0.0/10` (CGNAT) VPN tunnel address instead of any generic `TRANSPORT_VPN`.
  - When a third-party VPN (e.g. Clash / Mihomo / v2rayNG) is active, **never sends `CONNECT_VPN` or `DISCONNECT_VPN` broadcasts** so it will never hijack Android's single VPN slot.
  - Fixed `onWifi` / `onCellular` detection while any VPN is active by inspecting underlying non-VPN `allNetworks` capabilities instead of `activeNetwork` alone.
- **AI Agent-Assisted Deployment Guide (`AGENT_DEPLOY.md`)**:
  - Added an official copy-paste prompt and full agent runbook enabling users to deploy and verify `my_au_nas` directly with their own AI agents (Antigravity, Claude Code, Cursor, Codex, etc.).

## [v2.4.0] - 2026-12-06

### Breaking / Major Simplifications (Why Voice & Resident Python Were Removed)
- **Removed Voice Assistant, On-Device ASR/Speaker Models, and `pc-voice-engine/`**:
  - Refocused `my_au_nas` on high-frequency 24×7 home micro-server workloads (NAS, DNS ad-blocking, remote PC power, offline downloads, generic BLE lighting).
  - Reduced Windows PC background overhead to **0 processes / 0 RAM / 0 VRAM**.
  - Cut Android APK size by **>94%** (`Hub`: `79.4 MB → 2.91 MB`, `Client`: `56.9 MB → 5.16 MB`) and completely removed `RECORD_AUDIO` / microphone foreground permissions.
  - Users who still need the voice assistant and 3D-Speaker lock can continue using [`v2.1.0`](https://github.com/luojiayiainioooo/my_au_nas/releases/tag/v2.1.0).
- **Replaced Resident Python Server with Pure Static Rust (`server/hub-rs/`)**:
  - Single static `aarch64-unknown-linux-musl` binary running at **`~2.0 MB` RSS** with **0 resident Python processes**.

### Added & Optimized
- **Headless Hub `:ble` Process (`7.7 MB` PSS, `0 KB` Graphics)**:
  - Split `BleBridgeService` into an isolated `android:process=":ble"` background process hosting `127.0.0.1:5248`; closing the Hub UI releases the entire Compose/Skia pipeline while keeping BLE light control online 24×7.
  - Expanded generic BLE LED strip discovery & kept zero hardcoded MAC addresses so any user can scan and bind their own BLE strip (or send custom `packets_hex` via `POST /ble/led`).
  - Isolated `coil-compose` and `media3-*` to `clientImplementation` so the Hub edition ships with 0 bytes of gallery/player libraries.
- **In-Process Pure-Rust Thumbnail Engine + 150 MB LRU Cache**:
  - Native `image` crate decoding/resizing for JPG/PNG/WebP/GIF eliminates `ffmpeg` process forks when browsing NAS photo grids (`ffmpeg` retained only for video/HEIC fallback).
- **Client Gallery & Player Memory Governance**:
  - Added `ClientApplication` implementing Coil `ImageLoaderFactory` with a **10% heap cache cap**, **80 MB disk cache**, and forced **`RGB_565` + small target size** decoding for list/grid/timeline thumbnails (`2048×2048` cap for full-screen preview).
  - Configured ExoPlayer `DefaultLoadControl` (**24 MB / 25 s** buffer cap) and automatic idle release (30 s after playback end / 5 min paused) plus `artworkBitmap` recycling.
- **Native Micro-Services & Go Memory Limits**:
  - Managed **AdGuard Home** (`:53` / `:3000`, `GOGC=40 GOMEMLIMIT=64MiB` + automatic Termux `SSL_CERT_FILE` injection so HTTPS filter lists & DoH work out of the box on Android), **Mosquitto MQTT** (`:1883`), **OpenList** (`GOGC=40 GOMEMLIMIT=40MiB`), and on-demand **`yt-dlp` + `aria2`** offline downloads.
  - Updated GitHub Actions workflow to automatically build and attach both APKs plus the static `aarch64` Rust Hub binary on tag push.

## [v2.1.0] - 2026-12-06
- Dual-edition `hub` / `client` architecture with on-device Sherpa-ONNX streaming ASR, Fail-Closed 3D-Speaker voiceprint lock, and optional windowless Rust PC voice engine.
