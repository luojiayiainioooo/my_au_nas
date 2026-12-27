//! 动态域名更新。取不到可用的公网地址时不提交变更；日志与状态返回前须移除凭据。
use std::collections::HashMap;
use std::net::Ipv6Addr;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use serde_json::{json, Value};

#[derive(Default)]
struct DdnsState {
    current_ipv6: Option<String>,
    last_synced_ipv6: Option<String>,
    provider: String,
    hostname: String,
    last_sync_at: String,
    last_result: String,
    ok: bool,
}

#[derive(Clone)]
pub struct DdnsManager {
    state: Arc<Mutex<DdnsState>>,
    http: reqwest::Client,
}

fn sanitize_secret(msg: &str, secret: &str) -> String {
    if secret.is_empty() {
        msg.to_string()
    } else {
        msg.replace(secret, "***")
    }
}

impl DdnsManager {
    pub fn new() -> Self {
        let http = reqwest::Client::builder()
            .timeout(Duration::from_secs(10))
            .build()
            .unwrap_or_else(|_| reqwest::Client::new());
        Self {
            state: Arc::new(Mutex::new(DdnsState::default())),
            http,
        }
    }

    /// 解析 `/proc/net/if_inet6` 或 Android `/system/bin/ip -6 -o addr show scope global` 获取稳定的永久公网 IPv6
    /// 严格排除 `temporary` 临时隐私地址与 `deprecated` 废弃地址，并优先家庭宽带 `wlan*`/`eth*`（避开蜂窝 `rmnet*`）
    pub fn detect_stable_ipv6() -> Option<String> {
        if let Ok(text) = std::fs::read_to_string("/proc/net/if_inet6") {
            let mut best: Option<(u8, String)> = None;
            for line in text.lines() {
                let f: Vec<&str> = line.split_whitespace().collect();
                if f.len() < 6 || f[3] != "00" {
                    continue;
                }
                let addr32 = f[0];
                if addr32.len() != 32 {
                    continue;
                }
                let mut bytes = [0u8; 16];
                let mut ok = true;
                for i in 0..16 {
                    match u8::from_str_radix(&addr32[i * 2..i * 2 + 2], 16) {
                        Ok(b) => bytes[i] = b,
                        Err(_) => {
                            ok = false;
                            break;
                        }
                    }
                }
                if !ok {
                    continue;
                }
                let mut segs = [0u16; 8];
                for i in 0..8 {
                    segs[i] = ((bytes[2 * i] as u16) << 8) | bytes[2 * i + 1] as u16;
                }
                if (segs[0] & 0xe000) != 0x2000 {
                    continue;
                }
                let flags = u8::from_str_radix(f[4], 16).unwrap_or(0);
                let temporary = (flags & 0x01) != 0;
                let deprecated = (flags & 0x20) != 0;
                if temporary || deprecated {
                    continue;
                }
                let iface = f[5];
                let mut score: u8 = if iface.starts_with("wlan") || iface.starts_with("eth") {
                    0
                } else if iface.starts_with("rmnet") || iface.starts_with("ccmni") {
                    10
                } else {
                    4
                };
                if !addr32.to_ascii_lowercase().contains("fffe") {
                    score += 1;
                }
                let ip = Ipv6Addr::from(segs).to_string();
                match &best {
                    Some((s, _)) if *s <= score => {}
                    _ => best = Some((score, ip)),
                }
            }
            if let Some((_, ip)) = best {
                return Some(ip);
            }
        }

        // Android 10+ SELinux 禁止非 Root 读 /proc/net/if_inet6，尝试通过系统 ip 命令（含可选 su）读取永久地址
        let cmd_out = std::process::Command::new("/system/bin/ip")
            .args(["-6", "-o", "addr", "show", "scope", "global"])
            .output()
            .ok()
            .filter(|o| o.status.success() && !o.stdout.is_empty())
            .or_else(|| {
                std::process::Command::new("su")
                    .args(["-c", "/system/bin/ip -6 -o addr show scope global"])
                    .output()
                    .ok()
                    .filter(|o| o.status.success() && !o.stdout.is_empty())
            });
        if let Some(out) = cmd_out {
            let text = String::from_utf8_lossy(&out.stdout);
            return Self::parse_ip_addr_output(&text);
        }
        None
    }

