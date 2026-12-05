# my au_conputer

A modern, open-source Android client (`minSdk 31` / `targetSdk 37`, **Android 17 ready**) crafted with an **iOS Liquid Glass** aesthetic to turn a spare Android phone at home into a 24×7 Light NAS + PC Remote Power Hub.

## Features

- **iOS Liquid Glass UI**: Animated aurora mesh backdrop, specular rim highlights, floating glass pill dock, and spring-physics press interactions.
- **Closed-Loop Remote Wake & Sleep (No Root Required on Client)**:
  - Triggers Wake-on-LAN via your home hub and streams real-time 3-stage boot progress (`WoL Sent → Ping Up → Windows Ready`).
  - Live foreground notification progress bar + haptic vibration + automatic launch of your favorite remote desktop app (UU Remote, Moonlight, Parsec, RustDesk, or custom package).
- **Native Light NAS File Manager (OpenList API)**:
  - Directory browsing, folder creation, rename, delete, streaming multi-file upload with live progress, and direct download to `Download/my_au_conputer/`.
- **Smart Dual-Route Auto-Switch**:
  - Probes home LAN IP first for gigabit speed and seamlessly falls back to Tailscale / remote IP when outdoors.
- **Privacy & Open-Source First**:
  - Zero hardcoded IPs, tokens, or passwords in source code. Configure everything in-app or import/export via JSON.

## Building

Requires JDK 21 and Android SDK 37 (`platforms;android-37.0`, `build-tools;37.0.0`):

```bash
./gradlew assembleDebug
```

## Configuration

Open the **Settings (设置)** tab inside the app and enter:
- **Terminal Name**: Custom display name
- **LAN IP** & **Tailscale IP**: Dual-route endpoints
- **Hub Port & Hub Token**: Home Hub API (`:5245`, `X-Hub-Token`)
- **OpenList Port, Username & Password**: Light NAS (`:5244`)
- **Remote Desktop Package**: e.g. `com.netease.uuremote`

## License

GPL-3.0
