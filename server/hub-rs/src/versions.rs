//! 按 NAS 文件路径保存历史快照，支持列出、定位、删除版本和恢复为同目录副本。
//! 每个路径对应一个目录，`meta.json` 按新到旧记录版本，`.blob` 保存各版文件内容。
use chrono::Local;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};

use crate::nas_ops::{is_path_always_protected, resolve_nas_path, to_nas_rel};

pub const MAX_VERSIONS_PER_FILE: usize = 10;
/// 总占用超过 512 MiB 时提示清理，这是告警线，不是拒绝新快照的上限。
pub const MAX_TOTAL_VERSION_BYTES: u64 = 512 * 1024 * 1024; // 512 MB

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct VersionEntry {
    pub version_id: String,
    pub original_name: String,
    pub rel_path: String,
    pub size: u64,
    pub sha256: String,
    pub created_at_ms: u64,
    pub device_name: String,
    pub note: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
struct PathVersionManifest {
    rel_path: String,
    entries: Vec<VersionEntry>,
}

// 不同路径共享同一把进程内锁，让容量检查、版本增删和清单读写顺序执行。
// 它不是文件锁，不能阻止其他进程或未使用该锁的写入方修改源文件。
fn version_lock() -> &'static Mutex<()> {
    static LOCK: OnceLock<Mutex<()>> = OnceLock::new();
    LOCK.get_or_init(|| Mutex::new(()))
}

pub fn default_versions_root() -> PathBuf {
    crate::paths::service_dir().join("versions")
}

fn now_epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

// 目录名取规范化路径摘要的前 12 字节。同一路径的不同内容归在一起，改名后按新路径查找。
fn path_bucket_hash(norm_rel: &str) -> String {
    let digest = Sha256::digest(norm_rel.as_bytes());
    hex::encode(&digest[..12])
}

// 外部传入的版本 ID 会拼入文件名，只接受有限长度的 ASCII 字母、数字、下划线和连字符。
fn is_valid_version_id(id: &str) -> bool {
    !id.is_empty()
        && id.len() <= 64
        && id
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '-')
}

fn sha256_file(path: &Path) -> Result<(String, u64), String> {
    let mut f = File::open(path).map_err(|e| format!("读取原文件失败: {e}"))?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 64 * 1024];
    let mut total = 0u64;
    loop {
        let n = f.read(&mut buf).map_err(|e| format!("读取原文件失败: {e}"))?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
        total += n as u64;
    }
    Ok((hex::encode(hasher.finalize()), total))
}

// 临时文件替换只针对这一份清单，不能把实体文件的增删和清单更新合成一次事务。
fn atomic_write_json<T: Serialize>(path: &Path, value: &T) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("创建目录失败: {e}"))?;
    }
    let tmp = path.with_extension("json.tmp");
    let raw = serde_json::to_string_pretty(value).map_err(|e| e.to_string())?;
    {
        let mut f = File::create(&tmp).map_err(|e| format!("写入临时元数据失败: {e}"))?;
        f.write_all(raw.as_bytes())
            .map_err(|e| format!("写入临时元数据失败: {e}"))?;
        let _ = f.sync_all();
    }
    fs::rename(&tmp, path).map_err(|e| format!("更新元数据失败: {e}"))
}

// 清单缺失、不可读或格式错误时视为空历史，不从现存的实体文件反推版本。
fn load_manifest(bucket_dir: &Path, norm_rel: &str) -> PathVersionManifest {
    let meta_path = bucket_dir.join("meta.json");
    if let Ok(raw) = fs::read_to_string(&meta_path) {
        if let Ok(m) = serde_json::from_str::<PathVersionManifest>(&raw) {
            return m;
        }
    }
    PathVersionManifest {
        rel_path: norm_rel.to_string(),
        entries: Vec::new(),
    }
}

/// 直接统计各目录下能读取大小的 `.blob`，包括清单未引用的文件，不计临时文件和元数据。
/// 本函数自身不加锁；需要与版本增删互斥时，由调用方持有版本锁。
pub fn total_versions_bytes_in(store_root: &Path) -> u64 {
    let mut total = 0u64;
    if let Ok(dirs) = fs::read_dir(store_root) {
        for d in dirs.flatten() {
            if let Ok(files) = fs::read_dir(d.path()) {
                for f in files.flatten() {
                    if f.path().extension().and_then(|s| s.to_str()) == Some("blob") {
                        if let Ok(meta) = f.metadata() {
                            total = total.saturating_add(meta.len());
                        }
                    }
                }
            }
        }
    }
    total
}

