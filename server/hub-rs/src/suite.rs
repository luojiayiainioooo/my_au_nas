use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::fs;
use std::net::{SocketAddr, TcpStream};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::time::Duration;

pub const HOME_DIR: &str = "/data/data/com.termux/files/home";
pub const BIN_DIR: &str = "/data/data/com.termux/files/usr/bin";
pub const SSL_CERT_FILE: &str = "/data/data/com.termux/files/usr/etc/tls/cert.pem";

#[derive(Clone, Copy)]
pub struct ServiceSpec {
    pub id: &'static str,
    pub name: &'static str,
    pub desc: &'static str,
    pub port: u16,
    pub web_port: u16,
    pub match_key: &'static str,
}

pub const SERVICES: &[ServiceSpec] = &[
    ServiceSpec {
        id: "adguard",
        name: "AdGuard 去广告",
        desc: "全屋 & Tailscale DNS 屏蔽广告 (:53)",
        port: 3000,
        web_port: 3000,
        match_key: "AdGuardHome",
    },
    ServiceSpec {
        id: "mosquitto",
        name: "MQTT 智能总线",
        desc: "全屋智能家居设备消息中枢",
        port: 1883,
        web_port: 0,
        match_key: "mosquitto",
    },
];

#[derive(Debug, Serialize, Deserialize)]
pub struct SuiteItemStatus {
    pub id: String,
    pub name: String,
    pub desc: String,
    pub port: u16,
    pub web_port: u16,
    pub installed: bool,
    pub enabled: bool,
    pub running: bool,
    pub rss_mb: f64,
}

fn suite_dir() -> PathBuf {
    PathBuf::from(HOME_DIR).join("nas-service").join("suite")
}

fn suite_bin_dir() -> PathBuf {
    suite_dir().join("bin")
}

fn log_dir() -> PathBuf {
    PathBuf::from(HOME_DIR).join("nas-service").join("logs")
}

fn state_file() -> PathBuf {
    suite_dir().join("enabled.json")
}

pub fn ensure_dirs() {
    let dirs = [
        suite_dir(),
        suite_bin_dir(),
        log_dir(),
        PathBuf::from("/storage/emulated/0/NAS/Inbox/Videos"),
        suite_dir().join("adguard"),
    ];
    for d in dirs {
        let _ = fs::create_dir_all(d);
    }
}

pub fn load_enabled() -> HashMap<String, bool> {
    ensure_dirs();
    let mut map = HashMap::new();
    for s in SERVICES {
        map.insert(s.id.to_string(), true);
    }
    if let Ok(raw) = fs::read_to_string(state_file()) {
        if let Ok(parsed) = serde_json::from_str::<HashMap<String, bool>>(&raw) {
            for (k, v) in parsed {
                if map.contains_key(&k) {
                    map.insert(k, v);
                }
            }
        }
    }
    map
}

fn save_enabled(map: &HashMap<String, bool>) {
    ensure_dirs();
    if let Ok(text) = serde_json::to_string_pretty(map) {
        let _ = fs::write(state_file(), text);
    }
}

pub fn is_local_port_open(port: u16) -> bool {
    if port == 0 {
        return false;
    }
    let addr = SocketAddr::from(([127, 0, 0, 1], port));
    TcpStream::connect_timeout(&addr, Duration::from_millis(220)).is_ok()
}

pub fn bin_path(id: &str) -> Option<PathBuf> {
    let p = match id {
        "adguard" => suite_bin_dir().join("AdGuardHome"),
        "mosquitto" => PathBuf::from(BIN_DIR).join("mosquitto"),
        _ => return None,
    };
    if p.is_file() {
        Some(p)
    } else {
        None
    }
}

pub fn has_ytdlp() -> bool {
    Path::new(BIN_DIR).join("yt-dlp").is_file()
}

