//! 配置备份采用可直接回传的 JSON 信封，不接受 ZIP、任意文件名或客户端指定的目录。
//! 只备份配置，不包含 nas.env、证书、索引正文、下载记录或活动会话。
//! 恢复先完整校验和暂存，再逐文件原子替换；中途出错用内存中的原文逆序回滚。
use crate::{auth::SignedAdmin, fts, nas_ops, paths, suite, trash_meta};
use axum::body::Bytes;
use axum::response::{IntoResponse, Response};
use axum::{Extension, Json};
use axum::http::{header, StatusCode};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::BTreeMap;
use std::fs::{self, File};
use std::io::{self, Read, Write};
use std::os::unix::fs::{MetadataExt, OpenOptionsExt};
use std::path::{Path, PathBuf};

pub const LIMIT: usize = 4 * 1024 * 1024;
const FILE_LIMIT: usize = 2 * 1024 * 1024;
// 隐私配置最后提交，其他文件失败时不改变访问权限。
const FILES: [&str; 4] = [
    "fts_config.json", "trash_meta.json", "suite/enabled.json", "private_folders.json",
];

#[derive(Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
struct Bundle {
    version: u32,
    files: BTreeMap<String, Value>,
}

fn validate(name: &str, value: &Value) -> Result<(), &'static str> {
    let invalid = "配置格式或路径无效";
    let valid_path = |s: &str| {
        s != "/" && nas_ops::normalize_logical_rel_path(s).as_deref() == Some(s)
    };
    match name {
        "private_folders.json" => {
            for (path, digest) in value.as_object().ok_or(invalid)? {
                let digest = digest.as_str().ok_or(invalid)?;
                let (hash, length) = match digest.strip_prefix("v2:") {
                    Some(rest) => (rest, 64),
                    None => (digest, 40),
                };
                let (salt, hex) = hash.split_once(':').ok_or(invalid)?;
                if !valid_path(path) || salt.is_empty() || salt.len() > 128
                    || hex.len() != length || !hex.bytes().all(|b| b.is_ascii_hexdigit()) {
                    return Err(invalid);
                }
            }
        }
        "fts_config.json" => {
            let cfg: fts::FtsConfig = serde_json::from_value(value.clone()).map_err(|_| invalid)?;
            if !cfg.dirs.iter().all(|s| valid_path(s)) {
                return Err(invalid);
            }
        }
        "trash_meta.json" => {
            if !value.is_object() || value.get("records").is_none() {
                return Err(invalid);
            }
            let store: trash_meta::TrashMetaStore =
                serde_json::from_value(value.clone()).map_err(|_| invalid)?;
            if !matches!(store.policy.retention_days, 7 | 30 | 90) {
                return Err(invalid);
            }
            for (name, rec) in store.records {
                if rec.trash_name != name || trash_meta::validate_trash_name(&name).is_err()
                    || rec.original_name.contains(['/', '\\', '\0'])
                    || matches!(rec.original_name.as_str(), "." | "..")
                    || nas_ops::normalize_logical_rel_path(&rec.original_dir).is_none() {
                    return Err(invalid);
                }
            }
        }
        "suite/enabled.json" => {
            for (name, enabled) in value.as_object().ok_or(invalid)? {
                if !enabled.is_boolean() || !suite::SERVICES.iter().any(|s| s.id == name.as_str()) {
                    return Err(invalid);
                }
            }
        }
        _ => return Err("备份包含白名单以外的文件"),
    }
    Ok(())
}

fn regular_dir(path: &Path) -> io::Result<()> {
    if fs::symlink_metadata(path)?.is_dir() {
        Ok(())
    } else {
        Err(io::ErrorKind::InvalidInput.into())
    }
}

/// 仅以编译期白名单拼接路径；拒绝 suite 目录链接、文件链接及多重硬链接。
fn read_original(path: &Path) -> io::Result<Option<Vec<u8>>> {
    let file = match File::options().read(true).custom_flags(libc::O_NOFOLLOW | libc::O_NONBLOCK).open(path) {
        Ok(f) => f,
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(None),
        Err(e) => return Err(e),
    };
    let meta = file.metadata()?;
    if !meta.is_file() || meta.nlink() != 1 || meta.len() > FILE_LIMIT as u64 {
        return Err(io::ErrorKind::InvalidData.into());
    }
    let mut bytes = Vec::new();
    file.take(FILE_LIMIT as u64 + 1).read_to_end(&mut bytes)?;
    if bytes.len() > FILE_LIMIT {
        return Err(io::ErrorKind::InvalidData.into());
    }
    Ok(Some(bytes))
}

fn collect(root: &Path) -> Result<Bundle, &'static str> {
    regular_dir(root).map_err(|_| "配置目录异常")?;
    let mut files = BTreeMap::new();
    let mut total = 0;
    for name in FILES {
        let path = root.join(name);
        match regular_dir(path.parent().ok_or("无效路径")?) {
            Err(e) if e.kind() == io::ErrorKind::NotFound => continue,
            Err(_) => return Err("配置目录异常"),
            Ok(()) => {}
        }
        let Some(raw) = read_original(&path).map_err(|_| "配置不可读或过大")? else { continue };
        total += raw.len();
        if total > LIMIT {
            return Err("配置总量过大");
        }
        let value = serde_json::from_slice(&raw).map_err(|_| "配置不是有效 JSON")?;
        validate(name, &value)?;
        files.insert(name.to_string(), value);
    }
    let bundle = Bundle { version: 1, files };
    if serde_json::to_vec(&bundle).map_err(|_| "序列化失败")?.len() > LIMIT {
        return Err("备份超过上限");
    }
    Ok(bundle)
}

struct Staged(PathBuf);