fn split_stem_ext(name: &str) -> (String, String) {
    if let Some(idx) = name.rfind('.') {
        if idx > 0 {
            return (name[..idx].to_string(), name[idx..].to_string());
        }
    }
    (name.to_string(), String::new())
}

/// 为已校验的源文件创建快照。调用方需确保规范化路径与源文件对应，
/// 并在计算摘要到复制结束期间保持源内容稳定，因为两步分别读取源文件。
pub fn create_snapshot_in(
    store_root: &Path,
    src_abs: &Path,
    norm_rel: &str,
    device_name: &str,
    note: &str,
) -> Result<Value, String> {
    if !src_abs.is_file() {
        return Err("目标不是有效文件，无法创建历史版本".to_string());
    }
    // 单文件 200 MiB 的预检查在去重前执行，依据的是此刻的文件元数据。
    let meta_size = fs::metadata(src_abs).map(|m| m.len()).unwrap_or(0);
    if meta_size > 200 * 1024 * 1024 {
        return Err("单文件超过 200MB 历史版本上限，请另存副本".to_string());
    }
    let _guard = version_lock().lock().unwrap_or_else(|e| e.into_inner());
    let bucket_dir = store_root.join(path_bucket_hash(norm_rel));
    fs::create_dir_all(&bucket_dir).map_err(|e| format!("创建版本目录失败: {e}"))?;

    let (sha, size) = sha256_file(src_abs)?;
    let now_ms = now_epoch_ms();
    let mut manifest = load_manifest(&bucket_dir, norm_rel);

    // 若最新版本内容摘要完全一致，优先复用最新记录（即使总库已达上限也不误拒）
    if let Some(latest) = manifest.entries.first() {
        let latest_blob = bucket_dir.join(format!("{}.blob", latest.version_id));
        if latest.sha256 == sha && latest.size == size && latest_blob.is_file() {
            let total_bytes = total_versions_bytes_in(store_root);
            return Ok(json!({
                "ok": true,
                "deduped": true,
                "entry": latest,
                "total_version_bytes": total_bytes,
                "over_budget_warning": total_bytes > MAX_TOTAL_VERSION_BYTES
            }));
        }
    }

    // 只有需要新增实体时才检查 2 GiB 硬上限。先计入新版本，不预扣稍后可能淘汰的旧版。
    let cur_total = total_versions_bytes_in(store_root);
    if cur_total.saturating_add(size) > 2 * 1024 * 1024 * 1024 {
        return Err("历史版本库总容量已达 2GB 硬上限，请先清理旧版".to_string());
    }

    // 进程内序号用于区分同一毫秒创建的版本；清单的读写顺序由版本锁保证。
    static VERSION_SEQ: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);
    let seq = VERSION_SEQ.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    let version_id = format!("v_{now_ms}_{seq}");
    let blob_path = bucket_dir.join(format!("{version_id}.blob"));
    let tmp_blob = bucket_dir.join(format!("{version_id}.blob.tmp"));

    if let Err(e) = fs::copy(src_abs, &tmp_blob) {
        let _ = fs::remove_file(&tmp_blob);
        return Err(format!("备份旧版本文件失败: {e}"));
    }
    if let Err(e) = fs::rename(&tmp_blob, &blob_path) {
        let _ = fs::remove_file(&tmp_blob);
        return Err(format!("落盘旧版本文件失败: {e}"));
    }

    let orig_name = src_abs
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("file")
        .to_string();
    let entry = VersionEntry {
        version_id: version_id.clone(),
        original_name: orig_name,
        rel_path: norm_rel.to_string(),
        size,
        sha256: sha,
        created_at_ms: now_ms,
        device_name: device_name.trim().chars().take(48).collect(),
        note: note.trim().chars().take(120).collect(),
    };
    manifest.rel_path = norm_rel.to_string();
    manifest.entries.insert(0, entry.clone());

    // 单文件最多保留最近 MAX_VERSIONS_PER_FILE 版
    while manifest.entries.len() > MAX_VERSIONS_PER_FILE {
        if let Some(old) = manifest.entries.pop() {
            let _ = fs::remove_file(bucket_dir.join(format!("{}.blob", old.version_id)));
        }
    }

    atomic_write_json(&bucket_dir.join("meta.json"), &manifest)?;
    let total_bytes = total_versions_bytes_in(store_root);
    Ok(json!({
        "ok": true,
        "deduped": false,
        "entry": entry,
        "total_version_bytes": total_bytes,
        "over_budget_warning": total_bytes > MAX_TOTAL_VERSION_BYTES
    }))
}

