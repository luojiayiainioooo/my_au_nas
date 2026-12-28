//! 户外边缘连接网关（Edge Gateway）多应用账本、管理 API 与实时统计。
//!
//! 职责边界与安全不变式：
//! 1. **最小权限与仅存哈希**：每个接入应用拥有独立高熵令牌，磁盘账本 `edge_gateway.json`
//!    仅保存 `token_sha256`（权限 `0600`，原子替换落盘），绝不落盘明文令牌。
//! 2. **严格防 SSRF 与防自反代理**：
//!    - 仅允许两类上游目标：RFC1918 私网 IPv4 / IPv6 ULA，或 OPPO 本机受控业务端口段
//!      `127.0.0.1:18000..=19999` / `[::1]:18000..=19999`；
//!    - 永远拒绝域名（防 DNS Rebinding）、公网 IP、链路本地 `169.254/16`、多播/广播、
//!      IPv4-mapped IPv6 及本机敏感端口（1883/3000/5244/5245/5248/8022/8023/29443 与动态 Hub 端口）。
//! 3. **类型隔离**：`tcp_tunnel` 永不允许关闭令牌鉴权（强制 `public_mode=false`）；
//!    仅 `http_proxy` 允许管理员显式开启 `public_mode=true`，供安卓 App 业务后端自行接管用户登录。
//! 4. **仅管理员可管理**：所有 `/api/edge/apps*` 路由挂在 `auth::guard` 之下并二次强校验 `AuthRole::Admin`。

use crate::auth::AuthRole;
use crate::security::{constant_time_eq, sha256_hex};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Extension, Json, Router};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::fs::{self, File, OpenOptions};
use std::io::{Read, Write};
use std::net::{IpAddr, SocketAddr};
use std::os::unix::fs::OpenOptionsExt;
use std::path::PathBuf;
use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex, OnceLock, RwLock};
use std::time::{SystemTime, UNIX_EPOCH};

pub const SELF_PROTECTED_PORTS: [u16; 8] = [1883, 3000, 5244, 5245, 5248, 8022, 8023, 29443];
pub const LOCAL_BIZ_PORT_MIN: u16 = 18000;
pub const LOCAL_BIZ_PORT_MAX: u16 = 19999;
pub const DEFAULT_MAX_CONNS: usize = 4;
pub const HARD_MAX_CONNS: usize = 16;
const MAX_APPS: usize = 64;
const RESERVED_IDS: [&str; 6] = ["v1", "admin", "api", "health", "status", "dial"];

#[derive(Clone, Serialize, Deserialize, Debug)]
pub struct EdgeAppRecord {
    pub id: String,
    pub name: String,
    /// `"tcp_tunnel"` 或 `"http_proxy"`
    pub kind: String,
    pub upstream: String,
    pub token_sha256: String,
    #[serde(default)]
    pub public_mode: bool,
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default = "default_max_conns")]
    pub max_conns: usize,
    #[serde(default)]
    pub created_at: i64,
}

fn default_true() -> bool {
    true
}

fn default_max_conns() -> usize {
    DEFAULT_MAX_CONNS
}

#[derive(Default, Serialize, Deserialize)]
struct EdgeLedger {
    #[serde(default = "default_version")]
    version: u32,
    #[serde(default)]
    apps: Vec<EdgeAppRecord>,
}

fn default_version() -> u32 {
    1
}

#[derive(Default)]
pub struct AppMetrics {
    active_conns: AtomicUsize,
    total_requests: AtomicU64,
    bytes_in: AtomicU64,
    bytes_out: AtomicU64,
}

impl AppMetrics {
    pub fn try_acquire_conn(self: &Arc<Self>, max_conns: usize) -> Option<AppConnGuard> {
        let limit = max_conns.clamp(1, HARD_MAX_CONNS);
        let mut cur = self.active_conns.load(Ordering::Acquire);
        loop {
            if cur >= limit {
                return None;
            }
            match self.active_conns.compare_exchange_weak(
                cur,
                cur + 1,
                Ordering::AcqRel,
                Ordering::Acquire,
            ) {
                Ok(_) => {
                    self.total_requests.fetch_add(1, Ordering::Relaxed);
                    return Some(AppConnGuard {
                        metrics: Arc::clone(self),
                    });
                }
                Err(actual) => cur = actual,
            }
        }
    }

