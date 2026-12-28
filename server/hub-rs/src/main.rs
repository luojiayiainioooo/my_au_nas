//! Hub 启动与业务路由。LAN 和 TLS 共享路由表，分别绑定带入口策略的统一鉴权层。
//! 需要磁盘遍历、外部进程或同步锁的任务交给阻塞线程，避免占住网络工作线程。
mod auth;
mod backup;
mod dedup;
mod dropbox;
mod edge_gateway;
mod edge_proxy;
mod grants;
mod mcp;
mod prism_relay;
mod process;
mod proxy;
mod share;
mod ai_events;
mod ddns;
mod fts;
mod health_history;
mod nas_ops;
mod paths;
mod reading_sync;
mod security;
mod space_analyzer;
mod suite;
mod trash_meta;
mod versions;

use axum::body::Body;
use axum::extract::{DefaultBodyLimit, Query, State};
use axum::http::{header, HeaderMap, HeaderValue, StatusCode};
use axum::middleware;
use axum::response::sse::{Event, KeepAlive, Sse};
use axum::response::{IntoResponse, Response};
use axum::routing::{any, get, post};
use axum::{Json, Router};
use regex::Regex;
use serde::Deserialize;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::convert::Infallible;
use std::ffi::CString;
use std::fs;
use std::io::Read;
use std::net::{SocketAddr, TcpStream, UdpSocket};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::{Arc, OnceLock, RwLock};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::sync::{mpsc, Semaphore};
use tokio_stream::wrappers::{BroadcastStream, ReceiverStream};
use tokio_stream::StreamExt;

use crate::ddns::DdnsManager;
use crate::nas_ops::OfflineManager;
use crate::security::{ensure_tls_cert, SecurityGuard};
use crate::suite::is_local_port_open;

const PORT: u16 = 5245;
const DEFAULT_TLS_PORT: u16 = 29443;
use paths::{BATTERY_PID_FILE, BATTERY_POLICY_FILE, BATTERY_POLICY_LEGACY_FILE,
    BATTERY_PRIV_DIR, BATTERY_STATE_FILE, CHARGE_NODE_CANDIDATES};

#[derive(Clone)]
struct AppState {
    offline: OfflineManager,
    ai_events: ai_events::AiEventCenter,
    thumb_sem: Arc<Semaphore>,
    tls_conn_sem: Arc<Semaphore>,
    sse_sem: Arc<Semaphore>,
    ai_sse_sem: Arc<Semaphore>,
    security: Arc<SecurityGuard>,
    ddns: DdnsManager,
    proxy_http: reqwest::Client,
    cert_pin: String,
    tls_port: u16,
    strict_hmac: bool,
}

fn env_file() -> PathBuf {
    crate::paths::service_dir().join("nas.env")
}

// 单文件快照。命中只查元数据，替换文件或读取中发生变化时不复用旧值。
type FileStamp = (SystemTime, u64, u64, i64, i64);

fn file_stamp(path: &Path) -> std::io::Result<FileStamp> {
    use std::os::unix::fs::MetadataExt;
    let m = fs::metadata(path)?;
    Ok((m.modified()?, m.len(), m.ino(), m.ctime(), m.ctime_nsec()))
}

struct Snapshot<T> {
    path: PathBuf,
    stamp: FileStamp,
    data: Arc<T>,
}

type FileCache<T> = OnceLock<RwLock<Option<Snapshot<T>>>>;

fn cached_file<T>(
    cache: &FileCache<T>,
    path: &Path,
    parse: impl FnOnce(&str) -> std::io::Result<T>,
) -> std::io::Result<Arc<T>> {
    let lock = cache.get_or_init(|| RwLock::new(None));
    let lookup = |slot: &Option<Snapshot<T>>, stamp| {
        slot.as_ref().filter(|s| s.path == path && s.stamp == stamp).map(|s| s.data.clone())
    };
    {
        let slot = lock.read().unwrap_or_else(|e| e.into_inner());
        if let Some(data) = lookup(&slot, file_stamp(path)?) {
            return Ok(data);
        }
    }
    let mut slot = lock.write().unwrap_or_else(|e| e.into_inner());
    let stamp = file_stamp(path)?;
    if let Some(data) = lookup(&slot, stamp) {
        return Ok(data);
    }
    *slot = None;
    let data = Arc::new(parse(&fs::read_to_string(path)?)?);
    if file_stamp(path)? != stamp {
        return Err(std::io::ErrorKind::Interrupted.into());
    }
    *slot = Some(Snapshot { path: path.to_owned(), stamp, data: data.clone() });
    Ok(data)
}

fn invalidate_file<T>(cache: &FileCache<T>) {
    if let Some(lock) = cache.get() {
        *lock.write().unwrap_or_else(|e| e.into_inner()) = None;
    }
}

fn load_env() -> Arc<HashMap<String, String>> {
    static ENV: FileCache<HashMap<String, String>> = OnceLock::new();
    cached_file(&ENV, &env_file(), |raw| {
        let mut map = HashMap::new();
        for line in raw.lines() {
            let l = line.trim();
            if l.is_empty() || l.starts_with('#') {
                continue;
            }
            if let Some((k, v)) = l.split_once('=') {
                let clean_v = v.trim().trim_matches('"').trim_matches('\'').to_string();
                map.insert(k.trim().to_string(), clean_v);
            }
        }
        Ok(map)
    }).unwrap_or_default()
}

fn expected_token() -> String {
    load_env()
        .get("HUB_API_TOKEN")
        .cloned()
        .unwrap_or_default()
}

fn extract_vault_session(headers: &HeaderMap) -> Option<&str> {
    headers.get("x-vault-session").and_then(|v| v.to_str().ok())
}

fn vault_forbidden() -> Response {
    (
        StatusCode::FORBIDDEN,
        Json(json!({"code": 403, "error": "隐私文件夹未解锁", "message": "隐私文件夹未解锁"})),
    )
        .into_response()
}

enum ErrorFormat {
    Standard,
    Plain,
    Password,
}

async fn blocking_json(
    format: ErrorFormat,
    task: impl FnOnce() -> Result<Value, String> + Send + 'static,
) -> Response {
    let (status, error) = match tokio::task::spawn_blocking(task).await {
        Ok(Ok(value)) => return Json(value).into_response(),
        Ok(Err(e)) => (StatusCode::BAD_REQUEST, e),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, e.to_string()),
    };
    let body = match format {
        ErrorFormat::Standard => json!({"ok": false, "error": error}),
        ErrorFormat::Password if status == StatusCode::BAD_REQUEST => {
            match error.strip_prefix("NEED_PASSWORD:") {
                Some(msg) => json!({"error": msg, "need_password": true}),
                None => json!({"error": error}),
            }
        }
        _ => json!({"error": error}),
    };
    (status, Json(body)).into_response()
}

// 旧接口将任务异常写进 JSON，查询仍返回 200，提交失败返回 400。
async fn blocking_status(
    failure: StatusCode,
    task: impl FnOnce() -> Value + Send + 'static,
) -> Response {
    let value = tokio::task::spawn_blocking(task)
        .await
        .unwrap_or_else(|e| json!({"ok": false, "error": e.to_string()}));
    let status = if value.get("ok").and_then(Value::as_bool) == Some(true) {
        StatusCode::OK
    } else {
        failure
    };
    (status, Json(value)).into_response()
}

fn check_ssh_banner(ip: &str, port: u16, timeout_ms: u64) -> (bool, Option<f64>) {
    let t0 = Instant::now();
    let Ok(addr) = format!("{ip}:{port}").parse::<SocketAddr>() else {
        return (false, None);
    };
    if let Ok(mut sock) = TcpStream::connect_timeout(&addr, Duration::from_millis(timeout_ms)) {
        let _ = sock.set_read_timeout(Some(Duration::from_millis(timeout_ms)));
        let mut buf = [0u8; 32];
        if let Ok(n) = sock.read(&mut buf) {
            if n >= 4 && &buf[..4] == b"SSH-" {
                let ms = (t0.elapsed().as_secs_f64() * 1000.0 * 10.0).round() / 10.0;
                return (true, Some(ms));
            }
        }
    }
    (false, None)
}

fn ping_pc(ip: &str, timeout_s: u32) -> (bool, Option<f64>) {
    let t0 = Instant::now();
    let ok = Command::new("/system/bin/ping")
        .args(["-c", "1", "-W", &timeout_s.to_string(), ip])
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .status()
        .map(|s| s.success())
        .unwrap_or(false);
    if ok {
        let ms = (t0.elapsed().as_secs_f64() * 1000.0 * 10.0).round() / 10.0;
        (true, Some(ms))
    } else {
        (false, None)
    }
}