pub fn list_versions_in(store_root: &Path, norm_rel: &str) -> Value {
    let _guard = version_lock().lock().unwrap_or_else(|e| e.into_inner());
    let bucket_dir = store_root.join(path_bucket_hash(norm_rel));
    let mut manifest = load_manifest(&bucket_dir, norm_rel);
    // 只从本次返回结果中过滤实体缺失的记录，不在查询时改写磁盘清单。
    manifest
        .entries
        .retain(|e| bucket_dir.join(format!("{}.blob", e.version_id)).is_file());
    let total_bytes = total_versions_bytes_in(store_root);
    json!({
        "ok": true,
        "rel_path": norm_rel,
        "versions": manifest.entries,
        "max_per_file": MAX_VERSIONS_PER_FILE,
        "total_version_bytes": total_bytes,
        "budget_bytes": MAX_TOTAL_VERSION_BYTES,
        "over_budget_warning": total_bytes > MAX_TOTAL_VERSION_BYTES
    })
}

/// 同时核对版本是否属于该路径的清单、实体是否存在。返回的是路径而非已打开的文件，
/// 函数返回后锁已释放，调用方仍需处理打开时文件已被删除的情况。
pub fn resolve_version_blob_in(
    store_root: &Path,
    norm_rel: &str,
    version_id: &str,
) -> Result<(PathBuf, VersionEntry), String> {
    if !is_valid_version_id(version_id) {
        return Err("非法的版本标识".to_string());
    }
    let _guard = version_lock().lock().unwrap_or_else(|e| e.into_inner());
    let bucket_dir = store_root.join(path_bucket_hash(norm_rel));
    let manifest = load_manifest(&bucket_dir, norm_rel);
    let entry = manifest
        .entries
        .into_iter()
        .find(|e| e.version_id == version_id)
        .ok_or_else(|| "历史版本记录不存在".to_string())?;
    let blob = bucket_dir.join(format!("{version_id}.blob"));
    if !blob.is_file() {
        return Err("历史版本实体文件缺失".to_string());
    }
    Ok((blob, entry))
}

/// 从指定版本另存副本，保留当前文件。调用方须传入已通过路径检查的 `norm_rel`。
pub fn restore_as_copy_in(
    store_root: &Path,
    nas_root: &Path,
    norm_rel: &str,
    version_id: &str,
) -> Result<Value, String> {
    if !is_valid_version_id(version_id) {
        return Err("非法的版本标识".to_string());
    }
    let _guard = version_lock().lock().unwrap_or_else(|e| e.into_inner());
    let bucket_dir = store_root.join(path_bucket_hash(norm_rel));
    let manifest = load_manifest(&bucket_dir, norm_rel);
    let entry = manifest
        .entries
        .into_iter()
        .find(|e| e.version_id == version_id)
        .ok_or_else(|| "历史版本记录不存在".to_string())?;
    let blob_path = bucket_dir.join(format!("{version_id}.blob"));
    if !blob_path.is_file() {
        return Err("历史版本实体文件缺失".to_string());
    }
    let rel_trimmed = norm_rel.trim_start_matches('/');
    let target_parent = nas_root
        .join(rel_trimmed)
        .parent()
        .map(Path::to_path_buf)
        .unwrap_or_else(|| nas_root.to_path_buf());
    fs::create_dir_all(&target_parent).map_err(|e| format!("创建目标目录失败: {e}"))?;

    // 目标目录由规范化路径决定。生成副本名时替换原名中的路径分隔符、空字符和连续双点。
    let safe_orig: String = entry
        .original_name
        .chars()
        .map(|c| if c == '/' || c == '\\' || c == '\0' { '_' } else { c })
        .collect();
    let safe_orig = safe_orig.replace("..", "_");
    let (stem, ext) = split_stem_ext(if safe_orig.is_empty() { "file" } else { &safe_orig });
    let ts = Local::now().format("%Y%m%d_%H%M%S").to_string();
    let mut candidate_name = format!("{stem}_历史版本_{ts}{ext}");
    let mut candidate_path = target_parent.join(&candidate_name);
    let mut idx = 2u32;
    // 同秒重名时从 _2 开始避让。存在性检查与后续重命名并非跨进程的排他创建。
    while candidate_path.exists() {
        candidate_name = format!("{stem}_历史版本_{ts}_{idx}{ext}");
        candidate_path = target_parent.join(&candidate_name);
        idx += 1;
    }

    let tmp_restore = target_parent.join(format!(".{candidate_name}.restore.tmp"));
    if let Err(e) = fs::copy(&blob_path, &tmp_restore) {
        let _ = fs::remove_file(&tmp_restore);
        return Err(format!("恢复副本失败: {e}"));
    }
    if let Err(e) = fs::rename(&tmp_restore, &candidate_path) {
        let _ = fs::remove_file(&tmp_restore);
        return Err(format!("落盘恢复副本失败: {e}"));
    }
    let parent_rel = norm_rel
        .rsplit_once('/')
        .map(|(p, _)| if p.is_empty() { "/" } else { p })
        .unwrap_or("/");
    let restored_rel = if parent_rel == "/" {
        format!("/{candidate_name}")
    } else {
        format!("{parent_rel}/{candidate_name}")
    };

    Ok(json!({
        "ok": true,
        "restored_name": candidate_name,
        "restored_path": restored_rel,
        "source_version_id": version_id
    }))
}

