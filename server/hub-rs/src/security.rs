use std::collections::HashMap;
use std::fs;
use std::io::Write;
use std::net::IpAddr;
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use hmac::{Hmac, Mac};
use sha2::{Digest, Sha256};
use subtle::ConstantTimeEq;

type HmacSha256 = Hmac<Sha256>;

pub struct TlsCertInfo {
    pub cert_path: PathBuf,
    pub key_path: PathBuf,
    pub sha256_pin: String,
}

fn b64_decode(input: &str) -> Result<Vec<u8>, String> {
    let mut out = Vec::new();
    let (mut buf, mut bits) = (0u32, 0u32);
    for c in input.bytes() {
        let v = match c {
            b'A'..=b'Z' => c - b'A',
            b'a'..=b'z' => c - b'a' + 26,
            b'0'..=b'9' => c - b'0' + 52,
            b'+' => 62,
            b'/' => 63,
            b'=' | b'\n' | b'\r' | b'\t' | b' ' => continue,
            _ => return Err("invalid base64 byte".to_string()),
        };
        buf = (buf << 6) | (v as u32);
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push((buf >> bits) as u8);
        }
    }
    Ok(out)
}

fn pem_to_der(pem: &str) -> Result<Vec<u8>, String> {
    let mut b64 = String::new();
    let mut collecting = false;
    for line in pem.lines() {
        let t = line.trim();
        if t.starts_with("-----BEGIN") {
            collecting = true;
            continue;
        }
        if t.starts_with("-----END") {
            break;
        }
        if collecting {
            b64.push_str(t);
        }
    }
    if b64.is_empty() {
        return Err("no PEM body".to_string());
    }
    b64_decode(&b64)
}

pub fn sha256_hex(data: &[u8]) -> String {
    hex::encode(Sha256::digest(data))
}

pub fn ensure_tls_cert(base_dir: &Path, extra_san_host: Option<&str>) -> Result<TlsCertInfo, String> {
    let tls = base_dir.join("tls");
    fs::create_dir_all(&tls).map_err(|e| format!("mkdir tls: {e}"))?;
    let cert_path = tls.join("server.crt");
    let key_path = tls.join("server.key");

    if cert_path.exists() && key_path.exists() {
        let c_ok = fs::metadata(&cert_path).map(|m| m.len() > 0).unwrap_or(false);
        let k_ok = fs::metadata(&key_path).map(|m| m.len() > 0).unwrap_or(false);
        if c_ok && k_ok {
            let pem = fs::read_to_string(&cert_path).map_err(|e| e.to_string())?;
            let der = pem_to_der(&pem)?;
            return Ok(TlsCertInfo { cert_path, key_path, sha256_pin: sha256_hex(&der) });
        }
    }

    let mut sans: Vec<String> = vec!["localhost".into(), "127.0.0.1".into(), "::1".into()];
    if let Some(h) = extra_san_host {
        let h = h.trim();
        if !h.is_empty() && !sans.iter().any(|s| s == h) {
            sans.push(h.to_string());
        }
    }
    let ck = rcgen::generate_simple_self_signed(sans).map_err(|e| format!("cert gen: {e}"))?;
    fs::write(&cert_path, ck.cert.pem().as_bytes()).map_err(|e| e.to_string())?;
    fs::write(&key_path, ck.key_pair.serialize_pem().as_bytes()).map_err(|e| e.to_string())?;

    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let mut perms = fs::metadata(&key_path).map_err(|e| e.to_string())?.permissions();
        perms.set_mode(0o600);
        fs::set_permissions(&key_path, perms).map_err(|e| e.to_string())?;
    }

    let pin = sha256_hex(&ck.cert.der()[..]);
    Ok(TlsCertInfo { cert_path, key_path, sha256_pin: pin })
}

pub fn constant_time_eq(a: &str, b: &str) -> bool {
    let ha = Sha256::digest(a.as_bytes());
    let hb = Sha256::digest(b.as_bytes());
    bool::from(ha.ct_eq(&hb))
}