fn get_storage_info() -> Value {
    use std::os::unix::ffi::OsStrExt;
    let root = paths::nas_root();
    let path = if root.exists() { root } else { root.parent().unwrap_or(root) };
    let Ok(cpath) = CString::new(path.as_os_str().as_bytes()) else {
        return json!({"path": crate::paths::nas_root().to_string_lossy(), "total_gb": 0, "used_gb": 0, "free_gb": 0, "percent": 0});
    };
    unsafe {
        let mut st: libc::statvfs = std::mem::zeroed();
        if libc::statvfs(cpath.as_ptr(), &mut st) == 0 {
            let frsize = st.f_frsize as f64;
            let total = (st.f_blocks as f64) * frsize;
            let free = (st.f_bavail as f64) * frsize;
            let used = (total - free).max(0.0);
            let gb = 1024.0 * 1024.0 * 1024.0;
            let total_gb = (total / gb * 10.0).round() / 10.0;
            let used_gb = (used / gb * 10.0).round() / 10.0;
            let free_gb = (free / gb * 10.0).round() / 10.0;
            let pct = if total > 0.0 {
                (used * 100.0 / total * 10.0).round() / 10.0
            } else {
                0.0
            };
            return json!({
                "path": crate::paths::nas_root().to_string_lossy(),
                "total_gb": total_gb,
                "used_gb": used_gb,
                "free_gb": free_gb,
                "percent": pct
            });
        }
    }
    json!({"path": crate::paths::nas_root().to_string_lossy(), "total_gb": 0, "used_gb": 0, "free_gb": 0, "percent": 0})
}

// 守护脚本版本可能比 Hub 旧；仅补缺失字段，不丢失脚本新增的诊断信息。
fn battery_state(raw: &str) -> Value {
    let mut value = serde_json::from_str::<Value>(raw).ok().filter(Value::is_object)
        .unwrap_or_else(|| json!({"capacity":null,"temp_c":null,"status":"Unknown","guard_action":"unknown"}));
    if let Some(data) = value.as_object_mut() {
        data.entry("charge_anomaly").or_insert(json!(""));
        data.entry("stalled_minutes").or_insert(json!(0));
    }
    value
}

fn get_battery_info() -> Value {
    battery_state(&fs::read_to_string(BATTERY_STATE_FILE).unwrap_or_default())
}

fn find_pc_mac(env: &HashMap<String, String>) -> Option<String> {
    if let Some(m) = env.get("PC_MAC") {
        if !m.trim().is_empty() {
            return Some(m.trim().to_string());
        }
    }
    // 兼容历史 ~/wol.py 中已配置的 MAC（支持带分隔符或纯 12 位十六进制）
    let wol_py = crate::paths::home_dir().join("wol.py");
    if let Ok(raw) = fs::read_to_string(wol_py) {
        let re_sep = Regex::new(r"([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}").unwrap();
        if let Some(m) = re_sep.find(&raw) {
            return Some(m.as_str().to_string());
        }
        let re_plain = Regex::new(r"\b[0-9A-Fa-f]{12}\b").unwrap();
        for m in re_plain.find_iter(&raw) {
            let s = m.as_str();
            if !s.eq_ignore_ascii_case("FFFFFFFFFFFF") {
                return Some(s.to_string());
            }
        }
    }
    None
}

/// 纯 Rust 原生 UDP 广播 WoL 魔术包（彻底摆脱 python wol.py）
fn send_wol_burst(env: &HashMap<String, String>, times: usize) -> bool {
    let Some(mac_str) = find_pc_mac(env) else {
        return false;
    };
    let hex_clean: String = mac_str.chars().filter(|c| c.is_ascii_hexdigit()).collect();
    if hex_clean.len() != 12 {
        return false;
    }
    let mut mac = [0u8; 6];
    for i in 0..6 {
        let Ok(b) = u8::from_str_radix(&hex_clean[i * 2..i * 2 + 2], 16) else {
            return false;
        };
        mac[i] = b;
    }
    let mut packet = [0u8; 102];
    packet[..6].fill(0xFF);
    for i in 0..16 {
        packet[6 + i * 6..6 + (i + 1) * 6].copy_from_slice(&mac);
    }
    let Ok(sock) = UdpSocket::bind("0.0.0.0:0") else {
        return false;
    };
    let _ = sock.set_broadcast(true);
    let mut sent = false;
    let pc_ip = env.get("PC_LAN_IP").cloned().unwrap_or_default();
    let subnet_bcast = pc_ip
        .rsplit_once('.')
        .map(|(prefix, _)| format!("{prefix}.255:9"));

    for i in 0..times {
        if sock.send_to(&packet, "255.255.255.255:9").is_ok() {
            sent = true;
        }
        if let Some(ref sb) = subnet_bcast {
            if sock.send_to(&packet, sb).is_ok() {
                sent = true;
            }
        }
        if i + 1 < times {
            std::thread::sleep(Duration::from_millis(280));
        }
    }
    sent
}

fn detect_root_charge_node() -> (bool, String) {
    let check_cmd = CHARGE_NODE_CANDIDATES
        .iter()
        .map(|p| format!("if [ -f '{p}' ]; then echo '{p}'; exit 0; fi"))
        .collect::<Vec<_>>()
        .join("; ");
    if let Ok(out) = Command::new("su").args(["-c", &check_cmd]).output() {
        if out.status.success() {
            let found = String::from_utf8_lossy(&out.stdout).trim().to_string();
            return (true, found);
        }
    }
    (false, String::new())
}

fn read_battery_policy_state() -> Value {
    let mut policy = json!({
        "enabled": true,
        "min_cap": 45,
        "max_cap": 60,
        "max_temp_c": 41.0
    });
    if let Ok(raw) = fs::read_to_string(BATTERY_POLICY_FILE)
        .or_else(|_| fs::read_to_string(BATTERY_POLICY_LEGACY_FILE))
    {
        if let Ok(v) = serde_json::from_str::<Value>(&raw) {
            if let (Some(dst), Some(src)) = (policy.as_object_mut(), v.as_object()) {
                for (k, val) in src {
                    dst.insert(k.clone(), val.clone());
                }
            }
        }
    }
    let live = get_battery_info();
    let (has_root, node) = detect_root_charge_node();
    json!({
        "ok": true,
        "root_supported": has_root && !node.is_empty(),
        "has_root": has_root,
        "charge_node": node,
        "policy": policy,
        "live_battery": live
    })
}

fn save_battery_policy(body: &Value) -> Value {
    let (has_root, node) = detect_root_charge_node();
    if !has_root || node.is_empty() {
        return json!({
            "ok": false,
            "root_supported": false,
            "error": "当前设备未获得 Root 权限或不支持充电控制节点"
        });
    }
    let enabled = body.get("enabled").and_then(|v| v.as_bool()).unwrap_or(true);
    let min_cap = body.get("min_cap").and_then(|v| v.as_i64()).unwrap_or(45).clamp(20, 85);
    let max_cap = body
        .get("max_cap")
        .and_then(|v| v.as_i64())
        .unwrap_or(60)
        .clamp((min_cap + 5).min(95), 100);
    let max_temp = body
        .get("max_temp_c")
        .and_then(|v| v.as_f64())
        .unwrap_or(41.0)
        .clamp(35.0, 48.0);
    let max_temp = (max_temp * 10.0).round() / 10.0;

    let policy = json!({
        "enabled": enabled,
        "min_cap": min_cap,
        "max_cap": max_cap,
        "max_temp_c": max_temp,
        "updated_at": SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_secs()
    });
    let serialized = serde_json::to_string(&policy).unwrap_or_default();
    let mut sync_cmd = format!(
        "mkdir -p '{}' && chown root:root '{}' && chmod 755 '{}' && printf '%s\\n' '{}' > '{}.tmp' && chown root:root '{}.tmp' && chmod 644 '{}.tmp' && mv -f '{}.tmp' '{}' && rm -f '{}'",
        BATTERY_PRIV_DIR,
        BATTERY_PRIV_DIR,
        BATTERY_PRIV_DIR,
        serialized.replace('\'', "'\\''"),
        BATTERY_POLICY_FILE,
        BATTERY_POLICY_FILE,
        BATTERY_POLICY_FILE,
        BATTERY_POLICY_FILE,
        BATTERY_POLICY_FILE,
        BATTERY_POLICY_LEGACY_FILE
    );
    if !enabled {
        sync_cmd.push_str(&format!(" && echo 1 > '{node}'"));
    } else {
        let cap = get_battery_info()
            .get("capacity")
            .and_then(|v| v.as_i64());
        if let Some(c) = cap {
            if c >= max_cap {
                sync_cmd.push_str(&format!(" && echo 0 > '{node}'"));
            } else if c <= min_cap {
                sync_cmd.push_str(&format!(" && echo 1 > '{node}'"));
            }
        }
    }
    // 立即唤醒 battery-guard.sh 刷新硬件节点与 STATE_FILE（~100ms 生效）
    sync_cmd.push_str(&format!(
        " ; [ -f '{}' ] && kill -USR1 \"$(cat '{}' 2>/dev/null)\" 2>/dev/null || true",
        BATTERY_PID_FILE, BATTERY_PID_FILE
    ));
    match Command::new("su").args(["-c", &sync_cmd]).status() {
        Ok(s) if s.success() => {
            let mut st = read_battery_policy_state();
            if let Some(o) = st.as_object_mut() {
                o.insert("saved".into(), json!(true));
            }
            st
        }
        _ => json!({"ok": false, "error": "写入 Root 电池策略失败"}),
    }
}

async fn get_ping() -> impl IntoResponse {
    Json(json!({"ok": true, "service": "grammer-hub-rs", "version": env!("CARGO_PKG_VERSION"), "engine": "rust_static_aarch64"}))
}

