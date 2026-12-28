//! Prism Go 零知识 WebSocket 盲中继（`dsh-go-relay/1` · 模式 A 局域网直转）。
//!
//! 职责边界与安全不变式（已通过独立白盒红队安全审计并清零全部高/中危项）：
//! 1. **严格隐身与默认 Fail-Closed**：`handle_dial` 不使用前置强制 `WebSocketUpgrade`/`Query`
//!    提取器，按「配置启用 → 预检头 → 未鉴权握手闸门 → WS 升级」顺序校验；未启用、配置不合法
//!    或普通 HTTP 探测一律返回空正文 `404 Not Found`，不暴露 WebSocket 端点指纹。
//! 2. **防 SSRF 与防自反代理**：上游地址仅从本地 `nas.env` 白名单解析，只允许 RFC1918 私网
//!    IPv4 或 IPv6 ULA（显式拒绝回环、链路本地 `169.254/16`、多播、IPv4-mapped IPv6、域名与
//!    公网 IP），并禁止转发至本机高危服务端口（1883/3000/5244/5245/5248/8022/8023/29443 及
//!    动态 `HUB_PORT`/`HUB_TLS_PORT`）。
//! 3. **双层并发与防爆破闸门**：
//!    - 挂在 `auth::outer_net_guard` 之下（天然继承 IPv6 `/64` 封禁与 TLS 128 并发闸门）；
//!    - 升级前施加全局未鉴权握手上限 `PENDING_HANDSHAKES(8)`，首帧超时 3 秒，杜绝未鉴权升级 DoS；
//!    - 拒绝重复 `X-Prism-Relay-Auth` 头；未带预检头时不在升级前泄露 `?id=` 命中与否，消除枚举 Oracle；
//!    - 正式中继独立限制最大并发连接数（默认 4，硬上限 16），单帧 <= 2 MiB，所有异步写操作均带
//!      10 秒有界超时，防止慢读或半开连接永久锁死并发槽位。
//! 4. **零知识透传**：鉴权通过并连通上游后，仅在 WebSocket Binary 帧与局域网原生 TCP 字节流
//!    之间做双向透传，不解析、不解密、不落盘任何 Noise IK 密文载荷。

use crate::edge_gateway::{self, AppMetrics};
use crate::security::{constant_time_eq, SecurityGuard};
use axum::extract::ws::{CloseFrame, Message, WebSocket, WebSocketUpgrade};
use axum::extract::ConnectInfo;
use axum::http::{HeaderMap, StatusCode, Uri};
use axum::response::{IntoResponse, Response};
use axum::routing::get;
use axum::{Extension, Router};
use futures_util::{SinkExt, StreamExt};
use serde::Deserialize;
use serde_json::json;
use std::collections::HashMap;
use std::fmt;
use std::fs::File;
use std::io::Read;
use std::net::{IpAddr, SocketAddr};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpStream;

const MAX_DIAL_FRAME_BYTES: usize = 4096;
const MAX_WS_MESSAGE_BYTES: usize = 2 * 1024 * 1024;
const DIAL_TIMEOUT: Duration = Duration::from_secs(3);
const UPSTREAM_CONNECT_TIMEOUT: Duration = Duration::from_secs(5);
const WRITE_TIMEOUT: Duration = Duration::from_secs(10);
const CLOSE_TIMEOUT: Duration = Duration::from_secs(3);
const IDLE_TIMEOUT: Duration = Duration::from_secs(600);
const DEFAULT_MAX_CONNS: usize = 4;
const HARD_MAX_CONNS: usize = 16;
const MAX_PENDING_HANDSHAKES: usize = 8;
const TCP_READ_BUF_BYTES: usize = 32 * 1024;
const SELF_PROTECTED_PORTS: [u16; 8] = [1883, 3000, 5244, 5245, 5248, 8022, 8023, 29443];

static ACTIVE_STATIC_RELAYS: AtomicUsize = AtomicUsize::new(0);
static ACTIVE_DYNAMIC_RELAYS: AtomicUsize = AtomicUsize::new(0);
static PENDING_HANDSHAKES: AtomicUsize = AtomicUsize::new(0);