    pub fn add_bytes_in(&self, n: u64) {
        self.bytes_in.fetch_add(n, Ordering::Relaxed);
    }

    pub fn add_bytes_out(&self, n: u64) {
        self.bytes_out.fetch_add(n, Ordering::Relaxed);
    }

    pub fn snapshot(&self) -> (usize, u64, u64, u64) {
        (
            self.active_conns.load(Ordering::Acquire),
            self.total_requests.load(Ordering::Relaxed),
            self.bytes_in.load(Ordering::Relaxed),
            self.bytes_out.load(Ordering::Relaxed),
        )
    }
}

pub struct AppConnGuard {
    metrics: Arc<AppMetrics>,
}

impl Drop for AppConnGuard {
    fn drop(&mut self) {
        self.metrics.active_conns.fetch_sub(1, Ordering::AcqRel);
    }
}

pub struct EdgeGatewayStore {
    ledger_path: PathBuf,
    write_lock: Mutex<()>,
    apps: RwLock<HashMap<String, EdgeAppRecord>>,
    metrics: RwLock<HashMap<String, Arc<AppMetrics>>>,
}

static STORE: OnceLock<Arc<EdgeGatewayStore>> = OnceLock::new();

pub fn global() -> Arc<EdgeGatewayStore> {
    Arc::clone(STORE.get_or_init(|| {
        let path = crate::paths::service_dir().join("edge_gateway.json");
        Arc::new(EdgeGatewayStore::open(path))
    }))
}

impl EdgeGatewayStore {
    pub fn open(ledger_path: PathBuf) -> Self {
        let mut map = HashMap::new();
        if let Ok(raw) = fs::read_to_string(&ledger_path) {
            if let Ok(ledger) = serde_json::from_str::<EdgeLedger>(&raw) {
                for app in ledger.apps {
                    if is_valid_app_id(&app.id) {
                        map.insert(app.id.clone(), app);
                    }
                }
            }
        }
        Self {
            ledger_path,
            write_lock: Mutex::new(()),
            apps: RwLock::new(map),
            metrics: RwLock::new(HashMap::new()),
        }
    }

    fn save_locked(&self, map: &HashMap<String, EdgeAppRecord>) -> std::io::Result<()> {
        if let Some(parent) = self.ledger_path.parent() {
            if !parent.as_os_str().is_empty() {
                fs::create_dir_all(parent)?;
            }
        }
        let mut apps: Vec<EdgeAppRecord> = map.values().cloned().collect();
        apps.sort_by(|a, b| a.created_at.cmp(&b.created_at).then(a.id.cmp(&b.id)));
        let bytes = serde_json::to_vec_pretty(&EdgeLedger { version: 1, apps })
            .map_err(|e| std::io::Error::new(std::io::ErrorKind::InvalidData, e))?;
        let tmp = self.ledger_path.with_extension("json.tmp");
        let _ = fs::remove_file(&tmp);
        let mut f = OpenOptions::new()
            .write(true)
            .create_new(true)
            .mode(0o600)
            .open(&tmp)?;
        f.write_all(&bytes)?;
        f.sync_all()?;
        drop(f);
        fs::rename(&tmp, &self.ledger_path)?;
        Ok(())
    }

    pub fn metrics_for(&self, id: &str) -> Arc<AppMetrics> {
        if let Some(m) = self.metrics.read().ok().and_then(|g| g.get(id).cloned()) {
            return m;
        }
        let mut guard = self.metrics.write().unwrap_or_else(|e| e.into_inner());
        Arc::clone(
            guard
                .entry(id.to_string())
                .or_insert_with(|| Arc::new(AppMetrics::default())),
        )
    }

    pub fn get_enabled(&self, id: &str, expected_kind: &str) -> Option<EdgeAppRecord> {
        let guard = self.apps.read().ok()?;
        let rec = guard.get(id)?;
        if rec.enabled && rec.kind == expected_kind {
            Some(rec.clone())
        } else {
            None
        }
    }

