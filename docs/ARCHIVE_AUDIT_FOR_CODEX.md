# my_au_nas v3.0.0 — 项目归档终审与 Codex 交叉审计交接文档

> **归档版本**：`v3.0.0`（Git `main` @ `dea8566`，Tag `v3.0.0`，License: `GPL-3.0`）  
> **实机采集时间**：2026-12-13 16:21 (UTC+8)  
> **文档用途**：项目归档前的全栈健康度、资源占用、隐私隔离与网络安全最终核验；供 **Codex** 进行独立二次代码与架构审查。

---

## 1. 项目全景与代码索引（供 Codex 快速定位）

| 模块 | 目录 / 核心文件 | 技术栈 | 职责 |
|---|---|---|---|
| **Rust 安全中枢** | `server/hub-rs/src/main.rs`, `ai_events.rs`, `security.rs`, `nas_ops.rs`, `ddns.rs`, `suite.rs` | Rust (`axum` + `rustls` TLS 1.3 + HTTP/2) | 公网单端口 `:29443` 网关、LAN `:5245` 控制与 `/nas/*` 反代、IPv6 DDNS、PBKDF2 隐私目录隔离、`/api/ai/*` 点完即焚事件中心 |
| **Android 双端 App** | `android-app/app/src/{main,client,hub}/` | Kotlin + Jetpack Compose (API 31–37) | **Client（K80U）**：AGSL 最高档位液态玻璃、48dp 同心大圆角、仿酷安滑动底栏、原生 `PredictiveBackHandler`、单槽位 `AiPushService` 隔空审批、5G 直连网盘与 5 大预览器；**Hub（OPPO）**：Apple StandBy 象牙白翻页时钟、6 态原生 Q 版桌宠、BLE 灯光桥 |
| **PC 原生守护** | `pc-tools/ai-agent-hub.c`（476 行） | 纯 Win32 C (`WinHTTP` + `ReadDirectoryChangesW` + COM `IUIAutomation`) | 5 合 1 事件驱动 Antigravity 监控 + 远程审批点击 + `--notify` + `--install` 无黑框自启 |
| **PC NAS 挂载** | `pc-tools/mount-nas.ps1`, `unmount-nas.ps1` | PowerShell + `rclone` SFTP + WinFsp | 开机静默挂载 `Z:` 盘（LAN 优先 + SSH `known_hosts` 指纹校验） |
| **设计规范与决策** | `DESIGN.md`, `docs/decisions-pc-and-deslop.md`, `CHANGELOG.md` | Markdown | 苹果非线性/果冻阻尼动效、48dp 同心圆角、纯净液态玻璃与去 AI 味红线 |

---

## 2. 电脑端（Windows）实时占用与自启审查

| 进程 | PID | WorkingSet | Private 内存 | 累计 CPU | 窗口句柄 | 自启方式 |
|---|---:|---:|---:|---:|---:|---|
| `ai-agent-hub.exe`（原生 C） | `17652` | `14.65 MB` | **`2.62 MB`** | `0.33 s` | `0`（`-mwindows` 零黑框） | `HKCU\...\Run\MyAuNasAiAgentHub` |
| `rclone.exe`（Z 盘 SFTP） | `30460` | `25.90 MB` | `69.58 MB` | `4.83 s` | `0`（`wscript.exe` 零黑框） | `HKCU\...\Run\MyAuNasMountZ` |

- **对比旧版双 PowerShell 守护**：私有内存由 `162.56 MB` 压降至 **`2.62 MB`（62× 缩减）**，代码由 5 脚本 `1,254 行` 压减至 `476 行`（**-62%**），事件触发延迟由 `2000 ms` 轮询降至 **`11 ms`（>130× 提速）**。
- **本机工程磁盘占用**：
  - `.local/`：`22.13 MB`（含 `Firefly.vrm` 16 MB、Q 版皮肤包、凭据、`ai-agent-hub.exe` 118 KB 及日志，已 `.gitignore` 隔离）
  - `.cache/`：`0 MB`
  - `android-app/app/build/outputs/`：`114.9 MB`（本地 Release APK 产物，构建中间缓存已清理）