/// 零子进程开销：直接扫描 /proc 读取目标进程 VmRSS (MB)；对 Root 进程（如 AdGuardHome）按需兜底 su 查一次
fn proc_rss_mb(match_key: &str, may_be_root: bool) -> f64 {
    let mut total_kb: u64 = 0;
    if let Ok(entries) = fs::read_dir("/proc") {
        for entry in entries.flatten() {
            let fname = entry.file_name();
            let s = fname.to_string_lossy();
            if !s.chars().all(|c| c.is_ascii_digit()) {
                continue;
            }
            let p = entry.path();
            if let Ok(cmd_bytes) = fs::read(p.join("cmdline")) {
                let cmdline = String::from_utf8_lossy(&cmd_bytes).replace('\0', " ");
                if cmdline.contains(match_key) {
                    if let Ok(status) = fs::read_to_string(p.join("status")) {
                        for line in status.lines() {
                            if let Some(rest) = line.strip_prefix("VmRSS:") {
                                if let Some(kb_str) = rest.split_whitespace().next() {
                                    if let Ok(kb) = kb_str.parse::<u64>() {
                                        total_kb += kb;
                                    }
                                }
                                break;
                            }
                        }
                    }
                }
            }
        }
    }
    if total_kb == 0 && may_be_root {
        if let Ok(out) = Command::new("su")
            .args([
                "-c",
                &format!("ps -eo rss,args | grep '{match_key}' | grep -v grep | awk '{{s+=$1}} END {{print s+0}}'"),
            ])
            .output()
        {
            if let Ok(s) = String::from_utf8(out.stdout) {
                if let Some(last) = s.trim().lines().last() {
                    if let Ok(kb) = last.trim().parse::<u64>() {
                        total_kb = kb;
                    }
                }
            }
        }
    }
    ((total_kb as f64) / 1024.0 * 10.0).round() / 10.0
}

pub fn has_root_su() -> bool {
    Command::new("su")
        .args(["-c", "id"])
        .output()
        .map(|o| o.status.success() && String::from_utf8_lossy(&o.stdout).contains("uid=0"))
        .unwrap_or(false)
}