pub fn verify_hmac_signature(
    secret: &str,
    method: &str,
    path: &str,
    ts_str: &str,
    nonce: &str,
    body_sha256: &str,
    sig_hex: &str,
) -> bool {
    let mut mac = match HmacSha256::new_from_slice(secret.as_bytes()) {
        Ok(m) => m,
        Err(_) => return false,
    };
    mac.update(
        format!(
            "{}|{}|{}|{}|{}",
            method, path, ts_str, nonce, body_sha256
        )
        .as_bytes(),
    );
    let computed = hex::encode(mac.finalize().into_bytes());
    constant_time_eq(&computed, &sig_hex.trim().to_lowercase())
}

fn append_log(path: &Path, line: &str) {
    if let Some(parent) = path.parent() {
        if !parent.as_os_str().is_empty() {
            let _ = fs::create_dir_all(parent);
        }
    }
    if let Ok(meta) = fs::metadata(path) {
        if meta.len() > 2 * 1024 * 1024 {
            let rotated = PathBuf::from(format!("{}.1", path.display()));
            let _ = fs::rename(path, rotated);
        }
    }
    if let Ok(mut f) = fs::OpenOptions::new().create(true).append(true).open(path) {
        let _ = f.write_all(line.as_bytes());
    }
}

fn read_last_lines(path: &Path, n: usize) -> Vec<String> {
    let content = fs::read_to_string(path).unwrap_or_default();
    let mut v: Vec<String> = content.lines().rev().take(n).map(|s| s.to_string()).collect();
    v.reverse();
    v
}

const MAX_TRACKED_IPS: usize = 8192;
const MAX_TRACKED_NONCES: usize = 16384;

/// 将 IPv6 源地址归一化为 /64 前缀（后 64 位归零），防止攻击者轮换同前缀 /64 地址绕过单 IP 封禁
fn normalize_ip_bucket(ip: IpAddr) -> IpAddr {
    match ip {
        IpAddr::V4(v4) => IpAddr::V4(v4),
        IpAddr::V6(v6) => {
            if let Some(v4) = v6.to_ipv4_mapped() {
                return IpAddr::V4(v4);
            }
            if v6.is_loopback() {
                return IpAddr::V6(v6);
            }
            let segs = v6.segments();
            IpAddr::V6(std::net::Ipv6Addr::new(segs[0], segs[1], segs[2], segs[3], 0, 0, 0, 0))
        }
    }
}

struct GuardInner {
    bans: HashMap<IpAddr, Instant>,
    ban_counts: HashMap<IpAddr, u32>,
    failures: HashMap<IpAddr, Vec<Instant>>,
    nonces: HashMap<String, i64>,
    last_prune: Instant,
}

pub struct SecurityGuard {
    audit_log_path: PathBuf,
    inner: Mutex<GuardInner>,
}

impl SecurityGuard {
    pub fn new(audit_log_path: PathBuf) -> Self {
        Self {
            audit_log_path,
            inner: Mutex::new(GuardInner {
                bans: HashMap::new(),
                ban_counts: HashMap::new(),
                failures: HashMap::new(),
                nonces: HashMap::new(),
                last_prune: Instant::now(),
            }),
        }
    }

    pub fn is_ip_banned(&self, ip: IpAddr) -> bool {
        if ip.is_loopback() {
            return false;
        }
        let key = normalize_ip_bucket(ip);
        let mut inner = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(&until) = inner.bans.get(&key) {
            if Instant::now() >= until {
                inner.bans.remove(&key);
                return false;
            }
            return true;
        }
        false
    }