async fn get_status() -> Response {
    let res = tokio::task::spawn_blocking(|| {
        let env = load_env();
        let ip = env
            .get("PC_LAN_IP")
            .cloned()
            .unwrap_or_else(|| "192.168.1.10".to_string());
        let port = env
            .get("PC_SSH_PORT")
            .and_then(|s| s.parse::<u16>().ok())
            .unwrap_or(22);

        let (ssh_ok, tcp_ms) = check_ssh_banner(&ip, port, 1200);
        let (pc_state, ping_ok, ping_ms) = if ssh_ok {
            ("ONLINE", true, tcp_ms)
        } else {
            let (p_ok, p_ms) = ping_pc(&ip, 1);
            (if p_ok { "BOOTING" } else { "OFFLINE" }, p_ok, p_ms)
        };
        let ts = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap_or_default()
            .as_secs();

        json!({
            "pc_ip": ip,
            "pc_state": pc_state,
            "ping_ok": ping_ok,
            "ping_ms": ping_ms,
            "ssh_ready": ssh_ok,
            "battery": get_battery_info(),
            "storage": get_storage_info(),
            "services": {
                "wol_sshd_8022": is_local_port_open(8022),
                "sftp_sshd_8023": is_local_port_open(8023),
                "openlist_5244": is_local_port_open(5244),
                "home_hub_5245": true
            },
            "engine": "rust_static_aarch64",
            "timestamp": ts
        })
    })
    .await
    .unwrap_or_else(|e| json!({"error": e.to_string()}));

    Json(res).into_response()
}

async fn get_stream(
    State(st): State<AppState>,
    Query(q): Query<HashMap<String, String>>,
) -> Response {
    let action = q.get("action").cloned().unwrap_or_default();
    if action != "wake-wait" && action != "sleep-wait" {
        return (StatusCode::BAD_REQUEST, Json(json!({"error": "invalid action"}))).into_response();
    }
    let Ok(sse_permit) = st.sse_sem.clone().try_acquire_owned() else {
        return (StatusCode::TOO_MANY_REQUESTS, Json(json!({"error": "too_many_sse_streams"}))).into_response();
    };

    let (tx, rx) = mpsc::channel::<Result<Event, Infallible>>(32);
    std::thread::spawn(move || {
        let _permit = sse_permit;
        let send = |line: String| -> bool {
            tx.blocking_send(Ok(Event::default().data(line))).is_ok()
        };
        let env = load_env();
        let ip = env
            .get("PC_LAN_IP")
            .cloned()
            .unwrap_or_else(|| "192.168.1.10".to_string());
        let port = env
            .get("PC_SSH_PORT")
            .and_then(|s| s.parse::<u16>().ok())
            .unwrap_or(22);

        if action == "wake-wait" {
            let uu_buf = env
                .get("UU_BUFFER_SEC")
                .and_then(|s| s.parse::<u64>().ok())
                .unwrap_or(3);
            let (ssh_ok, tcp_ms) = check_ssh_banner(&ip, port, 1000);
            if ssh_ok {
                send(format!("STAGE:ALREADY_ONLINE|0|{}", tcp_ms.unwrap_or(0.0)));
                send("DONE".to_string());
                return;
            }
            let t0 = Instant::now();
            if !send_wol_burst(&env, 3) {
                send("STAGE:WOL_ERROR|0|failed_to_send_wol".to_string());
                send("DONE".to_string());
                return;
            }
            if !send("STAGE:WOL_SENT|0|3_packets".to_string()) {
                return;
            }
            let mut ping_seen = false;
            let mut resent = false;
            loop {
                if tx.is_closed() {
                    return;
                }
                let elapsed = (t0.elapsed().as_secs_f64() * 10.0).round() / 10.0;
                if elapsed > 65.0 {
                    let _ = send(format!("STAGE:TIMEOUT|{elapsed}|no_response"));
                    break;
                }
                let (s_ok, s_ms) = check_ssh_banner(&ip, port, 1200);
                if s_ok {
                    let ms = s_ms.unwrap_or(0.0);
                    if !send(format!("STAGE:SSH_READY|{elapsed}|{ms}")) {
                        return;
                    }
                    if uu_buf > 0 {
                        std::thread::sleep(Duration::from_secs(uu_buf));
                    }
                    let total_sec = (t0.elapsed().as_secs_f64() * 10.0).round() / 10.0;
                    let _ = send(format!("STAGE:UU_READY|{total_sec}|{ms}"));
                    break;
                }
                let (p_ok, p_ms) = ping_pc(&ip, 1);
                if p_ok && !ping_seen {
                    ping_seen = true;
                    if !send(format!("STAGE:PING_UP|{elapsed}|{}", p_ms.unwrap_or(0.0))) {
                        return;
                    }
                } else if !p_ok && !resent && elapsed >= 20.0 {
                    resent = true;
                    let _ = send_wol_burst(&env, 2);
                    if !send(format!("STAGE:WOL_RETRY|{elapsed}|2_packets")) {
                        return;
                    }
                }
                std::thread::sleep(Duration::from_secs(1));
            }
        } else {
            let user = env
                .get("PC_SLEEP_USER")
                .cloned()
                .unwrap_or_else(|| "pc-sleep".to_string());
            let (s_ok, _) = check_ssh_banner(&ip, port, 1000);
            let (p_ok, _) = ping_pc(&ip, 1);
            if !s_ok && !p_ok {
                send("STAGE:ALREADY_ASLEEP|0|offline".to_string());
                send("DONE".to_string());
                return;
            }
            let t0 = Instant::now();
            send("STAGE:SLEEP_SENT|0|triggering".to_string());
            let sleep_key = crate::paths::home_dir().to_path_buf()
                .join(".ssh")
                .join("id_ed25519_sleep_pc");
            let known_hosts = crate::paths::home_dir().join(".ssh").join("known_hosts");
            let bracketed = format!("[{ip}]:{port}");
            let host_pinned = fs::read_to_string(&known_hosts)
                .map(|s| {
                    s.lines().any(|l| {
                        let t = l.trim();
                        !t.is_empty()
                            && !t.starts_with('#')
                            && (t.starts_with(&ip)
                                || t.starts_with(&bracketed)
                                || t.contains(&format!(",{ip} "))
                                || t.contains(&format!(",{bracketed} ")))
                    })
                })
                .unwrap_or(false);
            if !host_pinned {
                send(format!("STAGE:SSH_UNTRUSTED|0|请在服务端 Termux 执行 ssh-keyscan -p {port} {ip} >> ~/.ssh/known_hosts 固定主机指纹"));
                send("DONE".to_string());
                return;
            }
            let host_check_opt = "StrictHostKeyChecking=yes";
            let mut ssh_child = Command::new(crate::paths::bin_dir().join("ssh"))
                .args([
                    "-T",
                    "-n",
                    "-i",
                    &sleep_key.to_string_lossy(),
                    "-o",
                    "IdentitiesOnly=yes",
                    "-o",
                    "BatchMode=yes",
                    "-o",
                    host_check_opt,
                    "-o",
                    "ConnectTimeout=10",
                    &format!("{user}@{ip}"),
                ])
                .stdout(Stdio::null())
                .stderr(Stdio::null())
                .spawn()
                .ok();
            let mut down_streak = 0u32;
            loop {
                if tx.is_closed() {
                    break;
                }
                let elapsed = (t0.elapsed().as_secs_f64() * 10.0).round() / 10.0;
                if elapsed > 30.0 {
                    if let Some(ref mut c) = ssh_child {
                        let _ = c.kill();
                        let _ = c.wait();
                    }
                    send(format!("STAGE:STILL_AWAKE|{elapsed}|pc_did_not_suspend"));
                    break;
                }
                let (s_ok, _) = check_ssh_banner(&ip, port, 800);
                let p_ok = if s_ok { true } else { ping_pc(&ip, 1).0 };
                if !s_ok && !p_ok {
                    down_streak += 1;
                    if down_streak >= 3 {
                        if let Some(ref mut c) = ssh_child {
                            let _ = c.kill();
                            let _ = c.wait();
                        }
                        send(format!("STAGE:ASLEEP|{elapsed}|confirmed_offline"));
                        break;
                    }
                } else {
                    down_streak = 0;
                }
                std::thread::sleep(Duration::from_secs(1));
            }
            if let Some(ref mut c) = ssh_child {
                let _ = c.kill();
                let _ = c.wait();
            }
        }
        send("DONE".to_string());
    });

    let stream = ReceiverStream::new(rx);
    Sse::new(stream)
        .keep_alive(KeepAlive::default())
        .into_response()
}

async fn get_offline_list(
    State(st): State<AppState>,
) -> Response {
    Json(st.offline.list_tasks()).into_response()
}

#[derive(Deserialize)]
struct OfflineAddReq {
    #[serde(default)]
    url: String,
    #[serde(default)]
    target_dir: String,
    #[serde(default)]
    name: String,
}

