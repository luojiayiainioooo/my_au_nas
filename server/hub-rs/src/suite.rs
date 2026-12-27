//! 按配置管理家庭服务。端口可达不代表本进程拥有该服务，退出时只清理自己登记的进程组。
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::fs;
use std::net::{SocketAddr, TcpStream};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::{Mutex, OnceLock};
use std::time::Duration;

// 切换、巡检、退出和恢复共享一个顺序，避免刚停止又被旧配置拉起。
pub(crate) static CONFIG_LOCK: Mutex<()> = Mutex::new(());

fn children() -> &'static Mutex<HashMap<String, Child>> {
    static CHILDREN: OnceLock<Mutex<HashMap<String, Child>>> = OnceLock::new();
    CHILDREN.get_or_init(|| Mutex::new(HashMap::new()))
}

fn launch(id: &str, cmd: &mut Command) -> Result<(), String> {
    let mut map = children().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(child) = map.get_mut(id) {
        if child.try_wait().map_err(|e| e.to_string())?.is_none() {
            return Ok(());
        }
        map.remove(id);
    }
    let child = crate::process::spawn_group(cmd).map_err(|e| e.to_string())?;
    map.insert(id.to_owned(), child);
    Ok(())
}

/// su 只能接收命令字符串；环境覆盖的路径也必须当成单个参数，不能拼成新命令。
fn shell_path(p: &Path) -> String {
    format!("'{}'", p.to_string_lossy().replace('\'', "'\\''"))
}

pub fn shutdown() {
    let _lock = CONFIG_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let owned = std::mem::take(&mut *children().lock().unwrap_or_else(|e| e.into_inner()));
    for (id, child) in owned {
        if let Err(e) = crate::process::terminate(child) {
            eprintln!("套件 {id} 进程组回收失败：{e}");
        }
    }
}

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
    crate::paths::service_dir().join("suite")
}

fn suite_bin_dir() -> PathBuf {
    suite_dir().join("bin")
}

fn log_dir() -> PathBuf {
    crate::paths::service_dir().join("logs")
}

fn state_file() -> PathBuf {
    suite_dir().join("enabled.json")
}

pub fn ensure_dirs() {
    let dirs = [
        suite_dir(),
        suite_bin_dir(),
        log_dir(),
        crate::paths::nas_root().join("Inbox/Videos"),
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
        "mosquitto" => crate::paths::bin_dir().join("mosquitto"),
        _ => return None,
    };
    if p.is_file() {
        Some(p)
    } else {
        None
    }
}

pub fn has_ytdlp() -> bool {
    crate::paths::bin_dir().join("yt-dlp").is_file()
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
            // 不再用 nohup ... &：那会让代理 shell 立刻退出，丢失可回收的组长。
            let mut cmd = if rooted {
                let script = format!(
                    "export SSL_CERT_FILE={} GOGC=40 GOMEMLIMIT=64MiB; exec {} --no-check-update -c {} -w {}",
                    shell_path(crate::paths::ssl_cert_file()), shell_path(&bin),
                    shell_path(&cfg_path), shell_path(&work_dir)
                );
                let mut cmd = Command::new("su");
                cmd.args(["-c", &script]);
                cmd
            } else {
                // 免 Root 自动降级：监听非特权 DNS 端口 (:5353) 与 Web 面板 (:3000)。
                let mut cmd = Command::new(&bin);
                cmd.env("SSL_CERT_FILE", crate::paths::ssl_cert_file())
                    .env("GOGC", "40").env("GOMEMLIMIT", "64MiB")
                    .args(["--no-check-update", "-c"]).arg(&cfg_path).arg("-w").arg(&work_dir);
                cmd
            };
            cmd.stdin(Stdio::null())
                .stdout(open_append_log("adguard.log"))
                .stderr(open_append_log("adguard.log"));
            if let Err(e) = launch(id, &mut cmd) {
                return json!({"ok":false,"error":e});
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
            let mut cmd = Command::new(&bin);
            cmd.arg("-c")
                .arg(&cfg_path)
                .stdin(Stdio::null())
                .stdout(open_append_log("mosquitto.log"))
                .stderr(open_append_log("mosquitto.log"));
            if let Err(e) = launch(id, &mut cmd) {
                return json!({"ok":false,"error":e});
            }
            std::thread::sleep(Duration::from_millis(700));
            let up = is_local_port_open(1883);
            json!({"ok": up, "running": up})
        }
        _ => json!({"ok": false, "error": "unknown_service"}),
    }
}

fn stop_legacy_instance(id: &str) {
    let Some(bin) = bin_path(id) else { return };
    let config = if id == "adguard" {
        suite_dir().join("adguard/AdGuardHome.yaml")
    } else {
        suite_dir().join("mosquitto.conf")
    };
    // 仅传递两个服务的固定参数。先核实可执行文件和完整参数再发送 TERM。
    let script = format!(
        r#"for p in /proc/[0-9]*; do
            [ "$(readlink "$p/exe")" = {} ] || continue
            tr '\000' '\n' < "$p/cmdline" | grep -Fxq -- {} || continue
            kill -TERM "$(basename "$p")"
        done"#, shell_path(&bin), shell_path(&config)
    );
    let program = if id == "adguard" && has_root_su() { "su" } else { "sh" };
    let _ = Command::new(program).args(["-c", &script]).status();
}

pub fn stop_service(id: &str) -> Value {
    let Some(spec) = SERVICES.iter().find(|s| s.id == id) else {
        return json!({"ok": false, "error": "unknown_service"});
    };
    let child = children().lock().unwrap_or_else(|e| e.into_inner()).remove(id);
    if let Some(child) = child {
        if let Err(e) = crate::process::terminate(child) {
            return json!({"ok":false, "error":e.to_string(), "running":is_local_port_open(spec.port)});
        }
    }
    // 旧版 ensure-suite 也可能单独启动服务。仅匹配安装路径和配置文件均相同的进程；
    // 不用 pkill -f 子串匹配，避免停止同机的其他实例。
    if is_local_port_open(spec.port) {
        stop_legacy_instance(id);
    }
    std::thread::sleep(Duration::from_millis(450));
    let running = is_local_port_open(spec.port);
    json!({"ok": !running, "running": running})
}

pub fn toggle_service(id: &str, enabled: bool) -> Value {
    let _lock = CONFIG_LOCK.lock().unwrap_or_else(|e| e.into_inner());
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
    let _lock = CONFIG_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    if crate::process::stopping() { return; }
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn environment_path_is_a_single_shell_argument() {
        assert_eq!(shell_path(Path::new("/a b/c'd")), "'/a b/c'\\''d'");
    }
}
