use chrono::{DateTime, Local, Utc};
use flate2::read::GzDecoder;
use regex::Regex;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use hmac::{Hmac, Mac};
use sha1::{Digest, Sha1};
use sha2::Sha256;
use std::collections::{HashMap, HashSet};
use std::fs::{self, File};
use std::io::{self, BufRead, BufReader, BufWriter, Read, Write};
use std::os::unix::fs::MetadataExt;
use std::path::{Component, Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};
use tar::Archive;
use tokio::sync::Semaphore;
use walkdir::WalkDir;
use zip::result::ZipError;
use zip::write::SimpleFileOptions;
use zip::{AesMode, CompressionMethod, ZipArchive, ZipWriter};

use crate::suite::{has_ytdlp, BIN_DIR, HOME_DIR};

pub const NAS_ROOT: &str = "/storage/emulated/0/NAS";

fn tasks_file() -> PathBuf {
    PathBuf::from(HOME_DIR)
        .join("nas-service")
        .join("logs")
        .join("offline_tasks.json")
}

fn thumb_cache_dir() -> PathBuf {
    PathBuf::from(HOME_DIR)
        .join("nas-service")
        .join("thumb_cache")
}

fn private_folders_file() -> PathBuf {
    PathBuf::from(HOME_DIR)
        .join("nas-service")
        .join("private_folders.json")
}

fn normalize_nas_rel(rel_path: &str) -> Result<String, String> {
    let abs = resolve_nas_path(rel_path)?;
    Ok(to_nas_rel(&abs))
}

static PRIVATE_MAP_LOCK: OnceLock<Mutex<()>> = OnceLock::new();

fn private_map_lock() -> &'static Mutex<()> {
    PRIVATE_MAP_LOCK.get_or_init(|| Mutex::new(()))
}

type PrivateMap = HashMap<String, String>;
static PRIVATE_CACHE: crate::FileCache<PrivateMap> = OnceLock::new();

/// Fail-Closed：只有文件不存在时允许空配置，其他读取或解析错误均拦截根目录。
pub(crate) fn load_private_map() -> Arc<PrivateMap> {
    static EMPTY: OnceLock<Arc<PrivateMap>> = OnceLock::new();
    match crate::cached_file(&PRIVATE_CACHE, &private_folders_file(), |raw| {
        serde_json::from_str(raw).map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e))
    }) {
        Ok(map) => map,
        Err(e) if e.kind() == io::ErrorKind::NotFound => EMPTY.get_or_init(Arc::default).clone(),
        Err(_) => Arc::new(HashMap::from([
            ("/".to_string(), "__CORRUPTED_FAIL_CLOSED__".to_string()),
        ])),
    }
}

// 调用方持有写入互斥锁，覆盖读取、修改和原子替换全过程。
fn save_private_map(map: &PrivateMap) -> Result<(), String> {
    let p = private_folders_file();
    if let Some(par) = p.parent() {
        let _ = fs::create_dir_all(par);
    }
    let text = serde_json::to_string_pretty(map).map_err(|e| e.to_string())?;
    let tmp = p.with_extension("json.tmp");
    {
        let mut f = File::create(&tmp).map_err(|e| e.to_string())?;
        f.write_all(text.as_bytes()).map_err(|e| e.to_string())?;
        let _ = f.sync_all();
    }
    fs::rename(&tmp, &p).map_err(|e| e.to_string())?;
    crate::invalidate_file(&PRIVATE_CACHE);
    Ok(())
}

fn csprng_hex(num_bytes: usize) -> String {
    let mut buf = vec![0u8; num_bytes];
    if let Ok(mut f) = File::open("/dev/urandom") {
        let _ = f.read_exact(&mut buf);
    } else {
        let now_ns = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let fallback = Sha256::digest(format!("{now_ns}:{}", std::process::id()).as_bytes());
        for (i, b) in buf.iter_mut().enumerate() {
            *b = fallback[i % fallback.len()];
        }
    }
    buf.iter().map(|b| format!("{b:02x}")).collect()
}

/// 兼容旧版 SHA-1（仅用于验证旧密码并在验证成功后自动升级为 v2 PBKDF2-HMAC-SHA256）
fn hash_private_password_v1_legacy(salt: &str, password: &str) -> String {
    let mut cur = format!("{salt}:{password}").into_bytes();
    for _ in 0..4096 {
        let mut h = Sha1::new();
        h.update(&cur);
        h.update(salt.as_bytes());
        cur = h.finalize().to_vec();
    }
    cur.iter().map(|b| format!("{b:02x}")).collect()
}

/// 强抗爆破 PBKDF2-HMAC-SHA256 (100,000 轮)
fn hash_private_password_v2(salt_hex: &str, password: &str) -> String {
    type HmacSha256 = Hmac<Sha256>;
    let mut u_block = Vec::with_capacity(salt_hex.len() + 4);
    u_block.extend_from_slice(salt_hex.as_bytes());
    u_block.extend_from_slice(&1u32.to_be_bytes());

    let mut mac = HmacSha256::new_from_slice(password.as_bytes()).expect("hmac key");
    mac.update(&u_block);
    let mut u = mac.finalize().into_bytes();
    let mut dk = u;
    for _ in 1..100_000u32 {
        let mut m = HmacSha256::new_from_slice(password.as_bytes()).expect("hmac key");
        m.update(&u);
        u = m.finalize().into_bytes();
        for (a, b) in dk.iter_mut().zip(u.iter()) {
            *a ^= *b;
        }
    }
    dk.iter().map(|b| format!("{b:02x}")).collect()
}

struct VaultSessionState {
    // token -> (root_path, expire_epoch_sec)
    sessions: HashMap<String, (String, u64)>,
    // path -> (fail_count, locked_until_epoch_sec)
    fail_guard: HashMap<String, (u32, u64)>,
}

static VAULT_SESSIONS: OnceLock<Mutex<VaultSessionState>> = OnceLock::new();

fn vault_sessions() -> &'static Mutex<VaultSessionState> {
    VAULT_SESSIONS.get_or_init(|| {
        Mutex::new(VaultSessionState {
            sessions: HashMap::new(),
            fail_guard: HashMap::new(),
        })
    })
}

fn now_epoch_secs() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn issue_vault_session(norm_root: &str) -> String {
    let tok = csprng_hex(24);
    let now = now_epoch_secs();
    let mut st = vault_sessions().lock().unwrap();
    st.sessions.retain(|_, (_, exp)| *exp > now);
    if st.sessions.len() >= 128 {
        st.sessions.clear();
    }
    st.sessions.insert(tok.clone(), (norm_root.to_string(), now + 1800));
    tok
}

/// 循环 percent-decode（最多 2 轮防双重编码）并严格按路径段消解 `.` 与 `..`；若 `..` 试图越过根目录返回 None
pub fn normalize_logical_rel_path(raw: &str) -> Option<String> {
    fn decode_once(s: &str) -> String {
        let bytes = s.as_bytes();
        let mut out = Vec::with_capacity(bytes.len());
        let mut i = 0;
        while i < bytes.len() {
            if bytes[i] == b'%' && i + 2 < bytes.len() {
                if let Ok(hex_s) = std::str::from_utf8(&bytes[i + 1..i + 3]) {
                    if let Ok(v) = u8::from_str_radix(hex_s, 16) {
                        out.push(v);
                        i += 3;
                        continue;
                    }
                }
            }
            out.push(bytes[i]);
            i += 1;
        }
        String::from_utf8_lossy(&out).into_owned()
    }
    let mut cur = raw.trim().replace('\\', "/");
    if cur.contains('\0') {
        return None;
    }
    for _ in 0..2 {
        let next = decode_once(&cur);
        if next == cur {
            break;
        }
        cur = next;
    }
    if cur.contains('\0') {
        return None;
    }
    let cur = cur.trim().replace('\\', "/");
    let mut stack: Vec<&str> = Vec::new();
    for seg in cur.split('/') {
        match seg {
            "" | "." => continue,
            ".." => {
                if stack.pop().is_none() {
                    return None;
                }
            }
            _ => stack.push(seg),
        }
    }
    Some(format!("/{}", stack.join("/")))
}

/// 绝对受保护路径判定（无论是否已解锁隐私会话，历史版本、阅读同步与全文索引均严禁收录；统一大小写不敏感匹配防 Android FUSE 绕过）
pub fn is_path_always_protected(rel_path: &str) -> bool {
    let Some(clean) = normalize_logical_rel_path(rel_path) else {
        return true;
    };
    let lower = clean.to_ascii_lowercase();
    if lower == "/.trash"
        || lower.starts_with("/.trash/")
        || lower == "/.nas_trash"
        || lower.starts_with("/.nas_trash/")
    {
        return true;
    }
    if lower.ends_with(".vault.zip") || lower.ends_with(".auvault") {
        return true;
    }
    let map = load_private_map();
    map.keys().any(|locked| {
        let l = locked.trim().trim_end_matches('/').to_ascii_lowercase();
        if l.is_empty() {
            return true; // 根目录 Fail-Closed 哨兵
        }
        lower == l || lower.starts_with(&format!("{l}/"))
    })
}