async fn post_offline_add(
    State(st): State<AppState>,
    headers: HeaderMap,
    Json(body): Json<OfflineAddReq>,
) -> Response {
    if body.name.contains('/') || body.name.contains('\\') || body.name.contains("..") {
        return (StatusCode::BAD_REQUEST, Json(json!({"error": "非法文件名"}))).into_response();
    }
    let combined_offline = if body.name.trim().is_empty() {
        body.target_dir.clone()
    } else {
        format!("{}/{}", body.target_dir.trim_end_matches('/'), body.name.trim())
    };
    let vault_hdr = extract_vault_session(&headers);
    if nas_ops::is_private_path_blocked(&body.target_dir, vault_hdr)
        || nas_ops::is_private_path_blocked(&combined_offline, vault_hdr)
    {
        return vault_forbidden();
    }
    // DNS 解析和目录创建都可能阻塞，不能占用仅有的两个网络线程。
    blocking_json(ErrorFormat::Plain, move || {
        st.offline.add_task(&body.url, &body.target_dir, &body.name)
            .map(|task| json!({"ok": true, "task": task}))
    }).await
}

#[derive(Deserialize)]
struct OfflineCancelReq {
    #[serde(default)]
    id: String,
}

async fn post_offline_cancel(
    State(st): State<AppState>,
    Json(body): Json<OfflineCancelReq>,
) -> Response {
    blocking_status(StatusCode::OK, move || st.offline.cancel_task(&body.id)).await
}

async fn get_search(headers: HeaderMap, Query(q): Query<HashMap<String, String>>) -> Response {
    let query_s = q.get("q").cloned().unwrap_or_default();
    let dir_s = q.get("dir").cloned().unwrap_or_else(|| "/".to_string());
    let vault_hdr = headers
        .get("x-vault-session")
        .and_then(|v| v.to_str().ok())
        .map(|s| s.to_string());
    if nas_ops::is_private_path_blocked(&dir_s, vault_hdr.as_deref()) {
        return (StatusCode::FORBIDDEN, Json(json!({"error": "隐私文件夹未解锁"}))).into_response();
    }
    match tokio::task::spawn_blocking(move || nas_ops::search_files(&query_s, &dir_s, 120)).await {
        Ok(Ok(items)) => {
            let filtered: Vec<Value> = items
                .into_iter()
                .filter(|item| {
                    let p = item.get("path").and_then(|v| v.as_str()).unwrap_or("");
                    !nas_ops::is_private_path_blocked(p, vault_hdr.as_deref())
                })
                .collect();
            Json(json!({"ok": true, "items": filtered})).into_response()
        }
        Ok(Err(e)) => (StatusCode::BAD_REQUEST, Json(json!({"error": e}))).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({"error": e.to_string()}))).into_response(),
    }
}

async fn get_stats(headers: HeaderMap, Query(q): Query<HashMap<String, String>>) -> Response {
    let path_s = q.get("path").cloned().unwrap_or_else(|| "/".to_string());
    if nas_ops::is_private_path_blocked(&path_s, extract_vault_session(&headers)) {
        return vault_forbidden();
    }
    blocking_json(ErrorFormat::Plain, move || nas_ops::get_path_stats(&path_s)).await
}

async fn get_thumb(
    State(st): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<HashMap<String, String>>,
) -> Response {
    let path_s = q.get("path").cloned().unwrap_or_default();
    let vault_hdr = headers.get("x-vault-session").and_then(|v| v.to_str().ok());
    if nas_ops::is_private_path_blocked(&path_s, vault_hdr) {
        return StatusCode::FORBIDDEN.into_response();
    }
    let max_dim = q
        .get("w")
        .and_then(|v| v.parse::<u32>().ok())
        .unwrap_or(360);
    match nas_ops::get_or_create_thumb(&path_s, max_dim, st.thumb_sem.clone()).await {
        Ok((bytes, ctype)) => {
            let mut h = HeaderMap::new();
            h.insert(header::CONTENT_TYPE, HeaderValue::from_static(ctype));
            h.insert(
                header::CACHE_CONTROL,
                HeaderValue::from_static("private, max-age=31536000, immutable"),
            );
            (StatusCode::OK, h, bytes).into_response()
        }
        Err(_) => StatusCode::NOT_FOUND.into_response(),
    }
}

async fn get_pdf_meta(
    headers: HeaderMap,
    Query(q): Query<HashMap<String, String>>,
) -> Response {
    let path_s = q.get("path").cloned().unwrap_or_default();
    let vault_hdr = headers.get("x-vault-session").and_then(|v| v.to_str().ok());
    if nas_ops::is_private_path_blocked(&path_s, vault_hdr) {
        return StatusCode::FORBIDDEN.into_response();
    }
    match nas_ops::get_pdf_meta(&path_s).await {
        Ok(v) => (StatusCode::OK, Json(v)).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({"ok": false, "error": e}))).into_response(),
    }
}

async fn get_pdf_page(
    State(st): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<HashMap<String, String>>,
) -> Response {
    let path_s = q.get("path").cloned().unwrap_or_default();
    let vault_hdr = headers.get("x-vault-session").and_then(|v| v.to_str().ok());
    if nas_ops::is_private_path_blocked(&path_s, vault_hdr) {
        return StatusCode::FORBIDDEN.into_response();
    }
    let page = q.get("page").and_then(|v| v.parse::<u32>().ok()).unwrap_or(0);
    let max_w = q.get("w").and_then(|v| v.parse::<u32>().ok()).unwrap_or(1440);
    match nas_ops::get_or_render_pdf_page(&path_s, page, max_w, st.thumb_sem.clone()).await {
        Ok((bytes, ctype)) => {
            let mut h = HeaderMap::new();
            h.insert(header::CONTENT_TYPE, HeaderValue::from_static(ctype));
            h.insert(
                header::CACHE_CONTROL,
                HeaderValue::from_static("private, max-age=31536000, immutable"),
            );
            (StatusCode::OK, h, bytes).into_response()
        }
        Err(_) => StatusCode::NOT_FOUND.into_response(),
    }
}

#[derive(Deserialize)]
struct WarmupReq {
    #[serde(default)]
    path: String,
}

async fn post_thumb_warmup(
    State(st): State<AppState>,
    headers: HeaderMap,
    Json(body): Json<WarmupReq>,
) -> Response {
    let dir = body.path.trim().to_string();
    if !dir.is_empty() && nas_ops::is_private_path_blocked(&dir, extract_vault_session(&headers)) {
        return vault_forbidden();
    }
    if !dir.is_empty() {
        nas_ops::spawn_warmup_dir_thumbs(dir, st.thumb_sem.clone());
    }
    (StatusCode::OK, Json(json!({"ok": true}))).into_response()
}

#[derive(Deserialize)]
struct ExtractReq {
    #[serde(default)]
    path: String,
    #[serde(default)]
    target_dir: String,
    #[serde(default)]
    password: String,
}

async fn post_extract(headers: HeaderMap, Json(body): Json<ExtractReq>) -> Response {
    let vault_hdr = extract_vault_session(&headers);
    if nas_ops::is_private_path_blocked(&body.path, vault_hdr)
        || nas_ops::is_private_path_blocked(&body.target_dir, vault_hdr)
    {
        return vault_forbidden();
    }
    blocking_json(ErrorFormat::Password, move || {
        nas_ops::extract_archive(&body.path, &body.target_dir, &body.password)
    }).await
}

#[derive(Deserialize)]
struct CompressReq {
    #[serde(default)]
    dir: String,
    #[serde(default)]
    names: Vec<String>,
    #[serde(default)]
    output_name: String,
    #[serde(default)]
    password: String,
}

async fn post_compress(headers: HeaderMap, Json(body): Json<CompressReq>) -> Response {
    let vault_hdr = extract_vault_session(&headers);
    let base_trim = body.dir.trim_end_matches('/');
    if nas_ops::is_private_path_blocked(&body.dir, vault_hdr)
        || (!body.output_name.is_empty()
            && nas_ops::is_private_path_blocked(&format!("{base_trim}/{}", body.output_name), vault_hdr))
        || body
            .names
            .iter()
            .any(|n| nas_ops::is_private_path_blocked(&format!("{base_trim}/{n}"), vault_hdr))
    {
        return vault_forbidden();
    }
    blocking_json(ErrorFormat::Plain, move || {
        nas_ops::compress_items(&body.dir, &body.names, &body.output_name, &body.password)
    }).await
}

#[derive(Deserialize)]
struct VaultLockReq {
    #[serde(default)]
    path: String,
    #[serde(default)]
    password: String,
    #[serde(default = "default_true")]
    remove_source: bool,
}

async fn post_vault_lock(headers: HeaderMap, Json(body): Json<VaultLockReq>) -> Response {
    if nas_ops::is_private_path_blocked(&body.path, extract_vault_session(&headers)) {
        return vault_forbidden();
    }
    blocking_json(ErrorFormat::Plain, move || {
        nas_ops::lock_folder_vault(&body.path, &body.password, body.remove_source)
    }).await
}

#[derive(Deserialize)]
struct VaultUnlockReq {
    #[serde(default)]
    path: String,
    #[serde(default)]
    password: String,
    #[serde(default)]
    remove_vault: bool,
}