    pub fn record_auth_failure(&self, ip: IpAddr, reason: &str) -> bool {
        if ip.is_loopback() {
            return false;
        }
        let key = normalize_ip_bucket(ip);
        let now = Instant::now();
        let cutoff = now - Duration::from_secs(300);
        let mut banned_now = false;
        {
            let mut inner = self.inner.lock().unwrap_or_else(|e| e.into_inner());
            // 防止公网恶意随机源 IP 撑爆内存导致 OOM
            if inner.failures.len() >= MAX_TRACKED_IPS {
                inner.failures.retain(|_, v| {
                    v.retain(|t| *t >= cutoff);
                    !v.is_empty()
                });
                if inner.failures.len() >= MAX_TRACKED_IPS {
                    inner.failures.clear();
                }
            }
            if inner.bans.len() >= MAX_TRACKED_IPS {
                inner.bans.retain(|_, &mut until| until > now);
            }
            if inner.ban_counts.len() >= MAX_TRACKED_IPS {
                inner.ban_counts.clear();
            }

            let entries = inner.failures.entry(key).or_default();
            entries.retain(|t| *t >= cutoff);
            entries.push(now);
            if entries.len() >= 5 {
                let bc = inner.ban_counts.entry(key).or_insert(0);
                *bc += 1;
                let dur = if *bc >= 2 {
                    Duration::from_secs(24 * 3600)
                } else {
                    Duration::from_secs(15 * 60)
                };
                inner.bans.insert(key, now + dur);
                inner.failures.remove(&key);
                banned_now = true;
            }
        }
        let event = if banned_now { "auth_failure_ban" } else { "auth_failure" };
        self.log_audit(ip, event, reason);
        banned_now
    }

    pub fn record_auth_success(&self, ip: IpAddr) {
        let key = normalize_ip_bucket(ip);
        let mut inner = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        inner.failures.remove(&key);
        inner.ban_counts.remove(&key);
    }

    pub fn check_and_store_nonce(&self, ts_sec: i64, nonce: &str) -> Result<(), &'static str> {
        let now_sec = chrono::Utc::now().timestamp();
        if (now_sec - ts_sec).abs() > 60 {
            return Err("timestamp_expired");
        }
        let len = nonce.len();
        if len < 8 || len > 128 {
            return Err("invalid_nonce");
        }
        let mut inner = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        if inner.last_prune.elapsed() >= Duration::from_secs(5) || inner.nonces.len() >= MAX_TRACKED_NONCES {
            let cutoff = now_sec - 120;
            inner.nonces.retain(|_, &mut t| t >= cutoff);
            inner.last_prune = Instant::now();
            if inner.nonces.len() >= MAX_TRACKED_NONCES {
                return Err("nonce_table_full");
            }
        }
        if inner.nonces.contains_key(nonce) {
            return Err("replay_detected");
        }
        inner.nonces.insert(nonce.to_string(), now_sec);
        Ok(())
    }

    pub fn log_audit(&self, ip: IpAddr, event: &str, detail: &str) {
        let line = format!(
            "{} ip={} event={} detail={}\n",
            chrono::Utc::now().to_rfc3339(),
            ip,
            event,
            detail.replace('\n', " ")
        );
        append_log(&self.audit_log_path, &line);
    }

    pub fn status_json(&self, cert_pin: &str, tls_port: u16, strict_hmac: bool) -> serde_json::Value {
        let now = Instant::now();
        let banned_ip_count = {
            let inner = self.inner.lock().unwrap_or_else(|e| e.into_inner());
            inner.bans.values().filter(|&&t| t > now).count()
        };
        let recent_events = read_last_lines(&self.audit_log_path, 15);
        serde_json::json!({
            "cert_sha256": cert_pin,
            "tls_port": tls_port,
            "strict_hmac": strict_hmac,
            "banned_ip_count": banned_ip_count,
            "recent_events": recent_events,
        })
    }

    pub fn attach_security_headers(headers: &mut axum::http::HeaderMap) {
        use axum::http::header::{
            HeaderValue, REFERRER_POLICY, STRICT_TRANSPORT_SECURITY, X_CONTENT_TYPE_OPTIONS,
            X_FRAME_OPTIONS,
        };
        headers.insert(STRICT_TRANSPORT_SECURITY, HeaderValue::from_static("max-age=31536000; includeSubDomains"));
        headers.insert(X_CONTENT_TYPE_OPTIONS, HeaderValue::from_static("nosniff"));
        headers.insert(X_FRAME_OPTIONS, HeaderValue::from_static("DENY"));
        headers.insert(REFERRER_POLICY, HeaderValue::from_static("no-referrer"));
    }
}
