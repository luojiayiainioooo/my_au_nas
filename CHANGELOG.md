# Changelog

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