async fn post_vault_unlock(headers: HeaderMap, Json(body): Json<VaultUnlockReq>) -> Response {
    if nas_ops::is_private_path_blocked(&body.path, extract_vault_session(&headers)) {
        return vault_forbidden();
    }
    blocking_json(ErrorFormat::Password, move || {
        nas_ops::unlock_folder_vault(&body.path, &body.password, body.remove_vault)
    }).await
}

#[derive(Deserialize)]
struct PrivateFolderReq {
    #[serde(default)]
    path: String,
    #[serde(default)]
    password: String,
}

async fn get_archive_progress() -> Response {
    Json(nas_ops::get_archive_progress()).into_response()
}

async fn get_private_list() -> Response {
    blocking_status(StatusCode::OK, nas_ops::list_private_folders).await
}

async fn post_private_lock(Json(body): Json<PrivateFolderReq>) -> Response {
    blocking_json(ErrorFormat::Plain, move || nas_ops::set_private_folder(&body.path, &body.password)).await
}

async fn post_private_verify(Json(body): Json<PrivateFolderReq>) -> Response {
    blocking_json(ErrorFormat::Plain, move || {
        nas_ops::verify_private_folder(&body.path, &body.password)
    }).await
}

async fn post_private_unlock(Json(body): Json<PrivateFolderReq>) -> Response {
    blocking_json(ErrorFormat::Plain, move || {
        nas_ops::remove_private_folder(&body.path, &body.password)
    }).await
}

async fn get_battery_policy() -> Response {
    blocking_status(StatusCode::OK, read_battery_policy_state).await
}

async fn post_battery_policy(Json(body): Json<Value>) -> Response {
    blocking_status(StatusCode::BAD_REQUEST, move || save_battery_policy(&body)).await
}

async fn get_suite_status() -> Response {
    blocking_status(StatusCode::OK, suite::get_suite_status).await
}

#[derive(Deserialize)]
struct SuiteToggleReq {
    #[serde(default)]
    id: String,
    #[serde(default = "default_true")]
    enabled: bool,
}

fn default_true() -> bool {
    true
}

async fn post_suite_toggle(Json(body): Json<SuiteToggleReq>) -> Response {
    blocking_status(StatusCode::BAD_REQUEST, move || {
        suite::toggle_service(body.id.trim(), body.enabled)
    }).await
}

// ---------- AI 助手任务与审批实时事件中心 (/api/ai/*) ----------

#[derive(Deserialize)]
struct AiIdActionReq {
    #[serde(default)]
    id: Option<String>,
    #[serde(default)]
    dedupe_key: Option<String>,
    #[serde(default)]
    all: bool,
}

async fn post_ai_notify(
    State(st): State<AppState>,
    Json(body): Json<ai_events::NotifyAiEventReq>,
) -> Response {
    let (event, deduped) = st.ai_events.push_event(body);
    Json(json!({
        "ok": true,
        "deduped": deduped,
        "event": event
    }))
    .into_response()
}

async fn get_ai_list(State(st): State<AppState>) -> Response {
    Json(st.ai_events.list_summary()).into_response()
}

#[derive(Deserialize)]
struct AiDecideReq {
    #[serde(default)]
    id: String,
    #[serde(default)]
    action: String,
}

async fn post_ai_ack(
    State(st): State<AppState>,
    Json(body): Json<AiIdActionReq>,
) -> Response {
    Json(st.ai_events.ack(body.id.as_deref(), body.all)).into_response()
}

async fn post_ai_decide(
    State(st): State<AppState>,
    Json(body): Json<AiDecideReq>,
) -> Response {
    match st.ai_events.decide(&body.id, &body.action) {
        Ok(v) => Json(v).into_response(),
        Err(code) => {
            let status = if code == "not_found" {
                StatusCode::NOT_FOUND
            } else {
                StatusCode::BAD_REQUEST
            };
            (status, Json(json!({ "ok": false, "error": code }))).into_response()
        }
    }
}

async fn post_ai_delete(
    State(st): State<AppState>,
    Json(body): Json<AiIdActionReq>,
) -> Response {
    Json(st.ai_events.delete(body.id.as_deref(), body.dedupe_key.as_deref(), body.all)).into_response()
}

async fn get_ai_events(State(st): State<AppState>) -> Response {
    let Ok(permit) = st.ai_sse_sem.clone().try_acquire_owned() else {
        return (
            StatusCode::TOO_MANY_REQUESTS,
            Json(json!({"error": "too_many_ai_sse_streams"})),
        )
            .into_response();
    };
    let (rx, snapshot) = st.ai_events.subscribe_and_snapshot();
    let (tx, out_rx) = mpsc::channel::<Result<Event, Infallible>>(64);
    tokio::spawn(async move {
        let _permit = permit;
        let snap_frame = ai_events::AiWireFrame::Snapshot { events: snapshot };
        if let Ok(s) = serde_json::to_string(&snap_frame) {
            if tx.send(Ok(Event::default().event("snapshot").data(s))).await.is_err() {
                return;
            }
        }
        let mut bstream = BroadcastStream::new(rx);
        loop {
            let item = tokio::select! {
                _ = process::shutdown_signal() => break,
                _ = tx.closed() => break,
                next_item = bstream.next() => match next_item {
                    Some(v) => v,
                    None => break,
                }
            };
            let ev = match item {
                Ok(frame) => {
                    let ev_name = match &frame {
                        ai_events::AiWireFrame::Snapshot { .. } => "snapshot",
                        ai_events::AiWireFrame::Created { .. } => "created",
                        ai_events::AiWireFrame::Acked { .. } => "acked",
                        ai_events::AiWireFrame::Decided { .. } => "decided",
                        ai_events::AiWireFrame::Deleted { .. } => "deleted",
                        ai_events::AiWireFrame::Resync { .. } => "resync",
                    };
                    serde_json::to_string(&frame)
                        .ok()
                        .map(|s| Event::default().event(ev_name).data(s))
                }
                Err(tokio_stream::wrappers::errors::BroadcastStreamRecvError::Lagged(n)) => {
                    let resync = ai_events::AiWireFrame::Resync { lagged: n };
                    serde_json::to_string(&resync)
                        .ok()
                        .map(|s| Event::default().event("resync").data(s))
                }
            };
            if let Some(e) = ev {
                if tx.send(Ok(e)).await.is_err() {
                    break;
                }
            }
        }
    });

    let mut resp = Sse::new(ReceiverStream::new(out_rx))
        .keep_alive(KeepAlive::new().interval(Duration::from_secs(15)).text("ping"))
        .into_response();
    resp.headers_mut().insert(
        header::CACHE_CONTROL,
        HeaderValue::from_static("no-cache, no-store"),
    );
    resp.headers_mut().insert(
        header::HeaderName::from_static("x-accel-buffering"),
        HeaderValue::from_static("no"),
    );
    resp
}

// ---------- 服务端 BLE 蓝牙灯光桥接代理 (127.0.0.1:5248) ----------

fn wake_or_unfreeze_ble_hub(need_start: bool) -> bool {
    // 仅在存在 Root 时执行毫秒级 cgroup 解冻与按需拉起；无 Root 环境自动跳过不报错
    if !suite::has_root_su() {
        return false;
    }
    let script = if need_start {
        "UID=$(stat -c %u /data/data/io.github.auconputer.hub 2>/dev/null); \
         [ -n \"$UID\" ] && [ -w \"/sys/fs/cgroup/uid_$UID/cgroup.freeze\" ] && echo 0 > \"/sys/fs/cgroup/uid_$UID/cgroup.freeze\" 2>/dev/null; \
         am start-foreground-service -n io.github.auconputer.hub/io.github.auconputer.app.service.BleBridgeService -a io.github.auconputer.hub.BLE_START >/dev/null 2>&1; \
         [ -n \"$UID\" ] && [ -w \"/sys/fs/cgroup/uid_$UID/cgroup.freeze\" ] && echo 0 > \"/sys/fs/cgroup/uid_$UID/cgroup.freeze\" 2>/dev/null; true"
    } else {
        "UID=$(stat -c %u /data/data/io.github.auconputer.hub 2>/dev/null); \
         [ -n \"$UID\" ] && [ -w \"/sys/fs/cgroup/uid_$UID/cgroup.freeze\" ] && echo 0 > \"/sys/fs/cgroup/uid_$UID/cgroup.freeze\" 2>/dev/null; true"
    };
    Command::new("su")
        .args(["-c", script])
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .status()
        .map(|s| s.success())
        .unwrap_or(false)
}

