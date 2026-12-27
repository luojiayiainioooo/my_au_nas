//! 以作用域和规范化文档路径为键，在设备之间同步阅读位置、锚点和书签。
//! 每个键只保留一份完整记录，按更新时间决定是否替换，不按阅读百分比取最大值。
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::fs::{self, File};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};

use crate::nas_ops::{is_path_always_protected, normalize_logical_rel_path};

/// 旧记录缺少锚点或书签时按空字符串读取。版本指纹随进度保存，不参与冲突判定。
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

// 所有同步文件共用一把进程内锁。写入方从加载整表到替换文件一直持锁，
// 避免两个请求基于同一份旧数据保存，导致其中一份修改丢失。
fn sync_lock() -> &'static Mutex<()> {
    static LOCK: OnceLock<Mutex<()>> = OnceLock::new();
    LOCK.get_or_init(|| Mutex::new(()))
}

pub fn default_sync_file() -> PathBuf {
    crate::paths::service_dir()
        .join("reading_progress.json")
}

fn now_epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

// 空作用域与显式的 default 共用记录。作用域只是分组键，不验证调用方身份。
fn record_key(scope_key: &str, norm_path: &str) -> String {
    let clean_scope = scope_key.trim();
    let scope = if clean_scope.is_empty() {
        "default"
    } else {
        clean_scope
    };
    format!("{scope}::{norm_path}")
}

// 文件缺失、读取失败和反序列化失败都按空表处理；后续成功写入会以这份表替换原文件。
fn load_store(file: &Path) -> ReadingStoreData {
    if let Ok(raw) = fs::read_to_string(file) {
        if let Ok(data) = serde_json::from_str::<ReadingStoreData>(&raw) {
            return data;
        }
    }
    ReadingStoreData::default()
}

// 先把整表写到同目录的临时文件，再重命名替换正式文件。写入和重命名错误会返回，
// 但这里忽略了同步到磁盘的错误，保存成功不等于已保证断电后可恢复。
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

/// 推送旧进度时请求仍可成功处理。客户端需查看 `accepted`，冲突时 `record` 返回服务端现有记录。
pub fn push_progress_in(file: &Path, mut rec: ReadingProgressRecord) -> Result<Value, String> {
    let norm = normalize_logical_rel_path(&rec.path).ok_or_else(|| "非法文档路径".to_string())?;
    if is_path_always_protected(&norm) {
        return Err("隐私目录或受保护文件不同步阅读进度".to_string());
    }
    rec.path = norm.clone();
    // 字符串限额按 Unicode 标量值计算。书签只作为文本截断到 8192 个字符，不解析或修复 JSON。
    rec.scope_key = rec.scope_key.trim().chars().take(64).collect();
    rec.kind = rec.kind.trim().to_uppercase().chars().take(16).collect();
    rec.device_id = rec.device_id.trim().chars().take(64).collect();
    rec.device_name = rec.device_name.trim().chars().take(64).collect();
    rec.anchor = rec.anchor.trim().chars().take(160).collect();
    rec.bookmarks_json = rec.bookmarks_json.trim().chars().take(8192).collect();
    rec.version_fingerprint = rec.version_fingerprint.trim().chars().take(128).collect();
    // 时间戳为零或领先服务器超过 10 分钟时改用服务器时间；较早的离线更新保留原时间参与比较。
    let server_now = now_epoch_ms();
    if rec.updated_at_ms == 0 || rec.updated_at_ms > server_now.saturating_add(600_000) {
        rec.updated_at_ms = server_now;
    }

    let _guard = sync_lock().lock().unwrap_or_else(|e| e.into_inner());
    let mut store = load_store(file);
    let key = record_key(&rec.scope_key, &norm);
    if let Some(existing) = store.records.get(&key) {
        // 只拒绝严格更早的记录；时间相同时，后取得锁的写入会覆盖整条记录，包括书签。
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
    // 全部作用域共用额度。先插入再淘汰，因此新接收的记录若时间最早，也可能立即被移除。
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

/// 受保护路径拒绝写入，读取时则与没有进度一样返回 `record: null`。
/// 查询只去除作用域首尾空白，不做写入时的 64 字符截断，调用方应使用保存后的作用域。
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