/// 服务端强制隐私路径鉴权：先校验路径越界，再按大小写不敏感匹配隐私目录与有效 X-Vault-Session
pub fn is_private_path_blocked(rel_path: &str, vault_session_header: Option<&str>) -> bool {
    // S2: 无论是否配置隐私目录，路径越界（如 ../ 逃逸根目录）一律直接拦截
    let Some(clean) = normalize_logical_rel_path(rel_path) else {
        return true;
    };
    let map = load_private_map();
    if map.is_empty() {
        return false;
    }
    let lower = clean.to_ascii_lowercase();
    let matched_root = map.keys().find(|locked| {
        let l = locked.trim().trim_end_matches('/').to_ascii_lowercase();
        if l.is_empty() {
            return true;
        }
        lower == l || lower.starts_with(&format!("{l}/"))
    });
    let Some(locked_root) = matched_root else {
        return false;
    };
    if map.get(locked_root).map(|v| v == "__CORRUPTED_FAIL_CLOSED__").unwrap_or(false) {
        return true;
    }
    let Some(tok) = vault_session_header.map(|s| s.trim()).filter(|s| !s.is_empty()) else {
        return true;
    };
    let now = now_epoch_secs();
    let st = vault_sessions().lock().unwrap();
    for part in tok.split(',') {
        if let Some((root, exp)) = st.sessions.get(part.trim()) {
            if *exp > now && root == locked_root {
                return false;
            }
        }
    }
    true
}

pub fn list_private_folders() -> Value {
    let map = load_private_map();
    let mut paths: Vec<String> = map.keys().cloned().collect();
    paths.sort();
    json!({
        "ok": true,
        "paths": paths
    })
}

pub fn set_private_folder(rel_path: &str, password: &str) -> Result<Value, String> {
    if password.trim().len() < 4 {
        return Err("隐私密码至少需要 4 位字符".to_string());
    }
    let abs = resolve_nas_path(rel_path)?;
    let root = fs::canonicalize(NAS_ROOT).unwrap_or_else(|_| PathBuf::from(NAS_ROOT));
    if abs == root {
        return Err("不能将根目录设为隐私文件夹".to_string());
    }
    if !abs.is_dir() {
        return Err("目标文件夹不存在".to_string());
    }
    let norm = normalize_nas_rel(rel_path)?;
    let salt = csprng_hex(16);
    let digest = hash_private_password_v2(&salt, password);
    let _g = private_map_lock().lock().unwrap_or_else(|e| e.into_inner());
    let mut map = load_private_map();
    Arc::make_mut(&mut map).insert(norm.clone(), format!("v2:{salt}:{digest}"));
    save_private_map(&map)?;
    Ok(json!({
        "ok": true,
        "path": norm
    }))
}

pub fn verify_private_folder(rel_path: &str, password: &str) -> Result<Value, String> {
    let _g = private_map_lock().lock().unwrap_or_else(|e| e.into_inner());
    verify_private_folder_locked(rel_path, password)
}

fn verify_private_folder_locked(rel_path: &str, password: &str) -> Result<Value, String> {
    if password.is_empty() {
        return Err("请输入隐私密码".to_string());
    }
    let norm = normalize_nas_rel(rel_path)?;
    let now = now_epoch_secs();
    {
        let st = vault_sessions().lock().unwrap();
        if let Some((_, locked_until)) = st.fail_guard.get(&norm) {
            if *locked_until > now {
                return Err(format!("隐私密码连续输错过多，请 {} 秒后再试", locked_until - now));
            }
        }
    }
    let mut map = load_private_map();
    let Some(stored) = map.get(&norm).cloned() else {
        return Ok(json!({"ok": true, "path": norm, "protected": false}));
    };

    let (ok, need_upgrade) = if let Some(rest) = stored.strip_prefix("v2:") {
        let Some((salt, expected_hex)) = rest.split_once(':') else {
            return Err("隐私锁数据损坏".to_string());
        };
        let actual_hex = hash_private_password_v2(salt, password);
        let eq = actual_hex.len() == expected_hex.len()
            && actual_hex.bytes().zip(expected_hex.bytes()).fold(0u8, |acc, (a, b)| acc | (a ^ b)) == 0;
        (eq, false)
    } else {
        let Some((salt, expected_hex)) = stored.split_once(':') else {
            return Err("隐私锁数据损坏".to_string());
        };
        let actual_hex = hash_private_password_v1_legacy(salt, password);
        let eq = actual_hex.len() == expected_hex.len()
            && actual_hex.bytes().zip(expected_hex.bytes()).fold(0u8, |acc, (a, b)| acc | (a ^ b)) == 0;
        (eq, eq)
    };

    if ok {
        {
            let mut st = vault_sessions().lock().unwrap();
            st.fail_guard.remove(&norm);
        }
        if need_upgrade {
            let new_salt = csprng_hex(16);
            let new_digest = hash_private_password_v2(&new_salt, password);
            Arc::make_mut(&mut map).insert(norm.clone(), format!("v2:{new_salt}:{new_digest}"));
            let _ = save_private_map(&map);
        }
        let vault_token = issue_vault_session(&norm);
        Ok(json!({
            "ok": true,
            "path": norm,
            "protected": true,
            "vault_token": vault_token
        }))
    } else {
        let mut st = vault_sessions().lock().unwrap();
        let entry = st.fail_guard.entry(norm).or_insert((0, 0));
        entry.0 += 1;
        if entry.0 >= 5 {
            entry.0 = 0;
            entry.1 = now + 300;
            return Err("隐私密码连续错误 5 次，已临时锁定 5 分钟".to_string());
        }
        Err("隐私密码错误，请重新输入".to_string())
    }
}

pub fn remove_private_folder(rel_path: &str, password: &str) -> Result<Value, String> {
    let _g = private_map_lock().lock().unwrap_or_else(|e| e.into_inner());
    verify_private_folder_locked(rel_path, password)?;
    let norm = normalize_nas_rel(rel_path)?;
    let mut map = load_private_map();
    Arc::make_mut(&mut map).remove(&norm);
    save_private_map(&map)?;
    Ok(json!({
        "ok": true,
        "path": norm,
        "removed": true
    }))
}

fn aria2_bin() -> Option<PathBuf> {
    let p = PathBuf::from(BIN_DIR).join("aria2c");
    if p.is_file() { Some(p) } else { None }
}

fn ffmpeg_bin() -> Option<PathBuf> {
    let p = PathBuf::from(BIN_DIR).join("ffmpeg");
    if p.is_file() { Some(p) } else { None }
}

fn ytdlp_bin() -> Option<PathBuf> {
    let p = PathBuf::from(BIN_DIR).join("yt-dlp");
    if p.is_file() { Some(p) } else { None }
}

pub fn resolve_nas_path(rel_path: &str) -> Result<PathBuf, String> {
    let root = fs::canonicalize(NAS_ROOT).unwrap_or_else(|_| PathBuf::from(NAS_ROOT));
    let norm = normalize_logical_rel_path(rel_path)
        .ok_or_else(|| "非法路径：越出 NAS 目录范围".to_string())?;
    let mut joined = root.clone();
    for comp in Path::new(norm.trim_start_matches('/')).components() {
        match comp {
            Component::Normal(c) => joined.push(c),
            Component::CurDir => {}
            _ => return Err("非法路径段".to_string()),
        }
    }
    // S5: 逐段检查已存在前缀并 canonicalize，严禁通过符号链接逃逸 NAS_ROOT
    let mut probe = root.clone();
    for comp in Path::new(norm.trim_start_matches('/')).components() {
        if let Component::Normal(c) = comp {
            probe.push(c);
            if let Ok(meta) = fs::symlink_metadata(&probe) {
                if meta.file_type().is_symlink() {
                    return Err("安全拦截：禁止访问符号链接".to_string());
                }
                if let Ok(canon) = fs::canonicalize(&probe) {
                    if canon != root && !canon.starts_with(&root) {
                        return Err("非法路径：符号链接越出 NAS 目录范围".to_string());
                    }
                }
            } else {
                break;
            }
        }
    }
    if joined != root && !joined.starts_with(&root) {
        return Err("非法路径：越出 NAS 目录范围".to_string());
    }
    Ok(joined)
}

pub fn to_nas_rel(abs_path: &Path) -> String {
    let root = fs::canonicalize(NAS_ROOT).unwrap_or_else(|_| PathBuf::from(NAS_ROOT));
    let rel = abs_path
        .strip_prefix(&root)
        .or_else(|_| abs_path.strip_prefix(NAS_ROOT))
        .unwrap_or(Path::new(""));
    let s = rel.to_string_lossy().replace('\\', "/");
    if s.is_empty() || s == "." {
        "/".to_string()
    } else {
        format!("/{}", s.trim_start_matches('/'))
    }
}

fn fmt_utc_iso(st: SystemTime) -> String {
    let dt: DateTime<Utc> = st.into();
    dt.format("%Y-%m-%dT%H:%M:%SZ").to_string()
}

