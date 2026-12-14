use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::fs::{self, File};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};

use crate::nas_ops::{is_path_always_protected, normalize_logical_rel_path};
use crate::suite::HOME_DIR;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ReadingProgressRecord {
    pub scope_key: String,
    pub path: String,
    pub kind: String,
    pub position: i64,
    pub total: i64,
    pub ratio: f64,
    #[serde(default)]
    pub anchor: String,
    #[serde(default)]
    pub bookmarks_json: String,
    pub version_fingerprint: String,
    pub device_id: String,
    pub device_name: String,
    pub updated_at_ms: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
struct ReadingStoreData {
    records: HashMap<String, ReadingProgressRecord>,
}

fn sync_lock() -> &'static Mutex<()> {
    static LOCK: OnceLock<Mutex<()>> = OnceLock::new();
    LOCK.get_or_init(|| Mutex::new(()))
}

pub fn default_sync_file() -> PathBuf {
    PathBuf::from(HOME_DIR)
        .join("nas-service")
        .join("reading_progress.json")
}

fn now_epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

fn record_key(scope_key: &str, norm_path: &str) -> String {
    let clean_scope = scope_key.trim();
    let scope = if clean_scope.is_empty() {
        "default"
    } else {
        clean_scope
    };
    format!("{scope}::{norm_path}")
}

fn load_store(file: &Path) -> ReadingStoreData {
    if let Ok(raw) = fs::read_to_string(file) {
        if let Ok(data) = serde_json::from_str::<ReadingStoreData>(&raw) {
            return data;
        }
    }
    ReadingStoreData::default()
}

fn save_store(file: &Path, data: &ReadingStoreData) -> Result<(), String> {
    if let Some(parent) = file.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("创建同步目录失败: {e}"))?;
    }
    let tmp = file.with_extension("json.tmp");
    let text = serde_json::to_string_pretty(data).map_err(|e| e.to_string())?;
    {
        let mut f = File::create(&tmp).map_err(|e| format!("写入进度失败: {e}"))?;
        f.write_all(text.as_bytes())
            .map_err(|e| format!("写入进度失败: {e}"))?;
        let _ = f.sync_all();
    }
    fs::rename(&tmp, file).map_err(|e| format!("保存进度失败: {e}"))
}

pub fn push_progress_in(file: &Path, mut rec: ReadingProgressRecord) -> Result<Value, String> {
    let norm = normalize_logical_rel_path(&rec.path).ok_or_else(|| "非法文档路径".to_string())?;
    if is_path_always_protected(&norm) {
        return Err("隐私目录或受保护文件不同步阅读进度".to_string());
    }
    rec.path = norm.clone();
    rec.scope_key = rec.scope_key.trim().chars().take(64).collect();
    rec.kind = rec.kind.trim().to_uppercase().chars().take(16).collect();
    rec.device_id = rec.device_id.trim().chars().take(64).collect();
    rec.device_name = rec.device_name.trim().chars().take(64).collect();
    rec.anchor = rec.anchor.trim().chars().take(160).collect();
    rec.bookmarks_json = rec.bookmarks_json.trim().chars().take(8192).collect();
    rec.version_fingerprint = rec.version_fingerprint.trim().chars().take(128).collect();
    let server_now = now_epoch_ms();
    if rec.updated_at_ms == 0 || rec.updated_at_ms > server_now.saturating_add(600_000) {
        rec.updated_at_ms = server_now;
    }

    let _guard = sync_lock().lock().unwrap_or_else(|e| e.into_inner());
    let mut store = load_store(file);
    let key = record_key(&rec.scope_key, &norm);
    if let Some(existing) = store.records.get(&key) {
        if rec.updated_at_ms < existing.updated_at_ms {
            return Ok(json!({
                "ok": true,
                "accepted": false,
                "conflict": true,
                "reason": "stale_timestamp",
                "record": existing
            }));
        }
    }
    store.records.insert(key, rec.clone());
    // 防止无限增长，超过 2000 条时淘汰最老记录
    if store.records.len() > 2000 {
        let mut pairs: Vec<(String, u64)> = store
            .records
            .iter()
            .map(|(k, v)| (k.clone(), v.updated_at_ms))
            .collect();
        pairs.sort_by_key(|(_, ts)| *ts);
        let drop_n = store.records.len() - 2000;
        for (k, _) in pairs.into_iter().take(drop_n) {
            store.records.remove(&k);
        }
    }
    save_store(file, &store)?;
    Ok(json!({
        "ok": true,
        "accepted": true,
        "record": rec
    }))
}