#[derive(Clone)]
struct RelayConfig {
    token: String,
    targets: HashMap<String, SocketAddr>,
    max_conns: usize,
}

impl fmt::Debug for RelayConfig {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("RelayConfig")
            .field("token", &"[REDACTED]")
            .field("targets_count", &self.targets.len())
            .field("max_conns", &self.max_conns)
            .finish()
    }
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct DialFrame {
    #[serde(rename = "type")]
    msg_type: String,
    v: u8,
    target: String,
    auth: String,
}

/// RAII 并发槽位守卫：任意退出路径（正常断开、超时、panic、优雅退出）都自动归还计数。
struct RelaySlotGuard {
    counter: &'static AtomicUsize,
}

impl RelaySlotGuard {
    fn try_acquire(counter: &'static AtomicUsize, max_conns: usize) -> Option<Self> {
        let mut cur = counter.load(Ordering::Acquire);
        loop {
            if cur >= max_conns {
                return None;
            }
            match counter.compare_exchange_weak(cur, cur + 1, Ordering::AcqRel, Ordering::Acquire) {
                Ok(_) => return Some(Self { counter }),
                Err(actual) => cur = actual,
            }
        }
    }
}

impl Drop for RelaySlotGuard {
    fn drop(&mut self) {
        self.counter.fetch_sub(1, Ordering::AcqRel);
    }
}

/// 仅挂载在 `auth::outer_net_guard` 之下、`auth::guard` 之外的盲中继路由。
/// 同时提供既有 `/prism-relay/v1/dial`（100% 兼容 Prism Go）与通用 `/edge-relay/v1/dial`。
pub fn routes() -> Router {
    Router::new()
        .route("/prism-relay/v1/dial", get(handle_dial))
        .route("/edge-relay/v1/dial", get(handle_dial))
}