fn fmt_local(st: SystemTime) -> String {
    let dt: DateTime<Local> = st.into();
    dt.format("%Y-%m-%d %H:%M:%S").to_string()
}

pub fn search_files(query: &str, base_dir: &str, limit: usize) -> Result<Vec<Value>, String> {
    let q = query.trim().to_lowercase();
    if q.is_empty() {
        return Ok(vec![]);
    }
    let start = resolve_nas_path(base_dir)?;
    let mut results = Vec::new();
    let walker = WalkDir::new(&start).into_iter().filter_entry(|e| {
        if e.depth() == 0 {
            return true;
        }
        let name = e.file_name().to_string_lossy();
        !name.starts_with('.')
    });
    for entry in walker.flatten() {
        if entry.depth() == 0 {
            continue;
        }
        let name = entry.file_name().to_string_lossy().to_string();
        if !name.to_lowercase().contains(&q) {
            continue;
        }
        let meta = match entry.metadata() {
            Ok(m) => m,
            Err(_) => continue,
        };
        let is_dir = meta.is_dir();
        let parent_rel = entry
            .path()
            .parent()
            .map(to_nas_rel)
            .unwrap_or_else(|| "/".to_string());
        let full_rel = if parent_rel == "/" {
            format!("/{name}")
        } else {
            format!("{parent_rel}/{name}")
        };
        let modified = meta
            .modified()
            .map(fmt_utc_iso)
            .unwrap_or_else(|_| "1970-01-01T00:00:00Z".to_string());
        results.push(json!({
            "name": name,
            "dir": parent_rel,
            "path": full_rel,
            "is_dir": is_dir,
            "size": if is_dir { 0 } else { meta.len() },
            "modified": modified
        }));
        if results.len() >= limit {
            break;
        }
    }
    Ok(results)
}

fn classify_ext(filename: &str) -> &'static str {
    let ext = Path::new(filename)
        .extension()
        .and_then(|e| e.to_str())
        .map(|s| s.to_lowercase())
        .unwrap_or_default();
    match ext.as_str() {
        "jpg" | "jpeg" | "png" | "webp" | "gif" | "bmp" | "heic" | "heif" | "avif" | "raw"
        | "dng" | "svg" | "cr2" | "cr3" | "nef" | "arw" | "raf" | "orf" | "rw2" => "image",
        "mp4" | "mkv" | "mov" | "avi" | "webm" | "m4v" | "flv" | "wmv" | "ts" | "3gp" | "rmvb" => {
            "video"
        }
        "mp3" | "flac" | "wav" | "aac" | "ogg" | "m4a" | "opus" | "wma" | "ape" => "audio",
        "pdf" | "doc" | "docx" | "xls" | "xlsx" | "ppt" | "pptx" | "txt" | "md" | "csv"
        | "json" | "xml" | "epub" => "doc",
        "zip" | "rar" | "7z" | "tar" | "gz" | "tgz" | "bz2" | "xz" | "apk" | "iso" => "archive",
        _ => "other",
    }
}

pub fn get_path_stats(rel_path: &str) -> Result<Value, String> {
    let target = resolve_nas_path(if rel_path.is_empty() { "/" } else { rel_path })?;
    let meta = fs::metadata(&target).map_err(|_| "路径不存在".to_string())?;
    let norm_rel = to_nas_rel(&target);
    let name = target
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("NAS 根目录")
        .to_string();
    let modified = meta
        .modified()
        .map(fmt_local)
        .unwrap_or_else(|_| "".to_string());

    let mut cats: HashMap<&'static str, (u64, u64)> = HashMap::from([
        ("image", (0, 0)),
        ("video", (0, 0)),
        ("audio", (0, 0)),
        ("doc", (0, 0)),
        ("archive", (0, 0)),
        ("other", (0, 0)),
    ]);

    if meta.is_file() {
        let cat = classify_ext(&name);
        let sz = meta.len();
        cats.insert(cat, (1, sz));
        let ext = Path::new(&name)
            .extension()
            .and_then(|e| e.to_str())
            .map(|s| s.to_lowercase())
            .unwrap_or_else(|| "无扩展名".to_string());
        return Ok(json!({
            "ok": true,
            "path": norm_rel,
            "name": name,
            "is_dir": false,
            "total_size": sz,
            "file_count": 1,
            "dir_count": 0,
            "modified": modified,
            "categories": cats_to_json(&cats),
            "top_exts": [{"ext": ext, "count": 1}]
        }));
    }

    let mut total_size: u64 = 0;
    let mut file_count: u64 = 0;
    let mut dir_count: u64 = 0;
    let mut ext_counts: HashMap<String, u64> = HashMap::new();
    let skip_trash = norm_rel != "/.Trash";

    let walker = WalkDir::new(&target).into_iter().filter_entry(|e| {
        if e.depth() == 0 {
            return true;
        }
        if skip_trash && e.file_type().is_dir() {
            let n = e.file_name().to_string_lossy();
            return n != ".Trash" && n != ".thumbnails";
        }
        true
    });

    for entry in walker.flatten() {
        if entry.depth() == 0 {
            continue;
        }
        if entry.file_type().is_dir() {
            dir_count += 1;
            continue;
        }
        let fn_str = entry.file_name().to_string_lossy();
        if fn_str == ".nomedia" {
            continue;
        }
        let sz = entry.metadata().map(|m| m.len()).unwrap_or(0);
        file_count += 1;
        total_size += sz;
        let cat = classify_ext(&fn_str);
        if let Some(c) = cats.get_mut(cat) {
            c.0 += 1;
            c.1 += sz;
        }
        let ext = Path::new(fn_str.as_ref())
            .extension()
            .and_then(|e| e.to_str())
            .map(|s| s.to_lowercase())
            .unwrap_or_else(|| "其他".to_string());
        *ext_counts.entry(ext).or_insert(0) += 1;
    }

    let mut exts: Vec<(String, u64)> = ext_counts.into_iter().collect();
    exts.sort_by(|a, b| b.1.cmp(&a.1));
    let top_exts: Vec<Value> = exts
        .into_iter()
        .take(8)
        .map(|(ext, count)| json!({"ext": ext, "count": count}))
        .collect();

    Ok(json!({
        "ok": true,
        "path": norm_rel,
        "name": name,
        "is_dir": true,
        "total_size": total_size,
        "file_count": file_count,
        "dir_count": dir_count,
        "modified": modified,
        "categories": cats_to_json(&cats),
        "top_exts": top_exts
    }))
}

fn cats_to_json(cats: &HashMap<&'static str, (u64, u64)>) -> Value {
    let mut obj = serde_json::Map::new();
    for (k, (cnt, sz)) in cats {
        obj.insert((*k).to_string(), json!({"count": cnt, "size": sz}));
    }
    Value::Object(obj)
}

/// 判断文件是否属于已高度压缩的媒体/归档格式（对其强跑 Deflate 几乎零压缩率却极度拖慢速度）
fn is_precompressed_ext(path: &Path) -> bool {
    let ext = path
        .extension()
        .and_then(|e| e.to_str())
        .map(|s| s.to_lowercase())
        .unwrap_or_default();
    matches!(
        ext.as_str(),
        "jpg" | "jpeg" | "png" | "webp" | "heic" | "gif" | "avif"
            | "mp4" | "mkv" | "mov" | "webm" | "avi" | "m4v" | "flv" | "ts"
            | "mp3" | "aac" | "m4a" | "ogg" | "opus" | "flac"
            | "zip" | "7z" | "rar" | "gz" | "tgz" | "xz" | "zst" | "bz2"
            | "apk" | "pdf" | "docx" | "xlsx" | "pptx"
    )
}

static ARCHIVE_ACTIVE: AtomicBool = AtomicBool::new(false);
static ARCHIVE_TOTAL_BYTES: AtomicU64 = AtomicU64::new(0);
static ARCHIVE_DONE_BYTES: AtomicU64 = AtomicU64::new(0);
static ARCHIVE_START_MS: AtomicU64 = AtomicU64::new(0);
static ARCHIVE_META: OnceLock<Mutex<(String, String)>> = OnceLock::new();

fn archive_meta_lock() -> &'static Mutex<(String, String)> {
    ARCHIVE_META.get_or_init(|| Mutex::new((String::new(), String::new())))
}

fn now_epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

fn begin_archive_progress(op: &str, total_bytes: u64) {
    ARCHIVE_TOTAL_BYTES.store(total_bytes, Ordering::Relaxed);
    ARCHIVE_DONE_BYTES.store(0, Ordering::Relaxed);
    ARCHIVE_START_MS.store(now_epoch_ms(), Ordering::Relaxed);
    if let Ok(mut g) = archive_meta_lock().lock() {
        g.0 = op.to_string();
        g.1.clear();
    }
    ARCHIVE_ACTIVE.store(true, Ordering::Relaxed);
}

fn set_archive_current_file(name: &str) {
    if let Ok(mut g) = archive_meta_lock().lock() {
        g.1 = name.to_string();
    }
}

fn end_archive_progress() {
    ARCHIVE_ACTIVE.store(false, Ordering::Relaxed);
}