async fn send_ble_bridge_once(
    method: &str,
    path: &str,
    body_bytes: &[u8],
    read_timeout_secs: u64,
) -> Result<Value, &'static str> {
    use tokio::net::TcpStream as AsyncTcpStream;
    let connect_res = tokio::time::timeout(
        Duration::from_secs(2),
        AsyncTcpStream::connect("127.0.0.1:5248"),
    )
    .await;

    let mut stream = match connect_res {
        Ok(Ok(s)) => s,
        _ => return Err("connect_failed"),
    };

    let ble_tok = expected_token();
    let req_head = format!(
        "{} {} HTTP/1.1\r\nHost: 127.0.0.1:5248\r\nContent-Type: application/json\r\nX-Ble-Token: {}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        method,
        path,
        ble_tok,
        body_bytes.len()
    );
    let io_res = tokio::time::timeout(Duration::from_secs(read_timeout_secs), async {
        stream.write_all(req_head.as_bytes()).await?;
        if !body_bytes.is_empty() {
            stream.write_all(body_bytes).await?;
        }
        stream.flush().await?;
        let mut buf = Vec::with_capacity(4096);
        stream.read_to_end(&mut buf).await?;
        Ok::<Vec<u8>, std::io::Error>(buf)
    })
    .await;

    let raw = match io_res {
        Ok(Ok(bytes)) if !bytes.is_empty() => bytes,
        _ => return Err("timeout"),
    };

    let body_slice = raw
        .windows(4)
        .position(|w| w == b"\r\n\r\n")
        .map(|pos| &raw[pos + 4..])
        .unwrap_or(&raw[..]);

    serde_json::from_slice::<Value>(body_slice).map_err(|_| "bad_json")
}

async fn forward_to_ble_bridge(method: &str, path: &str, body_bytes: &[u8]) -> Response {
    // 优先 0.3ms 直连本机 :5248（不提前 fork su，保证热连接切色 15ms 级极速响应）
    let is_action = path != "/ble/state";
    let first_timeout = if is_action { 8 } else { 2 };
    match send_ble_bridge_once(method, path, body_bytes, first_timeout).await {
        Ok(val) => return (StatusCode::OK, Json(val)).into_response(),
        Err(reason) => {
            // 若被墓碑冻结（timeout）或服务未启（connect_failed），自动解冻/拉起并立即重试一次
            let need_start = reason == "connect_failed";
            let healed = tokio::task::spawn_blocking(move || wake_or_unfreeze_ble_hub(need_start))
                .await
                .unwrap_or(false);
            if healed {
                if need_start {
                    tokio::time::sleep(Duration::from_millis(1200)).await;
                }
                let retry_timeout = if is_action { 8 } else { 3 };
                if let Ok(val) = send_ble_bridge_once(method, path, body_bytes, retry_timeout).await {
                    return (StatusCode::OK, Json(val)).into_response();
                }
            }
            let (running, msg) = match reason {
                "connect_failed" => (
                    false,
                    "服务端 BLE 桥接 (:5248) 未运行，请确认服务端 Hub App 蓝牙桥接已开启",
                ),
                "timeout" => (
                    false,
                    "服务端 BLE 桥接无响应（可能被系统省电/墓碑冻结，请在服务端应用管理开启「允许完全后台行为」）",
                ),
                _ => (true, "服务端 BLE 桥接返回了非 JSON 数据"),
            };
            (
                StatusCode::OK,
                Json(json!({
                    "ok": false,
                    "running": running,
                    "error": msg
                })),
            )
                .into_response()
        }
    }
}

async fn get_ble_state() -> Response {
    forward_to_ble_bridge("GET", "/ble/state", b"").await
}

async fn post_ble_scan(body: axum::body::Bytes) -> Response {
    forward_to_ble_bridge("POST", "/ble/scan", &body).await
}

async fn post_ble_bind(body: axum::body::Bytes) -> Response {
    forward_to_ble_bridge("POST", "/ble/bind", &body).await
}

async fn post_ble_ctrl(body: axum::body::Bytes) -> Response {
    forward_to_ble_bridge("POST", "/ble/ctrl", &body).await
}

async fn post_ble_led(body: axum::body::Bytes) -> Response {
    forward_to_ble_bridge("POST", "/ble/led", &body).await
}

async fn get_security_status(
    State(state): State<AppState>,
) -> Response {
    Json(json!({
        "security": state.security.status_json(&state.cert_pin, state.tls_port, state.strict_hmac),
        "ddns": state.ddns.status_json(),
    }))
    .into_response()
}

async fn post_ddns_sync(
    State(state): State<AppState>,
) -> Response {
    let env = load_env();
    Json(state.ddns.sync_once(&env, true).await).into_response()
}

#[derive(Deserialize)]
struct VersionSnapshotReq {
    #[serde(default)]
    path: String,
    #[serde(default)]
    device_name: String,
    #[serde(default)]
    note: String,
}

async fn post_version_snapshot(Json(body): Json<VersionSnapshotReq>) -> Response {
    blocking_json(ErrorFormat::Standard, move || {
        versions::create_snapshot(&body.path, &body.device_name, &body.note)
    }).await
}

async fn get_version_list(Query(q): Query<HashMap<String, String>>) -> Response {
    let path = q.get("path").cloned().unwrap_or_default();
    blocking_json(ErrorFormat::Standard, move || versions::list_versions(&path)).await
}

async fn get_version_download(
    Query(q): Query<HashMap<String, String>>,
) -> Response {
    let path = q.get("path").cloned().unwrap_or_default();
    let version_id = q.get("version_id").cloned().unwrap_or_default();
    let resolved = tokio::task::spawn_blocking(move || versions::resolve_version_blob(&path, &version_id)).await;
    match resolved {
        Ok(Ok((blob_path, entry))) => match tokio::fs::File::open(&blob_path).await {
            Ok(file) => {
                use tokio::io::AsyncReadExt;
                let stream = futures_util::stream::try_unfold(file, |mut f| async move {
                    let mut buf = vec![0u8; 64 * 1024];
                    match f.read(&mut buf).await {
                        Ok(0) => Ok(None),
                        Ok(n) => {
                            buf.truncate(n);
                            Ok(Some((buf, f)))
                        }
                        Err(e) => Err(std::io::Error::new(e.kind(), e.to_string())),
                    }
                });
                let mut resp = Response::new(Body::from_stream(stream));
                let safe_name: String = entry
                    .original_name
                    .chars()
                    .map(|c| if c == '"' || c == '\r' || c == '\n' || c == '\\' || c == '/' { '_' } else { c })
                    .collect();
                if let Ok(v) = HeaderValue::from_str(&format!("attachment; filename=\"{safe_name}\"")) {
                    resp.headers_mut().insert(header::CONTENT_DISPOSITION, v);
                }
                resp.headers_mut().insert(
                    header::CONTENT_TYPE,
                    HeaderValue::from_static("application/octet-stream"),
                );
                resp
            }
            Err(_) => (StatusCode::NOT_FOUND, Json(json!({"ok": false, "error": "读取版本文件失败"}))).into_response(),
        },
        Ok(Err(e)) => (StatusCode::BAD_REQUEST, Json(json!({"ok": false, "error": e}))).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({"ok": false, "error": e.to_string()}))).into_response(),
    }
}

#[derive(Deserialize)]
struct VersionTargetReq {
    #[serde(default)]
    path: String,
    #[serde(default)]
    version_id: String,
}

async fn post_version_restore_copy(Json(body): Json<VersionTargetReq>) -> Response {
    blocking_json(ErrorFormat::Standard, move || {
        versions::restore_as_copy(&body.path, &body.version_id)
    }).await
}

async fn post_version_delete(Json(body): Json<VersionTargetReq>) -> Response {
    blocking_json(ErrorFormat::Standard, move || {
        versions::delete_version(&body.path, &body.version_id)
    }).await
}

async fn get_reading_sync(Query(q): Query<HashMap<String, String>>) -> Response {
    let scope = q.get("scope").cloned().unwrap_or_default();
    let path = q.get("path").cloned().unwrap_or_default();
    blocking_json(ErrorFormat::Standard, move || reading_sync::get_progress(&scope, &path)).await
}

async fn post_reading_sync(Json(body): Json<reading_sync::ReadingProgressRecord>) -> Response {
    blocking_json(ErrorFormat::Standard, move || reading_sync::push_progress(body)).await
}

async fn get_fts_config() -> Response {
    blocking_json(ErrorFormat::Standard, move || Ok(fts::get_config())).await
}

#[derive(Deserialize)]
struct FtsConfigReq {
    #[serde(default)]
    dirs: Vec<String>,
}

async fn post_fts_config(Json(body): Json<FtsConfigReq>) -> Response {
    blocking_json(ErrorFormat::Standard, move || fts::set_config(body.dirs)).await
}

#[derive(Deserialize)]
struct FtsRebuildReq {
    #[serde(default)]
    force_full: bool,
}

async fn post_fts_rebuild(body: Option<Json<FtsRebuildReq>>) -> Response {
    let force_full = body.map(|b| b.0.force_full).unwrap_or(false);
    blocking_json(ErrorFormat::Standard, move || fts::rebuild_index(force_full)).await
}

async fn get_fts_status() -> Response {
    blocking_json(ErrorFormat::Standard, move || Ok(fts::get_status())).await
}

#[derive(Deserialize)]
struct FtsRemoveReq {
    path: String,
}

async fn post_fts_remove(Json(body): Json<FtsRemoveReq>) -> Response {
    blocking_json(ErrorFormat::Standard, move || fts::remove_path(&body.path)).await
}

async fn get_version_usage() -> Response {
    blocking_json(ErrorFormat::Standard, move || Ok(versions::get_usage_summary())).await
}

#[derive(Deserialize)]
struct TrashMetaUpsertReq {
    trash_name: String,
    original_dir: String,
    original_name: String,
    #[serde(default)]
    op_id: String,
    #[serde(default)]
    device_name: String,
    #[serde(default = "default_trash_status")]
    status: String,
}

