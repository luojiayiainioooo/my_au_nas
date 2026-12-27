//! 维护回收站记录与保留策略。预览不是删除许可，执行前必须重读状态并重新排除隐私、暂存和待确认项。
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::BTreeMap;
#[cfg(test)]
use std::env;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};

pub(crate) static META_LOCK: Mutex<()> = Mutex::new(());

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct TrashRecord {
    pub trash_name: String,
    pub original_dir: String,
    pub original_name: String,
    pub deleted_at_ms: i64,
    pub op_id: String,
    pub device_name: String,
    pub status: String,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct TrashPolicy {
    pub auto_cleanup_enabled: bool,
    pub retention_days: u32,
}

impl Default for TrashPolicy {
    fn default() -> Self {
        Self {
            auto_cleanup_enabled: false,
            retention_days: 30,
        }
    }
}

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct TrashMetaStore {
    #[serde(default)]
    pub policy: TrashPolicy,
    #[serde(default)]
    pub records: BTreeMap<String, TrashRecord>,
}

#[derive(Clone, Debug)]
struct EligibleItem {
    trash_name: String,
    original_name: String,
    deleted_at_ms: i64,
    size: u64,
}

impl Serialize for EligibleItem {
    fn serialize<S>(&self, serializer: S) -> Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut state = serializer.serialize_struct("EligibleItem", 4)?;
        state.serialize_field("trash_name", &self.trash_name)?;
        state.serialize_field("original_name", &self.original_name)?;
        state.serialize_field("deleted_at_ms", &self.deleted_at_ms)?;
        state.serialize_field("size", &self.size)?;
        state.end()
    }
}

pub fn default_trash_meta_path() -> PathBuf {
    crate::paths::service_dir().join("trash_meta.json")
}

fn default_nas_root() -> PathBuf {
    crate::paths::nas_root().to_path_buf()
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_millis() as i64
}

fn validate_retention_days(retention_days: u32) -> Result<(), String> {
    match retention_days {
        7 | 30 | 90 => Ok(()),
        _ => Err(format!(
            "invalid retention_days: {} (allowed: 7, 30, 90)",
            retention_days
        )),
    }
}

fn compute_retention_ms(retention_days: u32) -> Result<i64, String> {
    (retention_days as i64)
        .checked_mul(86_400_000)
        .ok_or_else(|| "retention overflow".to_string())
}

pub(crate) fn validate_trash_name(trash_name: &str) -> Result<(), String> {
    if trash_name.is_empty() {
        return Err("trash_name must not be empty".to_string());
    }
    if trash_name.contains('/') || trash_name.contains('\\') {
        return Err("trash_name must not contain path separators".to_string());
    }
    if trash_name.contains("..") || trash_name == "." {
        return Err("trash_name must not contain path traversal components".to_string());
    }
    if trash_name.starts_with(".staging_") {
        return Err("trash_name must not be a staging entry".to_string());
    }
    Ok(())
}

fn load_store(meta_path: &Path) -> Result<TrashMetaStore, String> {
    match fs::read_to_string(meta_path) {
        Ok(content) => serde_json::from_str::<TrashMetaStore>(&content)
            .map_err(|_| "failed to parse trash metadata".to_string()),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(TrashMetaStore::default()),
        Err(_) => Err("failed to read trash metadata".to_string()),
    }
}

fn save_store(meta_path: &Path, store: &TrashMetaStore) -> Result<(), String> {
    if let Some(parent) = meta_path.parent() {
        fs::create_dir_all(parent)
            .map_err(|_| "failed to create trash metadata directory".to_string())?;
    }

    let content = serde_json::to_string_pretty(store)
        .map_err(|_| "failed to serialize trash metadata".to_string())?;

    let tmp_path = PathBuf::from(format!("{}.tmp", meta_path.display()));
    fs::write(&tmp_path, content)
        .map_err(|_| "failed to write temporary trash metadata".to_string())?;
    fs::rename(&tmp_path, meta_path)
        .map_err(|_| "failed to replace trash metadata atomically".to_string())?;
    Ok(())
}

