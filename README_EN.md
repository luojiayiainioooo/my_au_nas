# my_au_nas

<div align="center">

<img src="assets/my_au_nas_icon.png" width="110" height="110" alt="my_au_nas" />

**A self-hosted NAS control plane for Android — IPv6-first, Root-optional, zero Tailscale.**

[![Version](https://img.shields.io/badge/version-2.8.0-blue.svg)](#)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84.svg?logo=android&logoColor=white)](#)
[![Rust](https://img.shields.io/badge/Rust-hub--rs-DEA584.svg?logo=rust&logoColor=white)](#)
[![Root](https://img.shields.io/badge/root-optional-success.svg)](#)
[![License](https://img.shields.io/badge/License-GPL--3.0-6366f1?style=flat-square)](./LICENSE)

[DEPLOY_GUIDE.md](./docs/DEPLOY_GUIDE.md) · [AGENT_DEPLOY.md](./AGENT_DEPLOY.md) · [CHANGELOG.md](./CHANGELOG.md)

[Security review](./docs/SECURITY-REVIEW.md) · [Permissions & privacy](./docs/PERMISSIONS.md) · [Architecture](./docs/ARCHITECTURE.md)

**Zero telemetry:** no usage statistics, crash logs or personal files are sent to the developers. Installation, updates, DDNS and opt-in network features contact their respective providers.

</div>

![Preview](assets/screenshots/preview_showcase.png)

---

## Why my_au_nas

`my_au_nas` turns a spare Android phone into a real, always-on home server: files, media, documents, smart-home devices, remote power-on, ad blocking — all reachable from anywhere over plain 5G.

No VPN tunnel to babysit. No Tailscale `tun0` to die on a Chinese ROM. No root required for 95% of what you actually want.

> **Simplified Chinese version:** [README.md](./README.md)

---

## v2.8.0 Release Artifacts (measured)

| Artifact | Package ID | Measured size | What's new in 2.8.0 |
| --- | --- | --- | --- |
| `my_au_nas-hub-v2.8.0.apk` | `io.github.auconputer.hub` | **3.35 MB** | Smart desktop flip clock · 60 fps Three.js 3D desktop pet · strict WebView CSP · isolated `:ble` process |
| `my_au_nas-client-v2.8.0.apk` | `io.github.auconputer.app` | **5.44 MB** | Enterprise TLS 1.3 certificate pinning · Keystore AES-256-GCM credential vault · 100× instant online Office · 5G 5-dimension fast-seek video engine |
| `server/hub-rs/` (pure static Rust hub) | — | single static binary | Public IPv6/IPv4 TLS 1.3 + HTTP/2 on one port (`[::]:29443`) with 120 s automatic DDNS (Dynv6 / Cloudflare / Webhook) |

Both APKs are reproducible from source in this repository. No third-party analytics, no bundled trackers, no telemetry.

---

## v2.8.0 Highlight — Enterprise-Grade Zero-Tailscale IPv6 Direct Connect & 21-Point Security Hardening

### Direct connect, without an overlay network

Say goodbye to ROMs that kill VPN services in the background and to Tailscale dropping its `tun0` interface mid-transfer. v2.8.0 dials your hub straight over IPv6:

- **`39–45 ms` measured round-trip on pure 5G, cross-carrier, zero packet loss.**
- Works behind CGNAT, carrier-grade IPv6, and ordinary home broadband.
- No account, no relay, no third-party control plane in the data path.

### The defense stack

Every request is checked before it reaches a single byte of your filesystem:

- **Single port `29443`** — TLS 1.3 + HTTP/2 gateway, IPv6/IPv4 dual-stack.
- **Strict ECDSA P-256 / SHA-256 certificate pinning** — zero CA fallback, no system trust store involvement.
- **Fail-closed token enforcement** — tokens in URL query strings (`?token=`) are rejected outright.
- **HMAC-SHA256 request signing including the query string** — replay attempts are dropped.
- **IPv6 `/64` prefix banning** — brute-force sources are blocked at the network granularity, not the host.
- **Stealth `404` responses** — unauthenticated probes see a bare 404, never a login surface.
- **128-concurrency cap + Slowloris timeouts** — slow-drip connection floods are cut off.
- **Whitelist-only kernel `ip6tables` guard (`NAS_V6_GUARD`)** — a second, independent firewall layer for rooted devices.
- **Server-side forced privacy lock** — PBKDF2-HMAC-SHA256 (100k iterations) before any destructive or credential-bearing operation.
- **DNS-resolution-level SSRF and ZipBomb protection** — remote fetch and archive extraction are bounded at resolve time.
- **Android Keystore AES-256-GCM** on the client, with `allowBackup="false"` so credentials never leave the device.

---

## Core Features

### Files, media & documents

- Full file manager over the pinned TLS channel: browse, stream, upload, rename, share links.
- **100× instant full-screen online Office suite** — 100 MB Word / Excel / PowerPoint files open in under `100 ms` via HTTP 206 Range reads straight out of remote ZIP archives. Paper-white and dark themes, pinch-to-zoom canvas, on-screen editing written back to the hub.
- **5G 5-dimension fast-seek video engine** — `CLOSEST_SYNC` keyframe alignment, `200 ms / 300 ms` start-up budget, zero-network rewind jump-back after `10 s`, and a `128 MB` `SimpleCache` LRU disk cache.

### Hub experience

- **Smart desktop flip clock** — always-on, glanceable, with schedule-aware dimming.
- **60 fps Three.js 3D desktop pet** — import your own `.vrm` / `.glb` models, OLED burn-in protection, ambient-light-adaptive brightness, and `38.5 °C` thermal throttling so the phone stays cool on a nightstand.

### Home & device control

- Remote power-on (Wake-on-LAN and hub-side scheduling).
- Bluetooth smart-light control in an isolated `:ble` process — crashes never take the server down.
- Ad blocking via AdGuardHome (`:53`), optional and root-gated.
- Battery-preserving charge guard (`45%–60%` hardware charge stop), optional and root-gated.

---

## Root-less vs Root

**95% of the product is fully root-free**, including:

- Pure 5G zero-Tailscale IPv6 TLS 1.3 direct connect
- Dynv6 dynamic DNS
- 100× online Office
- 5G fast-seek video engine
- Hub flip clock & 3D desktop pet
- Remote power-on
- Bluetooth light control

Only three things benefit from optional root, and each degrades gracefully without it:

| Capability | Without root | With root |
| --- | --- | --- |
| AdGuardHome on `:53` | unavailable | full DNS-level blocking |
| `45%–60%` hardware charge guard | software estimate only | true hardware charge stop |
| Kernel `ip6tables` whitelist | app-level filtering | `NAS_V6_GUARD` kernel firewall |

---

## Quick Start

### 1. Optional Termux setup (aarch64, no root required)

Skip this step if you use the embedded Hub engine. In Termux, run one entry point from a reviewed checkout:

```bash
bash server/install-noroot.sh
# Alternatively: bash server/auto-setup-android.sh
```

These scripts install server components, not APKs. Existing configuration and OpenList data are preserved by default. Failed checks return a nonzero exit status. Pairing JSON is redacted unless you pass `--show-secrets` in a trusted terminal. Back up the configuration and stop the services before using `--reset` to rotate credentials. Enter unmanaged legacy passwords manually.

### 2. Install the v2.8.0 packages

- `my_au_nas-hub-v2.8.0.apk` — the always-on hub, goes on the phone that stays plugged in.
- `my_au_nas-client-v2.8.0.apk` — the client, goes on the phone in your pocket.

### 3. Follow the walkthrough

The full step-by-step guide — brand-by-brand background-survival settings, a free Dynv6 domain, ONT/router IPv6 firewall pass-through, and how to keep Clash / v2rayNG from hijacking the hub's traffic with per-app bypass — lives here:

**→ [docs/DEPLOY_GUIDE.md](./docs/DEPLOY_GUIDE.md)**

Agents and automation tools can follow the machine-readable path in [AGENT_DEPLOY.md](./AGENT_DEPLOY.md).

---

## Build from Source

```bash
# Rust hub gateway (static binary, single port 29443)
cd server/hub-rs
cargo build --release --target aarch64-linux-android

# Android hub + client
./gradlew :app:assembleRelease
```

Requirements: Android SDK 34, NDK r26, Rust stable with the `aarch64-linux-android` target, JDK 17.

---

## Repository Layout

```
my_au_nas/
├── app/                      # Android hub + client modules
├── server/
│   ├── hub-rs/               # pure static Rust hub: TLS 1.3 + HTTP/2 + DDNS
│   └── auto-setup-android.sh # one-shot, root-free setup
├── docs/
│   ├── DEPLOY_GUIDE.md       # full deployment walkthrough
│   └── ...
├── assets/
│   └── screenshots/
│       └── preview_showcase.png
├── AGENT_DEPLOY.md           # automation-oriented deploy path
├── CHANGELOG.md
├── README.md                 # 简体中文
└── README_EN.md              # this file
```

---

## Security Notes

- Certificates are pinned to an ECDSA P-256 key; there is no CA fallback path to abuse.
- Tokens are header/HMAC-bound only — never accepted from a URL.
- Credentials live in Android Keystore with AES-256-GCM and `allowBackup="false"`.
- Remote fetches are SSRF-checked at DNS resolution time; archive extraction is ZipBomb-bounded.
- Keep private addresses, credentials and pairing JSON out of version control.

## Changelog & License

See [CHANGELOG.md](./CHANGELOG.md) for the full v2.8.0 diff and every prior release.

Released under the [GNU General Public License v3.0 (GPL-3.0)](./LICENSE). Use it on hardware you own and on networks you are authorized to expose.