    pub fn has_any_enabled(&self, expected_kind: &str) -> bool {
        self.apps
            .read()
            .map(|g| g.values().any(|r| r.enabled && r.kind == expected_kind))
            .unwrap_or(false)
    }

    pub fn verify_token_for_any_enabled(&self, expected_kind: &str, provided: &str) -> bool {
        if provided.is_empty() {
            return false;
        }
        let hash = sha256_hex(provided.as_bytes());
        let Ok(guard) = self.apps.read() else {
            return false;
        };
        let mut matched = false;
        for rec in guard.values() {
            if rec.enabled && rec.kind == expected_kind && constant_time_eq(&hash, &rec.token_sha256)
            {
                matched = true;
            }
        }
        matched
    }

    pub fn verify_app_token(rec: &EdgeAppRecord, provided: &str) -> bool {
        if provided.is_empty() || rec.token_sha256.len() != 64 {
            return false;
        }
        let hash = sha256_hex(provided.as_bytes());
        constant_time_eq(&hash, &rec.token_sha256)
    }

    pub fn list_records(&self) -> Vec<EdgeAppRecord> {
        let mut list: Vec<EdgeAppRecord> = self
            .apps
            .read()
            .map(|g| g.values().cloned().collect())
            .unwrap_or_default();
        list.sort_by(|a, b| a.created_at.cmp(&b.created_at).then(a.id.cmp(&b.id)));
        list
    }
}

pub fn is_valid_app_id(id: &str) -> bool {
    (3..=64).contains(&id.len())
        && !RESERVED_IDS.contains(&id)
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

pub fn extra_blocked_hub_ports(env: &HashMap<String, String>) -> Vec<u16> {
    let mut out = Vec::new();
    for key in ["HUB_PORT", "HUB_TLS_PORT"] {
        if let Some(p) = env.get(key).and_then(|v| v.trim().parse::<u16>().ok()) {
            out.push(p);
        }
    }
    out
}

/// 严格校验上游地址：
/// 1. 仅允许 RFC1918 私网 IPv4 / IPv6 ULA，或本机回环的受控业务端口段 `18000..=19999`；
/// 2. 永远阻断端口 0、本机敏感服务端口及动态 Hub 端口；
/// 3. 拒绝域名、公网 IP、链路本地 `169.254/16`、多播、广播及 IPv4-mapped IPv6。
pub fn is_allowed_upstream_addr(addr: SocketAddr, extra_blocked_ports: &[u16]) -> bool {
    let port = addr.port();
    if port == 0
        || SELF_PROTECTED_PORTS.contains(&port)
        || extra_blocked_ports.contains(&port)
    {
        return false;
    }
    match addr.ip() {
        IpAddr::V4(v4) => {
            if v4.is_loopback() {
                return (LOCAL_BIZ_PORT_MIN..=LOCAL_BIZ_PORT_MAX).contains(&port);
            }
            v4.is_private()
                && !v4.is_link_local()
                && !v4.is_unspecified()
                && !v4.is_multicast()
                && !v4.is_broadcast()
        }
        IpAddr::V6(v6) => {
            if v6.to_ipv4_mapped().is_some() || v6.is_unspecified() || v6.is_multicast() {
                return false;
            }
            if v6.is_loopback() {
                return (LOCAL_BIZ_PORT_MIN..=LOCAL_BIZ_PORT_MAX).contains(&port);
            }
            let seg0 = v6.segments()[0];
            (seg0 & 0xfe00) == 0xfc00
        }
    }
}

fn generate_random_token() -> Result<String, &'static str> {
    let mut buf = [0u8; 32];
    File::open("/dev/urandom")
        .and_then(|mut f| f.read_exact(&mut buf))
        .map_err(|_| "random_unavailable")?;
    Ok(hex::encode(buf))
}

fn now_sec() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

fn require_admin(role: Option<Extension<AuthRole>>) -> Result<(), Response> {
    if matches!(role, Some(Extension(AuthRole::Admin))) {
        Ok(())
    } else {
        Err((StatusCode::FORBIDDEN, Json(json!({"ok": false, "error": "admin_required"}))).into_response())
    }
}