impl Drop for Staged {
    fn drop(&mut self) {
        let _ = fs::remove_file(&self.0);
    }
}

fn stage(path: &Path, bytes: &[u8]) -> io::Result<Staged> {
    let temp = path.with_extension(format!("restore.{}.{}", std::process::id(), nas_ops::next_sequence()));
    let mut file = File::options().create_new(true).write(true).mode(0o600).open(&temp)?;
    let owned = Staged(temp);
    file.write_all(bytes)?;
    file.sync_all()?;
    Ok(owned)
}

fn apply(root: &Path, raw: &[u8]) -> Result<usize, &'static str> {
    if raw.len() > LIMIT {
        return Err("备份超过上限");
    }
    let bundle: Bundle = serde_json::from_slice(raw).map_err(|_| "备份格式错误")?;
    if bundle.version != 1 || bundle.files.len() > FILES.len() {
        return Err("备份版本或文件数不正确");
    }
    for (name, value) in &bundle.files {
        validate(name, value)?;
    }
    regular_dir(root).map_err(|_| "配置目录异常")?;
    let mut pending = Vec::new();
    for name in FILES {
        let Some(value) = bundle.files.get(name) else { continue };
        let bytes = serde_json::to_vec(value).map_err(|_| "配置序列化失败")?;
        if bytes.len() > FILE_LIMIT {
            return Err("单个配置文件过大");
        }
        let path = root.join(name);
        let parent = path.parent().ok_or("无效路径")?;
        if name == "suite/enabled.json" && !parent.try_exists().map_err(|_| "目录异常")? {
            fs::create_dir(parent).map_err(|_| "创建套件目录失败")?;
        }
        regular_dir(parent).map_err(|_| "不允许目录链接")?;
        let old = read_original(&path).map_err(|_| "无法安全读取原配置")?;
        let staged = stage(&path, &bytes).map_err(|_| "暂存失败，原配置未改动")?;
        pending.push((path, staged, old));
    }

    for (i, (path, staged, _)) in pending.iter().enumerate() {
        if fs::rename(&staged.0, path).is_err() {
            let mut failed = false;
            for (dest, _, old) in pending[..i].iter().rev() {
                let result = match old {
                    Some(bytes) => stage(dest, bytes).and_then(|tmp| fs::rename(&tmp.0, dest)),
                    None => fs::remove_file(dest),
                };
                failed |= result.is_err();
            }
            return Err(if failed { "回滚不完整，请检查磁盘并从备份恢复" } else { "恢复失败，已回滚" });
        }
    }
    if bundle.files.contains_key("private_folders.json") {
        nas_ops::invalidate_privacy();
    }
    Ok(pending.len())
}

/// 和原业务写入共用同一组锁，且只在阻塞线程中按固定顺序获取，不跨 await。
fn locked<T>(work: impl FnOnce(&Path) -> T) -> T {
    let _suite = suite::CONFIG_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let _fts = fts::CONFIG_WRITE.lock().unwrap_or_else(|e| e.into_inner());
    let _trash = trash_meta::META_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let _privacy = nas_ops::private_map_lock().lock().unwrap_or_else(|e| e.into_inner());
    work(&paths::service_dir())
}

fn error(msg: &str) -> Response {
    (StatusCode::BAD_REQUEST, Json(json!({"ok": false, "error":msg}))).into_response()
}

pub async fn export(_: Extension<SignedAdmin>) -> Response {
    match tokio::task::spawn_blocking(|| locked(collect)).await {
        Ok(Ok(bundle)) => ([(header::CACHE_CONTROL, "no-store")], Json(bundle)).into_response(),
        Ok(Err(msg)) => error(msg),
        Err(_) => StatusCode::INTERNAL_SERVER_ERROR.into_response(),
    }
}

pub async fn restore(_: Extension<SignedAdmin>, bytes: Bytes) -> Response {
    match tokio::task::spawn_blocking(move || locked(|root| apply(root, &bytes))).await {
        Ok(Ok(count)) => Json(json!({"ok":true, "restored":count})).into_response(),
        Ok(Err(msg)) => error(msg),
        Err(_) => StatusCode::INTERNAL_SERVER_ERROR.into_response(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn round_trip_ignores_credentials_rejects_traversal_and_links() {
        let dir = std::env::temp_dir().join(format!("hub-backup-{}-{}", std::process::id(), nas_ops::next_sequence()));
        fs::create_dir(&dir).unwrap();
        let cfg = dir.join("fts_config.json");
        fs::write(&cfg, br#"{"dirs":["/books"]}"#).unwrap();
        fs::write(dir.join("nas.env"), b"not exported").unwrap();
        let mut bundle = collect(&dir).unwrap();
        assert_eq!(bundle.files.len(), 1);
        fs::write(&cfg, b"old").unwrap();
        bundle.files.insert("../nas.env".into(), json!({}));
        assert!(apply(&dir, &serde_json::to_vec(&bundle).unwrap()).is_err());
        assert_eq!(fs::read(&cfg).unwrap(), b"old");
        bundle.files.remove("../nas.env");
        assert_eq!(apply(&dir, &serde_json::to_vec(&bundle).unwrap()).unwrap(), 1);
        assert_eq!(collect(&dir).unwrap().files, bundle.files);
        assert!(apply(&dir, &vec![0; LIMIT + 1]).is_err());
        std::os::unix::fs::symlink(&dir, dir.join("suite")).unwrap();
        assert!(collect(&dir).is_err());
        bundle.files.insert("suite/enabled.json".into(), json!({"adguard":true}));
        assert!(apply(&dir, &serde_json::to_vec(&bundle).unwrap()).is_err());
        fs::remove_dir_all(dir).unwrap();
    }
}