pub fn delete_version_in(
    store_root: &Path,
    norm_rel: &str,
    version_id: &str,
) -> Result<Value, String> {
    if !is_valid_version_id(version_id) {
        return Err("非法的版本标识".to_string());
    }
    let _guard = version_lock().lock().unwrap_or_else(|e| e.into_inner());
    let bucket_dir = store_root.join(path_bucket_hash(norm_rel));
    let mut manifest = load_manifest(&bucket_dir, norm_rel);
    let before = manifest.entries.len();
    manifest.entries.retain(|e| e.version_id != version_id);
    if manifest.entries.len() == before {
        return Err("未找到指定历史版本".to_string());
    }
    // 实体删除失败时仍会更新清单；残留的实体不再列出，但仍计入版本库占用。
    let _ = fs::remove_file(bucket_dir.join(format!("{version_id}.blob")));
    atomic_write_json(&bucket_dir.join("meta.json"), &manifest)?;
    let total_bytes = total_versions_bytes_in(store_root);
    Ok(json!({
        "ok": true,
        "deleted": version_id,
        "remaining": manifest.entries.len(),
        "total_version_bytes": total_bytes
    }))
}

// 以下路径入口在解析前后都检查受保护目录，避免只检查用户提交的路径写法。
// 接收规范化路径的底层函数不重复做这两次检查。
pub fn create_snapshot(rel_path: &str, device_name: &str, note: &str) -> Result<Value, String> {
    if is_path_always_protected(rel_path) {
        return Err("隐私目录、回收站或保险箱文件不参与历史版本留存".to_string());
    }
    let abs = resolve_nas_path(rel_path)?;
    let norm_rel = to_nas_rel(&abs);
    if is_path_always_protected(&norm_rel) {
        return Err("隐私目录、回收站或保险箱文件不参与历史版本留存".to_string());
    }
    create_snapshot_in(&default_versions_root(), &abs, &norm_rel, device_name, note)
}

pub fn list_versions(rel_path: &str) -> Result<Value, String> {
    if is_path_always_protected(rel_path) {
        return Err("受保护路径无历史版本".to_string());
    }
    let abs = resolve_nas_path(rel_path)?;
    let norm_rel = to_nas_rel(&abs);
    if is_path_always_protected(&norm_rel) {
        return Err("受保护路径无历史版本".to_string());
    }
    Ok(list_versions_in(&default_versions_root(), &norm_rel))
}

pub fn resolve_version_blob(rel_path: &str, version_id: &str) -> Result<(PathBuf, VersionEntry), String> {
    if is_path_always_protected(rel_path) {
        return Err("受保护路径无历史版本".to_string());
    }
    let abs = resolve_nas_path(rel_path)?;
    let norm_rel = to_nas_rel(&abs);
    if is_path_always_protected(&norm_rel) {
        return Err("受保护路径无历史版本".to_string());
    }
    resolve_version_blob_in(&default_versions_root(), &norm_rel, version_id)
}

pub fn restore_as_copy(rel_path: &str, version_id: &str) -> Result<Value, String> {
    if is_path_always_protected(rel_path) {
        return Err("受保护路径不允许历史版本恢复".to_string());
    }
    let abs = resolve_nas_path(rel_path)?;
    let norm_rel = to_nas_rel(&abs);
    if is_path_always_protected(&norm_rel) {
        return Err("受保护路径不允许历史版本恢复".to_string());
    }
    let root = fs::canonicalize(crate::paths::nas_root()).unwrap_or_else(|_| crate::paths::nas_root().to_path_buf());
    restore_as_copy_in(&default_versions_root(), &root, &norm_rel, version_id)
}

pub fn delete_version(rel_path: &str, version_id: &str) -> Result<Value, String> {
    if is_path_always_protected(rel_path) {
        return Err("受保护路径无历史版本".to_string());
    }
    let abs = resolve_nas_path(rel_path)?;
    let norm_rel = to_nas_rel(&abs);
    if is_path_always_protected(&norm_rel) {
        return Err("受保护路径无历史版本".to_string());
    }
    delete_version_in(&default_versions_root(), &norm_rel, version_id)
}