pub fn get_archive_progress() -> Value {
    let active = ARCHIVE_ACTIVE.load(Ordering::Relaxed);
    let total = ARCHIVE_TOTAL_BYTES.load(Ordering::Relaxed);
    let done = ARCHIVE_DONE_BYTES.load(Ordering::Relaxed);
    let start = ARCHIVE_START_MS.load(Ordering::Relaxed);
    let elapsed_ms = now_epoch_ms().saturating_sub(start).max(1);
    let speed_mbps = if done > 0 {
        ((done as f64) / (1024.0 * 1024.0)) / ((elapsed_ms as f64) / 1000.0)
    } else {
        0.0
    };
    let percent = if total > 0 {
        ((done as f64 * 100.0) / (total as f64)).clamp(0.0, 100.0)
    } else if active {
        0.0
    } else {
        100.0
    };
    let (op, current_file) = archive_meta_lock()
        .lock()
        .map(|g| (g.0.clone(), g.1.clone()))
        .unwrap_or_default();
    json!({
        "ok": true,
        "active": active,
        "op": op,
        "current_file": current_file,
        "done_bytes": done,
        "total_bytes": total,
        "percent": (percent * 10.0).round() / 10.0,
        "speed_mbps": (speed_mbps * 10.0).round() / 10.0
    })
}

/// 256 KB 大块拷贝，大幅降低 Android FUSE 文件系统跨态开销并实时更新压缩/解压进度
fn copy_large_buf<R: Read, W: Write>(reader: &mut R, writer: &mut W) -> io::Result<u64> {
    let mut buf = vec![0u8; 256 * 1024];
    let mut total = 0u64;
    loop {
        let n = reader.read(&mut buf)?;
        if n == 0 {
            break;
        }
        writer.write_all(&buf[..n])?;
        total += n as u64;
        ARCHIVE_DONE_BYTES.fetch_add(n as u64, Ordering::Relaxed);
    }
    Ok(total)
}

fn extract_tar(reader: impl Read, out_root: &Path) -> Result<u64, String> {
    let mut ar = Archive::new(reader);
    let mut count = 0;
    for entry in ar.entries().map_err(|e| e.to_string())? {
        let mut entry = entry.map_err(|e| e.to_string())?;
        let etype = entry.header().entry_type();
        if etype.is_symlink() || etype.is_hard_link() {
            continue;
        }
        let path = entry.path().map_err(|e| e.to_string())?.into_owned();
        if path.is_absolute()
            || path.components().any(|c| matches!(c, Component::ParentDir | Component::RootDir | Component::Prefix(_)))
        {
            continue;
        }
        let dest = out_root.join(&path);
        if !dest.starts_with(out_root) {
            continue;
        }
        if let Some(par) = dest.parent() {
            let _ = fs::create_dir_all(par);
        }
        if entry.unpack(&dest).is_ok() {
            count += 1;
        }
    }
    Ok(count)
}

pub fn extract_archive(rel_path: &str, target_dir: &str, password: &str) -> Result<Value, String> {
    let src = resolve_nas_path(rel_path)?;
    if !src.is_file() {
        return Err("压缩包不存在".to_string());
    }
    let base_name = src
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("archive")
        .to_string();
    let lower = base_name.to_lowercase();

    let out_root = if !target_dir.trim().is_empty() {
        resolve_nas_path(target_dir)?
    } else {
        let mut stem = base_name.clone();
        for suf in [".vault.zip", ".tar.gz", ".tgz", ".zip", ".tar"] {
            if lower.ends_with(suf) {
                stem = base_name[..base_name.len() - suf.len()].to_string();
                break;
            }
        }
        if stem.is_empty() {
            stem = "extracted".to_string();
        }
        src.parent().unwrap_or(Path::new(NAS_ROOT)).join(stem)
    };
    let created_fresh = !out_root.exists();
    fs::create_dir_all(&out_root).map_err(|e| e.to_string())?;

    let mut count: u64 = 0;
    if lower.ends_with(".zip") {
        let f = File::open(&src).map_err(|e| e.to_string())?;
        let mut archive = ZipArchive::new(f).map_err(|e| e.to_string())?;
        let total_uncompressed: u64 = (0..archive.len())
            .filter_map(|i| archive.by_index_raw(i).ok().map(|zf| zf.size()))
            .sum();
        begin_archive_progress("extract", total_uncompressed);
        let pwd = password;
        for i in 0..archive.len() {
            let file_res = if pwd.is_empty() {
                archive.by_index(i)
            } else {
                archive.by_index_decrypt(i, pwd.as_bytes())
            };
            let mut file = match file_res {
                Ok(zf) => zf,
                Err(ZipError::UnsupportedArchive(msg)) if msg.to_lowercase().contains("password") => {
                    end_archive_progress();
                    if created_fresh && count == 0 {
                        let _ = fs::remove_dir_all(&out_root);
                    }
                    return Err("NEED_PASSWORD:该压缩包已加密，请输入解压密码".to_string());
                }
                Err(ZipError::InvalidPassword) => {
                    end_archive_progress();
                    if created_fresh && count == 0 {
                        let _ = fs::remove_dir_all(&out_root);
                    }
                    return Err("NEED_PASSWORD:密码错误，请重新输入".to_string());
                }
                Err(e) => {
                    end_archive_progress();
                    if created_fresh && count == 0 {
                        let _ = fs::remove_dir_all(&out_root);
                    }
                    let msg = e.to_string();
                    if msg.to_lowercase().contains("password") {
                        return Err("NEED_PASSWORD:该压缩包已加密或密码错误".to_string());
                    }
                    return Err(msg);
                }
            };
            if count >= 20_000 {
                end_archive_progress();
                if created_fresh {
                    let _ = fs::remove_dir_all(&out_root);
                }
                return Err("压缩包条目数超过安全上限（20,000）".to_string());
            }
            let Some(enclosed) = file.enclosed_name() else { continue };
            let name_s = enclosed.to_string_lossy();
            if name_s.starts_with("__MACOSX/") {
                continue;
            }
            set_archive_current_file(&name_s);
            let out_p = out_root.join(enclosed);
            if file.is_dir() {
                let _ = fs::create_dir_all(&out_p);
            } else {
                if let Some(par) = out_p.parent() {
                    let _ = fs::create_dir_all(par);
                }
                let mut out_f = BufWriter::with_capacity(512 * 1024, File::create(&out_p).map_err(|e| e.to_string())?);
                if let Err(e) = copy_large_buf(&mut file, &mut out_f).and_then(|_| out_f.flush()) {
                    end_archive_progress();
                    let _ = fs::remove_file(&out_p);
                    if created_fresh && count == 0 {
                        let _ = fs::remove_dir_all(&out_root);
                    }
                    let msg = e.to_string();
                    if msg.to_lowercase().contains("password") || msg.to_lowercase().contains("crc") || msg.to_lowercase().contains("mac") {
                        return Err("NEED_PASSWORD:解密校验失败，密码可能错误".to_string());
                    }
                    return Err(msg);
                }
                count += 1;
            }
        }
        end_archive_progress();
    } else if lower.ends_with(".tar.gz") || lower.ends_with(".tgz") {
        let f = File::open(&src).map_err(|e| e.to_string())?;
        count = extract_tar(GzDecoder::new(f), &out_root)?;
    } else if lower.ends_with(".tar") {
        let f = File::open(&src).map_err(|e| e.to_string())?;
        count = extract_tar(f, &out_root)?;
    } else {
        return Err("当前在线解压支持 .zip / .vault.zip / .tar / .tar.gz / .tgz 格式".to_string());
    }

    Ok(json!({
        "ok": true,
        "extracted_count": count,
        "target_dir": to_nas_rel(&out_root)
    }))
}