fn is_valid_key_hash(s: &str) -> bool {
    (16..=128).contains(&s.len())
        && s.bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

fn is_allowed_upstream_addr(addr: SocketAddr, extra_blocked_ports: &[u16]) -> bool {
    let port = addr.port();
    if port == 0
        || SELF_PROTECTED_PORTS.contains(&port)
        || extra_blocked_ports.contains(&port)
    {
        return false;
    }
    match addr.ip() {
        IpAddr::V4(v4) => {
            // 仅允许 RFC1918 私网地址，拒绝回环(127/8)、链路本地(169.254/16)、0.0.0.0、广播与多播。
            v4.is_private()
                && !v4.is_loopback()
                && !v4.is_link_local()
                && !v4.is_unspecified()
                && !v4.is_multicast()
                && !v4.is_broadcast()
        }
        IpAddr::V6(v6) => {
            // 显式拒绝 IPv4-mapped IPv6、回环、未指定与多播地址，仅允许 IPv6 ULA (fc00::/7)。
            if v6.to_ipv4_mapped().is_some()
                || v6.is_loopback()
                || v6.is_unspecified()
                || v6.is_multicast()
            {
                return false;
            }
            let seg0 = v6.segments()[0];
            (seg0 & 0xfe00) == 0xfc00
        }
    }
}

fn parse_targets(raw: &str, extra_blocked_ports: &[u16]) -> HashMap<String, SocketAddr> {
    let mut map = HashMap::new();
    for entry in raw.split(',') {
        let trimmed = entry.trim();
        if trimmed.is_empty() {
            continue;
        }
        let Some((id, addr_str)) = trimmed.split_once('=') else {
            continue;
        };
        let id = id.trim();
        let addr_str = addr_str.trim();
        if !is_valid_key_hash(id) {
            continue;
        }
        let Ok(addr) = addr_str.parse::<SocketAddr>() else {
            continue;
        };
        if is_allowed_upstream_addr(addr, extra_blocked_ports) {
            map.insert(id.to_string(), addr);
        }
    }
    map
}

fn load_config_from_map(env: &HashMap<String, String>) -> Option<RelayConfig> {
    if env.get("PRISM_RELAY_ENABLED").map(|s| s.trim()) != Some("1") {
        return None;
    }
    let token = env.get("PRISM_RELAY_TOKEN")?.trim();
    if token.len() < 16 || token.len() > 256 {
        return None;
    }
    // 基础弱熵拦截（防止全重复字符等明显弱口令）。
    if token.bytes().all(|b| b == token.as_bytes()[0]) {
        return None;
    }
    // 强制令牌与 Hub 主凭据隔离，防止凭据混用扩大攻击面。
    for forbidden in ["HUB_API_TOKEN", "HUB_HMAC_SECRET", "HUB_VIEWER_TOKEN"] {
        if let Some(other) = env.get(forbidden).map(|s| s.trim()).filter(|s| !s.is_empty()) {
            if constant_time_eq(token, other) {
                return None;
            }
        }
    }
    let mut extra_blocked = Vec::new();
    for key in ["HUB_PORT", "HUB_TLS_PORT"] {
        if let Some(p) = env.get(key).and_then(|v| v.trim().parse::<u16>().ok()) {
            extra_blocked.push(p);
        }
    }
    let targets = parse_targets(
        env.get("PRISM_RELAY_TARGETS").map(String::as_str).unwrap_or(""),
        &extra_blocked,
    );
    if targets.is_empty() {
        return None;
    }
    let max_conns = env
        .get("PRISM_RELAY_MAX_CONNS")
        .and_then(|v| v.trim().parse::<usize>().ok())
        .unwrap_or(DEFAULT_MAX_CONNS)
        .clamp(1, HARD_MAX_CONNS);
    Some(RelayConfig {
        token: token.to_string(),
        targets,
        max_conns,
    })
}

fn is_valid_query_id(s: &str) -> bool {
    (3..=128).contains(&s.len())
        && s.bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

fn extract_query_id(uri: &Uri) -> Result<Option<String>, ()> {
    let Some(query) = uri.query() else {
        return Ok(None);
    };
    let mut found: Option<String> = None;
    for pair in query.split('&') {
        if let Some((k, v)) = pair.split_once('=') {
            if k == "id" {
                if found.is_some() {
                    return Err(());
                }
                let v = v.trim();
                if v.is_empty() || !is_valid_query_id(v) {
                    return Err(());
                }
                found = Some(v.to_string());
            }
        }
    }
    Ok(found)
}

fn generate_stream_id() -> String {
    let mut buf = [0u8; 8];
    if File::open("/dev/urandom")
        .and_then(|mut f| f.read_exact(&mut buf))
        .is_ok()
    {
        return hex::encode(buf);
    }
    let nanos = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_nanos() as u64)
        .unwrap_or(0);
    format!("{nanos:016x}")
}

/// 严格顺序：先查开关与配置（未开启直接裸 404），再做可选预检头与未鉴权握手闸门，最后才处理 WS 升级。
async fn handle_dial(
    ConnectInfo(peer): ConnectInfo<SocketAddr>,
    uri: Uri,
    headers: HeaderMap,
    security: Option<Extension<Arc<SecurityGuard>>>,
    ws: Option<WebSocketUpgrade>,
) -> Response {
    let Some(Extension(security)) = security else {
        return StatusCode::NOT_FOUND.into_response();
    };
    let env = crate::load_env();
    let static_cfg = load_config_from_map(&env);
    let store = edge_gateway::global();
    let has_dynamic = store.has_any_enabled("tcp_tunnel");
    if static_cfg.is_none() && !has_dynamic {
        return StatusCode::NOT_FOUND.into_response();
    }

    let Ok(expected_target) = extract_query_id(&uri) else {
        return StatusCode::NOT_FOUND.into_response();
    };

    let ip = peer.ip();
    // 支持 X-Relay-Auth（新标准）与 X-Prism-Relay-Auth（兼容 Prism Go），拒绝重复头；
    // 若同时携带 ?id=，仅针对该目标对应凭据校验，杜绝单应用 Token 跨目标枚举。
    let mut header_vals: Vec<&axum::http::HeaderValue> =
        headers.get_all("x-relay-auth").iter().collect();
    header_vals.extend(headers.get_all("x-prism-relay-auth").iter());
    if !header_vals.is_empty() {
        if header_vals.len() > 1 {
            security.record_auth_failure(ip, "prism_relay_duplicate_auth_header");
            return StatusCode::NOT_FOUND.into_response();
        }
        let provided = header_vals[0].to_str().unwrap_or("").trim();
        let matched = if let Some(ref id) = expected_target {
            if let Some(rec) = store.get_enabled(id, "tcp_tunnel") {
                edge_gateway::EdgeGatewayStore::verify_app_token(&rec, provided)
            } else if let Some(ref cfg) = static_cfg {
                cfg.targets.contains_key(id) && !provided.is_empty() && constant_time_eq(provided, &cfg.token)
            } else {
                false
            }
        } else {
            let ok_static = static_cfg
                .as_ref()
                .is_some_and(|c| !provided.is_empty() && constant_time_eq(provided, &c.token));
            let ok_dynamic = store.verify_token_for_any_enabled("tcp_tunnel", provided);
            ok_static || ok_dynamic
        };
        if !matched {
            security.record_auth_failure(ip, "prism_relay_header_auth_failed");
            return StatusCode::NOT_FOUND.into_response();
        }
    }

    // 非 WebSocket 普通 HTTP 探测同样返回空正文 404（不暴露 400/426 升级提示）。
    let Some(ws) = ws else {
        return StatusCode::NOT_FOUND.into_response();
    };

    // 升级前强制占用未鉴权握手槽位，防止大量空 WS 升级打爆内存/句柄。
    let Some(pending_guard) = RelaySlotGuard::try_acquire(&PENDING_HANDSHAKES, MAX_PENDING_HANDSHAKES)
    else {
        return StatusCode::NOT_FOUND.into_response();
    };

    ws.max_message_size(MAX_WS_MESSAGE_BYTES)
        .max_frame_size(MAX_WS_MESSAGE_BYTES)
        .on_upgrade(move |socket| async move {
            run_relay_session(socket, ip, static_cfg, expected_target, security, pending_guard).await;
        })
}

async fn send_error_and_close(socket: &mut WebSocket, code: &str, message: &str) {
    let payload = json!({
        "type": "error",
        "code": code,
        "message": message,
    })
    .to_string();
    let _ = tokio::time::timeout(CLOSE_TIMEOUT, socket.send(Message::Text(payload))).await;
    let _ = tokio::time::timeout(
        CLOSE_TIMEOUT,
        socket.send(Message::Close(Some(CloseFrame {
            code: 1008,
            reason: code.to_string().into(),
        }))),
    )
    .await;
}

async fn run_relay_session(
    mut socket: WebSocket,
    ip: IpAddr,
    static_cfg: Option<RelayConfig>,
    expected_target: Option<String>,
    security: Arc<SecurityGuard>,
    pending_guard: RelaySlotGuard,
) {
    let shutdown = crate::process::shutdown_signal();
    tokio::pin!(shutdown);

    // 1. 严格 3 秒首帧 JSON 握手（同时响应服务退出信号）。
    let first_msg = tokio::select! {
        _ = &mut shutdown => {
            let _ = tokio::time::timeout(CLOSE_TIMEOUT, socket.send(Message::Close(None))).await;
            return;
        }
        res = tokio::time::timeout(DIAL_TIMEOUT, socket.recv()) => res,
    };
    let dial_text = match first_msg {
        Ok(Some(Ok(Message::Text(text)))) if text.len() <= MAX_DIAL_FRAME_BYTES => text,
        _ => {
            security.record_auth_failure(ip, "prism_relay_dial_timeout_or_invalid");
            send_error_and_close(&mut socket, "unauthorized", "invalid dial frame").await;
            return;
        }
    };

    let Ok(dial) = serde_json::from_str::<DialFrame>(&dial_text) else {
        security.record_auth_failure(ip, "prism_relay_malformed_dial_json");
        send_error_and_close(&mut socket, "unauthorized", "malformed dial frame").await;
        return;
    };

    if dial.msg_type != "dial"
        || dial.v != 1
        || expected_target
            .as_deref()
            .is_some_and(|exp| exp != dial.target)
    {
        security.record_auth_failure(ip, "prism_relay_auth_failed");
        send_error_and_close(&mut socket, "unauthorized", "invalid credentials").await;
        return;
    }

    // 优先匹配动态账本中的 tcp_tunnel 应用，未命中再回退 nas.env 静态配置；
    // 所有鉴权或未知目标失败一律返回统一文案 ("unauthorized", "invalid credentials") 消除枚举 Oracle；
    // 动静态使用独立全局并发计数器，防止动态应用饿死静态 Prism Go 通道。
    let store = edge_gateway::global();
    let mut app_metrics: Option<Arc<AppMetrics>> = None;
    let mut _app_conn_guard: Option<edge_gateway::AppConnGuard> = None;
    let (upstream_addr, global_counter, global_max_conns) = if let Some(rec) =
        store.get_enabled(&dial.target, "tcp_tunnel")
    {
        if !edge_gateway::EdgeGatewayStore::verify_app_token(&rec, dial.auth.trim()) {
            security.record_auth_failure(ip, "prism_relay_auth_failed");
            send_error_and_close(&mut socket, "unauthorized", "invalid credentials").await;
            return;
        }
        let Ok(addr) = rec.upstream.parse::<SocketAddr>() else {
            send_error_and_close(&mut socket, "host-offline", "target host unreachable").await;
            return;
        };
        let env = crate::load_env();
        let extra = edge_gateway::extra_blocked_hub_ports(&env);
        if !edge_gateway::is_allowed_upstream_addr(addr, &extra) {
            send_error_and_close(&mut socket, "unauthorized", "invalid credentials").await;
            return;
        }
        let m = store.metrics_for(&rec.id);
        let Some(ag) = m.try_acquire_conn(rec.max_conns) else {
            send_error_and_close(&mut socket, "busy", "relay capacity reached").await;
            return;
        };
        app_metrics = Some(m);
        _app_conn_guard = Some(ag);
        (addr, &ACTIVE_DYNAMIC_RELAYS, HARD_MAX_CONNS)
    } else if let Some(ref cfg) = static_cfg {
        if !constant_time_eq(dial.auth.trim(), &cfg.token) {
            security.record_auth_failure(ip, "prism_relay_auth_failed");
            send_error_and_close(&mut socket, "unauthorized", "invalid credentials").await;
            return;
        }
        let Some(&addr) = cfg.targets.get(&dial.target) else {
            security.record_auth_failure(ip, "prism_relay_auth_failed");
            send_error_and_close(&mut socket, "unauthorized", "invalid credentials").await;
            return;
        };
        (addr, &ACTIVE_STATIC_RELAYS, cfg.max_conns)
    } else {
        security.record_auth_failure(ip, "prism_relay_auth_failed");
        send_error_and_close(&mut socket, "unauthorized", "invalid credentials").await;
        return;
    };

    // 2. 申请对应隔离域的全局并发槽位，随后释放未鉴权握手槽位。
    let Some(_slot) = RelaySlotGuard::try_acquire(global_counter, global_max_conns) else {
        send_error_and_close(&mut socket, "busy", "relay capacity reached").await;
        return;
    };
    drop(pending_guard);

    // 3. 发起局域网白名单上游 TCP 连接（5 秒超时 + TCP_NODELAY + 响应退出信号）。
    let connect_res = tokio::select! {
        _ = &mut shutdown => {
            let _ = tokio::time::timeout(CLOSE_TIMEOUT, socket.send(Message::Close(None))).await;
            return;
        }
        res = tokio::time::timeout(UPSTREAM_CONNECT_TIMEOUT, TcpStream::connect(upstream_addr)) => res,
    };
    let tcp_stream = match connect_res {
        Ok(Ok(stream)) => {
            let _ = stream.set_nodelay(true);
            stream
        }
        _ => {
            send_error_and_close(&mut socket, "host-offline", "target host unreachable").await;
            return;
        }
    };

    // 4. 鉴权与上游均就绪：重置该 IP 失败计数并发送 ready 首帧（写带超时）。
    security.record_auth_success(ip);
    let stream_id = generate_stream_id();
    security.log_audit(ip, "prism_relay_ready", &format!("stream={stream_id}"));

    let ready_payload = json!({
        "type": "ready",
        "streamId": stream_id,
    })
    .to_string();
    if !matches!(
        tokio::time::timeout(WRITE_TIMEOUT, socket.send(Message::Text(ready_payload))).await,
        Ok(Ok(()))
    ) {
        return;
    }

    // 5. 纯二进制帧 ↔ 局域网原生 TCP 字节流双向透传（所有异步写均带 10s 有界超时，杜绝慢读锁槽）。
    let (mut ws_tx, mut ws_rx) = socket.split();
    let (mut tcp_rx, mut tcp_tx) = tcp_stream.into_split();
    let mut tcp_buf = vec![0u8; TCP_READ_BUF_BYTES];
    let idle = tokio::time::sleep(IDLE_TIMEOUT);
    tokio::pin!(idle);

    loop {
        tokio::select! {
            _ = &mut shutdown => {
                let _ = tokio::time::timeout(CLOSE_TIMEOUT, ws_tx.send(Message::Close(None))).await;
                break;
            }
            _ = &mut idle => {
                let _ = tokio::time::timeout(CLOSE_TIMEOUT, ws_tx.send(Message::Close(None))).await;
                break;
            }
            ws_item = ws_rx.next() => {
                match ws_item {
                    Some(Ok(Message::Binary(data))) => {
                        idle.as_mut().reset(tokio::time::Instant::now() + IDLE_TIMEOUT);
                        if let Some(ref m) = app_metrics {
                            m.add_bytes_in(data.len() as u64);
                        }
                        if !matches!(
                            tokio::time::timeout(WRITE_TIMEOUT, tcp_tx.write_all(&data)).await,
                            Ok(Ok(()))
                        ) {
                            let _ = tokio::time::timeout(CLOSE_TIMEOUT, ws_tx.send(Message::Close(None))).await;
                            break;
                        }
                    }
                    Some(Ok(Message::Ping(p))) => {
                        idle.as_mut().reset(tokio::time::Instant::now() + IDLE_TIMEOUT);
                        if !matches!(
                            tokio::time::timeout(WRITE_TIMEOUT, ws_tx.send(Message::Pong(p))).await,
                            Ok(Ok(()))
                        ) {
                            break;
                        }
                    }
                    Some(Ok(Message::Pong(_))) => {
                        idle.as_mut().reset(tokio::time::Instant::now() + IDLE_TIMEOUT);
                    }
                    Some(Ok(Message::Close(_))) | None => {
                        break;
                    }
                    // 透传阶段仅允许二进制 Noise 帧与控制帧，拒绝非预期文本帧。
                    Some(Ok(Message::Text(_))) | Some(Err(_)) => {
                        let _ = tokio::time::timeout(CLOSE_TIMEOUT, ws_tx.send(Message::Close(None))).await;
                        break;
                    }
                }
            }
            tcp_res = tcp_rx.read(&mut tcp_buf) => {
                match tcp_res {
                    Ok(0) | Err(_) => {
                        let _ = tokio::time::timeout(CLOSE_TIMEOUT, ws_tx.send(Message::Close(None))).await;
                        break;
                    }
                    Ok(n) => {
                        idle.as_mut().reset(tokio::time::Instant::now() + IDLE_TIMEOUT);
                        if let Some(ref m) = app_metrics {
                            m.add_bytes_out(n as u64);
                        }
                        if !matches!(
                            tokio::time::timeout(WRITE_TIMEOUT, ws_tx.send(Message::Binary(tcp_buf[..n].to_vec()))).await,
                            Ok(Ok(()))
                        ) {
                            break;
                        }
                    }
                }
            }
        }
    }

    let _ = tokio::time::timeout(CLOSE_TIMEOUT, tcp_tx.shutdown()).await;
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_targets_enforces_lan_allowlist_and_blocks_ssrf() {
        let raw = concat!(
            "example_target_key_hash_0123456789abcdef=192.168.1.10:60404,",
            "evil_public_ip_hash_123456=8.8.8.8:60404,",
            "evil_domain_hash_123456=example.com:60404,",
            "evil_loopback_hash_123456=127.0.0.1:60404,",
            "evil_linklocal_hash_123456=169.254.1.10:60404,",
            "evil_priv_hub_hash_123456=192.168.1.20:5245,",
            "evil_priv_adg_hash_123456=192.168.1.20:3000,",
            "evil_priv_ssh_hash_123456=192.168.1.20:8023,",
            "evil_v4mapped_hash_123456=[::ffff:192.168.1.10]:60404,",
            "evil_dynamic_port_1234567=192.168.1.20:39443,",
            "short=192.168.1.10:60404,",
            "valid_ula_target_12345678=[fd12::4]:60404"
        );
        let parsed = parse_targets(raw, &[39443]);
        assert_eq!(parsed.len(), 2);
        assert_eq!(
            parsed.get("example_target_key_hash_0123456789abcdef"),
            Some(&"192.168.1.10:60404".parse().unwrap())
        );
        assert_eq!(
            parsed.get("valid_ula_target_12345678"),
            Some(&"[fd12::4]:60404".parse().unwrap())
        );
    }

    #[test]
    fn load_config_is_fail_closed_and_isolated_from_hub_tokens() {
        let mut env = HashMap::new();
        env.insert("PRISM_RELAY_ENABLED".into(), "1".into());
        env.insert("PRISM_RELAY_TOKEN".into(), "very-strong-relay-token-123456".into());
        env.insert(
            "PRISM_RELAY_TARGETS".into(),
            "example_target_key_hash_0123456789abcdef=192.168.1.10:60404".into(),
        );
        env.insert("HUB_API_TOKEN".into(), "separate-hub-token-999999".into());

        // 正常配置通过且 Debug 不泄露明文令牌
        let cfg = load_config_from_map(&env).expect("valid config");
        assert_eq!(cfg.max_conns, DEFAULT_MAX_CONNS);
        assert!(!format!("{cfg:?}").contains("very-strong-relay-token"));

        // 与 HUB_API_TOKEN 相同则拒绝
        let mut same = env.clone();
        same.insert("HUB_API_TOKEN".into(), "very-strong-relay-token-123456".into());
        assert!(load_config_from_map(&same).is_none());

        // 关闭开关则拒绝
        let mut off = env.clone();
        off.insert("PRISM_RELAY_ENABLED".into(), "0".into());
        assert!(load_config_from_map(&off).is_none());

        // 过短口令或全重复字符拒绝
        let mut weak = env.clone();
        weak.insert("PRISM_RELAY_TOKEN".into(), "00000000000000000000".into());
        assert!(load_config_from_map(&weak).is_none());

        // 上限 clamp 校验
        let mut huge = env;
        huge.insert("PRISM_RELAY_MAX_CONNS".into(), "999".into());
        assert_eq!(load_config_from_map(&huge).unwrap().max_conns, HARD_MAX_CONNS);
    }

    #[test]
    fn slot_guard_enforces_limit_and_releases_on_drop() {
        static TEST_COUNTER: AtomicUsize = AtomicUsize::new(0);
        let g1 = RelaySlotGuard::try_acquire(&TEST_COUNTER, 2).expect("slot 1");
        let g2 = RelaySlotGuard::try_acquire(&TEST_COUNTER, 2).expect("slot 2");
        assert!(RelaySlotGuard::try_acquire(&TEST_COUNTER, 2).is_none());
        drop(g1);
        let g3 = RelaySlotGuard::try_acquire(&TEST_COUNTER, 2).expect("slot 3");
        drop(g2);
        drop(g3);
        assert_eq!(TEST_COUNTER.load(Ordering::Acquire), 0);
    }
}