fn gateway_meta() -> (String, u16, String) {
    let env = crate::load_env();
    let host = env
        .get("DDNS_HOSTNAME")
        .map(|s| s.trim().to_string())
        .unwrap_or_default();
    let tls_port = env
        .get("HUB_TLS_PORT")
        .and_then(|v| v.trim().parse::<u16>().ok())
        .unwrap_or(29443);
    let cert_pin = crate::security::ensure_tls_cert(&crate::paths::service_dir(), None)
        .map(|c| c.sha256_pin)
        .unwrap_or_default();
    (host, tls_port, cert_pin)
}

pub fn admin_routes() -> Router {
    Router::new()
        .route("/api/edge/apps", get(api_list))
        .route("/api/edge/apps/create", post(api_create))
        .route("/api/edge/apps/toggle", post(api_toggle))
        .route("/api/edge/apps/delete", post(api_delete))
        .route("/api/edge/apps/rotate_token", post(api_rotate_token))
}

async fn api_list(role: Option<Extension<AuthRole>>) -> Response {
    if let Err(r) = require_admin(role) {
        return r;
    }
    let store = global();
    let (ddns_host, tls_port, cert_pin) = gateway_meta();
    let apps: Vec<Value> = store
        .list_records()
        .into_iter()
        .map(|r| {
            let m = store.metrics_for(&r.id);
            let (active, total, bin, bout) = m.snapshot();
            let public_url = if !ddns_host.is_empty() {
                if r.kind == "tcp_tunnel" {
                    format!("wss://{ddns_host}:{tls_port}/edge-relay/v1/dial?id={}", r.id)
                } else {
                    format!("https://{ddns_host}:{tls_port}/edge-proxy/{}/", r.id)
                }
            } else {
                String::new()
            };
            json!({
                "id": r.id,
                "name": r.name,
                "kind": r.kind,
                "upstream": r.upstream,
                "public_mode": r.public_mode,
                "enabled": r.enabled,
                "max_conns": r.max_conns,
                "created_at": r.created_at,
                "public_url": public_url,
                "active_conns": active,
                "total_requests": total,
                "bytes_in": bin,
                "bytes_out": bout,
            })
        })
        .collect();
    Json(json!({
        "ok": true,
        "ddns_host": ddns_host,
        "tls_port": tls_port,
        "cert_pin": cert_pin,
        "local_biz_port_range": format!("{LOCAL_BIZ_PORT_MIN}-{LOCAL_BIZ_PORT_MAX}"),
        "apps": apps,
    }))
    .into_response()
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct CreateReq {
    id: String,
    name: String,
    kind: String,
    upstream: String,
    #[serde(default)]
    public_mode: bool,
    #[serde(default = "default_max_conns")]
    max_conns: usize,
}

async fn api_create(role: Option<Extension<AuthRole>>, Json(req): Json<CreateReq>) -> Response {
    if let Err(r) = require_admin(role) {
        return r;
    }
    let id = req.id.trim().to_string();
    let name = req.name.trim().to_string();
    let kind = req.kind.trim().to_string();
    let upstream_str = req.upstream.trim().to_string();
    if !is_valid_app_id(&id) {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({"ok": false, "error": "应用 ID 需为 3~64 位字母/数字/下划线/连字符"})),
        )
            .into_response();
    }
    if name.is_empty() || name.chars().count() > 64 {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({"ok": false, "error": "应用名称需为 1~64 个字符"})),
        )
            .into_response();
    }
    if kind != "tcp_tunnel" && kind != "http_proxy" {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({"ok": false, "error": "kind 仅支持 tcp_tunnel 或 http_proxy"})),
        )
            .into_response();
    }
    let Ok(addr) = upstream_str.parse::<SocketAddr>() else {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({"ok": false, "error": "上游地址必须为合法 IP:端口（拒绝域名防 SSRF）"})),
        )
            .into_response();
    };
    let env = crate::load_env();
    let extra = extra_blocked_hub_ports(&env);
    if !is_allowed_upstream_addr(addr, &extra) {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({
                "ok": false,
                "error": "上游仅允许局域网私网 IP 或本机 18000-19999 业务端口段，且禁止敏感系统端口"
            })),
        )
            .into_response();
    }

    let static_targets = env.get("PRISM_RELAY_TARGETS").map(String::as_str).unwrap_or("");
    if static_targets
        .split(',')
        .filter_map(|e| e.split_once('=').map(|(k, _)| k.trim()))
        .any(|k| k == id)
    {
        return (
            StatusCode::CONFLICT,
            Json(json!({"ok": false, "error": "该应用 ID 与静态 PRISM_RELAY_TARGETS 冲突"})),
        )
            .into_response();
    }

    let Ok(plain_token) = generate_random_token() else {
        return (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({"ok": false, "error": "无法生成随机令牌"})),
        )
            .into_response();
    };
    let public_mode = if kind == "http_proxy" {
        req.public_mode
    } else {
        false
    };
    let record = EdgeAppRecord {
        id: id.clone(),
        name,
        kind: kind.clone(),
        upstream: addr.to_string(),
        token_sha256: sha256_hex(plain_token.as_bytes()),
        public_mode,
        enabled: true,
        max_conns: req.max_conns.clamp(1, HARD_MAX_CONNS),
        created_at: now_sec(),
    };

    let store = global();
    let _wl = store.write_lock.lock().unwrap_or_else(|e| e.into_inner());
    let mut apps = store.apps.write().unwrap_or_else(|e| e.into_inner());
    if apps.contains_key(&id) {
        return (
            StatusCode::CONFLICT,
            Json(json!({"ok": false, "error": "该应用 ID 已存在"})),
        )
            .into_response();
    }
    if apps.len() >= MAX_APPS {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({"ok": false, "error": "已达到最大应用数量上限 (64)"})),
        )
            .into_response();
    }
    apps.insert(id.clone(), record.clone());
    if let Err(e) = store.save_locked(&apps) {
        apps.remove(&id);
        return (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({"ok": false, "error": format!("保存账本失败: {e}")})),
        )
            .into_response();
    }
    drop(apps);

    let (ddns_host, tls_port, cert_pin) = gateway_meta();
    let public_url = if !ddns_host.is_empty() {
        if kind == "tcp_tunnel" {
            format!("wss://{ddns_host}:{tls_port}/edge-relay/v1/dial?id={id}")
        } else {
            format!("https://{ddns_host}:{tls_port}/edge-proxy/{id}/")
        }
    } else {
        String::new()
    };

    Json(json!({
        "ok": true,
        "id": id,
        "kind": kind,
        "upstream": record.upstream,
        "public_mode": record.public_mode,
        "token": plain_token,
        "public_url": public_url,
        "cert_pin": cert_pin,
    }))
    .into_response()
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct ToggleReq {
    id: String,
    enabled: bool,
}