pub fn compress_items(
    src_dir: &str,
    names: &[String],
    output_name: &str,
    password: &str,
) -> Result<Value, String> {
    if names.is_empty() {
        return Err("未指定要压缩的文件".to_string());
    }
    let base = resolve_nas_path(src_dir)?;
    if !base.is_dir() {
        return Err("源目录不存在".to_string());
    }
    let mut out_name = output_name.trim().to_string();
    if out_name.is_empty() {
        if names.len() == 1 {
            out_name = format!("{}.zip", names[0]);
        } else {
            out_name = format!("archive_{}.zip", Local::now().format("%Y%m%d_%H%M%S"));
        }
    }
    if !out_name.to_lowercase().ends_with(".zip") {
        out_name.push_str(".zip");
    }
    let safe_out: String = out_name
        .chars()
        .map(|c| if "\\/:*?\"<>|".contains(c) { '_' } else { c })
        .collect();
    let out_path = base.join(&safe_out);

    let safe_child = |raw_name: &str| -> Option<PathBuf> {
        if raw_name.is_empty()
            || raw_name == "."
            || raw_name == ".."
            || raw_name.contains('/')
            || raw_name.contains('\\')
            || raw_name.contains('\0')
        {
            return None;
        }
        let candidate = base.join(raw_name);
        if let Ok(m) = fs::symlink_metadata(&candidate) {
            if m.file_type().is_symlink() {
                return None;
            }
        }
        let canon_base = fs::canonicalize(&base).unwrap_or_else(|_| base.clone());
        let canon_item = fs::canonicalize(&candidate).ok()?;
        if !canon_item.starts_with(&canon_base) {
            return None;
        }
        Some(canon_item)
    };

    let mut total_bytes: u64 = 0;
    for name in names {
        let Some(item) = safe_child(name) else {
            continue;
        };
        if item.is_file() {
            total_bytes = total_bytes.saturating_add(fs::metadata(&item).map(|m| m.len()).unwrap_or(0));
        } else if item.is_dir() {
            for entry in WalkDir::new(&item).follow_links(false).into_iter().flatten() {
                if entry.file_type().is_file() {
                    total_bytes = total_bytes.saturating_add(entry.metadata().map(|m| m.len()).unwrap_or(0));
                }
            }
        }
    }
    begin_archive_progress("compress", total_bytes);

    let tmp_path = base.join(format!(".tmp_zip_{}_{}.zip", std::process::id(), Local::now().timestamp_millis()));
    let write_res = (|| -> Result<u64, String> {
        let out_f = BufWriter::with_capacity(512 * 1024, File::create(&tmp_path).map_err(|e| e.to_string())?);
        let mut zip = ZipWriter::new(out_f);
        let opts_deflate = if !password.is_empty() {
            SimpleFileOptions::default()
                .compression_method(CompressionMethod::Deflated)
                .with_aes_encryption(AesMode::Aes256, password)
        } else {
            SimpleFileOptions::default().compression_method(CompressionMethod::Deflated)
        };
        let opts_stored = if !password.is_empty() {
            SimpleFileOptions::default()
                .compression_method(CompressionMethod::Stored)
                .with_aes_encryption(AesMode::Aes256, password)
        } else {
            SimpleFileOptions::default().compression_method(CompressionMethod::Stored)
        };
        let mut file_count: u64 = 0;

        for name in names {
            let Some(item) = safe_child(name) else {
                continue;
            };
            if item.is_file() {
                set_archive_current_file(name);
                let opts = if is_precompressed_ext(&item) { opts_stored } else { opts_deflate };
                zip.start_file(name, opts).map_err(|e| e.to_string())?;
                let mut f = File::open(&item).map_err(|e| e.to_string())?;
                copy_large_buf(&mut f, &mut zip).map_err(|e| e.to_string())?;
                file_count += 1;
            } else if item.is_dir() {
                let mut any_child = false;
                for entry in WalkDir::new(&item).follow_links(false).into_iter().flatten() {
                    if entry.depth() == 0 {
                        continue;
                    }
                    let p = entry.path();
                    let rel = p.strip_prefix(&base).unwrap_or(p);
                    let rel_s = rel.to_string_lossy().replace('\\', "/");
                    if entry.file_type().is_dir() {
                        let _ = zip.add_directory(format!("{rel_s}/"), opts_stored);
                        any_child = true;
                    } else if entry.file_type().is_file() {
                        set_archive_current_file(&rel_s);
                        let opts = if is_precompressed_ext(p) { opts_stored } else { opts_deflate };
                        zip.start_file(&rel_s, opts).map_err(|e| e.to_string())?;
                        let mut f = File::open(p).map_err(|e| e.to_string())?;
                        copy_large_buf(&mut f, &mut zip).map_err(|e| e.to_string())?;
                        file_count += 1;
                        any_child = true;
                    }
                }
                if !any_child {
                    let _ = zip.add_directory(format!("{name}/"), opts_stored);
                }
            }
        }
        let mut bw = zip.finish().map_err(|e| e.to_string())?;
        bw.flush().map_err(|e| e.to_string())?;
        Ok(file_count)
    })();
    end_archive_progress();

    let file_count = match write_res {
        Ok(c) => {
            fs::rename(&tmp_path, &out_path).map_err(|e| {
                let _ = fs::remove_file(&tmp_path);
                e.to_string()
            })?;
            c
        }
        Err(e) => {
            let _ = fs::remove_file(&tmp_path);
            return Err(e);
        }
    };

    let sz = fs::metadata(&out_path).map(|m| m.len()).unwrap_or(0);
    Ok(json!({
        "ok": true,
        "output_path": to_nas_rel(&out_path),
        "file_count": file_count,
        "encrypted": !password.is_empty(),
        "size": sz
    }))
}

/// 将网盘文件夹加密锁定为 AES-256 保险箱 (.vault.zip)，校验落盘成功后再安全移除原明文目录
pub fn lock_folder_vault(
    rel_path: &str,
    password: &str,
    remove_source: bool,
) -> Result<Value, String> {
    if password.is_empty() {
        return Err("请设置加密密码".to_string());
    }
    let src = resolve_nas_path(rel_path)?;
    let root = fs::canonicalize(NAS_ROOT).unwrap_or_else(|_| PathBuf::from(NAS_ROOT));
    if src == root {
        return Err("不能加密 NAS 根目录".to_string());
    }
    if !src.is_dir() {
        return Err("目标文件夹不存在".to_string());
    }
    let dir_name = src
        .file_name()
        .and_then(|s| s.to_str())
        .ok_or_else(|| "非法文件夹名称".to_string())?
        .to_string();
    let parent = src.parent().unwrap_or(&root);
    let vault_name = format!("{dir_name}.vault.zip");
    let vault_path = parent.join(&vault_name);
    if vault_path.exists() {
        return Err(format!("同名加密保险箱「{vault_name}」已存在，请先重命名或删除"));
    }

    let tmp_path = parent.join(format!(".tmp_vault_{}_{}.zip", std::process::id(), Local::now().timestamp_millis()));
    let write_res = (|| -> Result<u64, String> {
        let out_f = BufWriter::with_capacity(512 * 1024, File::create(&tmp_path).map_err(|e| e.to_string())?);
        let mut zip = ZipWriter::new(out_f);
        // 保险箱专注极速加密：使用 Stored（零无效压缩）+ 标准 AES-256 + 512KB FUSE 大缓冲，速度提升 15-30x
        let opts = SimpleFileOptions::default()
            .compression_method(CompressionMethod::Stored)
            .with_aes_encryption(AesMode::Aes256, password);
        let mut file_count: u64 = 0;

        for entry in WalkDir::new(&src).into_iter().flatten() {
            if entry.depth() == 0 {
                continue;
            }
            let p = entry.path();
            let rel = p.strip_prefix(&src).unwrap_or(p);
            let rel_s = rel.to_string_lossy().replace('\\', "/");
            if rel_s.is_empty() {
                continue;
            }
            if entry.file_type().is_dir() {
                let _ = zip.add_directory(format!("{rel_s}/"), opts);
            } else if entry.file_type().is_file() {
                zip.start_file(&rel_s, opts).map_err(|e| e.to_string())?;
                let mut f = File::open(p).map_err(|e| e.to_string())?;
                copy_large_buf(&mut f, &mut zip).map_err(|e| e.to_string())?;
                file_count += 1;
            }
        }
        let mut bw = zip.finish().map_err(|e| e.to_string())?;
        bw.flush().map_err(|e| e.to_string())?;
        Ok(file_count)
    })();

    let file_count = match write_res {
        Ok(c) => {
            let sz = fs::metadata(&tmp_path).map(|m| m.len()).unwrap_or(0);
            if sz == 0 {
                let _ = fs::remove_file(&tmp_path);
                return Err("加密保险箱写入异常，已保留原文件夹".to_string());
            }
            fs::rename(&tmp_path, &vault_path).map_err(|e| {
                let _ = fs::remove_file(&tmp_path);
                e.to_string()
            })?;
            c
        }
        Err(e) => {
            let _ = fs::remove_file(&tmp_path);
            return Err(e);
        }
    };

    let mut source_removed = false;
    if remove_source {
        if fs::remove_dir_all(&src).is_ok() {
            source_removed = true;
        }
    }
    let vault_size = fs::metadata(&vault_path).map(|m| m.len()).unwrap_or(0);
    Ok(json!({
        "ok": true,
        "vault_path": to_nas_rel(&vault_path),
        "file_count": file_count,
        "size": vault_size,
        "source_removed": source_removed
    }))
}

/// 解锁 AES-256 加密文件夹保险箱 (.vault.zip) 还原为明文目录
pub fn unlock_folder_vault(
    rel_path: &str,
    password: &str,
    remove_vault: bool,
) -> Result<Value, String> {
    if password.is_empty() {
        return Err("NEED_PASSWORD:请输入保险箱解密密码".to_string());
    }
    let src = resolve_nas_path(rel_path)?;
    if !src.is_file() {
        return Err("加密保险箱文件不存在".to_string());
    }
    let base_name = src
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("vault")
        .to_string();
    let lower = base_name.to_lowercase();
    let stem = if lower.ends_with(".vault.zip") {
        base_name[..base_name.len() - ".vault.zip".len()].to_string()
    } else if lower.ends_with(".zip") {
        base_name[..base_name.len() - ".zip".len()].to_string()
    } else {
        format!("{base_name}_unlocked")
    };
    let parent = src.parent().unwrap_or(Path::new(NAS_ROOT));
    let mut target = parent.join(&stem);
    if target.exists() {
        target = parent.join(format!("{stem}_unlocked_{}", Local::now().format("%H%M%S")));
    }
    let target_rel = to_nas_rel(&target);
    let mut res = extract_archive(rel_path, &target_rel, password)?;
    let mut vault_removed = false;
    if remove_vault {
        if fs::remove_file(&src).is_ok() {
            vault_removed = true;
        }
    }
    if let Some(obj) = res.as_object_mut() {
        obj.insert("vault_removed".into(), json!(vault_removed));
    }
    Ok(res)
}

