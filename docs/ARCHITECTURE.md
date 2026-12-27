# 架构说明（ARCHITECTURE）

[安全审查](SECURITY-REVIEW.md) · [权限与零遥测](PERMISSIONS.md)

## 1. 总览

```mermaid
flowchart LR
    subgraph Phone2["随身手机"]
        C["Client APK<br/>io.github.auconputer.app"]
    end
    subgraph Host["宿主手机（常驻）"]
        H["Hub APK<br/>io.github.auconputer.hub"]
        B[":ble 进程<br/>蓝牙桥（无 UI）"]
        G["Rust 网关<br/>grammer-hub-server<br/>5245 / 29443 TLS 1.3"]
        O["OpenList<br/>127.0.0.1:5244"]
        S[("/storage/emulated/0/NAS")]
        R["Root 电池守护（可选）<br/>battery-guard.sh"]
    end
    C -- "TLS 1.3 + 令牌 + HMAC" --> G
    C -. "BLE 近场" .-> B
    H --- B
    H -- "管理/启停" --> G
    G -- "回环反代" --> O
    O --> S
    R -- "状态 JSON" --> G
    R -- "充电异常告警" --> G
```

## 2. 组件职责

| 组件 | 职责 |
| --- | --- |
| Client APK | 文件浏览、预览、传输、设置与配置备份；文件请求经 Hub 转发 |
| Hub APK | 宿主端控制台与前台服务，管理网关生命周期、展示状态 |
| `:ble` 进程 | 独立无 UI 进程，只负责蓝牙近场连接，与主进程隔离 |
| Rust 网关 | TLS 1.3 终结、鉴权与 HMAC 校验、反代 OpenList、DDNS、套件管理、AI 事件通知 |
| OpenList | 文件存储后端，只监听回环，不直接对外 |
| Root 电池守护 | 可选：限充保护、充电停滞检测与软复位、告警推送、后台保活 |

## 3. 两种服务端运行模式

```mermaid
flowchart TD
    A["Hub APK"] --> M{"选择引擎"}
    M -- "免 Termux（推荐）" --> E["APK 内置引擎<br/>单 APK 即可运行"]
    M -- "外部 Termux 兼容模式" --> T["Termux + nas-watchdog.sh<br/>auto-setup-android.sh 部署"]
    E --> G["Rust 网关 + OpenList"]
    T --> G
```

- **免 Termux 单 APK 模式**：引擎随 APK 内置，安装即用，适合大多数用户。
- **外部 Termux 兼容模式**：用 `server/auto-setup-android.sh`（完整）或 `server/install-noroot.sh`（精简）部署，由 `termux/nas-watchdog.sh` 每 60 秒巡检并自愈。
- 单 APK 指宿主端不必另装 Termux，不是合并 Client 与 Hub。内置引擎使用应用自身存储空间；不要将 Termux 的 HOME 路径套到 APK 沙箱。两种引擎不要同时占用同一组端口。
- Termux 默认目录：`~/nas-service` 下放 `grammer-hub-server`、`nas.env`、`openlist-data` 和日志；OpenList 程序在 `~/.local/bin/openlist`，共享根为 `/storage/emulated/0/NAS`。
- 两个入口共用一个安装流程，精简入口强制免 Root。首装匹配 Release 标签，提取 OpenList 单一可执行文件；重跑分别保留配置和数据。看门狗按允许列表读取配置，校验回环绑定与 CA 文件，按需应用防火墙，再巡检进程。运行约定：`OPENLIST_LOCAL_ONLY=1`、`GOGC=30`、`GOMEMLIMIT=24MiB`、`SSL_CERT_FILE=$PREFIX/etc/tls/cert.pem`。
- 默认 5244 只用于回环，5245 是明文控制入口，29443 是可选公网 TLS 入口。外部请求不应直接访问 OpenList。

## 4. 一次请求的路径

```mermaid
sequenceDiagram
    participant C as Client
    participant G as Rust 网关(29443)
    participant O as OpenList(5244)
    C->>G: TLS 1.3 握手（钉扎证书指纹）
    C->>G: 请求 + 令牌 + HMAC
    G->>G: 鉴权/校验
    G->>O: 回环转发
    O-->>G: 文件数据
    G-->>C: 响应
```

## 5. 电池守护协作

```mermaid
flowchart TD
    L["每 60 秒循环"] --> R["读取电量/状态/充电开关"]
    R --> P["按策略限充（上限/下限/温度）"]
    P --> D{"策略启用、温度允许、开关仍为 1 且电量未到上限<br/>但状态为未充电/放电<br/>连续 3 轮?"}
    D -- "是" --> A["标记 charging_stalled<br/>电量≤25% 升级 critical_drain"]
    A --> X["30 分钟限频：软复位充电开关"]
    A --> N["30 分钟限频：提交本机通知"]
    D -- "否" --> OK["正常"]
    X --> J["写状态 JSON（含 charge_anomaly / stalled_minutes）"]
    N --> J
    OK --> J
    J --> G["网关读取并展示给 Client"]
```

状态 JSON 在正常时 `charge_anomaly` 为空字符串、`stalled_minutes` 为 `0`，旧版客户端可直接忽略这两个字段。

父进程用 `$!` 记录实际循环子进程的 PID。USR1 用于中断等待、重读策略，不提前累计样本。每次间隔至少 60 秒；第三个连续异常样本通常距首个样本约 2 分钟，`stalled_minutes` 按实际间隔取整。恢复充电、关闭策略或触发保护会打断计数。

软复位在关、开前复查节点与温度，不能保证恢复供电。复位和告警各自在进程内限频，失败也计入冷却。告警仅请求本机 Hub 的 `/api/ai/notify`；HTTP 成功不等于客户端已经收到。Root 守护默认从 Termux 的 `nas.env` 取凭据，纯内置模式不可假定该文件存在。
