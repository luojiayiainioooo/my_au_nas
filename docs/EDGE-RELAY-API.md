# my_au_nas 户外边缘连接网关（Edge Gateway）开发接入指南

已有 HTTP 接口的安卓应用，优先选 **模式 B**；需要保留原生 TCP 协议、自己处理加密和消息边界的客户端，选 **模式 A**。两种模式共用一个公网入口，不必给每个后端开放公网端口。

## 1. 架构与接入顺序

```text
户外客户端 ── 公网 IPv6 · TLS 1.3 · edge.example.com:29443 ── OPPO 上的 Hub
  ├─ WSS   /edge-relay/v1/dial?id=<app_id>  → TCP 字节流 → 已登记的 TCP 服务
  ├─ HTTPS /edge-proxy/<app_id>/*            → HTTP 请求  → 已登记的业务后端
  └─ HTTPS /api/edge/apps…                   → 管理应用、轮换令牌、读取统计
```

公网只开放网关的 TCP 端口，默认 `:29443`（`HUB_TLS_PORT`）。域名的 AAAA 记录应指向网关，客户端网络须能访问该 IPv6 地址。下文客户端要求 TLS 1.3；服务端是否禁用了旧协议需另行核验。局域网明文监听器不应暴露到公网。

| 选择 | 创建时的 `kind` | 客户端凭据 | 后端实际收到 |
| --- | --- | --- | --- |
| A：TCP 零知识隧道 | `tcp_tunnel` | 必须使用该应用令牌 | 原始 TCP 字节，不含 WebSocket 帧头 |
| B：私有反代 | `http_proxy` | 应用令牌，可另带业务凭据 | 去掉应用前缀的 HTTP 请求 |
| B：公开业务 | `http_proxy` 且 `public_mode=true` | 由后端验证用户身份 | 去掉应用前缀的 HTTP 请求及业务凭据 |

**第一次联调**：在 OPPO 启动第 3 节的健康检查服务 → 管理员按第 4 节创建应用 → 开发者领取入口和证书指纹，私有接入另领应用令牌 → 按第 5 或第 6 节从户外请求，预期得到 `{"ok":true}`。示例域名、尖括号占位符和统计值均需按实际部署替换。

## 2. 安全红线

### 上游地址与防 SSRF

创建应用和实际转发时都会检查上游。客户端只能选择已登记的应用 ID，不能指定临时目标。以下规则适用于管理 API 创建的动态应用。