static THUMB_WRITE_COUNTER: AtomicU64 = AtomicU64::new(0);
const THUMB_CACHE_MAX_BYTES: u64 = 150 * 1024 * 1024;

/// 热点缩略图内存缓存（最多 200 条 / 12 MB，命中 0.1ms 零磁盘 IO）
struct ThumbMemCache {
    map: HashMap<String, (Vec<u8>, u64)>,
    total_bytes: usize,
    tick: u64,
}

static THUMB_MEM_CACHE: OnceLock<Mutex<ThumbMemCache>> = OnceLock::new();
const THUMB_MEM_MAX_ENTRIES: usize = 200;
const THUMB_MEM_MAX_BYTES: usize = 12 * 1024 * 1024;

fn thumb_mem_get(key: &str) -> Option<Vec<u8>> {
    let lock = THUMB_MEM_CACHE.get_or_init(|| {
        Mutex::new(ThumbMemCache {
            map: HashMap::new(),
            total_bytes: 0,
            tick: 0,
        })
    });
    let mut cache = lock.lock().ok()?;
    cache.tick = cache.tick.wrapping_add(1);
    let tick = cache.tick;
    if let Some((bytes, ts)) = cache.map.get_mut(key) {
        *ts = tick;
        return Some(bytes.clone());
    }
    None
}

fn thumb_mem_put(key: String, bytes: Vec<u8>) {
    if bytes.is_empty() || bytes.len() > 512 * 1024 {
        return;
    }
    let lock = THUMB_MEM_CACHE.get_or_init(|| {
        Mutex::new(ThumbMemCache {
            map: HashMap::new(),
            total_bytes: 0,
            tick: 0,
        })
    });
    let Ok(mut cache) = lock.lock() else { return };
    if let Some((old, _)) = cache.map.remove(&key) {
        cache.total_bytes = cache.total_bytes.saturating_sub(old.len());
    }
    let len = bytes.len();
    cache.tick = cache.tick.wrapping_add(1);
    let tick = cache.tick;
    cache.map.insert(key, (bytes, tick));
    cache.total_bytes += len;

    while cache.map.len() > THUMB_MEM_MAX_ENTRIES || cache.total_bytes > THUMB_MEM_MAX_BYTES {
        let oldest = cache
            .map
            .iter()
            .min_by_key(|(_, (_, ts))| *ts)
            .map(|(k, _)| k.clone());
        let Some(k) = oldest else { break };
        if let Some((removed, _)) = cache.map.remove(&k) {
            cache.total_bytes = cache.total_bytes.saturating_sub(removed.len());
        }
    }
}

/// 零解码极速提取 JPEG 内嵌 EXIF 缩略图（仅读前 64KB，不解码原图，耗时 ~0.5ms）
fn extract_jpeg_exif_thumb(src: &Path) -> Option<Vec<u8>> {
    let mut f = File::open(src).ok()?;
    let mut buf = vec![0u8; 65536];
    let n = f.read(&mut buf).ok()?;
    if n < 32 || buf[0] != 0xFF || buf[1] != 0xD8 {
        return None;
    }
    let slice = &buf[..n];
    // 遍历前部 APP 段查找 APP1 (0xFFE1) Exif 块
    let mut pos = 2usize;
    while pos + 4 < slice.len() {
        if slice[pos] != 0xFF {
            break;
        }
        let marker = slice[pos + 1];
        if marker == 0xDA || marker == 0xD9 {
            break; // 到达图像扫描数据 SOS，无 EXIF 缩略图
        }
        let seg_len = u16::from_be_bytes([slice[pos + 2], slice[pos + 3]]) as usize;
        if seg_len < 2 || pos + 2 + seg_len > slice.len() {
            break;
        }
        if marker == 0xE1 && seg_len > 16 && &slice[pos + 4..pos + 10] == b"Exif\0\0" {
            let exif_seg = &slice[pos + 10..pos + 2 + seg_len];
            // 在 EXIF 段内定位内嵌缩略图 SOI (FF D8 FF) .. EOI (FF D9)
            if let Some(start) = exif_seg.windows(3).position(|w| w == [0xFF, 0xD8, 0xFF]) {
                let tail = &exif_seg[start..];
                if let Some(end_rel) = tail.windows(2).rposition(|w| w == [0xFF, 0xD9]) {
                    let thumb = &tail[..end_rel + 2];
                    if thumb.len() >= 1536 && thumb.len() <= 60 * 1024 {
                        return Some(thumb.to_vec());
                    }
                }
            }
        }
        pos += 2 + seg_len;
    }
    None
}

/// 纯 Rust 进程内快速缩放常规图片为 JPEG 缩略图/高清预览图（零 ffmpeg 子进程开销）
fn generate_image_thumb_native(src: &Path, max_dim: u32) -> Option<Vec<u8>> {
    // 缩略图档位优先 0.5ms 零解码提取 EXIF 内嵌缩略图
    if max_dim <= 480 {
        let lower = src.to_string_lossy().to_lowercase();
        if lower.ends_with(".jpg") || lower.ends_with(".jpeg") {
            if let Some(exif_thumb) = extract_jpeg_exif_thumb(src) {
                return Some(exif_thumb);
            }
        }
    }

    let reader = image::ImageReader::open(src).ok()?.with_guessed_format().ok()?;
    let img = reader.decode().ok()?;
    let resized = if img.width() > max_dim || img.height() > max_dim {
        // Triangle 滤波器比 Lanczos3 快 3~4 倍，兼顾锐度与速度
        img.resize(max_dim, max_dim, image::imageops::FilterType::Triangle)
    } else {
        img
    };
    let rgb = resized.to_rgb8();
    let quality = if max_dim > 600 { 82 } else { 72 };
    let mut out = Vec::with_capacity(if max_dim > 600 { 160 * 1024 } else { 20 * 1024 });
    let mut enc = image::codecs::jpeg::JpegEncoder::new_with_quality(&mut out, quality);
    enc.encode_image(&rgb).ok()?;
    if out.is_empty() { None } else { Some(out) }
}

/// 轻量级缓存目录容量巡检（每写入 24 张触发一次，按 mtime 淘汰最旧缩略图至上限 80%）
fn maybe_prune_thumb_cache(cache_dir: &Path) {
    if THUMB_WRITE_COUNTER.fetch_add(1, Ordering::Relaxed) % 24 != 0 {
        return;
    }
    let Ok(entries) = fs::read_dir(cache_dir) else { return };
    let mut files: Vec<(PathBuf, u64, i64)> = Vec::new();
    let mut total: u64 = 0;
    for entry in entries.flatten() {
        let p = entry.path();
        if let Ok(meta) = entry.metadata() {
            if meta.is_file() {
                let sz = meta.len();
                total = total.saturating_add(sz);
                files.push((p, sz, meta.mtime()));
            }
        }
    }
    if total <= THUMB_CACHE_MAX_BYTES {
        return;
    }
    files.sort_by_key(|(_, _, mt)| *mt);
    let target = (THUMB_CACHE_MAX_BYTES * 8) / 10;
    for (p, sz, _) in files {
        if total <= target {
            break;
        }
        if fs::remove_file(&p).is_ok() {
            total = total.saturating_sub(sz);
        }
    }
}