fn path_size(path: &Path) -> u64 {
    let meta = match fs::symlink_metadata(path) {
        Ok(meta) => meta,
        Err(_) => return 0,
    };

    if meta.is_dir() && !meta.file_type().is_symlink() {
        let mut total = 0u64;
        if let Ok(entries) = fs::read_dir(path) {
            for entry in entries.flatten() {
                total = total.saturating_add(path_size(&entry.path()));
            }
        }
        total
    } else {
        meta.len()
    }
}

/// 隐私标记可能晚于删除操作。旧记录在列出、预览和真正清理时都要重新检查。
fn protected_record(dir: &str, name: &str) -> bool {
    name.contains(['/', '\\', '\0']) || matches!(name, "." | "..")
        || crate::nas_ops::is_path_always_protected(dir)
        || crate::nas_ops::is_path_always_protected(&format!("{}/{name}", dir.trim_end_matches('/')))
}

fn collect_eligible_items(
    nas_root: &Path,
    store: &TrashMetaStore,
    retention_ms: i64,
) -> Result<Vec<EligibleItem>, String> {
    let trash_dir = nas_root.join(".Trash");
    let read_dir = match fs::read_dir(&trash_dir) {
        Ok(rd) => rd,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(Vec::new()),
        Err(_) => return Err("failed to scan trash directory".to_string()),
    };

    let now = now_ms();
    let mut items = Vec::new();

    for entry in read_dir {
        let entry = match entry {
            Ok(entry) => entry,
            Err(_) => continue,
        };

        let trash_name = entry.file_name().to_string_lossy().to_string();

        if trash_name.starts_with(".staging_") {
            continue;
        }
        if trash_name.is_empty()
            || trash_name.contains('/')
            || trash_name.contains('\\')
            || trash_name.contains("..")
            || trash_name == "."
        {
            continue;
        }

        let record = match store.records.get(&trash_name) {
            Some(record) => record,
            None => continue,
        };

        if record.status == "pending" {
            continue;
        }

        if record.deleted_at_ms <= 0 {
            continue;
        }

        if now.saturating_sub(record.deleted_at_ms) < retention_ms {
            continue;
        }

        if protected_record(&record.original_dir, &record.original_name) {
            continue;
        }

        let path = entry.path();
        let size = path_size(&path);
        items.push(EligibleItem {
            trash_name,
            original_name: record.original_name.clone(),
            deleted_at_ms: record.deleted_at_ms,
            size,
        });
    }

    items.sort_by(|a, b| a.trash_name.cmp(&b.trash_name));
    Ok(items)
}

pub fn list_trash_meta() -> Result<Value, String> {
    list_trash_meta_in(&default_trash_meta_path())
}

pub fn list_trash_meta_in(meta_path: &Path) -> Result<Value, String> {
    let _guard = META_LOCK.lock().unwrap_or_else(|e| e.into_inner());

    let store = load_store(meta_path)?;
    let records: Vec<TrashRecord> = store
        .records
        .values()
        .filter(|rec| !protected_record(&rec.original_dir, &rec.original_name))
        .cloned()
        .collect();

    let policy = serde_json::to_value(&store.policy)
        .map_err(|_| "failed to serialize policy".to_string())?;
    let records = serde_json::to_value(&records)
        .map_err(|_| "failed to serialize records".to_string())?;

    Ok(json!({
        "ok": true,
        "policy": policy,
        "records": records
    }))
}

pub fn upsert_trash_record(
    trash_name: &str,
    original_dir: &str,
    original_name: &str,
    op_id: &str,
    device_name: &str,
    status: &str,
) -> Result<Value, String> {
    upsert_trash_record_in(
        &default_trash_meta_path(),
        trash_name,
        original_dir,
        original_name,
        op_id,
        device_name,
        status,
    )
}

pub fn upsert_trash_record_in(
    meta_path: &Path,
    trash_name: &str,
    original_dir: &str,
    original_name: &str,
    op_id: &str,
    device_name: &str,
    status: &str,
) -> Result<Value, String> {
    validate_trash_name(trash_name)?;

    // 【P0 安全边界】入口即拒绝：受保护 / 隐私目录下的文件不允许写入回收站元数据，
    // 否则元数据（含原始目录与文件名）会经 /api/nas/trash/meta 泄露隐私目录文件名。
    // 同时校验「原目录」与「原目录/原文件名」两种形态，Fail-Closed。
    let _guard = META_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    if protected_record(original_dir, original_name) {
        return Err("受保护或隐私目录的记录禁止写入回收站元数据".to_string());
    }

    let mut store = load_store(meta_path)?;
    let now = now_ms();

    let deleted_at_ms = store
        .records
        .get(trash_name)
        .map(|record| record.deleted_at_ms)
        .unwrap_or(now);

    let record = TrashRecord {
        trash_name: trash_name.to_string(),
        original_dir: original_dir.to_string(),
        original_name: original_name.to_string(),
        deleted_at_ms,
        op_id: op_id.to_string(),
        device_name: device_name.to_string(),
        status: status.to_string(),
    };

    store.records.insert(trash_name.to_string(), record);
    save_store(meta_path, &store)?;

    Ok(json!({
        "ok": true,
        "trash_name": trash_name,
        "record": store.records.get(trash_name)
    }))
}