async fn api_toggle(role: Option<Extension<AuthRole>>, Json(req): Json<ToggleReq>) -> Response {
    if let Err(r) = require_admin(role) {
        return r;
    }
    let store = global();
    let _wl = store.write_lock.lock().unwrap_or_else(|e| e.into_inner());
    let mut apps = store.apps.write().unwrap_or_else(|e| e.into_inner());
    let Some(rec) = apps.get_mut(req.id.trim()) else {
        return (
            StatusCode::NOT_FOUND,
            Json(json!({"ok": false, "error": "应用不存在"})),
        )
            .into_response();
    };
    let old = rec.enabled;
    rec.enabled = req.enabled;
    if let Err(e) = store.save_locked(&apps) {
        if let Some(r) = apps.get_mut(req.id.trim()) {
            r.enabled = old;
        }
        return (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({"ok": false, "error": format!("保存账本失败: {e}")})),
        )
            .into_response();
    }
    Json(json!({"ok": true, "id": req.id.trim(), "enabled": req.enabled})).into_response()
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct IdReq {
    id: String,
}

async fn api_delete(role: Option<Extension<AuthRole>>, Json(req): Json<IdReq>) -> Response {
    if let Err(r) = require_admin(role) {
        return r;
    }
    let store = global();
    let _wl = store.write_lock.lock().unwrap_or_else(|e| e.into_inner());
    let mut apps = store.apps.write().unwrap_or_else(|e| e.into_inner());
    let Some(removed) = apps.remove(req.id.trim()) else {
        return (
            StatusCode::NOT_FOUND,
            Json(json!({"ok": false, "error": "应用不存在"})),
        )
            .into_response();
    };
    if let Err(e) = store.save_locked(&apps) {
        apps.insert(removed.id.clone(), removed);
        return (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({"ok": false, "error": format!("保存账本失败: {e}")})),
        )
            .into_response();
    }
    if let Ok(mut mg) = store.metrics.write() {
        mg.remove(req.id.trim());
    }
    Json(json!({"ok": true, "deleted": req.id.trim()})).into_response()
}