pub async fn get_or_create_thumb(
    rel_path: &str,
    max_dim: u32,
    sem: Arc<Semaphore>,
) -> Result<(Vec<u8>, &'static str), String> {
    let target_dim = if max_dim >= 1000 { 1600 } else { 360 };
    let src = resolve_nas_path(rel_path)?;
    let meta = fs::metadata(&src).map_err(|_| "文件不存在".to_string())?;
    if !meta.is_file() {
        return Err("不是文件".to_string());
    }
    let lower = src.to_string_lossy().to_lowercase();
    let is_native_img = [".jpg", ".jpeg", ".png", ".webp", ".gif"]
        .iter()
        .any(|e| lower.ends_with(e));
    let is_img = is_native_img || lower.ends_with(".bmp") || lower.ends_with(".heic");
    let is_vid = [".mp4", ".mkv", ".mov", ".webm", ".avi", ".flv", ".m4v", ".ts"]
        .iter()
        .any(|e| lower.ends_with(e));
    if !is_img && !is_vid {
        return Err("不支持缩略图类型".to_string());
    }

    let cache_dir = thumb_cache_dir();
    let _ = fs::create_dir_all(&cache_dir);
    let mut hasher = Sha1::new();
    hasher.update(format!("{}|{}|{}|{}", src.display(), meta.len(), meta.mtime(), target_dim).as_bytes());
    let key = format!("{:x}", hasher.finalize());

    // 0. 热点内存缓存 0.1ms 命中
    if let Some(bytes) = thumb_mem_get(&key) {
        return Ok((bytes, "image/jpeg"));
    }

    let cache_path = cache_dir.join(format!("{key}.jpg"));
    if let Ok(bytes) = fs::read(&cache_path) {
        if !bytes.is_empty() {
            thumb_mem_put(key.clone(), bytes.clone());
            return Ok((bytes, "image/jpeg"));
        }
    }

    let _permit = sem.acquire().await.map_err(|e| e.to_string())?;
    if let Ok(bytes) = fs::read(&cache_path) {
        if !bytes.is_empty() {
            thumb_mem_put(key.clone(), bytes.clone());
            return Ok((bytes, "image/jpeg"));
        }
    }

    // 1. 常规照片优先走纯 Rust 进程内直出（EXIF 0.5ms 秒提 / 快速缩放，零 ffmpeg 子进程 fork）
    if is_native_img {
        let src_clone = src.clone();
        let cache_clone = cache_path.clone();
        let cache_dir_clone = cache_dir.clone();
        let native_bytes = tokio::task::spawn_blocking(move || -> Option<Vec<u8>> {
            let bytes = generate_image_thumb_native(&src_clone, target_dim)?;
            let tmp = cache_dir_clone.join(format!(
                "tmp_{}_{}.jpg",
                std::process::id(),
                THUMB_WRITE_COUNTER.fetch_add(1, Ordering::Relaxed)
            ));
            if fs::write(&tmp, &bytes).is_ok() {
                let _ = fs::rename(&tmp, &cache_clone);
                maybe_prune_thumb_cache(&cache_dir_clone);
            }
            Some(bytes)
        })
        .await
        .ok()
        .flatten();
        if let Some(bytes) = native_bytes {
            thumb_mem_put(key, bytes.clone());
            return Ok((bytes, "image/jpeg"));
        }
    }

    // 2. 视频抽帧 / HEIC / BMP 或特殊图片格式回退 ffmpeg
    let Some(ffmpeg) = ffmpeg_bin() else {
        if is_img && meta.len() <= 2 * 1024 * 1024 {
            let bytes = fs::read(&src).map_err(|e| e.to_string())?;
            let ct = if lower.ends_with(".png") { "image/png" } else { "image/jpeg" };
            return Ok((bytes, ct));
        }
        return Err("ffmpeg 未安装".to_string());
    };

    let tmp_out = cache_dir.join(format!("{key}.{}.tmp.jpg", std::process::id()));
    let src_clone = src.clone();
    let tmp_clone = tmp_out.clone();
    let cache_clone = cache_path.clone();
    let cache_dir_clone = cache_dir.clone();

    let gen_res = tokio::task::spawn_blocking(move || -> Option<Vec<u8>> {
        let run_ff = |extra_ss: bool| -> bool {
            let mut cmd = Command::new(&ffmpeg);
            cmd.arg("-y");
            if extra_ss {
                cmd.args(["-ss", "00:00:01"]);
            }
            cmd.arg("-i").arg(&src_clone).args(["-vframes", "1"]);
            if is_vid {
                cmd.args(["-vf", "scale=360:-2", "-q:v", "5"]);
            } else {
                cmd.args(["-vf", "scale='min(360,iw)':-2", "-q:v", "5"]);
            }
            cmd.arg(&tmp_clone)
                .stdout(Stdio::null())
                .stderr(Stdio::null());
            cmd.status().map(|s| s.success()).unwrap_or(false)
                && fs::metadata(&tmp_clone).map(|m| m.len() > 0).unwrap_or(false)
        };
        let ok = if is_vid {
            run_ff(true) || run_ff(false)
        } else {
            run_ff(false)
        };
        if ok {
            let _ = fs::rename(&tmp_clone, &cache_clone);
            maybe_prune_thumb_cache(&cache_dir_clone);
            fs::read(&cache_clone).ok()
        } else {
            let _ = fs::remove_file(&tmp_clone);
            None
        }
    })
    .await
    .ok()
    .flatten();

    if let Some(bytes) = gen_res {
        thumb_mem_put(key, bytes.clone());
        return Ok((bytes, "image/jpeg"));
    }
    if is_img && meta.len() <= 5 * 1024 * 1024 {
        let bytes = fs::read(&src).map_err(|e| e.to_string())?;
        let ct = if lower.ends_with(".png") { "image/png" } else { "image/jpeg" };
        return Ok((bytes, ct));
    }
    Err("缩略图生成失败".to_string())
}

/// 异步后台预热目录内前 60 张图片的缩略图（EXIF 秒提 + 缓存落盘），让用户滑动九宫格零等待
pub fn spawn_warmup_dir_thumbs(rel_dir: String, sem: Arc<Semaphore>) {
    tokio::spawn(async move {
        let Ok(abs_dir) = resolve_nas_path(&rel_dir) else { return };
        if !abs_dir.is_dir() {
            return;
        }
        let img_paths: Vec<String> = tokio::task::spawn_blocking(move || {
            let mut out = Vec::new();
            let Ok(entries) = fs::read_dir(&abs_dir) else { return out };
            for entry in entries.flatten() {
                let p = entry.path();
                if !p.is_file() {
                    continue;
                }
                let lower = p.to_string_lossy().to_lowercase();
                if [".jpg", ".jpeg", ".png", ".webp"].iter().any(|e| lower.ends_with(e)) {
                    out.push(to_nas_rel(&p));
                    if out.len() >= 60 {
                        break;
                    }
                }
            }
            out
        })
        .await
        .unwrap_or_default();

        for rel in img_paths {
            let _ = get_or_create_thumb(&rel, 360, sem.clone()).await;
        }
    });
}

fn pdf_meta_cache() -> &'static Mutex<HashMap<String, (u32, f32, f32)>> {
    static CACHE: OnceLock<Mutex<HashMap<String, (u32, f32, f32)>>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

/// 快速获取 PDF 页数与页面尺寸（毫秒级，用于 200MB+ 大 PDF 云端按页秒开）
pub async fn get_pdf_meta(rel_path: &str) -> Result<Value, String> {
    let src = resolve_nas_path(rel_path)?;
    let meta = fs::metadata(&src).map_err(|_| "文件不存在".to_string())?;
    if !meta.is_file() {
        return Err("不是文件".to_string());
    }
    if !src.to_string_lossy().to_lowercase().ends_with(".pdf") {
        return Err("不是 PDF 文件".to_string());
    }
    let size = meta.len();
    let key = format!("{}|{}|{}", src.display(), size, meta.mtime());
    if let Ok(guard) = pdf_meta_cache().lock() {
        if let Some(&(pages, width, height)) = guard.get(&key) {
            return Ok(json!({
                "ok": true,
                "pages": pages,
                "width": width,
                "height": height,
                "size": size
            }));
        }
    }

    let src_clone = src.clone();
    let (pages, width, height) = tokio::task::spawn_blocking(move || -> Result<(u32, f32, f32), String> {
        let out = Command::new("pdfinfo")
            .arg(&src_clone)
            .output()
            .map_err(|e| format!("pdfinfo 调用失败: {e}"))?;
        if !out.status.success() {
            return Err("无法解析 PDF 元数据".to_string());
        }
        let text = String::from_utf8_lossy(&out.stdout);
        let mut pages: u32 = 0;
        let mut width: f32 = 595.0;
        let mut height: f32 = 842.0;
        for line in text.lines() {
            if let Some(rest) = line.strip_prefix("Pages:") {
                pages = rest.trim().parse::<u32>().unwrap_or(0);
            } else if let Some(rest) = line.strip_prefix("Page size:") {
                let parts: Vec<&str> = rest.split_whitespace().collect();
                if parts.len() >= 3 && parts[1] == "x" {
                    if let (Ok(w), Ok(h)) = (parts[0].parse::<f32>(), parts[2].parse::<f32>()) {
                        if w > 10.0 && h > 10.0 {
                            width = w;
                            height = h;
                        }
                    }
                }
            }
        }
        if pages == 0 {
            return Err("PDF 页数为 0 或已加密".to_string());
        }
        Ok((pages, width, height))
    })
    .await
    .map_err(|e| e.to_string())??;

    if let Ok(mut guard) = pdf_meta_cache().lock() {
        if guard.len() > 256 {
            guard.clear();
        }
        guard.insert(key, (pages, width, height));
    }
    Ok(json!({
        "ok": true,
        "pages": pages,
        "width": width,
        "height": height,
        "size": size
    }))
}