/// C03/S7: 按文件统计历史版本占用汇总与总预算（读取真实 meta.json、加锁并过滤受保护路径）。
/// 这里仅汇总可见清单中能读取大小的实体，因此合计可能与直接扫描目录的容量统计不同。
pub fn get_usage_summary_in(store_root: &Path) -> Value {
    let _g = version_lock().lock().unwrap_or_else(|e| e.into_inner());
    let mut files = Vec::new();
    let mut total_bytes: u64 = 0;
    let mut total_versions: usize = 0;
    if let Ok(rd) = fs::read_dir(store_root) {
        for ent in rd.flatten() {
            let p = ent.path();
            if !p.is_dir() {
                continue;
            }
            let meta_path = p.join("meta.json");
            let raw = match fs::read_to_string(&meta_path) {
                Ok(s) => s,
                Err(_) => continue,
            };
            let m: PathVersionManifest = match serde_json::from_str(&raw) {
                Ok(v) => v,
                Err(_) => continue,
            };
            if is_path_always_protected(&m.rel_path) {
                continue;
            }
            let mut fbytes = 0u64;
            let mut count = 0usize;
            for e in &m.entries {
                if let Ok(meta) = fs::metadata(p.join(format!("{}.blob", e.version_id))) {
                    fbytes = fbytes.saturating_add(meta.len());
                    count += 1;
                }
            }
            if count > 0 {
                total_bytes = total_bytes.saturating_add(fbytes);
                total_versions += count;
                files.push(json!({
                    "rel_path": m.rel_path,
                    "version_count": count,
                    "bytes": fbytes
                }));
            }
        }
    }
    files.sort_by(|a, b| {
        b["bytes"].as_u64().unwrap_or(0).cmp(&a["bytes"].as_u64().unwrap_or(0))
    });
    json!({
        "ok": true,
        "total_bytes": total_bytes,
        "total_versions": total_versions,
        "budget_bytes": MAX_TOTAL_VERSION_BYTES,
        "over_budget_warning": total_bytes > MAX_TOTAL_VERSION_BYTES,
        "files": files
    })
}

pub fn get_usage_summary() -> Value {
    get_usage_summary_in(&default_versions_root())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_v1_v2_v3_snapshot_and_restore_copy_preserves_current() {
        let base = std::env::temp_dir().join(format!("hub_ver_test_{}", now_epoch_ms()));
        let nas = base.join("nas");
        let store = base.join("versions");
        fs::create_dir_all(nas.join("math")).unwrap();
        let doc = nas.join("math/note.md");

        fs::write(&doc, b"content V1").unwrap();
        let r1 = create_snapshot_in(&store, &doc, "/math/note.md", "K80U", "before v2").unwrap();
        let v1_id = r1["entry"]["version_id"].as_str().unwrap().to_string();

        fs::write(&doc, b"content V2").unwrap();
        let _r2 = create_snapshot_in(&store, &doc, "/math/note.md", "Pad", "before v3").unwrap();

        fs::write(&doc, b"content V3 current").unwrap();

        let listed = list_versions_in(&store, "/math/note.md");
        assert_eq!(listed["versions"].as_array().unwrap().len(), 2);

        let restored = restore_as_copy_in(&store, &nas, "/math/note.md", &v1_id).unwrap();
        let restored_name = restored["restored_name"].as_str().unwrap();
        assert_eq!(fs::read_to_string(&doc).unwrap(), "content V3 current");
        assert_eq!(
            fs::read_to_string(nas.join("math").join(restored_name)).unwrap(),
            "content V1"
        );

        let del = delete_version_in(&store, "/math/note.md", &v1_id).unwrap();
        assert_eq!(del["remaining"].as_u64().unwrap(), 1);

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn test_max_ten_versions_retention() {
        let base = std::env::temp_dir().join(format!("hub_ver_cap_{}", now_epoch_ms()));
        let nas = base.join("nas");
        let store = base.join("versions");
        fs::create_dir_all(&nas).unwrap();
        let doc = nas.join("big.txt");

        for i in 0..13 {
            fs::write(&doc, format!("ver-{i}")).unwrap();
            create_snapshot_in(&store, &doc, "/big.txt", "Pad", "").unwrap();
            std::thread::sleep(std::time::Duration::from_millis(2));
        }
        let listed = list_versions_in(&store, "/big.txt");
        assert_eq!(listed["versions"].as_array().unwrap().len(), MAX_VERSIONS_PER_FILE);
        let _ = fs::remove_dir_all(&base);
    }
}