| 上游 | 允许范围 | 合法示例 |
| --- | --- | --- |
| OPPO 本机 | 回环地址仅限端口 **18000–19999**，含两端 | `127.0.0.1:18080`、`[::1]:18080` |
| 局域网 IPv4 | [RFC 1918](https://www.rfc-editor.org/rfc/rfc1918.html)：`10.0.0.0/8`、`172.16.0.0/12`、`192.168.0.0/16` | `192.168.1.20:8080` |
| 局域网 IPv6 | [ULA](https://www.rfc-editor.org/rfc/rfc4193.html)：`fc00::/7` | `[fd12::20]:8080` |

- **所有目标**均禁止端口 `0`、`1883`、`3000`、`5244`、`5245`、`5248`、`8022`、`8023`、`29443`，以及配置中的 `HUB_PORT` 和 `HUB_TLS_PORT`。端口禁令优先于地址允许列表。
- `upstream` 只填纯数字 `IP:端口`，IPv6 加方括号。不接受协议、路径、域名（包括 `localhost`）、公网 IP、链路本地、未指定地址、多播或 IPv4 映射的 IPv6 地址。
- HTTP 反代不会自动跟随上游重定向。**公网 HTTPS 在网关终止，网关到上游目前固定用 HTTP**，不能填写 `https://` 或直接挂只接受 HTTPS 的后端。敏感业务优先使用回环；需要端到端加密时，可在模式 A 内运行自己的安全协议。

### 凭据、证书与失败处理

- 管理员凭据只用于管理 API。应用令牌由 32 个随机字节编码为 64 个十六进制字符。应用账本 `edge_gateway.json` 对令牌只保存 SHA-256 哈希 `token_sha256`，不保存明文。仅创建和轮换时返回新明文，丢失就轮换。不要把令牌、管理密钥写进源码、APK、日志或截图。
- `cert_pin` 是 **TLS 叶证书完整 DER 字节的 SHA-256**：256 比特，表示为 **64 个十六进制字符**，无冒号。它不是令牌，也不是公钥摘要。通过可信管理渠道核对指纹；自签部署另取公开证书 `server.crt`（PEM），绝不分发 `server.key`。连接域名必须在证书的备用名称（SAN）中。指纹为空、不符或证书过期均停止连接；换证后重新核对并分发。
- 未知、禁用、类型不符的代理应用及私有鉴权失败通常返回**空正文 404**。隧道升级前也可能隐身返回 404，升级后则看错误帧。不要用连续重试来判断应用是否存在。
- 非回环来源按 IPv4 单地址或 IPv6 **/64** 前缀累计鉴权失败。5 分钟内累计 5 次触发封禁，首次 15 分钟，保留计数期间再次触发为 24 小时；成功鉴权会清除对应失败及封禁次数记录。封禁期间返回 `429`，同一 IPv6 前缀下的设备可能一起受影响。

## 3. 在 OPPO 上运行最小后端

PocketBase、Go、Python 或 Node.js 都可作为安卓应用后端。让服务只监听 OPPO 的 `127.0.0.1:18080`，不要绑定 `0.0.0.0`。以下命令在已安装 Python 3 的 OPPO 终端前台运行，按 Ctrl+C 停止。它只提供无敏感数据的探活接口，不提供文件浏览或用户登录。

```sh
python3 - <<'PY'
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit

class Health(BaseHTTPRequestHandler):
    def do_GET(self):
        if urlsplit(self.path).path != "/health":
            return self.send_error(404)
        body = b'{"ok":true}'
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass  # 演示服务不记录请求地址和查询参数

ThreadingHTTPServer(("127.0.0.1", 18080), Health).serve_forever()
PY
```

另开一个 OPPO 终端执行 `curl -i http://127.0.0.1:18080/health`，应返回 `200` 和 `{"ok":true}`。先确认这一跳，再查网关。户外手机访问的是网关域名，手机上的 `127.0.0.1` 指向手机自己。

## 4. 管理端 API

以下路径相对于 `https://edge.example.com:29443`。仅 Hub 管理员可调用，访客无权访问。POST 使用 `Content-Type: application/json`，不要添加未定义字段。

| 方法与路径 | 用途 | 请求体 |
| --- | --- | --- |
| `GET /api/edge/apps` | 查询入口、指纹、应用与统计 | 无 |
| `POST /api/edge/apps/create` | 注册并立即启用应用 | `id`、`name`、`kind`、`upstream`，可选 `public_mode`、`max_conns` |
| `POST /api/edge/apps/toggle` | 启用或停用 | `id`、`enabled` |
| `POST /api/edge/apps/rotate_token` | 轮换应用令牌 | `id` |
| `POST /api/edge/apps/delete` | 删除应用登记 | `id` |

### 4.1 公网管理请求怎么签名

使用 `X-Hub-Token: <管理员令牌>` 或 `Authorization: Bearer <管理员令牌>`，二选一。公网 TLS 默认启用 `STRICT_HMAC=1`，**只带管理员令牌不够**。优先复用 Hub 管理客户端；自行接入时，每次请求按下列顺序计算：

1. `X-Timestamp` 为十进制 Unix 秒，与服务器相差不超过 60 秒。`X-Nonce` 为每次新生成的随机串，8–128 字节，重试也要更新。
2. 对实际发送的请求体字节计算 SHA-256 小写十六进制摘要，建议随 `X-Content-SHA256` 发送。无请求体的 GET 对空字节串计算，不是对 `{}` 计算。
3. 按下式用独立的 `HUB_HMAC_SECRET` 签名，结果填入 `X-Signature`。竖线是字面分隔符，不加空格或换行；路径含原始查询串，不含协议、主机和端口。签名后不要重新排版 JSON。

```text
待签名文本 = 大写方法|路径及查询串|X-Timestamp|X-Nonce|请求体摘要
X-Signature = 小写十六进制(HMAC-SHA256(HUB_HMAC_SECRET, UTF-8(待签名文本)))
```

此签名只用于上述管理请求，不要把 Hub 凭据发到 `/edge-relay/` 或 `/edge-proxy/`。

### 4.2 查询应用

`GET /api/edge/apps` 不带请求体。以下为已有一个应用时的响应：

```json
{
  "ok": true,
  "ddns_host": "edge.example.com",
  "tls_port": 29443,
  "cert_pin": "<叶证书的64字符十六进制指纹>",
  "local_biz_port_range": "18000-19999",
  "apps": [
    {
      "id": "notes-api",
      "name": "笔记后端",
      "kind": "http_proxy",
      "upstream": "127.0.0.1:18080",
      "public_mode": false,
      "enabled": true,
      "max_conns": 4,
      "created_at": 1767225600,
      "public_url": "https://edge.example.com:29443/edge-proxy/notes-api/",
      "active_conns": 0,
      "total_requests": 1,
      "bytes_in": 0,
      "bytes_out": 11
    }
  ]
}
```

`created_at` 是 Unix 秒。统计保存在进程内，分别表示当前占用的并发槽位、累计获得槽位的次数、入站和出站业务字节；不是成功请求数或完整网络流量。未配置 `DDNS_HOSTNAME` 时 `public_url` 为空。列表不返回令牌或其哈希。

### 4.3 创建应用

`POST /api/edge/apps/create` 私有反代请求：

```json
{
  "id": "notes-api",
  "name": "笔记后端",
  "kind": "http_proxy",
  "upstream": "127.0.0.1:18080",
  "public_mode": false,
  "max_conns": 4
}
```

响应：

```json
{
  "ok": true,
  "id": "notes-api",
  "kind": "http_proxy",
  "upstream": "127.0.0.1:18080",
  "public_mode": false,
  "token": "<仅此次返回的应用令牌>",
  "public_url": "https://edge.example.com:29443/edge-proxy/notes-api/",
  "cert_pin": "<叶证书的64字符十六进制指纹>"
}
```

- `id` 区分大小写，限 3–64 个 ASCII 字母、数字、下划线或连字符，保留 `v1`、`admin`、`api`、`health`、`status`、`dial`。`name` 为 1–64 个字符。最多登记 64 个应用。
- `max_conns` 默认 4，非负整数会被限制在 1–16。`public_mode` 默认 `false`，只有 `http_proxy` 可开启。`toggle` 只改启用状态，不改上游、类型或公开模式。

要运行模式 A 的示例，用同一接口另建一个隧道：

```json
{"id":"notes-tcp-tunnel","name":"探活隧道","kind":"tcp_tunnel","upstream":"127.0.0.1:18080"}
```

响应：

```json
{
  "ok": true,
  "id": "notes-tcp-tunnel",
  "kind": "tcp_tunnel",
  "upstream": "127.0.0.1:18080",
  "public_mode": false,
  "token": "<隧道专属令牌>",
  "public_url": "wss://edge.example.com:29443/edge-relay/v1/dial?id=notes-tcp-tunnel",
  "cert_pin": "<叶证书的64字符十六进制指纹>"
}
```

即便指向同一个后端，两个应用也不能混用令牌。隧道会直通整个 TCP 服务，不会套用 HTTP 反代的路径或凭据处理规则。仅在联调需要时创建。

### 4.4 停用或恢复

`POST /api/edge/apps/toggle` 请求（恢复时改为 `true`）：

```json
{"id":"notes-api","enabled":false}
```

响应：

```json
{"ok":true,"id":"notes-api","enabled":false}
```

### 4.5 轮换令牌

`POST /api/edge/apps/rotate_token` 请求：

```json
{"id":"notes-api"}
```

响应：

```json
{"ok":true,"id":"notes-api","token":"<新应用令牌>"}
```

后续鉴权须使用新令牌，旧令牌和保存旧令牌的 Cookie 不再有效。轮换不会给公开应用开启鉴权，也不会改变启用状态。停用、轮换或删除都不能当作强制断开已建立隧道的手段。

### 4.6 删除登记

`POST /api/edge/apps/delete` 请求（示例为联调结束后移除隧道）：

```json
{"id":"notes-tcp-tunnel"}
```

响应：

```json
{"ok":true,"deleted":"notes-tcp-tunnel"}
```

这只删除网关登记，不停止后端，也不删除业务数据。只想临时关闭时使用 `toggle`。以上管理操作为独立示例，联调前确认对应应用仍存在且已启用。

常见管理错误：`400` 参数或上游不合规，`403` 非管理员，`404` 应用不存在或公网管理鉴权失败，`409` ID 重复。例如重复创建会返回：

```json
{"ok":false,"error":"该应用 ID 已存在"}
```