pub fn mark_trash_removed(trash_name: &str) -> Result<Value, String> {
    mark_trash_removed_in(&default_trash_meta_path(), trash_name)
}

pub fn mark_trash_removed_in(meta_path: &Path, trash_name: &str) -> Result<Value, String> {
    validate_trash_name(trash_name)?;

    let _guard = META_LOCK.lock().unwrap_or_else(|e| e.into_inner());

    let mut store = load_store(meta_path)?;
    let removed = store.records.remove(trash_name).is_some();
    save_store(meta_path, &store)?;

    Ok(json!({
        "ok": true,
        "trash_name": trash_name,
        "removed": removed
    }))
}

pub fn set_cleanup_policy(enabled: bool, retention_days: u32) -> Result<Value, String> {
    set_cleanup_policy_in(&default_trash_meta_path(), enabled, retention_days)
}

pub fn set_cleanup_policy_in(
    meta_path: &Path,
    enabled: bool,
    retention_days: u32,
) -> Result<Value, String> {
    validate_retention_days(retention_days)?;

    let _guard = META_LOCK.lock().unwrap_or_else(|e| e.into_inner());

    let mut store = load_store(meta_path)?;
    store.policy = TrashPolicy {
        auto_cleanup_enabled: enabled,
        retention_days,
    };
    save_store(meta_path, &store)?;

    let policy = serde_json::to_value(&store.policy)
        .map_err(|_| "failed to serialize policy".to_string())?;

    Ok(json!({
        "ok": true,
        "policy": policy
    }))
}

pub fn preview_expired_cleanup(retention_days: u32) -> Result<Value, String> {
    preview_expired_cleanup_in(
        &default_trash_meta_path(),
        &default_nas_root(),
        retention_days,
    )
}

pub fn preview_expired_cleanup_in(
    meta_path: &Path,
    nas_root: &Path,
    retention_days: u32,
) -> Result<Value, String> {
    validate_retention_days(retention_days)?;
    let retention_ms = compute_retention_ms(retention_days)?;

    let _guard = META_LOCK.lock().unwrap_or_else(|e| e.into_inner());

    let store = load_store(meta_path)?;
    let items = collect_eligible_items(nas_root, &store, retention_ms)?;

    let eligible_count = items.len();
    let eligible_bytes: u64 = items.iter().map(|item| item.size).sum();

    let items_value = serde_json::to_value(&items)
        .map_err(|_| "failed to serialize eligible cleanup items".to_string())?;

    Ok(json!({
        "ok": true,
        "retention_days": retention_days,
        "eligible_count": eligible_count,
        "eligible_bytes": eligible_bytes,
        "items": items_value
    }))
}

pub fn execute_expired_cleanup(retention_days: u32) -> Result<Value, String> {
    execute_expired_cleanup_in(
        &default_trash_meta_path(),
        &default_nas_root(),
        retention_days,
    )
}

