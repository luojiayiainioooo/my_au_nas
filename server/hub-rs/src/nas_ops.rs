//! NAS 操作的统一入口。保留旧调用路径，在此集中处理文件系统路径和目录统计。
//! 逻辑路径只能用于鉴权；访问磁盘前还要检查真实路径，防止链接指向根目录之外。
mod archive;
mod media;
mod offline;
mod privacy;

pub use archive::*;
pub use media::*;
pub use offline::*;
pub use privacy::*;

use chrono::{DateTime, Local, Utc};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::fs;
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::SystemTime;
use walkdir::WalkDir;

/// 全进程共享的临时文件和任务编号。仅要求唯一，不用它同步其他内存。
pub(crate) fn next_sequence() -> u64 {
    static NEXT: AtomicU64 = AtomicU64::new(1);
    NEXT.fetch_add(1, Ordering::Relaxed)
}

fn ffmpeg_bin() -> Option<PathBuf> {
    let p = crate::paths::bin_dir().join("ffmpeg");
    if p.is_file() { Some(p) } else { None }
}

pub fn resolve_nas_path(rel_path: &str) -> Result<PathBuf, String> {
    let root = fs::canonicalize(crate::paths::nas_root()).unwrap_or_else(|_| crate::paths::nas_root().to_path_buf());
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
            match fs::symlink_metadata(&probe) {
                Ok(meta) if meta.file_type().is_symlink() => {
                    return Err("安全拦截：禁止访问符号链接".into());
                }
                Ok(_) => {
                    let canon = fs::canonicalize(&probe).map_err(|e| e.to_string())?;
                    if !canon.starts_with(&root) {
                        return Err("非法路径：符号链接越出 NAS 目录范围".into());
                    }
                }
                // 允许后续创建不存在的子目录，但权限或 I/O 错误不能等同于不存在。
                Err(e) if e.kind() == std::io::ErrorKind::NotFound => break,
                Err(e) => return Err(e.to_string()),
            }
        }
    }
    if joined != root && !joined.starts_with(&root) {
        return Err("非法路径：越出 NAS 目录范围".to_string());
    }
    Ok(joined)
}

pub fn to_nas_rel(abs_path: &Path) -> String {
    let root = fs::canonicalize(crate::paths::nas_root()).unwrap_or_else(|_| crate::paths::nas_root().to_path_buf());
    let rel = abs_path
        .strip_prefix(&root)
        .or_else(|_| abs_path.strip_prefix(crate::paths::nas_root()))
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn invalid_input_never_resolves_outside_root() {
        for name in ["/../escape", "/a/../../escape", "/%2e%2e/escape", "\\..\\escape"] {
            assert!(resolve_nas_path(name).is_err());
        }
    }
}
