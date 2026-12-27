//! 隐私配置只有文件确实不存在时才视为空；损坏时用根目录哨兵封锁访问。
//! 写锁覆盖读、改、替换，避免两个请求各自从旧快照写回。会话只在当前进程有效。
use super::{resolve_nas_path, to_nas_rel};
use hmac::{Hmac, Mac};
use serde_json::{json, Value};
use sha1::{Digest, Sha1};
use sha2::Sha256;
use std::collections::HashMap;
use std::fs::{self, File};
use std::io::{self, Read, Write};
use std::path::PathBuf;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};

fn private_folders_file() -> PathBuf {
    crate::paths::service_dir()
        .join("private_folders.json")
}

fn normalize_nas_rel(rel_path: &str) -> Result<String, String> {
    let abs = resolve_nas_path(rel_path)?;
    Ok(to_nas_rel(&abs))
}

static PRIVATE_MAP_LOCK: OnceLock<Mutex<()>> = OnceLock::new();

pub(crate) fn private_map_lock() -> &'static Mutex<()> {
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
        f.sync_all().map_err(|e| e.to_string())?;
    }
    fs::rename(&tmp, &p).map_err(|e| e.to_string())?;
    invalidate_privacy();
    Ok(())
}

/// 系统随机源不可用时中止操作，不能把时钟或未填满的缓冲区当成会话凭据。
fn csprng_hex(num_bytes: usize) -> Result<String, String> {
    let mut buf = vec![0u8; num_bytes];
    File::open("/dev/urandom").and_then(|mut f| f.read_exact(&mut buf))
        .map_err(|_| "系统随机源不可用".to_string())?;
    Ok(hex::encode(buf))
}

pub(crate) fn invalidate_privacy() {
    crate::invalidate_file(&PRIVATE_CACHE);
    vault_sessions().lock().unwrap_or_else(|e| e.into_inner()).sessions.clear();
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
    // 会话凭据对应解锁根目录和失效时间，不能跨目录复用。
    sessions: HashMap<String, (String, u64)>,
    // 同一路径的错误次数与冷却截止时间共用一项，成功后清除。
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

fn issue_vault_session(norm_root: &str) -> Result<String, String> {
    let tok = csprng_hex(24)?;
    let now = now_epoch_secs();
    let mut st = vault_sessions().lock().unwrap();
    st.sessions.retain(|_, (_, exp)| *exp > now);
    if st.sessions.len() >= 128 {
        st.sessions.clear();
    }
    st.sessions.insert(tok.clone(), (norm_root.to_string(), now + 1800));
    Ok(tok)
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
    is_protected_in(rel_path, &load_private_map())
}

/// 同一页的目录项共用一个不可变快照，避免对每一项都访问 Termux 配置文件。
pub(crate) fn is_protected_in(rel_path: &str, map: &PrivateMap) -> bool {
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
    if lower.ends_with(".vault.zip") || lower.ends_with(".auvault")
        || lower.rsplit('/').next().is_some_and(|name| name.starts_with(".tmp_vault_")) {
        return true;
    }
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
    // 嵌套目录的每把锁都必须命中有效会话。不能依赖 HashMap 的随机迭代顺序。
    let now = now_epoch_secs();
    let tokens = vault_session_header.unwrap_or("");
    let st = vault_sessions().lock().unwrap_or_else(|e| e.into_inner());
    map.iter().any(|(locked, stored)| {
        let l = locked.trim().trim_end_matches('/').to_ascii_lowercase();
        if l.is_empty() {
            return true;
        }
        if lower != l && !lower.starts_with(&format!("{l}/")) {
            return false;
        }
        stored == "__CORRUPTED_FAIL_CLOSED__" || !tokens.split(',').any(|part| {
            st.sessions.get(part.trim()).is_some_and(|(root, exp)| *exp > now && root == locked)
        })
    })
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
    let root = fs::canonicalize(crate::paths::nas_root()).unwrap_or_else(|_| crate::paths::nas_root().to_path_buf());
    if abs == root {
        return Err("不能将根目录设为隐私文件夹".to_string());
    }
    if !abs.is_dir() {
        return Err("目标文件夹不存在".to_string());
    }
    let norm = normalize_nas_rel(rel_path)?;
    let salt = csprng_hex(16)?;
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
            let new_salt = csprng_hex(16)?;
            let new_digest = hash_private_password_v2(&new_salt, password);
            Arc::make_mut(&mut map).insert(norm.clone(), format!("v2:{new_salt}:{new_digest}"));
            let _ = save_private_map(&map);
        }
        let vault_token = issue_vault_session(&norm)?;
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reject_encoded_escape_and_embedded_nul() {
        assert_eq!(normalize_logical_rel_path("/a/%252e%252e/docs").as_deref(), Some("/docs"));
        assert!(normalize_logical_rel_path("%252e%252e%252fsecret").is_none());
        assert!(normalize_logical_rel_path("file%00.pdf").is_none());
        assert!(is_path_always_protected("/.TrAsH/x"));
        assert!(is_path_always_protected("/folder/secret.VAULT.zip"));
        let map = HashMap::from([("/Secret".to_owned(), "test".to_owned())]);
        assert!(is_protected_in("/secret/child", &map));
        assert!(!is_protected_in("/secretary", &map));
        let closed = HashMap::from([("/".to_owned(), "invalid".to_owned())]);
        assert!(is_protected_in("/public/doc", &closed));
    }
}