fn default_trash_status() -> String {
    "active".to_string()
}

#[derive(Deserialize)]
struct TrashMetaRemoveReq {
    trash_name: String,
}

#[derive(Deserialize)]
struct TrashPolicyReq {
    #[serde(alias = "auto_cleanup_enabled")]
    enabled: bool,
    retention_days: u32,
}

#[derive(Deserialize)]
struct TrashCleanupReq {
    retention_days: u32,
}

async fn get_trash_meta() -> Response {
    blocking_json(ErrorFormat::Standard, trash_meta::list_trash_meta).await
}

fn collect_health_sample_now() -> health_history::HealthSample {
    let storage = get_storage_info();
    let battery = get_battery_info();
    let free_gb = storage.get("free_gb").and_then(|v| v.as_f64()).unwrap_or(0.0).max(0.0);
    let total_gb = storage.get("total_gb").and_then(|v| v.as_f64()).unwrap_or(0.0).max(0.0);
    let temp_c = battery.get("temp_c").and_then(|v| v.as_f64()).unwrap_or(0.0) as f32;
    let battery_pct = battery.get("capacity").and_then(|v| v.as_i64()).unwrap_or(-1) as i32;
    let ts_ms = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0);
    health_history::HealthSample {
        ts_ms,
        free_bytes: (free_gb * 1024.0 * 1024.0 * 1024.0) as u64,
        total_bytes: (total_gb * 1024.0 * 1024.0 * 1024.0) as u64,
        temp_c,
        battery_pct,
        charge_anomaly: battery["charge_anomaly"].as_str().unwrap_or_default().to_owned(),
        stalled_minutes: battery["stalled_minutes"].as_u64().unwrap_or_default(),
    }
}

async fn get_space_analysis() -> Response {
    blocking_json(ErrorFormat::Standard, || {
        space_analyzer::analyze_nas_space().map(|report| json!({"ok": true, "report": report}))
    }).await
}

async fn get_health_history(Query(q): Query<HashMap<String, String>>) -> Response {
    let days = q
        .get("days")
        .and_then(|v| v.parse::<u32>().ok())
        .unwrap_or(7);
    blocking_json(ErrorFormat::Standard, move || {
        let _ = health_history::record_sample(collect_health_sample_now());
        health_history::get_history(days).map(|hist| json!({"ok": true, "history": hist}))
    }).await
}

async fn post_trash_meta_upsert(Json(body): Json<TrashMetaUpsertReq>) -> Response {
    blocking_json(ErrorFormat::Standard, move || {
        trash_meta::upsert_trash_record(
            &body.trash_name,
            &body.original_dir,
            &body.original_name,
            &body.op_id,
            &body.device_name,
            &body.status,
        )
    }).await
}

async fn post_trash_meta_remove(Json(body): Json<TrashMetaRemoveReq>) -> Response {
    blocking_json(ErrorFormat::Standard, move || trash_meta::mark_trash_removed(&body.trash_name)).await
}

async fn post_trash_policy(Json(body): Json<TrashPolicyReq>) -> Response {
    blocking_json(ErrorFormat::Standard, move || {
        trash_meta::set_cleanup_policy(body.enabled, body.retention_days)
    }).await
}

async fn get_trash_cleanup_preview(Query(q): Query<HashMap<String, String>>) -> Response {
    let days = q
        .get("retention_days")
        .and_then(|s| s.parse::<u32>().ok())
        .unwrap_or(30);
    blocking_json(ErrorFormat::Standard, move || trash_meta::preview_expired_cleanup(days)).await
}

async fn post_trash_cleanup_execute(Json(body): Json<TrashCleanupReq>) -> Response {
    blocking_json(ErrorFormat::Standard, move || {
        trash_meta::execute_expired_cleanup(body.retention_days)
    }).await
}

async fn get_fts_search(Query(q): Query<HashMap<String, String>>) -> Response {
    let query = q.get("q").cloned().unwrap_or_default();
    let dir = q.get("dir").cloned().filter(|s| !s.trim().is_empty());
    let limit = q
        .get("limit")
        .and_then(|s| s.parse::<usize>().ok())
        .unwrap_or(40);
    blocking_json(ErrorFormat::Standard, move || Ok(fts::search(&query, dir.as_deref(), limit))).await
}

/// 仅定义业务路由。两个监听器必须在挂载状态后分别包上鉴权层，不能直接 serve 此表。
fn routes() -> Router<AppState> {
    Router::new()
        .route("/api/ping", get(get_ping))
        .route("/api/status", get(get_status))
        .route("/api/stream", get(get_stream))
        .route("/api/nas/offline/list", get(get_offline_list))
        .route("/api/nas/offline/add", post(post_offline_add))
        .route("/api/nas/offline/cancel", post(post_offline_cancel))
        .route("/api/nas/search", get(get_search))
        .route("/api/nas/stats", get(get_stats))
        .route("/api/nas/thumb", get(get_thumb))
        .route("/api/nas/thumb/warmup", post(post_thumb_warmup))
        .route("/api/nas/pdf/meta", get(get_pdf_meta))
        .route("/api/nas/pdf/page", get(get_pdf_page))
        .route("/api/nas/archive/extract", post(post_extract))
        .route("/api/nas/archive/compress", post(post_compress))
        .route("/api/nas/archive/progress", get(get_archive_progress))
        .route("/api/nas/vault/lock", post(post_vault_lock))
        .route("/api/nas/vault/unlock", post(post_vault_unlock))
        .route("/api/nas/private/list", get(get_private_list))
        .route("/api/nas/private/lock", post(post_private_lock))
        .route("/api/nas/private/verify", post(post_private_verify))
        .route("/api/nas/private/unlock", post(post_private_unlock))
        .route("/api/nas/versions/snapshot", post(post_version_snapshot).layer(DefaultBodyLimit::max(64 * 1024)))
        .route("/api/nas/versions/list", get(get_version_list))
        .route("/api/nas/versions/download", get(get_version_download))
        .route("/api/nas/versions/restore_copy", post(post_version_restore_copy).layer(DefaultBodyLimit::max(64 * 1024)))
        .route("/api/nas/versions/delete", post(post_version_delete).layer(DefaultBodyLimit::max(64 * 1024)))
        .route("/api/nas/versions/usage", get(get_version_usage))
        .route("/api/nas/reading/get", get(get_reading_sync))
        .route("/api/nas/reading/push", post(post_reading_sync).layer(DefaultBodyLimit::max(64 * 1024)))
        .route("/api/nas/fts/config", get(get_fts_config).post(post_fts_config).layer(DefaultBodyLimit::max(64 * 1024)))
        .route("/api/nas/fts/rebuild", post(post_fts_rebuild).layer(DefaultBodyLimit::max(16 * 1024)))
        .route("/api/nas/fts/status", get(get_fts_status))
        .route("/api/nas/fts/search", get(get_fts_search))
        .route("/api/nas/fts/remove", post(post_fts_remove).layer(DefaultBodyLimit::max(16 * 1024)))
        .route("/api/nas/trash/meta", get(get_trash_meta).post(post_trash_meta_upsert).layer(DefaultBodyLimit::max(64 * 1024)))
        .route("/api/nas/trash/meta/remove", post(post_trash_meta_remove).layer(DefaultBodyLimit::max(16 * 1024)))
        .route("/api/nas/trash/policy", post(post_trash_policy).layer(DefaultBodyLimit::max(16 * 1024)))
        .route("/api/nas/trash/cleanup_preview", get(get_trash_cleanup_preview))
        .route("/api/nas/trash/cleanup_execute", post(post_trash_cleanup_execute).layer(DefaultBodyLimit::max(16 * 1024)))
        .route("/api/nas/space/analyze", get(get_space_analysis))
        .route("/api/hub/health/history", get(get_health_history))
        .route("/api/hub/battery_policy", get(get_battery_policy).post(post_battery_policy))
        .route("/api/hub/security/status", get(get_security_status))
        .route("/api/hub/ddns/sync", post(post_ddns_sync))
        .route("/api/suite/status", get(get_suite_status))
        .route("/api/suite/toggle", post(post_suite_toggle))
        .route(
            "/api/ai/notify",
            post(post_ai_notify).layer(DefaultBodyLimit::max(16 * 1024)),
        )
        .route("/api/ai/events", get(get_ai_events))
        .route("/api/ai/list", get(get_ai_list))
        .route("/api/ai/ack", post(post_ai_ack))
        .route(
            "/api/ai/decide",
            post(post_ai_decide).layer(DefaultBodyLimit::max(16 * 1024)),
        )
        .route("/api/ai/delete", post(post_ai_delete))
        .route("/api/ble/state", get(get_ble_state))
        .route("/api/ble/scan", post(post_ble_scan))
        .route("/api/ble/bind", post(post_ble_bind))
        .route("/api/ble/ctrl", post(post_ble_ctrl))
        .route("/api/ble/led", post(post_ble_led))
        .route("/api/hub/backup/export", get(backup::export))
        .route("/api/hub/backup/restore", post(backup::restore).layer(DefaultBodyLimit::max(backup::LIMIT)))
        .route("/api/mcp", any(mcp::handle_mcp))
        .route("/api/nas/upload/probe", post(dedup::handle_probe))
        .route("/api/nas/upload/reuse", post(dedup::handle_reuse))
        .route("/suite/adguard", any(proxy::adguard))
        .route("/suite/adguard/", any(proxy::adguard))
        .route("/suite/adguard/*path", any(proxy::adguard))
        .route("/nas/", any(proxy::openlist))
        .route("/nas/*path", any(proxy::openlist))
        .route("/nas", any(proxy::openlist))
}