/// 按页实时渲染 PDF 为高清 JPEG（带内存+磁盘 LRU 缓存与并发闸门，支持 200MB+ 大 PDF 1 秒内秒开）
pub async fn get_or_render_pdf_page(
    rel_path: &str,
    page_index: u32,
    max_w: u32,
    sem: Arc<Semaphore>,
) -> Result<(Vec<u8>, &'static str), String> {
    let res = get_or_render_pdf_page_inner(rel_path, page_index, max_w, sem.clone()).await?;
    // 顺手在后台异步预热接下来最多 3 页到内存/磁盘缓存，严格截断在总页数内避免尾页越界调用 pdftoppm
    if max_w <= 1280 && page_index < 19996 {
        let next_rel = rel_path.to_string();
        let next_sem = sem;
        tokio::spawn(async move {
            let total_pages = get_pdf_meta(&next_rel)
                .await
                .ok()
                .and_then(|v| v.get("pages").and_then(|p| p.as_u64()))
                .map(|p| p as u32)
                .unwrap_or(0);
            if total_pages == 0 {
                return;
            }
            for offset in 1..=3 {
                let target_page = page_index + offset;
                if target_page >= total_pages {
                    break;
                }
                if get_or_render_pdf_page_inner(&next_rel, target_page, max_w, next_sem.clone()).await.is_err() {
                    break;
                }
            }
        });
    }
    Ok(res)
}

async fn get_or_render_pdf_page_inner(
    rel_path: &str,
    page_index: u32,
    max_w: u32,
    sem: Arc<Semaphore>,
) -> Result<(Vec<u8>, &'static str), String> {
    if page_index >= 20000 {
        return Err("页码超出范围".to_string());
    }
    let (target_w, jpeg_q) = match max_w {
        0..=920 => (900u32, "quality=60"),
        921..=1150 => (1080u32, "quality=68"),
        1151..=1400 => (1280u32, "quality=74"),
        _ => (1600u32, "quality=80"),
    };
    let src = resolve_nas_path(rel_path)?;
    let meta = fs::metadata(&src).map_err(|_| "文件不存在".to_string())?;
    if !meta.is_file() {
        return Err("不是文件".to_string());
    }
    if !src.to_string_lossy().to_lowercase().ends_with(".pdf") {
        return Err("不是 PDF 文件".to_string());
    }

    let page_num = page_index + 1;
    let cache_dir = thumb_cache_dir();
    let _ = fs::create_dir_all(&cache_dir);
    let mut hasher = Sha1::new();
    hasher.update(
        format!(
            "pdfpage|{}|{}|{}|{}|{}",
            src.display(),
            meta.len(),
            meta.mtime(),
            page_num,
            target_w
        )
        .as_bytes(),
    );
    let key = format!("{:x}", hasher.finalize());

    if let Some(bytes) = thumb_mem_get(&key) {
        return Ok((bytes, "image/jpeg"));
    }
    let cache_path = cache_dir.join(format!("{key}.jpg"));
    if let Ok(bytes) = fs::read(&cache_path) {
        if !bytes.is_empty() {
            thumb_mem_put(key.clone(), bytes.clone());
            return Ok((bytes, "image/jpeg"));
        }
    }

    let _permit = sem.acquire().await.map_err(|e| e.to_string())?;
    if let Ok(bytes) = fs::read(&cache_path) {
        if !bytes.is_empty() {
            thumb_mem_put(key.clone(), bytes.clone());
            return Ok((bytes, "image/jpeg"));
        }
    }

    let src_clone = src.clone();
    let cache_clone = cache_path.clone();
    let cache_dir_clone = cache_dir.clone();
    let rendered = tokio::task::spawn_blocking(move || -> Option<Vec<u8>> {
        let seq = THUMB_WRITE_COUNTER.fetch_add(1, Ordering::Relaxed);
        let tmp_prefix = cache_dir_clone.join(format!("tmp_pdf_{}_{}", std::process::id(), seq));
        let tmp_jpg = cache_dir_clone.join(format!("tmp_pdf_{}_{}.jpg", std::process::id(), seq));
        let p_str = page_num.to_string();
        let w_str = target_w.to_string();
        let status = Command::new("pdftoppm")
            .args([
                "-jpeg",
                "-jpegopt",
                jpeg_q,
                "-f",
                &p_str,
                "-l",
                &p_str,
                "-scale-to-x",
                &w_str,
                "-scale-to-y",
                "-1",
                "-singlefile",
            ])
            .arg(&src_clone)
            .arg(&tmp_prefix)
            .status()
            .ok()?;
        if !status.success() {
            let _ = fs::remove_file(&tmp_jpg);
            return None;
        }
        let bytes = fs::read(&tmp_jpg).ok()?;
        if bytes.is_empty() {
            let _ = fs::remove_file(&tmp_jpg);
            return None;
        }
        let _ = fs::rename(&tmp_jpg, &cache_clone);
        maybe_prune_thumb_cache(&cache_dir_clone);
        Some(bytes)
    })
    .await
    .ok()
    .flatten();

    if let Some(bytes) = rendered {
        thumb_mem_put(key, bytes.clone());
        return Ok((bytes, "image/jpeg"));
    }
    Err("PDF 页面渲染失败".to_string())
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
    tasks: HashMap<String, OfflineTask>,
    procs: HashMap<String, Child>,
    canceled: HashSet<String>,
}

#[derive(Clone)]
pub struct OfflineManager {
    inner: Arc<Mutex<OfflineInner>>,
}

impl OfflineManager {
    pub fn new() -> Self {
        let mut tasks = HashMap::new();
        if let Ok(raw) = fs::read_to_string(tasks_file()) {
            if let Ok(list) = serde_json::from_str::<Vec<OfflineTask>>(&raw) {
                for mut t in list {
                    if t.status == "downloading" {
                        t.status = "interrupted".to_string();
                        t.speed_bps = 0;
                    }
                    tasks.insert(t.id.clone(), t);
                }
            }
        }
        Self {
            inner: Arc::new(Mutex::new(OfflineInner {
                tasks,
                procs: HashMap::new(),
                canceled: HashSet::new(),
            })),
        }
    }

    fn save_locked(inner: &OfflineInner) {
        let mut list: Vec<OfflineTask> = inner.tasks.values().cloned().collect();
        list.sort_by(|a, b| b.created_at.cmp(&a.created_at));
        list.truncate(40);
        if let Some(p) = tasks_file().parent() {
            let _ = fs::create_dir_all(p);
        }
        if let Ok(text) = serde_json::to_string_pretty(&list) {
            let _ = fs::write(tasks_file(), text);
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
        let mut inner = self.inner.lock().unwrap();
        inner.canceled.insert(tid.to_string());
        if let Some(mut child) = inner.procs.remove(tid) {
            let _ = child.kill();
            let _ = child.wait();
        }
        if let Some(t) = inner.tasks.get_mut(tid) {
            if t.status == "downloading" {
                t.status = "canceled".to_string();
                t.speed_bps = 0;
            } else {
                inner.tasks.remove(tid);
            }
        }
        Self::save_locked(&inner);
        json!({"ok": true})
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
        let tid = format!("{:x}", (now << 16) ^ (std::process::id() as u64) ^ (url.len() as u64));
        let tid = tid.chars().rev().take(10).collect::<String>();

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
        let Some(bin) = aria2_bin() else { return };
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

        let mut child = match cmd.spawn() {
            Ok(c) => c,
            Err(e) => {
                self.finish_task(&tid, false, Some(e.to_string()));
                return;
            }
        };
        let stdout = child.stdout.take();
        {
            let mut inner = self.inner.lock().unwrap();
            inner.procs.insert(tid.clone(), child);
        }

        let prog_re = Regex::new(r"\((\d+)%\)").unwrap();
        let dl_re = Regex::new(r"DL:([0-9.]+)([KMG]?i?B)").unwrap();
        if let Some(out) = stdout {
            for line in BufReader::new(out).lines().flatten() {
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
                    if let Some(t) = inner.tasks.get_mut(&tid) {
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
        let Some(bin) = ytdlp_bin() else { return };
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

        let mut child = match cmd.spawn() {
            Ok(c) => c,
            Err(e) => {
                self.finish_task(&tid, false, Some(e.to_string()));
                return;
            }
        };
        let stdout = child.stdout.take();
        let stderr = child.stderr.take();
        {
            let mut inner = self.inner.lock().unwrap();
            inner.procs.insert(tid.clone(), child);
        }

        // 独立线程排空 stderr，既防管道写满阻塞，又捕获 ffmpeg/yt-dlp 真实报错
        let err_handle = std::thread::spawn(move || {
            let mut err_msg = String::new();
            if let Some(se) = stderr {
                for line in BufReader::new(se).lines().flatten() {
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
            for line in BufReader::new(out).lines().flatten() {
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
                    if let Some(t) = inner.tasks.get_mut(&tid) {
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
        self.inner.lock().unwrap().canceled.contains(tid)
    }

    fn wait_child(&self, tid: &str) -> bool {
        let child = self.inner.lock().unwrap().procs.remove(tid);
        if let Some(mut c) = child {
            c.wait().map(|s| s.success()).unwrap_or(false)
        } else {
            false
        }
    }

    fn finish_task(&self, tid: &str, ok: bool, err: Option<String>) {
        let mut inner = self.inner.lock().unwrap();
        let canceled = inner.canceled.contains(tid);
        if let Some(t) = inner.tasks.get_mut(tid) {
            if canceled {
                t.status = "canceled".to_string();
            } else if ok {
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