pub fn execute_expired_cleanup_in(
    meta_path: &Path,
    nas_root: &Path,
    retention_days: u32,
) -> Result<Value, String> {
    validate_retention_days(retention_days)?;
    let retention_ms = compute_retention_ms(retention_days)?;

    let _guard = META_LOCK.lock().unwrap_or_else(|e| e.into_inner());

    let mut store = load_store(meta_path)?;
    let items = collect_eligible_items(nas_root, &store, retention_ms)?;
    let trash_dir = nas_root.join(".Trash");

    let mut deleted_count = 0usize;
    let mut freed_bytes = 0u64;
    let mut failed: Vec<Value> = Vec::new();

    for item in &items {
        if validate_trash_name(&item.trash_name).is_err() {
            failed.push(json!({
                "trash_name": item.trash_name,
                "error": "invalid trash name"
            }));
            continue;
        }

        let path = trash_dir.join(&item.trash_name);

        let meta = match fs::symlink_metadata(&path) {
            Ok(meta) => meta,
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => {
                deleted_count += 1;
                freed_bytes = freed_bytes.saturating_add(item.size);
                store.records.remove(&item.trash_name);
                continue;
            }
            Err(_) => {
                failed.push(json!({
                    "trash_name": item.trash_name,
                    "error": "delete failed"
                }));
                continue;
            }
        };

        let result = if meta.file_type().is_symlink() {
            fs::remove_file(&path)
        } else if meta.is_dir() {
            fs::remove_dir_all(&path)
        } else {
            fs::remove_file(&path)
        };

        match result {
            Ok(()) => {
                deleted_count += 1;
                freed_bytes = freed_bytes.saturating_add(item.size);
                store.records.remove(&item.trash_name);
            }
            Err(_) => {
                failed.push(json!({
                    "trash_name": item.trash_name,
                    "error": "delete failed"
                }));
            }
        }
    }

    save_store(meta_path, &store)?;

    Ok(json!({
        "ok": true,
        "deleted_count": deleted_count,
        "freed_bytes": freed_bytes,
        "failed": failed
    }))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicU64, Ordering};

    static TMP_COUNTER: AtomicU64 = AtomicU64::new(0);

    fn test_root(label: &str) -> PathBuf {
        let id = TMP_COUNTER.fetch_add(1, Ordering::SeqCst);
        let path = env::temp_dir().join(format!(
            "hub_trash_meta_test_{}_{}_{}",
            label,
            std::process::id(),
            id
        ));
        let _ = fs::remove_dir_all(&path);
        fs::create_dir_all(&path).unwrap();
        path
    }

    fn test_record(
        trash_name: &str,
        original_name: &str,
        status: &str,
        deleted_at_ms: i64,
    ) -> TrashRecord {
        TrashRecord {
            trash_name: trash_name.to_string(),
            original_dir: "user_share/docs".to_string(),
            original_name: original_name.to_string(),
            deleted_at_ms,
            op_id: "test-op".to_string(),
            device_name: "test-device".to_string(),
            status: status.to_string(),
        }
    }

    fn write_store(meta_path: &Path, records: Vec<TrashRecord>) {
        let mut store = TrashMetaStore::default();
        for record in records {
            store.records.insert(record.trash_name.clone(), record);
        }
        save_store(meta_path, &store).unwrap();
    }

    #[test]
    fn upsert_list_and_idempotent_remove() {
        let root = test_root("basic");
        let meta_path = root.join("trash_meta.json");

        let value = upsert_trash_record_in(
            &meta_path,
            "file_a.txt",
            "user_share/docs",
            "file_a.txt",
            "op-1",
            "device-1",
            "active",
        )
        .unwrap();

        assert_eq!(value["ok"], json!(true));

        let listed = list_trash_meta_in(&meta_path).unwrap();
        assert_eq!(listed["ok"], json!(true));
        assert_eq!(listed["records"].as_array().unwrap().len(), 1);
        assert_eq!(listed["records"][0]["trash_name"], json!("file_a.txt"));
        assert_eq!(listed["policy"]["auto_cleanup_enabled"], json!(false));
        assert_eq!(listed["policy"]["retention_days"], json!(30));

        upsert_trash_record_in(
            &meta_path,
            "file_a.txt",
            "user_share/docs",
            "file_a.txt",
            "op-1",
            "device-1",
            "restored",
        )
        .unwrap();

        let listed = list_trash_meta_in(&meta_path).unwrap();
        assert_eq!(listed["records"].as_array().unwrap().len(), 1);
        assert_eq!(listed["records"][0]["status"], json!("restored"));

        let removed_first = mark_trash_removed_in(&meta_path, "file_a.txt").unwrap();
        assert_eq!(removed_first["ok"], json!(true));
        assert_eq!(removed_first["removed"], json!(true));

        let removed_again = mark_trash_removed_in(&meta_path, "file_a.txt").unwrap();
        assert_eq!(removed_again["ok"], json!(true));
        assert_eq!(removed_again["removed"], json!(false));

        let listed = list_trash_meta_in(&meta_path).unwrap();
        assert_eq!(listed["records"].as_array().unwrap().len(), 0);

        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn preview_and_execute_never_delete_protected_entries() {
        let root = test_root("expired");
        let meta_path = root.join("trash_meta.json");
        let nas_root = root.join("nas");
        let trash_dir = nas_root.join(".Trash");

        fs::create_dir_all(&trash_dir).unwrap();

        let expired_path = trash_dir.join("old.txt");
        let pending_path = trash_dir.join("pending.txt");
        let unknown_path = trash_dir.join("unknown.txt");
        let fresh_path = trash_dir.join("fresh.txt");
        let staging_path = trash_dir.join(".staging_secret.txt");

        fs::write(&expired_path, b"OLD!").unwrap();
        fs::write(&pending_path, b"PEND").unwrap();
        fs::write(&unknown_path, b"UNKN").unwrap();
        fs::write(&fresh_path, b"FRSH").unwrap();
        fs::write(&staging_path, b"STAG").unwrap();

        let now = now_ms();
        let old_deleted_at = now - 31i64 * 86_400_000i64;

        write_store(
            &meta_path,
            vec![
                test_record("old.txt", "old.txt", "active", old_deleted_at),
                test_record("pending.txt", "pending.txt", "pending", old_deleted_at),
                test_record("unknown.txt", "unknown.txt", "active", 0),
                test_record("fresh.txt", "fresh.txt", "active", now),
            ],
        );

        let preview = preview_expired_cleanup_in(&meta_path, &nas_root, 30).unwrap();
        assert_eq!(preview["ok"], json!(true));
        assert_eq!(preview["eligible_count"], json!(1));
        assert_eq!(preview["eligible_bytes"], json!(4));
        assert_eq!(preview["items"].as_array().unwrap().len(), 1);
        assert_eq!(preview["items"][0]["trash_name"], json!("old.txt"));
        assert_eq!(preview["items"][0]["original_name"], json!("old.txt"));
        assert_eq!(preview["items"][0]["deleted_at_ms"], json!(old_deleted_at));

        let execute = execute_expired_cleanup_in(&meta_path, &nas_root, 30).unwrap();
        assert_eq!(execute["ok"], json!(true));
        assert_eq!(execute["deleted_count"], json!(1));
        assert_eq!(execute["freed_bytes"], json!(4));
        assert_eq!(execute["failed"].as_array().unwrap().len(), 0);

        assert!(!expired_path.exists());
        assert!(pending_path.exists());
        assert!(unknown_path.exists());
        assert!(fresh_path.exists());
        assert!(staging_path.exists());

        let store = load_store(&meta_path).unwrap();
        assert!(!store.records.contains_key("old.txt"));
        assert!(store.records.contains_key("pending.txt"));
        assert!(store.records.contains_key("unknown.txt"));
        assert!(store.records.contains_key("fresh.txt"));

        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn rejects_unsafe_trash_names_and_invalid_retention() {
        let root = test_root("validation");
        let meta_path = root.join("trash_meta.json");
        let nas_root = root.join("nas");

        assert!(upsert_trash_record_in(
            &meta_path,
            "",
            "user_share/docs",
            "x",
            "op",
            "device",
            "active"
        )
        .is_err());

        assert!(upsert_trash_record_in(
            &meta_path,
            "a/b",
            "user_share/docs",
            "x",
            "op",
            "device",
            "active"
        )
        .is_err());

        assert!(upsert_trash_record_in(
            &meta_path,
            "a\\b",
            "user_share/docs",
            "x",
            "op",
            "device",
            "active"
        )
        .is_err());

        assert!(upsert_trash_record_in(
            &meta_path,
            "..",
            "user_share/docs",
            "x",
            "op",
            "device",
            "active"
        )
        .is_err());

        assert!(upsert_trash_record_in(
            &meta_path,
            ".staging_x",
            "user_share/docs",
            "x",
            "op",
            "device",
            "active"
        )
        .is_err());

        // 保留期为 0 的配置必须拒绝。
        assert!(set_cleanup_policy_in(&meta_path, true, 0).is_err());
        assert!(set_cleanup_policy_in(&meta_path, true, 1).is_err());
        assert!(set_cleanup_policy_in(&meta_path, true, 7).is_ok());
        assert!(set_cleanup_policy_in(&meta_path, false, 90).is_ok());

        // 预览和执行也必须独立校验保留期。
        assert!(preview_expired_cleanup_in(&meta_path, &nas_root, 0).is_err());
        assert!(preview_expired_cleanup_in(&meta_path, &nas_root, 1).is_err());
        assert!(execute_expired_cleanup_in(&meta_path, &nas_root, 0).is_err());
        assert!(execute_expired_cleanup_in(&meta_path, &nas_root, 1).is_err());

        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn protected_name_cannot_enter_metadata() {
        let root = test_root("protected_name");
        let path = root.join("trash_meta.json");
        for (dir, name) in [("/docs", "private.vault.zip"), ("/.TRASH", "x"), ("/", ".nas_trash")] {
            assert!(upsert_trash_record_in(&path, "old", dir, name, "op", "dev", "active").is_err());
        }
        assert!(!path.exists());
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn list_filters_protected_original_dir() {
        let root = test_root("protected_list");
        let meta_path = root.join("trash_meta.json");

        let mut protected_dir: Option<&str> = None;
        for candidate in ["/", "/etc", "/etc/passwd", "/root", "/boot", "/proc"] {
            if crate::nas_ops::is_path_always_protected(candidate) {
                protected_dir = Some(candidate);
                break;
            }
        }

        if let Some(p) = protected_dir {
            // 入口校验后，受保护目录的记录根本写不进去（P0 修复回归测试）
            assert!(upsert_trash_record_in(
                &meta_path, "prot.txt", p, "prot.txt", "op", "dev", "active",
            )
            .is_err());
            upsert_trash_record_in(
                &meta_path,
                "safe.txt",
                "user_share/docs",
                "safe.txt",
                "op",
                "dev",
                "active",
            )
            .unwrap();

            let listed = list_trash_meta_in(&meta_path).unwrap();
            let arr = listed["records"].as_array().unwrap();
            assert!(!arr.iter().any(|r| r["trash_name"] == json!("prot.txt")));
            if !crate::nas_ops::is_path_always_protected("user_share/docs") {
                assert!(arr.iter().any(|r| r["trash_name"] == json!("safe.txt")));
            }
        }

        let _ = fs::remove_dir_all(&root);
    }

    #[cfg(unix)]
    #[test]
    fn execute_handles_symlink_safely() {
        use std::os::unix::fs::symlink;

        let root = test_root("symlink");
        let meta_path = root.join("trash_meta.json");
        let nas_root = root.join("nas");
        let trash_dir = nas_root.join(".Trash");
        fs::create_dir_all(&trash_dir).unwrap();

        let outside_file = root.join("outside.txt");
        fs::write(&outside_file, b"DO_NOT_DELETE_TARGET").unwrap();

        let link_path = trash_dir.join("link.txt");
        symlink(&outside_file, &link_path).unwrap();

        let now = now_ms();
        let old_deleted_at = now - 31i64 * 86_400_000i64;

        write_store(
            &meta_path,
            vec![test_record("link.txt", "link.txt", "active", old_deleted_at)],
        );

        let preview = preview_expired_cleanup_in(&meta_path, &nas_root, 30).unwrap();
        assert_eq!(preview["eligible_count"], json!(1));

        let execute = execute_expired_cleanup_in(&meta_path, &nas_root, 30).unwrap();
        assert_eq!(execute["ok"], json!(true));
        assert_eq!(execute["deleted_count"], json!(1));
        assert!(!link_path.exists());
        assert!(outside_file.exists());

        let store = load_store(&meta_path).unwrap();
        assert!(!store.records.contains_key("link.txt"));

        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn retention_overflow_guarded() {
        let root = test_root("overflow");
        let meta_path = root.join("trash_meta.json");
        let nas_root = root.join("nas");

        // 接口先检查天数白名单，乘法溢出保护需要直接调用计算函数验证。
        assert!(validate_retention_days(u32::MAX).is_err());
        assert!(validate_retention_days(0).is_err());

        assert!(preview_expired_cleanup_in(&meta_path, &nas_root, u32::MAX).is_err());
        assert!(execute_expired_cleanup_in(&meta_path, &nas_root, u32::MAX).is_err());

        let _ = fs::remove_dir_all(&root);
    }
}