---

## 3. OPPO Find N 服务端实时占用与硬件健康审查

| 指标 | 实测值 | 状态评估 |
|---|---|---|
| 整机内存 | 总计 `11,249 MB` / 可用 **`4,872 MB`** | 充裕 |
| 整机存储（`/storage/emulated`） | 总计 `463 GB` / 已用 `53 GB` (`12%`) / 剩余 **`410 GB`** | 极健康 |
| 电池与温控（Root 电池守护） | 电量 **`72%`** / 温度 **`33.1 °C`** / 状态 `Not charging` | 停充保护生效，极低温 |

### 核心后台服务常驻 RSS 内存（合计 ~48 MB，不足整机 0.5%）
- `grammer-hub-server`（Rust 中枢）：**`10.0 MB`** (`10,224 KB`)
- `openlist`（网盘引擎）：**`31.4 MB`** (`32,156 KB`)
- `nas-watchdog.sh`（守护看门狗）：**`3.6 MB`** (`3,728 KB`)
- `sshd`（NAS SFTP/SSH 守护）：**`3.0 MB`** (`3,048 KB`)

---

## 4. 隐私文件与敏感凭据位置地图（三端隔离确认）

> **Git 仓库安全门禁**：全仓正则审计 `SECRET_AUDIT_HITS = 0`，源码与提交历史不含任何个人 Token、私钥、内网 IP 或盘符硬编码。

| 端 | 敏感 / 隐私文件物理路径 | 权限 / 保护机制 | 是否受 Git 隔离 |
|---|---|---|---|
| **PC 端** | `<repo>/.local/credentials.txt` | 本机私有（存 LAN IP、Hub Token、SFTP 路径） | 是（`.gitignore` 忽略 `.local/`） |
| **PC 端** | `<repo>/.local/id_ed25519_oppo_nas` | 本机 SSH 私钥 | 是（`.local/`） |
| **PC 端** | `<repo>/.local/ai_agent_hub.log` | 仅记录事件标题/状态，**严禁记录 Token** | 是（`.local/`） |
| **OPPO 端** | `~/nas-service/nas.env` | `-rw-------` (`600`, 仅 `u0_a324`) | 仅存手机端 |
| **OPPO 端** | `~/nas-service/private_folders.json` | `-rw-------` (`600`)，存隐私目录与 **PBKDF2-HMAC-SHA256 (100k)** 密码哈希 | 仅存手机端 |
| **OPPO 端** | `~/nas-service/tls/server.{crt,key}` | 目录 `700`，密钥 `600`（ECDSA P-256 证书钉扎） | 仅存手机端 |
| **OPPO 端** | `~/.my_au_nas_ai_events.json` | `-rw-------` (`600`)，AI 事件临时队列（点完即焚） | 仅存手机端 |
| **OPPO 端** | `/storage/emulated/0/NAS/` | 网盘实体目录；隐私子目录由服务端强制拦截 `/nas/d/`、`/nas/p/`、`/dav/`、`File-Path` 及 7 个文件 API | 仅存手机端 |
| **Android 客户端** | 应用私有 DataStore | **Android Keystore AES-256-GCM** 硬件级加密，`android:allowBackup="false"` | 仅存手机端 |

---

## 5. 网络安全终审确认（实机 `ss -tulpn` + `ip6tables` 核验）

### 5.1 公网 IPv6 防火墙（`ip6tables -L NAS_V6_GUARD -nv` 实测）
```text
Chain NAS_V6_GUARD (1 references)
  RETURN  lo / RELATED,ESTABLISHED / icmpv6 / fe80::/10 / fc00::/7
  RETURN  tcp dpt:29443   (3,216 pkts / 257 KB 合法公网 TLS 1.3 流量)
  DROP    all ::/0 -> ::/0 (已实机拦截 1,101 pkts / 102 KB 非法公网探测)
```
- **公网唯一入口**：`[::]:29443`（TLS 1.3 + HTTP/2 + SHA-256 严格证书钉扎零 CA 回退 + Fail-Closed Token + Body-SHA256 HMAC 防重放 + `/64` 聚合封禁 + 隐身 `404` + 128 并发闸门）。