async fn api_rotate_token(role: Option<Extension<AuthRole>>, Json(req): Json<IdReq>) -> Response {
    if let Err(r) = require_admin(role) {
        return r;
    }
    let Ok(plain_token) = generate_random_token() else {
        return (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({"ok": false, "error": "无法生成随机令牌"})),
        )
            .into_response();
    };
    let new_hash = sha256_hex(plain_token.as_bytes());
    let store = global();
    let _wl = store.write_lock.lock().unwrap_or_else(|e| e.into_inner());
    let mut apps = store.apps.write().unwrap_or_else(|e| e.into_inner());
    let Some(rec) = apps.get_mut(req.id.trim()) else {
        return (
            StatusCode::NOT_FOUND,
            Json(json!({"ok": false, "error": "应用不存在"})),
        )
            .into_response();
    };
    let old_hash = rec.token_sha256.clone();
    rec.token_sha256 = new_hash;
    if let Err(e) = store.save_locked(&apps) {
        if let Some(r) = apps.get_mut(req.id.trim()) {
            r.token_sha256 = old_hash;
        }
        return (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({"ok": false, "error": format!("保存账本失败: {e}")})),
        )
            .into_response();
    }
    Json(json!({"ok": true, "id": req.id.trim(), "token": plain_token})).into_response()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn upstream_policy_allows_lan_and_local_biz_band_only() {
        assert!(is_allowed_upstream_addr("192.168.1.10:60404".parse().unwrap(), &[]));
        assert!(is_allowed_upstream_addr("127.0.0.1:18080".parse().unwrap(), &[]));
        assert!(is_allowed_upstream_addr("[::1]:19999".parse().unwrap(), &[]));
        assert!(is_allowed_upstream_addr("[fd12::4]:8080".parse().unwrap(), &[]));

        // 阻断敏感本机端口、越界回环端口、公网 IP、链路本地与 IPv4-mapped IPv6
        assert!(!is_allowed_upstream_addr("127.0.0.1:5245".parse().unwrap(), &[]));
        assert!(!is_allowed_upstream_addr("127.0.0.1:3000".parse().unwrap(), &[]));
        assert!(!is_allowed_upstream_addr("127.0.0.1:8023".parse().unwrap(), &[]));
        assert!(!is_allowed_upstream_addr("127.0.0.1:17999".parse().unwrap(), &[]));
        assert!(!is_allowed_upstream_addr("127.0.0.1:20000".parse().unwrap(), &[]));
        assert!(!is_allowed_upstream_addr("192.168.1.20:5245".parse().unwrap(), &[]));
        assert!(!is_allowed_upstream_addr("192.168.1.20:39443".parse().unwrap(), &[39443]));
        assert!(!is_allowed_upstream_addr("8.8.8.8:18080".parse().unwrap(), &[]));
        assert!(!is_allowed_upstream_addr("169.254.1.1:18080".parse().unwrap(), &[]));
        assert!(!is_allowed_upstream_addr("[::ffff:192.168.1.10]:18080".parse().unwrap(), &[]));
    }

    #[test]
    fn app_id_validation_rejects_reserved_and_unsafe_chars() {
        assert!(is_valid_app_id("prism-go"));
        assert!(is_valid_app_id("my_android_api_1"));
        assert!(!is_valid_app_id("v1"));
        assert!(!is_valid_app_id("admin"));
        assert!(!is_valid_app_id("ab"));
        assert!(!is_valid_app_id("../etc"));
        assert!(!is_valid_app_id("app/sub"));
    }
}