fn write_default_adguard_config(cfg_path: &Path, dns_port: u16) {
    if cfg_path.is_file() {
        return;
    }
    let yaml = format!(r#"http:
  pprof:
    port: 6060
    enabled: false
  address: 127.0.0.1:3000
  session_ttl: 720h
users: []
auth_attempts: 5
block_auth_min: 15
http_proxy: ""
language: zh-cn
theme: dark
dns:
  bind_hosts:
    - 0.0.0.0
  port: {dns_port}
  anonymize_client_ip: false
  ratelimit: 60
  refuse_any: true
  upstream_dns:
    - 223.5.5.5
    - 119.29.29.29
    - https://dns.alidns.com/dns-query
    - https://doh.pub/dns-query
  upstream_dns_file: ""
  bootstrap_dns:
    - 223.5.5.5
    - 119.29.29.29
  fallback_dns:
    - 223.6.6.6
    - 114.114.114.114
  upstream_mode: parallel
  fastest_timeout: 1s
  allowed_clients:
    - 127.0.0.0/8
    - 192.168.0.0/16
    - 10.0.0.0/8
    - 172.16.0.0/12
    - ::1/128
    - fe80::/10
    - fc00::/7
  disallowed_clients: []
  blocked_hosts:
    - version.bind
    - id.server
    - hostname.bind
  cache_size: 8388608
  cache_ttl_min: 60
  cache_ttl_max: 86400
  cache_optimistic: true
  enable_dnssec: false
  aaaa_disabled: false
  protection_enabled: true
  blocking_mode: default
  edns_client_subnet:
    custom_ip: ""
    enabled: false
    use_custom: false
tls:
  enabled: false
querylog:
  enabled: true
  file_enabled: true
  interval: 24h
  size_memory: 500
statistics:
  enabled: true
  interval: 24h
filters:
  - enabled: true
    url: https://adguardteam.github.io/HostlistsRegistry/assets/filter_1.txt
    name: AdGuard DNS filter
    id: 1
  - enabled: true
    url: https://anti-ad.net/easylist.txt
    name: anti-AD 中文去广告规则
    id: 2
whitelist_filters: []
user_rules: []
dhcp:
  enabled: false
schema_version: 29
"#);
    let _ = fs::write(cfg_path, yaml);
}

fn write_default_mosquitto_config(cfg_path: &Path) {
    if cfg_path.is_file() {
        return;
    }
    let _ = fs::write(
        cfg_path,
        "listener 1883 127.0.0.1\nallow_anonymous false\npersistence false\n",
    );
}

fn open_append_log(name: &str) -> Stdio {
    let p = log_dir().join(name);
    fs::OpenOptions::new()
        .create(true)
        .append(true)
        .open(p)
        .map(Stdio::from)
        .unwrap_or_else(|_| Stdio::null())
}

pub fn start_service(id: &str) -> Value {
    ensure_dirs();
    let Some(bin) = bin_path(id) else {
        return json!({"ok": false, "error": format!("{id} 未安装")});
    };

    match id {
        "adguard" => {
            if is_local_port_open(3000) {
                return json!({"ok": true, "already_running": true, "running": true});
            }
            let work_dir = suite_dir().join("adguard");
            let cfg_path = work_dir.join("AdGuardHome.yaml");
            let rooted = has_root_su();
            write_default_adguard_config(&cfg_path, if rooted { 53 } else { 5353 });
            let log_p = log_dir().join("adguard.log");
            if rooted {
                let cmd = format!(
                    "export SSL_CERT_FILE='{}' GOGC=40 GOMEMLIMIT=64MiB; nohup '{}' --no-check-update -c '{}' -w '{}' >> '{}' 2>&1 </dev/null &",
                    SSL_CERT_FILE,
                    bin.display(),
                    cfg_path.display(),
                    work_dir.display(),
                    log_p.display()
                );
                let _ = Command::new("su").args(["-c", &cmd]).status();
            } else {
                // 免 Root 自动降级：监听非特权 DNS 端口 (:5353) 与 Web 面板 (:3000)
                let _ = Command::new(&bin)
                    .env("SSL_CERT_FILE", SSL_CERT_FILE)
                    .env("GOGC", "40")
                    .env("GOMEMLIMIT", "64MiB")
                    .args(["--no-check-update", "-c"])
                    .arg(&cfg_path)
                    .arg("-w")
                    .arg(&work_dir)
                    .stdin(Stdio::null())
                    .stdout(open_append_log("adguard.log"))
                    .stderr(open_append_log("adguard.log"))
                    .spawn();
            }
            std::thread::sleep(Duration::from_millis(1400));
            let up = is_local_port_open(3000);
            json!({"ok": up, "running": up, "rooted": rooted, "dns_port": if rooted { 53 } else { 5353 }})
        }
        "mosquitto" => {
            if is_local_port_open(1883) {
                return json!({"ok": true, "already_running": true, "running": true});
            }
            let cfg_path = suite_dir().join("mosquitto.conf");
            write_default_mosquitto_config(&cfg_path);
            let _ = Command::new(&bin)
                .arg("-c")
                .arg(&cfg_path)
                .stdin(Stdio::null())
                .stdout(open_append_log("mosquitto.log"))
                .stderr(open_append_log("mosquitto.log"))
                .spawn();
            std::thread::sleep(Duration::from_millis(700));
            let up = is_local_port_open(1883);
            json!({"ok": up, "running": up})
        }
        _ => json!({"ok": false, "error": "unknown_service"}),
    }
}

pub fn stop_service(id: &str) -> Value {
    let Some(spec) = SERVICES.iter().find(|s| s.id == id) else {
        return json!({"ok": false, "error": "unknown_service"});
    };
    if id == "adguard" {
        let _ = Command::new("su")
            .args(["-c", &format!("pkill -f '{}' 2>/dev/null || true", spec.match_key)])
            .status();
    } else {
        let _ = Command::new(PathBuf::from(BIN_DIR).join("pkill"))
            .args(["-f", spec.match_key])
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .status();
    }
    std::thread::sleep(Duration::from_millis(450));
    json!({"ok": true, "running": is_local_port_open(spec.port)})
}

pub fn toggle_service(id: &str, enabled: bool) -> Value {
    let mut cfg = load_enabled();
    if !cfg.contains_key(id) {
        return json!({"ok": false, "error": format!("未知服务: {id}")});
    }
    cfg.insert(id.to_string(), enabled);
    save_enabled(&cfg);
    let mut res = if enabled {
        start_service(id)
    } else {
        stop_service(id)
    };
    if let Some(obj) = res.as_object_mut() {
        obj.insert("id".into(), json!(id));
        obj.insert("enabled".into(), json!(enabled));
    }
    res
}

pub fn ensure_enabled_services() {
    let cfg = load_enabled();
    for spec in SERVICES {
        if *cfg.get(spec.id).unwrap_or(&false) && bin_path(spec.id).is_some() {
            if !is_local_port_open(spec.port) {
                let _ = start_service(spec.id);
            }
        }
    }
}

pub fn get_suite_status() -> Value {
    let cfg = load_enabled();
    let mut items = Vec::with_capacity(SERVICES.len());
    let mut total_rss = 0.0_f64;
    for spec in SERVICES {
        let installed = bin_path(spec.id).is_some();
        let running = is_local_port_open(spec.port);
        let rss = if running {
            proc_rss_mb(spec.match_key, spec.id == "adguard")
        } else {
            0.0
        };
        total_rss += rss;
        items.push(SuiteItemStatus {
            id: spec.id.to_string(),
            name: spec.name.to_string(),
            desc: spec.desc.to_string(),
            port: spec.port,
            web_port: spec.web_port,
            installed,
            enabled: *cfg.get(spec.id).unwrap_or(&false),
            running,
            rss_mb: rss,
        });
    }
    json!({
        "ok": true,
        "ytdlp_available": has_ytdlp(),
        "total_rss_mb": (total_rss * 10.0).round() / 10.0,
        "items": items
    })
}