### 5.2 本机全端口监听矩阵（`ss -tulpn` 实测）
| 端口 | 绑定地址 | 进程 | 暴露面与鉴权状态 |
|---|---|---|---|
| `29443/tcp` | `*` | `grammer-hub-server` | 公网唯一放行端口（TLS 1.3 + 证书钉扎 + Token + Body-HMAC） |
| `5248/tcp` | `127.0.0.1` | `io.github.auconputer.hub:ble` | 纯本机回环 + 独立本机 Token + 非导出 `BleBridgeService` |
| `5245/tcp` | `0.0.0.0` | `grammer-hub-server` | 仅家庭 LAN（公网已 DROP）；全路由强制 Header-only Token |
| `5244/tcp` | `*` | `openlist` | 仅家庭 LAN（公网已 DROP）；受 OpenList 账号密码保护 |
| `8023/tcp` | `0.0.0.0` | `sshd` | 仅家庭 LAN（公网已 DROP）；仅 Ed25519 公钥认证 |
| `53/3000/1883` | `*` / `0.0.0.0` | `AdGuardHome` / `mosquitto` | 仅家庭 LAN 可选微服（公网已 DROP） |

### 5.3 如实明示的已知架构边界（非漏洞，归档备忘）
1. **家庭内网信任假设**：PC 端 `ai-agent-hub.exe` 与 OPPO `:5245` 之间走家庭局域网明文 HTTP；`openlist(:5244)`、`AdGuardHome(:53/:3000)`、`mosquitto(:1883)` 在局域网可访问（公网已被 `NAS_V6_GUARD` 彻底封死）。若未来将该手机接入**不可信公共 Wi-Fi**，应停用可选微服或将其绑定收窄至 `127.0.0.1`。
2. **Android 客户端网络配置**：Release 包当前在仓库层面已通过全栈安全门禁；本地构建默认仅对受信任配置主机注入鉴权头。

---

## 6. 给 Codex 的专项交叉审查 Checklist

请 Codex 接手复查以下高价值重点，若发现任何未暴露的边界问题请直接提出修复建议：
1. **C 原生守护进程（`pc-tools/ai-agent-hub.c`）**：
   - 核验 `watcher_thread` 中 `FILE_NOTIFY_INFORMATION` 偏移迭代、`read_tx_file` 增量 offset 推进与 `MAX_SESS=128` 槽位淘汰在高频写入下的内存与并发安全；
   - 核验 `enum_ag_win` 的路径白名单（`\Programs\Antigravity\` / `\Program Files`）与 `invoke_ag_action` 的 COM 对象释放是否无泄漏、无越权点击风险；
   - 核验 `load_config` 的 CRLF 防护与 `json_escape` / `clean_utf8` 对恶意/畸形 UTF-8 输入的健壮性。
2. **Rust 服务端事件与隐私隔离（`server/hub-rs/src/ai_events.rs`, `main.rs`）**：
   - 核验 `/api/ai/decide` 广播 `decided` 后立即删除并广播 `deleted` 的锁粒度与竞态安全性；
   - 核验 `/api/ai/delete` 新增 `dedupe_key` 参数是否存在越权或误删风险（已强制 `check_auth_header_only`）。
3. **Android 客户端通知与组件安全（`AiPushService.kt`, `AiNotificationActionReceiver.kt`, `client/AndroidManifest.xml`）**：
   - 核验 `AiPushService`、`AiNotificationActionReceiver` 的 `exported="false"`、`PendingIntent` `FLAG_IMMUTABLE` + 显式组件、以及 `AiPushBootReceiver` 的 `BOOT_COMPLETED` 校验；
   - 核验 `AppleLiquidGlassShader.kt`（API 33+ AGSL `RuntimeShader`）在 API 31–32 降级路径及高频拖动下的内存与帧率表现。
4. **归档前可选顺手清理（本地 `.local/` 遗留旧日志）**：
   - `.local/ai_watcher.log`、`.local/ai_remote_control.log`、`.local/codex_bridge.log` 为旧 PowerShell 版本遗留日志，可随时删除不影响运行。
