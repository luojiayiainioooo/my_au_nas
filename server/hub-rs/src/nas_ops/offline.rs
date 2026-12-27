//! 离线下载任务。持久化只保存展示状态，不保存 PID，重启后不能接管旧进程。
//! 子进程句柄只交给一个回收者；取消标志优先于迟到的进度和完成通知。
use super::{ffmpeg_bin, next_sequence, resolve_nas_path, to_nas_rel};
use crate::suite::has_ytdlp;
use regex::Regex;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::fs;
use std::io::{BufRead, BufReader};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};

fn tasks_file() -> PathBuf {
    crate::paths::service_dir()
        .join("logs")
        .join("offline_tasks.json")
}

fn aria2_bin() -> Option<PathBuf> {
    let p = crate::paths::bin_dir().join("aria2c");
    if p.is_file() { Some(p) } else { None }
}

fn ytdlp_bin() -> Option<PathBuf> {
    let p = crate::paths::bin_dir().join("yt-dlp");
    if p.is_file() { Some(p) } else { None }
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct OfflineTask {
    pub id: String,
    pub url: String,
    pub name: String,
    pub target_dir: String,
    pub status: String,
    pub progress: f64,
    pub downloaded: u64,
    pub total: u64,
    pub speed_bps: u64,
    pub error: String,
    pub engine: String,
    pub created_at: u64,
}

struct OfflineInner {
    file: PathBuf,
    tasks: HashMap<String, OfflineTask>,
    procs: HashMap<String, Child>,
}

#[derive(Clone)]
pub struct OfflineManager {
    inner: Arc<Mutex<OfflineInner>>,
}

fn task_id(seconds: u64) -> String {
    format!("{seconds:x}{:08x}{:016x}", std::process::id(), next_sequence())
}

impl OfflineManager {
    pub fn new() -> Self {
        let mut tasks = HashMap::new();
        if let Ok(raw) = fs::read_to_string(tasks_file()) {
            if let Ok(list) = serde_json::from_str::<Vec<OfflineTask>>(&raw) {
                for mut t in list {
                    if matches!(t.status.as_str(), "downloading" | "canceling") {
                        t.status = "interrupted".to_string();
                        t.speed_bps = 0;
                    }
                    tasks.insert(t.id.clone(), t);
                }
            }
        }
        Self {
            inner: Arc::new(Mutex::new(OfflineInner {
                file: tasks_file(),
                tasks,
                procs: HashMap::new(),
            })),
        }
    }

    // 原子替换避免断电或退出时直接截断上一份历史。中间态重启后一律标为 interrupted。
    fn save_locked(inner: &OfflineInner) {
        let mut list: Vec<OfflineTask> = inner.tasks.values().cloned().collect();
        list.sort_by(|a, b| b.created_at.cmp(&a.created_at));
        list.truncate(40);
        if let Some(p) = inner.file.parent() {
            let _ = fs::create_dir_all(p);
        }
        if let Ok(text) = serde_json::to_string_pretty(&list) {
            let tmp = inner.file.with_extension("json.tmp");
            if fs::write(&tmp, text).is_ok() {
                let _ = fs::rename(tmp, &inner.file);
            }
        }
    }

    pub fn list_tasks(&self) -> Value {
        let inner = self.inner.lock().unwrap();
        let mut items: Vec<OfflineTask> = inner.tasks.values().cloned().collect();
        items.sort_by(|a, b| b.created_at.cmp(&a.created_at));
        json!({
            "aria2_available": aria2_bin().is_some(),
            "ytdlp_available": has_ytdlp(),
            "tasks": items
        })
    }

    pub fn cancel_task(&self, tid: &str) -> Value {
        // 只转移一次句柄所有权。启动线程和完成线程都必须检查这个中间态。
        let child = {
            let mut inner = self.inner.lock().unwrap();
            let Some(task) = inner.tasks.get_mut(tid) else { return json!({"ok": true}) };
            if task.status == "canceling" {
                return json!({"ok": true});
            }
            if task.status != "downloading" {
                inner.tasks.remove(tid);
                Self::save_locked(&inner);
                return json!({"ok": true});
            }
            task.status = "canceling".into();
            inner.procs.remove(tid)
        };
        let result = child.map(crate::process::terminate).transpose();
        let mut inner = self.inner.lock().unwrap();
        if let Some(task) = inner.tasks.get_mut(tid) {
            task.speed_bps = 0;
            task.status = if result.is_ok() { "canceled" } else { "failed" }.into();
            if let Err(e) = &result {
                task.error = format!("回收下载进程失败：{e}");
            }
        }
        Self::save_locked(&inner);
        json!({"ok": result.is_ok()})
    }

    pub fn shutdown(&self) {
        let ids: Vec<_> = self.inner.lock().unwrap().tasks.values()
            .filter(|t| t.status == "downloading").map(|t| t.id.clone()).collect();
        for id in ids {
            self.cancel_task(&id);
        }
    }

    /// 取消早于启动时不再创建进程；创建与登记之间也不允许取消方看到空句柄。
    fn start(&self, tid: &str, cmd: &mut Command)
        -> Option<(Option<std::process::ChildStdout>, Option<std::process::ChildStderr>)>
    {
        let mut inner = self.inner.lock().unwrap();
        if inner.tasks.get(tid)?.status != "downloading" {
            return None;
        }
        match crate::process::spawn_group(cmd) {
            Ok(mut child) => {
                let pipes = (child.stdout.take(), child.stderr.take());
                inner.procs.insert(tid.to_owned(), child);
                Some(pipes)
            }
            Err(e) => {
                drop(inner);
                self.finish_task(tid, false, Some(e.to_string()));
                None
            }
        }
    }

    pub fn add_task(
        &self,
        raw_url: &str,
        target_dir: &str,
        custom_name: &str,
    ) -> Result<OfflineTask, String> {
        let raw = raw_url.trim();
        if raw.is_empty() {
            return Err("下载链接不能为空".to_string());
        }
        // 自动从混合分享文案提取第一条 magnet:? 或 http(s):// 链接
        let link_re = Regex::new(r#"(?i)(magnet:\?[^\s]+|https?://[^\s\u4e00-\u9fff"'<>]+)"#).unwrap();
        let url = link_re
            .captures(raw)
            .and_then(|c| c.get(1))
            .map(|m| m.as_str().to_string())
            .unwrap_or_else(|| raw.to_string());

        let lower_url = url.to_lowercase();
        let is_magnet = lower_url.starts_with("magnet:");
        if is_magnet && aria2_bin().is_none() {
            return Err("当前未安装 aria2c".to_string());
        }

        let video_re = Regex::new(r"(?i)(bilibili\.com|b23\.tv|youtube\.com|youtu\.be|douyin\.com|iesdouyin\.com|tiktok\.com|v\.qq\.com|weibo\.com|x\.com|twitter\.com|vimeo\.com|acfun\.cn|xiaohongshu\.com|xhslink\.com)").unwrap();
        let is_direct_file = [".mp4", ".mkv", ".zip", ".rar", ".7z", ".iso", ".apk", ".exe", ".tar.gz", ".flac", ".mp3"]
            .iter()
            .any(|ext| lower_url.split('?').next().unwrap_or("").ends_with(ext));
        let use_ytdlp = !is_magnet && !is_direct_file && ytdlp_bin().is_some() && video_re.is_match(&url);

        let mut dir_str = if target_dir.trim().is_empty() {
            "/Inbox/Downloads".to_string()
        } else {
            target_dir.trim().to_string()
        };
        if use_ytdlp && (dir_str == "/Inbox/Downloads" || dir_str == "/Inbox") {
            dir_str = "/Inbox/Videos".to_string();
        }
        let dst_abs = resolve_nas_path(&dir_str)?;
        fs::create_dir_all(&dst_abs).map_err(|e| e.to_string())?;

        let now = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap_or_default()
            .as_secs();
        let tid = task_id(now);

        let mut guess_name = custom_name.trim().to_string();
        if guess_name.is_empty() {
            if is_magnet {
                guess_name = format!("magnet_{tid}");
            } else if use_ytdlp {
                guess_name = format!("video_{tid}.mp4");
            } else {
                guess_name = url
                    .split('?')
                    .next()
                    .and_then(|s| s.rsplit('/').next())
                    .filter(|s| !s.is_empty())
                    .map(|s| s.to_string())
                    .unwrap_or_else(|| format!("download_{tid}.bin"));
            }
        }
        let guess_name: String = guess_name
            .chars()
            .map(|c| if "\\/:*?\"<>|".contains(c) { '_' } else { c })
            .collect();
        let guess_name = guess_name.trim_start_matches('-').to_string();

        // 防 SSRF 与命令行参数注入：仅允许公网 http/https/magnet，并通过真实 DNS 解析校验全部目标 IP
        let low_u = url.to_lowercase();
        if url.starts_with('-')
            || !(low_u.starts_with("http://") || low_u.starts_with("https://") || low_u.starts_with("magnet:"))
        {
            return Err("仅允许 http://、https:// 或 magnet: 离线下载链接".to_string());
        }
        if !low_u.starts_with("magnet:") {
            let authority = low_u
                .split("://")
                .nth(1)
                .unwrap_or("")
                .split('/')
                .next()
                .unwrap_or("")
                .split('@')
                .last()
                .unwrap_or("");
            let (host_no_port, port_num) = if authority.starts_with('[') {
                let h = authority.trim_start_matches('[').split(']').next().unwrap_or("");
                let p = authority
                    .split("]:")
                    .nth(1)
                    .and_then(|s| s.parse::<u16>().ok())
                    .unwrap_or(if low_u.starts_with("https://") { 443 } else { 80 });
                (h, p)
            } else {
                let mut parts = authority.splitn(2, ':');
                let h = parts.next().unwrap_or("");
                let p = parts
                    .next()
                    .and_then(|s| s.parse::<u16>().ok())
                    .unwrap_or(if low_u.starts_with("https://") { 443 } else { 80 });
                (h, p)
            };
            let clean_host = host_no_port.trim_end_matches('.');
            let is_ip_blocked = |ip: std::net::IpAddr| -> bool {
                match ip {
                    std::net::IpAddr::V4(v4) => {
                        v4.is_loopback()
                            || v4.is_private()
                            || v4.is_link_local()
                            || v4.is_unspecified()
                            || v4.is_broadcast()
                            || v4.is_multicast()
                            || (v4.octets()[0] == 100 && (v4.octets()[1] & 0xc0) == 64)
                    }
                    std::net::IpAddr::V6(v6) => {
                        if let Some(v4) = v6.to_ipv4_mapped() {
                            return v4.is_loopback()
                                || v4.is_private()
                                || v4.is_link_local()
                                || v4.is_unspecified();
                        }
                        v6.is_loopback()
                            || v6.is_unspecified()
                            || v6.is_multicast()
                            || (v6.segments()[0] & 0xfe00) == 0xfc00
                            || (v6.segments()[0] & 0xffc0) == 0xfe80
                    }
                }
            };
            if clean_host.is_empty()
                || clean_host == "localhost"
                || clean_host.ends_with(".local")
                || clean_host.chars().all(|c| c.is_ascii_digit())
            {
                return Err("安全拦截：禁止离线下载指向本机或非常规内网地址".to_string());
            }
            if let Ok(ip) = clean_host.parse::<std::net::IpAddr>() {
                if is_ip_blocked(ip) {
                    return Err("安全拦截：禁止离线下载指向本机或局域网内网地址".to_string());
                }
            } else {
                use std::net::ToSocketAddrs;
                let resolved = (clean_host, port_num)
                    .to_socket_addrs()
                    .map_err(|_| "域名无法解析，已拒绝离线下载".to_string())?;
                let mut any = false;
                for sa in resolved {
                    any = true;
                    if is_ip_blocked(sa.ip()) {
                        return Err("安全拦截：目标域名解析到本机或局域网内网地址".to_string());
                    }
                }
                if !any {
                    return Err("域名无有效公网解析结果".to_string());
                }
            }
        }

        let engine = if use_ytdlp {
            "yt-dlp"
        } else if aria2_bin().is_some() {
            "aria2"
        } else {
            return Err("未找到 aria2c 或 yt-dlp 下载引擎".to_string());
        };

        let task = OfflineTask {
            id: tid.clone(),
            url: url.clone(),
            name: guess_name.clone(),
            target_dir: to_nas_rel(&dst_abs),
            status: "downloading".to_string(),
            progress: 0.0,
            downloaded: 0,
            total: 0,
            speed_bps: 0,
            error: String::new(),
            engine: engine.to_string(),
            created_at: now,
        };

        {
            let mut inner = self.inner.lock().unwrap();
            if crate::process::stopping() || inner.tasks.contains_key(&tid) {
                return Err("服务正在退出或编号冲突，请稍后重试".into());
            }
            inner.tasks.insert(tid.clone(), task.clone());
            Self::save_locked(&inner);
        }

        let mgr = self.clone();
        std::thread::spawn(move || {
            if use_ytdlp {
                mgr.run_ytdlp(tid, url, dst_abs);
            } else {
                mgr.run_aria2(tid, url, dst_abs, guess_name);
            }
        });
        Ok(task)
    }

    fn run_aria2(self, tid: String, url: String, dst_abs: PathBuf, guess_name: String) {
        let Some(bin) = aria2_bin() else {
            self.finish_task(&tid, false, Some("aria2c 已不可用".into()));
            return;
        };
        let mut cmd = Command::new(bin);
        cmd.arg("--dir")
            .arg(&dst_abs)
            .args([
                "--allow-overwrite=true",
                "--auto-file-renaming=true",
                "--continue=true",
                "--max-connection-per-server=4",
                "--split=4",
                "--seed-time=0",
                "--summary-interval=1",
                "--console-log-level=notice",
            ]);
        if !url.to_lowercase().starts_with("magnet:") && !guess_name.is_empty() {
            cmd.arg("-o").arg(&guess_name);
        }
        cmd.arg("--")
            .arg(&url)
            .stdout(Stdio::piped())
            .stderr(Stdio::null());

        let Some((stdout, _)) = self.start(&tid, &mut cmd) else { return };

        let prog_re = Regex::new(r"\((\d+)%\)").unwrap();
        let dl_re = Regex::new(r"DL:([0-9.]+)([KMG]?i?B)").unwrap();
        if let Some(out) = stdout {
            for line in BufReader::new(out).lines().map_while(Result::ok) {
                if self.is_canceled(&tid) {
                    break;
                }
                let pct = prog_re.captures(&line).and_then(|c| c[1].parse::<f64>().ok());
                let spd = dl_re.captures(&line).and_then(|c| {
                    let v = c[1].parse::<f64>().ok()?;
                    let u = c[2].to_uppercase();
                    let mult = if u.starts_with('G') {
                        1024.0 * 1024.0 * 1024.0
                    } else if u.starts_with('M') {
                        1024.0 * 1024.0
                    } else if u.starts_with('K') {
                        1024.0
                    } else {
                        1.0
                    };
                    Some((v * mult) as u64)
                });
                if pct.is_some() || spd.is_some() {
                    let mut inner = self.inner.lock().unwrap();
                    if let Some(t) = inner.tasks.get_mut(&tid).filter(|t| t.status == "downloading") {
                        if let Some(p) = pct {
                            t.progress = (p / 100.0).min(1.0);
                        }
                        if let Some(s) = spd {
                            t.speed_bps = s;
                        }
                    }
                }
            }
        }
        let ok = self.wait_child(&tid);
        self.finish_task(&tid, ok, if ok { None } else { Some("aria2 下载失败".to_string()) });
    }

    fn run_ytdlp(self, tid: String, url: String, dst_abs: PathBuf) {
        let Some(bin) = ytdlp_bin() else {
            self.finish_task(&tid, false, Some("yt-dlp 已不可用".into()));
            return;
        };
        let out_tmpl = dst_abs.join("%(title).80s [%(id)s].%(ext)s");
        let mut cmd = Command::new(bin);
        cmd.args([
            "--newline",
            "--no-playlist",
            "--restrict-filenames",
            "-f",
            "bv*[vcodec^=avc][height<=1080]+ba[ext=m4a]/bv*[vcodec^=avc]+ba/bv*[height<=1080]+ba/b[height<=1080]/best",
            "--merge-output-format",
            "mp4",
            "--postprocessor-args",
            "Merger:-movflags +faststart",
            "-o",
        ])
        .arg(&out_tmpl);
        if let Some(ff) = ffmpeg_bin() {
            if let Some(dir) = ff.parent() {
                cmd.arg("--ffmpeg-location").arg(dir);
            }
        }
        cmd.arg("--")
            .arg(&url)
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());

        let Some((stdout, stderr)) = self.start(&tid, &mut cmd) else { return };

        // 独立线程排空 stderr，既防管道写满阻塞，又捕获 ffmpeg/yt-dlp 真实报错
        let err_handle = std::thread::spawn(move || {
            let mut err_msg = String::new();
            if let Some(se) = stderr {
                for line in BufReader::new(se).lines().map_while(Result::ok) {
                    if line.starts_with("ERROR:") {
                        err_msg = line.chars().take(180).collect();
                    }
                }
            }
            err_msg
        });

        let pct_re = Regex::new(r"\[download\]\s+(\d+(?:\.\d+)?)%").unwrap();
        let spd_re = Regex::new(r"(?i)at\s+([0-9.]+)([KMG]?i?B)/s").unwrap();
        let dest_re = Regex::new(r#"(?:Destination:|Merging formats into\s+"?)(.+?)(?:"?$)"#).unwrap();
        let mut last_err = String::new();

        if let Some(out) = stdout {
            for line in BufReader::new(out).lines().map_while(Result::ok) {
                if self.is_canceled(&tid) {
                    break;
                }
                if line.starts_with("ERROR:") {
                    last_err = line.chars().take(160).collect();
                }
                let new_name = dest_re.captures(&line).and_then(|c| {
                    Path::new(c[1].trim().trim_matches('"'))
                        .file_name()
                        .map(|n| n.to_string_lossy().to_string())
                });
                let pct = pct_re.captures(&line).and_then(|c| c[1].parse::<f64>().ok());
                let spd = spd_re.captures(&line).and_then(|c| {
                    let v = c[1].parse::<f64>().ok()?;
                    let u = c[2].to_uppercase();
                    let mult = if u.starts_with('M') {
                        1024.0 * 1024.0
                    } else if u.starts_with('K') {
                        1024.0
                    } else {
                        1.0
                    };
                    Some((v * mult) as u64)
                });
                if new_name.is_some() || pct.is_some() || spd.is_some() {
                    let mut inner = self.inner.lock().unwrap();
                    if let Some(t) = inner.tasks.get_mut(&tid).filter(|t| t.status == "downloading") {
                        if let Some(n) = new_name {
                            t.name = n;
                        }
                        if let Some(p) = pct {
                            t.progress = (p / 100.0).min(0.99);
                        }
                        if let Some(s) = spd {
                            t.speed_bps = s;
                        }
                    }
                }
            }
        }
        let ok = self.wait_child(&tid);
        if let Ok(se) = err_handle.join() {
            if !se.is_empty() && last_err.is_empty() {
                last_err = se;
            }
        }
        let err = if ok {
            None
        } else if !last_err.is_empty() {
            Some(last_err)
        } else {
            Some("yt-dlp 视频解析或下载失败".to_string())
        };
        self.finish_task(&tid, ok, err);
    }

    fn is_canceled(&self, tid: &str) -> bool {
        !self.inner.lock().unwrap().tasks.get(tid).is_some_and(|t| t.status == "downloading")
    }

    fn wait_child(&self, tid: &str) -> bool {
        // stdout 关闭不等于进程退出。轮询期间保留句柄，让取消方仍可取走整组。
        loop {
            {
                let mut inner = self.inner.lock().unwrap();
                let Some(child) = inner.procs.get_mut(tid) else { return false };
                match child.try_wait() {
                    Ok(None) => {}
                    Ok(Some(status)) => {
                        inner.procs.remove(tid);
                        return status.success();
                    }
                    Err(_) => {
                        let child = inner.procs.remove(tid);
                        drop(inner);
                        if let Some(child) = child {
                            let _ = crate::process::terminate(child);
                        }
                        return false;
                    }
                }
            }
            std::thread::sleep(std::time::Duration::from_millis(80));
        }
    }

    fn finish_task(&self, tid: &str, ok: bool, err: Option<String>) {
        let mut inner = self.inner.lock().unwrap();
        if let Some(t) = inner.tasks.get_mut(tid).filter(|t| t.status == "downloading") {
            if ok {
                t.status = "completed".to_string();
                t.progress = 1.0;
            } else {
                t.status = "failed".to_string();
                t.error = err.unwrap_or_else(|| "下载失败".to_string());
            }
            t.speed_bps = 0;
        }
        Self::save_locked(&inner);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn simultaneous_ids_are_distinct() {
        let handles: Vec<_> = (0..4).map(|_| std::thread::spawn(|| {
            (0..256).map(|_| task_id(123)).collect::<Vec<_>>()
        })).collect();
        let ids: std::collections::HashSet<_> = handles.into_iter()
            .flat_map(|h| h.join().unwrap()).collect();
        assert_eq!(ids.len(), 1024);
    }

    #[test]
    fn cancellation_wins_over_late_completion_and_early_start() {
        let file = std::env::temp_dir().join(format!("offline-{}.json", task_id(1)));
        let task = OfflineTask {
            id: "1".into(), url: String::new(), name: "test".into(), target_dir: "/".into(),
            status: "downloading".into(), progress: 0.0, downloaded: 0, total: 0, speed_bps: 8,
            error: String::new(), engine: "test".into(), created_at: 0,
        };
        let mgr = OfflineManager { inner: Arc::new(Mutex::new(OfflineInner {
            file: file.clone(), tasks: HashMap::from([("1".into(), task)]), procs: HashMap::new(),
        })) };
        assert_eq!(mgr.cancel_task("1")["ok"], true);
        assert!(mgr.start("1", &mut Command::new("sh")).is_none());
        mgr.finish_task("1", true, None);
        let saved: Vec<OfflineTask> = serde_json::from_slice(&fs::read(&file).unwrap()).unwrap();
        assert_eq!(saved[0].status, "canceled");
        assert_eq!(saved[0].speed_bps, 0);
        fs::remove_file(file).unwrap();
    }
}