pub fn get_progress_in(file: &Path, scope_key: &str, raw_path: &str) -> Result<Value, String> {
    let norm = normalize_logical_rel_path(raw_path).ok_or_else(|| "非法文档路径".to_string())?;
    if is_path_always_protected(&norm) {
        return Ok(json!({ "ok": true, "record": Value::Null }));
    }
    let _guard = sync_lock().lock().unwrap_or_else(|e| e.into_inner());
    let store = load_store(file);
    let key = record_key(scope_key, &norm);
    let rec = store.records.get(&key).cloned();
    Ok(json!({
        "ok": true,
        "record": rec
    }))
}

pub fn push_progress(rec: ReadingProgressRecord) -> Result<Value, String> {
    push_progress_in(&default_sync_file(), rec)
}

pub fn get_progress(scope_key: &str, raw_path: &str) -> Result<Value, String> {
    get_progress_in(&default_sync_file(), scope_key, raw_path)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_cross_device_sync_and_stale_rejection() {
        let file = std::env::temp_dir().join(format!("hub_sync_test_{}.json", now_epoch_ms()));
        let pad_rec = ReadingProgressRecord {
            scope_key: "acc1".into(),
            path: "/math/calc.pdf".into(),
            kind: "PDF".into(),
            position: 42,
            total: 300,
            ratio: 0.14,
            anchor: String::new(),
            bookmarks_json: String::new(),
            version_fingerprint: "1024:2026-12-14".into(),
            device_id: "pad-1".into(),
            device_name: "Xiaomi Pad 7S Pro".into(),
            updated_at_ms: 2000,
        };
        let r1 = push_progress_in(&file, pad_rec).unwrap();
        assert_eq!(r1["accepted"], true);

        // 旧时间戳不能覆盖新进度
        let stale_phone = ReadingProgressRecord {
            scope_key: "acc1".into(),
            path: "/math/calc.pdf".into(),
            kind: "PDF".into(),
            position: 5,
            total: 300,
            ratio: 0.01,
            anchor: String::new(),
            bookmarks_json: String::new(),
            version_fingerprint: "1024:2026-12-14".into(),
            device_id: "phone-1".into(),
            device_name: "REDMI K80 Ultra".into(),
            updated_at_ms: 1500,
        };
        let r2 = push_progress_in(&file, stale_phone).unwrap();
        assert_eq!(r2["accepted"], false);
        assert_eq!(r2["record"]["position"], 42);

        let fetched = get_progress_in(&file, "acc1", "/math/calc.pdf").unwrap();
        assert_eq!(fetched["record"]["device_name"], "Xiaomi Pad 7S Pro");

        // 回收站路径拒收
        let trash_rec = ReadingProgressRecord {
            scope_key: "acc1".into(),
            path: "/.Trash/secret.pdf".into(),
            kind: "PDF".into(),
            position: 1,
            total: 10,
            ratio: 0.1,
            anchor: String::new(),
            bookmarks_json: String::new(),
            version_fingerprint: "1:1".into(),
            device_id: "pad-1".into(),
            device_name: "Pad".into(),
            updated_at_ms: 3000,
        };
        assert!(push_progress_in(&file, trash_rec).is_err());

        let _ = fs::remove_file(&file);
    }
}