fn main() {
    // 信号处理器只负责置位；Tokio 不需要额外开启 signal 功能。
    process::install().expect("无法注册退出信号");
    tokio::runtime::Builder::new_multi_thread()
        .worker_threads(2)
        .max_blocking_threads(8)
        .enable_all()
        .build()
        .expect("无法创建 Tokio 运行时")
        .block_on(run());
}

async fn run() {
    let _ = rustls::crypto::ring::default_provider().install_default();
    let args: Vec<String> = std::env::args().collect();
    if args.get(1).map(|s| s.as_str()) == Some("ensure-suite") {
        suite::ensure_enabled_services();
        println!("{}", suite::get_suite_status());
        return;
    }

    let env = load_env();
    let lan_port: u16 = env
        .get("HUB_PORT")
        .and_then(|v| v.parse().ok())
        .unwrap_or(PORT);
    let tls_port: u16 = env
        .get("HUB_TLS_PORT")
        .and_then(|v| v.parse().ok())
        .unwrap_or(DEFAULT_TLS_PORT);
    let strict_hmac = env.get("STRICT_HMAC").map(|v| v != "0").unwrap_or(true);
    let ddns_host = env
        .get("DDNS_HOSTNAME")
        .filter(|s| !s.trim().is_empty())
        .cloned();

    let nas_service_dir = crate::paths::service_dir();
    let security_guard = Arc::new(SecurityGuard::new(
        nas_service_dir.join("security_audit.log"),
    ));
    let tls_info = ensure_tls_cert(&nas_service_dir, ddns_host.as_deref()).ok();
    let cert_pin = tls_info
        .as_ref()
        .map(|i| i.sha256_pin.clone())
        .unwrap_or_default();
    if !cert_pin.is_empty() {
        println!("Enterprise TLS 1.3 Cert SHA-256 Pin: {cert_pin}");
    }

    let ddns_mgr = DdnsManager::new();
    ddns_mgr.clone().spawn_background_loop(|| (*load_env()).clone());

    // 后台每 30 分钟记录一次容量与温度健康快照（最多保留 90 天）
    tokio::spawn(async {
        let _ = tokio::task::spawn_blocking(|| {
            let _ = health_history::record_sample(collect_health_sample_now());
        })
        .await;
        loop {
            tokio::time::sleep(Duration::from_secs(1800)).await;
            let _ = tokio::task::spawn_blocking(|| {
                let _ = health_history::record_sample(collect_health_sample_now());
            })
            .await;
        }
    });

    // 启动时后台异步拉起全部已启用的家庭微服套件，并每 60 秒自愈巡检（0 额外看门狗进程开销）
    tokio::spawn(async {
        let _ = tokio::task::spawn_blocking(suite::ensure_enabled_services).await;
        loop {
            tokio::time::sleep(Duration::from_secs(60)).await;
            let _ = tokio::task::spawn_blocking(suite::ensure_enabled_services).await;
        }
    });

    let proxy_http = reqwest::Client::builder()
        .no_proxy()
        .tcp_nodelay(true)
        .pool_max_idle_per_host(16)
        .redirect(reqwest::redirect::Policy::none())
        .connect_timeout(Duration::from_secs(5))
        .build()
        .expect("无法建立禁用重定向的本地反代客户端");

    let state = AppState {
        offline: OfflineManager::new(),
        ai_events: ai_events::AiEventCenter::new(),
        thumb_sem: Arc::new(Semaphore::new(4)),
        tls_conn_sem: Arc::new(Semaphore::new(128)),
        sse_sem: Arc::new(Semaphore::new(8)),
        ai_sse_sem: Arc::new(Semaphore::new(8)),
        security: security_guard,
        ddns: ddns_mgr,
        proxy_http,
        cert_pin,
        tls_port,
        strict_hmac,
    };

    let grant_store = match grants::GrantStore::open() {
        Ok(s) => Some(Arc::new(s)),
        Err(e) => {
            eprintln!("临时分享与收件箱账本初始化失败（Fail-Closed 禁用分享/收件箱路由）: {e}");
            None
        }
    };

    let mut protected_router: Router = routes()
        .with_state(state.clone())
        .merge(edge_gateway::admin_routes());
    let mut public_grant_router: Option<Router> = None;
    if let Some(store) = grant_store {
        protected_router = protected_router
            .merge(share::admin_routes().with_state(store.clone()))
            .merge(dropbox::admin_routes().with_state(store.clone()));
        public_grant_router = Some(
            share::public_routes()
                .merge(dropbox::public_routes())
                .with_state(store),
        );
    }

    let tls_handle = axum_server::Handle::new();
    let mut tls_task = None;
    // 1. 启动企业级公网 IPv6/IPv4 双栈 TLS 1.3 安全网关（唯一公网暴露端口）
    if let Some(info) = tls_info {
        if tls_port > 0 {
            let mut tls_router = protected_router
                .clone()
                .layer(middleware::from_fn_with_state(
                    auth::Gate::new(&state, true),
                    auth::guard,
                ));
            if let Some(pub_r) = public_grant_router.clone() {
                tls_router = tls_router.merge(pub_r);
            }
            tls_router = tls_router
                .merge(prism_relay::routes())
                .merge(edge_proxy::routes());
            // 最外层统一施加 IP 封禁 + TLS 128 并发闸门，公开短链与盲中继同样受控
            let tls_router = tls_router.layer(middleware::from_fn_with_state(
                auth::Gate::new(&state, true),
                auth::outer_net_guard,
            ));
            let tls_addr = SocketAddr::from(([0u16; 8], tls_port));
            let handle = tls_handle.clone();
            tls_task = Some(tokio::spawn(async move {
                match axum_server::tls_rustls::RustlsConfig::from_pem_file(
                    &info.cert_path,
                    &info.key_path,
                )
                .await
                {
                    Ok(cfg) => {
                        println!("Enterprise TLS 1.3 gateway listening on [::]:{tls_port}");
                        let _ = axum_server::bind_rustls(tls_addr, cfg)
                            .handle(handle)
                            .serve(tls_router.into_make_service_with_connect_info::<SocketAddr>())
                            .await;
                    }
                    Err(e) => eprintln!("TLS gateway init failed: {e}"),
                }
            }));
        }
    }

    // 2. 启动局域网高速监听器（仅内网直连，附加防爆破中间件）
    let mut lan_router = protected_router.layer(middleware::from_fn_with_state(
        auth::Gate::new(&state, false),
        auth::guard,
    ));
    if let Some(pub_r) = public_grant_router {
        lan_router = lan_router.merge(pub_r);
    }
    lan_router = lan_router
        .merge(prism_relay::routes())
        .merge(edge_proxy::routes());
    let lan_router = lan_router.layer(middleware::from_fn_with_state(
        auth::Gate::new(&state, false),
        auth::outer_net_guard,
    ));
    let addr = SocketAddr::from(([0, 0, 0, 0], lan_port));
    let listener = tokio::net::TcpListener::bind(addr)
        .await
        .expect("bind lan port");
    println!("grammer-hub-server (Rust static aarch64) listening on 0.0.0.0:{lan_port}");
    // 两个监听器同时停止接收新请求。长下载或 SSE 不能无限阻塞服务退出；
    // 超时后仅结束连接，运行中的同步归档仍由阻塞线程执行到安全边界。
    let lan = async move {
        axum::serve(listener, lan_router.into_make_service_with_connect_info::<SocketAddr>())
            .with_graceful_shutdown(process::shutdown_signal())
            .await
    };
    tokio::pin!(lan);
    let grace = Duration::from_secs(10);
    let draining = tokio::select! {
        _ = process::shutdown_signal() => true,
        result = &mut lan => {
            if let Err(e) = result { eprintln!("局域网监听退出：{e}"); }
            false
        }
    };
    tls_handle.graceful_shutdown(Some(grace));
    if draining {
        let _ = tokio::time::timeout(grace, &mut lan).await;
    }
    if let Some(task) = tls_task {
        let _ = tokio::time::timeout(grace, task).await;
    }
    let _ = tokio::task::spawn_blocking(move || {
        state.offline.shutdown();
        suite::shutdown();
    }).await;
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn routes_register_without_conflicts() {
        let _ = routes();
    }

    #[test]
    fn battery_preserves_new_fields_and_reads_old_state() {
        let value = battery_state(r#"{"charge_anomaly":"charging_stalled","stalled_minutes":31,"capacity":39}"#);
        assert_eq!(value["stalled_minutes"], 31);
        assert_eq!(value["charge_anomaly"], "charging_stalled");
        assert_eq!(value["capacity"], 39);
        assert_eq!(battery_state("{}")["charge_anomaly"], "");
        assert_eq!(battery_state("bad")["stalled_minutes"], 0);
    }
}