    /// 解析 `ip -6 -o addr show scope global` 输出，过滤 temporary/deprecated 并优先 wlan/eth 永久地址
    fn parse_ip_addr_output(text: &str) -> Option<String> {
        let mut best: Option<(u8, String)> = None;
        for line in text.lines() {
            let tokens: Vec<&str> = line.split_whitespace().collect();
            if tokens.len() < 4 {
                continue;
            }
            let iface = tokens[1];
            let Some(inet6_pos) = tokens.iter().position(|&t| t == "inet6") else {
                continue;
            };
            let Some(cidr) = tokens.get(inet6_pos + 1) else {
                continue;
            };
            let ip_str = cidr.split('/').next().unwrap_or("");
            let Ok(addr) = ip_str.parse::<Ipv6Addr>() else {
                continue;
            };
            if (addr.segments()[0] & 0xe000) != 0x2000 {
                continue;
            }
            if tokens.iter().any(|&t| t == "temporary" || t == "deprecated" || t == "tentative") {
                continue;
            }
            let mut score: u8 = if iface.starts_with("wlan") || iface.starts_with("eth") {
                0
            } else if iface.starts_with("rmnet") || iface.starts_with("ccmni") {
                10
            } else {
                4
            };
            if !tokens.iter().any(|&t| t == "mngtmpaddr") {
                score += 2;
            }
            let ip = addr.to_string();
            match &best {
                Some((s, _)) if *s <= score => {}
                _ => best = Some((score, ip)),
            }
        }
        best.map(|(_, ip)| ip)
    }

    pub async fn detect_ipv6_with_fallback(http: &reqwest::Client) -> Option<String> {
        if let Some(ip) = Self::detect_stable_ipv6() {
            return Some(ip);
        }
        // 无 Root 且无法枚举本机网卡时的兜底探针
        let resp = http
            .get("https://api6.ipify.org")
            .timeout(Duration::from_secs(6))
            .send()
            .await
            .ok()?;
        let text = resp.text().await.ok()?;
        text.trim().parse::<Ipv6Addr>().ok().map(|a| a.to_string())
    }

    fn state_to_json(st: &DdnsState) -> Value {
        json!({
            "provider": st.provider,
            "hostname": st.hostname,
            "ipv6": st.current_ipv6,
            "last_synced_ipv6": st.last_synced_ipv6,
            "last_sync_at": st.last_sync_at,
            "last_result": st.last_result,
            "ok": st.ok,
        })
    }

    pub fn status_json(&self) -> Value {
        let st = self.state.lock().unwrap();
        Self::state_to_json(&st)
    }

    pub async fn sync_once(&self, env: &HashMap<String, String>, force: bool) -> Value {
        let provider = env
            .get("DDNS_PROVIDER")
            .map(|s| s.to_lowercase())
            .unwrap_or_default();
        let hostname = env.get("DDNS_HOSTNAME").cloned().unwrap_or_default();
        let token = env.get("DDNS_TOKEN").cloned().unwrap_or_default();
        let zone_id = env.get("DDNS_ZONE_ID").cloned().unwrap_or_default();
        let webhook = env.get("DDNS_WEBHOOK_URL").cloned().unwrap_or_default();

        let http = &self.http;
        let current = Self::detect_ipv6_with_fallback(http).await;
        let now = chrono::Local::now()
            .format("%Y-%m-%dT%H:%M:%S%.3f%z")
            .to_string();

        let ip: String = {
            let mut st = self.state.lock().unwrap();
            st.provider = provider.clone();
            st.hostname = hostname.clone();
            st.current_ipv6 = current.clone();
            st.last_sync_at = now;

            if provider.is_empty() || hostname.is_empty() || token.is_empty() {
                st.last_result = "unconfigured".into();
                st.ok = false;
                return Self::state_to_json(&st);
            }
            let ip = match current {
                Some(ip) => ip,
                None => {
                    st.last_result = "no_ipv6".into();
                    st.ok = false;
                    return Self::state_to_json(&st);
                }
            };
            if !force && st.last_synced_ipv6.as_deref() == Some(ip.as_str()) {
                st.last_result = "unchanged".into();
                st.ok = true;
                return Self::state_to_json(&st);
            }
            ip
        };

        let result: Result<String, String> = match provider.as_str() {
            "dynv6" => {
                let url = format!(
                    "https://dynv6.com/api/update?hostname={}&token={}&ipv6={}",
                    hostname, token, ip
                );
                match http.get(&url).timeout(Duration::from_secs(10)).send().await {
                    Ok(r) if r.status().is_success() => {
                        Ok(r.text().await.unwrap_or_default().trim().to_string())
                    }
                    Ok(r) => Err(format!("HTTP {}", r.status())),
                    Err(e) => Err(sanitize_secret(&e.to_string(), &token)),
                }
            }
            "cloudflare" => {
                async {
                    let list_url = format!(
                        "https://api.cloudflare.com/client/v4/zones/{}/dns_records?type=AAAA&name={}",
                        zone_id, hostname
                    );
                    let resp = http
                        .get(&list_url)
                        .header("Authorization", format!("Bearer {}", token))
                        .timeout(Duration::from_secs(10))
                        .send()
                        .await
                        .map_err(|e| e.to_string())?;
                    let body_txt = resp.text().await.map_err(|e| e.to_string())?;
                    let v: Value = serde_json::from_str(&body_txt).map_err(|e| e.to_string())?;
                    let record_id = v
                        .get("result")
                        .and_then(|r| r.get(0))
                        .and_then(|r| r.get("id"))
                        .and_then(|r| r.as_str())
                        .map(|s| s.to_string());
                    let url = match &record_id {
                        Some(id) => format!(
                            "https://api.cloudflare.com/client/v4/zones/{}/dns_records/{}",
                            zone_id, id
                        ),
                        None => format!(
                            "https://api.cloudflare.com/client/v4/zones/{}/dns_records",
                            zone_id
                        ),
                    };
                    let req = if record_id.is_some() {
                        http.put(&url)
                    } else {
                        http.post(&url)
                    };
                    let body = json!({
                        "type": "AAAA",
                        "name": hostname,
                        "content": ip,
                        "ttl": 120,
                        "proxied": false,
                    });
                    let resp = req
                        .header("Authorization", format!("Bearer {}", token))
                        .header("Content-Type", "application/json")
                        .body(body.to_string())
                        .timeout(Duration::from_secs(10))
                        .send()
                        .await
                        .map_err(|e| e.to_string())?;
                    if resp.status().is_success() {
                        Ok("success".to_string())
                    } else {
                        Err(format!("HTTP {}", resp.status()))
                    }
                }
                .await
            }
            "webhook" => {
                let url = webhook
                    .replace("{ipv6}", &ip)
                    .replace("{hostname}", &hostname)
                    .replace("{token}", &token);
                if url.is_empty() {
                    Err("webhook url empty".to_string())
                } else {
                    match http.get(&url).timeout(Duration::from_secs(10)).send().await {
                        Ok(r) if r.status().is_success() => Ok("success".to_string()),
                        Ok(r) => Err(format!("HTTP {}", r.status())),
                        Err(e) => Err(e.to_string()),
                    }
                }
            }
            _ => Err(format!("unknown provider: {}", provider)),
        };

        let mut st = self.state.lock().unwrap();
        match result {
            Ok(body) => {
                st.last_synced_ipv6 = Some(ip.clone());
                st.ok = true;
                st.last_result = if body.is_empty() {
                    "success".into()
                } else {
                    format!("ok: {}", body.chars().take(120).collect::<String>())
                };
            }
            Err(e) => {
                st.ok = false;
                st.last_result = format!("error: {}", e);
            }
        }
        st.current_ipv6 = Some(ip);
        Self::state_to_json(&st)
    }

    pub fn spawn_background_loop(self, env_loader: fn() -> HashMap<String, String>) {
        tokio::spawn(async move {
            loop {
                let _ = self.sync_once(&env_loader(), false).await;
                tokio::time::sleep(Duration::from_secs(120)).await;
            }
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stable_address_only_and_redacted_errors() {
        let report = "1: wlan0 inet6 fe80::1/64 scope link\n\
                      2: wlan0 inet6 2001:db8::2/64 scope global temporary\n\
                      3: wlan0 inet6 2001:db8::3/64 scope global";
        assert_eq!(DdnsManager::parse_ip_addr_output(report).as_deref(), Some("2001:db8::3"));
        assert_eq!(sanitize_secret("error example", "example"), "error ***");
    }
}
