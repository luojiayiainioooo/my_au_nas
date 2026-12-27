//! 按目录建立全文索引。重建与删除修改原文，查询使用只读快照；每次返回前重查隐私边界，避免旧索引泄漏。
use flate2::read::ZlibDecoder;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};
use walkdir::WalkDir;

use crate::nas_ops::{is_path_always_protected, normalize_logical_rel_path, resolve_nas_path};

const MAX_INDEXABLE_FILE_BYTES: u64 = 10 * 1024 * 1024; // 10 MB
const MAX_STORED_TEXT_CHARS: usize = 250_000;

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct FtsConfig {
    pub dirs: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct IndexedPage {
    page_num: usize, // PDF 从第 1 页起，纯文本固定为第 1 页。
    text: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct IndexedDoc {
    rel_path: String,
    name: String,
    kind: String, // "md" | "txt" | "pdf"
    size: u64,
    mtime_secs: u64,
    pages: Vec<IndexedPage>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
struct FtsIndexStore {
    updated_at_ms: u64,
    skipped_scanned_pdf: usize,
    skipped_large_or_binary: usize,
    docs: HashMap<String, IndexedDoc>,
}

fn fts_lock() -> &'static Mutex<()> {
    static LOCK: OnceLock<Mutex<()>> = OnceLock::new();
    LOCK.get_or_init(|| Mutex::new(()))
}

fn fts_building_flag() -> &'static AtomicBool {
    static FLAG: OnceLock<AtomicBool> = OnceLock::new();
    FLAG.get_or_init(|| AtomicBool::new(false))
}

fn default_fts_dir() -> PathBuf {
    crate::paths::service_dir()
}

fn now_epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

fn atomic_write_json<T: Serialize>(path: &Path, val: &T) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("创建索引目录失败: {e}"))?;
    }
    let tmp = path.with_extension("json.tmp");
    let raw = serde_json::to_string(val).map_err(|e| e.to_string())?;
    {
        let mut f = File::create(&tmp).map_err(|e| format!("写入索引临时文件失败: {e}"))?;
        f.write_all(raw.as_bytes())
            .map_err(|e| format!("写入索引临时文件失败: {e}"))?;
        let _ = f.sync_all();
    }
    fs::rename(&tmp, path).map_err(|e| format!("替换索引文件失败: {e}"))
}

fn load_config_in(meta_dir: &Path) -> FtsConfig {
    let p = meta_dir.join("fts_config.json");
    if let Ok(raw) = fs::read_to_string(&p) {
        if let Ok(cfg) = serde_json::from_str::<FtsConfig>(&raw) {
            return cfg;
        }
    }
    FtsConfig::default()
}

pub(crate) static CONFIG_WRITE: Mutex<()> = Mutex::new(());

fn save_config_in(meta_dir: &Path, dirs: Vec<String>) -> Result<FtsConfig, String> {
    let mut clean = Vec::new();
    for raw in dirs {
        if let Some(norm) = normalize_logical_rel_path(&raw) {
            if norm != "/" && !is_path_always_protected(&norm) && !clean.contains(&norm) {
                clean.push(norm);
            }
        }
    }
    clean.sort();
    let cfg = FtsConfig { dirs: clean };
    let _guard = CONFIG_WRITE.lock().unwrap_or_else(|e| e.into_inner());
    atomic_write_json(&meta_dir.join("fts_config.json"), &cfg)?;
    Ok(cfg)
}

// 查询快照只保留小写文本。增量重建和删除仍读取原文，避免把小写内容写回磁盘。
static SEARCH_INDEX: crate::FileCache<FtsIndexStore> = OnceLock::new();

fn search_index(meta_dir: &Path) -> Arc<FtsIndexStore> {
    let _guard = fts_lock().lock().unwrap_or_else(|e| e.into_inner());
    crate::cached_file(&SEARCH_INDEX, &meta_dir.join("fts_index.json"), |raw| {
        let mut index: FtsIndexStore = serde_json::from_str(raw)
            .map_err(|e| std::io::Error::new(std::io::ErrorKind::InvalidData, e))?;
        for doc in index.docs.values_mut() {
            for page in &mut doc.pages {
                page.text = page.text.to_lowercase();
            }
        }
        Ok(index)
    }).unwrap_or_default()
}

fn save_index_in(meta_dir: &Path, index: &FtsIndexStore) -> Result<(), String> {
    atomic_write_json(&meta_dir.join("fts_index.json"), index)?;
    crate::invalidate_file(&SEARCH_INDEX);
    Ok(())
}

fn load_index_in(meta_dir: &Path) -> FtsIndexStore {
    let p = meta_dir.join("fts_index.json");
    if let Ok(raw) = fs::read_to_string(&p) {
        if let Ok(idx) = serde_json::from_str::<FtsIndexStore>(&raw) {
            return idx;
        }
    }
    FtsIndexStore::default()
}

/// 轻量纯 Rust 提取带文字层 PDF 的文本（支持未压缩与 FlateDecode 内容流，按流/页保留页码）
fn extract_pdf_text_pages(bytes: &[u8]) -> Vec<IndexedPage> {
    let mut pages = Vec::new();
    let mut pos = 0usize;
    let stream_tag = b"stream";
    let endstream_tag = b"endstream";
    let mut page_counter = 0usize;
    let mut total_streams = 0usize;
    let mut total_inflated_bytes = 0usize;

    while pos + stream_tag.len() < bytes.len()
        && total_streams < 500
        && total_inflated_bytes < 20 * 1024 * 1024
    {
        total_streams += 1;
        let Some(rel_idx) = bytes[pos..]
            .windows(stream_tag.len())
            .position(|w| w == stream_tag)
        else {
            break;
        };
        let s_idx = pos + rel_idx;
        let header_start = s_idx.saturating_sub(256);
        let header_slice = &bytes[header_start..s_idx];
        let mut data_start = s_idx + stream_tag.len();
        if data_start < bytes.len() && bytes[data_start] == b'\r' {
            data_start += 1;
        }
        if data_start < bytes.len() && bytes[data_start] == b'\n' {
            data_start += 1;
        }
        let Some(rel_end) = bytes[data_start..]
            .windows(endstream_tag.len())
            .position(|w| w == endstream_tag)
        else {
            break;
        };
        let data_end = data_start + rel_end;
        let raw_stream = &bytes[data_start..data_end];
        pos = data_end + endstream_tag.len();

        let is_flate = header_slice
            .windows(12)
            .any(|w| w == b"FlateDecode ");
        let is_flate2 = is_flate || header_slice.windows(11).any(|w| w == b"FlateDecode");
        let is_image = header_slice.windows(6).any(|w| w == b"/Image");
        if is_image {
            continue;
        }

        let decoded: Vec<u8> = if is_flate2 {
            let z = ZlibDecoder::new(raw_stream);
            let mut out = Vec::new();
            let mut limited = z.take(2 * 1024 * 1024);
            if limited.read_to_end(&mut out).is_ok() {
                total_inflated_bytes = total_inflated_bytes.saturating_add(out.len());
                out
            } else {
                continue;
            }
        } else {
            raw_stream.to_vec()
        };

        let extracted = parse_pdf_text_operators(&decoded);
        if !extracted.trim().is_empty() {
            page_counter += 1;
            pages.push(IndexedPage {
                page_num: page_counter,
                text: extracted.chars().take(MAX_STORED_TEXT_CHARS / 4).collect(),
            });
            if page_counter >= 600 {
                break;
            }
        }
    }
    pages
}

fn parse_pdf_text_operators(stream: &[u8]) -> String {
    let mut out = String::new();
    let mut i = 0usize;
    let len = stream.len();
    while i < len {
        if stream[i] == b'(' {
            i += 1;
            let mut depth = 1i32;
            let mut buf = Vec::new();
            while i < len && depth > 0 {
                let b = stream[i];
                if b == b'\\' && i + 1 < len {
                    i += 1;
                    let esc = stream[i];
                    match esc {
                        b'n' => buf.push(b'\n'),
                        b'r' => buf.push(b'\r'),
                        b't' => buf.push(b'\t'),
                        b'(' | b')' | b'\\' => buf.push(esc),
                        _ => buf.push(esc),
                    }
                } else if b == b'(' {
                    depth += 1;
                    buf.push(b);
                } else if b == b')' {
                    depth -= 1;
                    if depth > 0 {
                        buf.push(b);
                    }
                } else {
                    buf.push(b);
                }
                i += 1;
            }
            if !buf.is_empty() {
                let s = decode_pdf_string_bytes(&buf);
                if !s.is_empty() {
                    out.push_str(&s);
                    out.push(' ');
                }
            }
        } else if stream[i] == b'<' && i + 1 < len && stream[i + 1] != b'<' {
            i += 1;
            let start = i;
            while i < len && stream[i] != b'>' {
                i += 1;
            }
            let hex_slice = &stream[start..i];
            if i < len {
                i += 1;
            }
            let clean_hex: Vec<u8> = hex_slice
                .iter()
                .copied()
                .filter(|b| b.is_ascii_hexdigit())
                .collect();
            if clean_hex.len() >= 4 && clean_hex.len() % 2 == 0 {
                if let Ok(raw) = hex::decode(&clean_hex) {
                    let s = decode_pdf_string_bytes(&raw);
                    if !s.is_empty() {
                        out.push_str(&s);
                        out.push(' ');
                    }
                }
            }
        } else {
            i += 1;
        }
    }
    out
}

fn decode_pdf_string_bytes(raw: &[u8]) -> String {
    if raw.len() >= 2 && raw[0] == 0xFE && raw[1] == 0xFF {
        let u16s: Vec<u16> = raw[2..]
            .chunks_exact(2)
            .map(|c| u16::from_be_bytes([c[0], c[1]]))
            .collect();
        return String::from_utf16_lossy(&u16s);
    }
    if let Ok(s) = std::str::from_utf8(raw) {
        if s.chars()
            .all(|c| !c.is_control() || c == '\n' || c == '\r' || c == '\t')
        {
            return s.to_string();
        }
    }
    raw.iter()
        .filter(|&&b| (0x20..=0x7E).contains(&b) || b == b'\n' || b == b'\t')
        .map(|&b| b as char)
        .collect()
}

pub fn rebuild_index_in(
    meta_dir: &Path,
    nas_root: &Path,
    force_full: bool,
) -> Result<Value, String> {
    if fts_building_flag()
        .compare_exchange(false, true, Ordering::SeqCst, Ordering::SeqCst)
        .is_err()
    {
        return Err("全文索引正在构建中，请稍候".to_string());
    }
    struct BuildingGuard;
    impl Drop for BuildingGuard {
        fn drop(&mut self) {
            fts_building_flag().store(false, Ordering::SeqCst);
        }
    }
    let _building_guard = BuildingGuard;
    let result = (|| -> Result<Value, String> {
        let cfg = load_config_in(meta_dir);
        let old_index = if force_full {
            FtsIndexStore::default()
        } else {
            let _g = fts_lock().lock().unwrap_or_else(|e| e.into_inner());
            load_index_in(meta_dir)
        };

        let mut new_docs: HashMap<String, IndexedDoc> = HashMap::new();
        let mut skipped_scanned_pdf = 0usize;
        let mut skipped_large_or_binary = 0usize;
        let mut reused_count = 0usize;
        let mut newly_indexed = 0usize;

        let canon_root = fs::canonicalize(nas_root).unwrap_or_else(|_| nas_root.to_path_buf());
        for dir_rel in &cfg.dirs {
            if is_path_always_protected(dir_rel) {
                continue;
            }
            let target_abs = nas_root.join(dir_rel.trim_start_matches('/'));
            if let Ok(m) = fs::symlink_metadata(&target_abs) {
                if m.file_type().is_symlink() {
                    continue;
                }
            }
            let Ok(canon_target) = fs::canonicalize(&target_abs) else {
                continue;
            };
            if canon_target != canon_root && !canon_target.starts_with(&canon_root) {
                continue;
            }
            if !canon_target.is_dir() {
                continue;
            }
            for entry in WalkDir::new(&canon_target)
                .follow_links(false)
                .into_iter()
                .filter_entry(|e| {
                    if e.depth() == 0 {
                        return true;
                    }
                    let name = e.file_name().to_string_lossy();
                    !name.starts_with('.')
                })
                .filter_map(|e| e.ok())
            {
                let p = entry.path();
                let fname = entry.file_name().to_string_lossy();
                if fname.starts_with('.') {
                    continue;
                }
                if !entry.file_type().is_file() {
                    continue;
                }
                let Ok(rel_suffix) = p.strip_prefix(nas_root) else {
                    continue;
                };
                let rel_path = format!(
                    "/{}",
                    rel_suffix
                        .components()
                        .map(|c| c.as_os_str().to_string_lossy().to_string())
                        .collect::<Vec<_>>()
                        .join("/")
                );
                if is_path_always_protected(&rel_path) {
                    continue;
                }
                let ext = p
                    .extension()
                    .and_then(|s| s.to_str())
                    .unwrap_or("")
                    .to_ascii_lowercase();
                let kind = match ext.as_str() {
                    "md" | "markdown" => "md",
                    "txt" => "txt",
                    "pdf" => "pdf",
                    _ => continue,
                };
                let Ok(meta) = entry.metadata() else {
                    continue;
                };
                let size = meta.len();
                if size == 0 || size > MAX_INDEXABLE_FILE_BYTES {
                    skipped_large_or_binary += 1;
                    continue;
                }
                let mtime_secs = meta
                    .modified()
                    .ok()
                    .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                    .map(|d| d.as_secs())
                    .unwrap_or(0);

                if let Some(existing) = old_index.docs.get(&rel_path) {
                    if existing.size == size && existing.mtime_secs == mtime_secs && existing.kind == kind {
                        new_docs.insert(rel_path, existing.clone());
                        reused_count += 1;
                        continue;
                    }
                }

                let Ok(bytes) = fs::read(p) else {
                    continue;
                };
                let pages = if kind == "pdf" {
                    let extracted = extract_pdf_text_pages(&bytes);
                    if extracted.is_empty() {
                        skipped_scanned_pdf += 1;
                        continue;
                    }
                    extracted
                } else {
                    if bytes.iter().take(4096).any(|&b| b == 0) {
                        skipped_large_or_binary += 1;
                        continue;
                    }
                    let text: String = String::from_utf8_lossy(&bytes)
                        .chars()
                        .take(MAX_STORED_TEXT_CHARS)
                        .collect();
                    vec![IndexedPage { page_num: 1, text }]
                };

                new_docs.insert(
                    rel_path.clone(),
                    IndexedDoc {
                        rel_path,
                        name: fname.to_string(),
                        kind: kind.to_string(),
                        size,
                        mtime_secs,
                        pages,
                    },
                );
                newly_indexed += 1;
            }
        }

        let updated = FtsIndexStore {
            updated_at_ms: now_epoch_ms(),
            skipped_scanned_pdf,
            skipped_large_or_binary,
            docs: new_docs,
        };
        let doc_count = updated.docs.len();
        {
            let _g = fts_lock().lock().unwrap_or_else(|e| e.into_inner());
            save_index_in(meta_dir, &updated)?;
        }
        let index_bytes = fs::metadata(meta_dir.join("fts_index.json"))
            .map(|m| m.len())
            .unwrap_or(0);

        Ok(json!({
            "ok": true,
            "indexed_docs": doc_count,
            "newly_indexed": newly_indexed,
            "reused_docs": reused_count,
            "skipped_scanned_pdf": skipped_scanned_pdf,
            "skipped_large_or_binary": skipped_large_or_binary,
            "index_bytes": index_bytes,
            "updated_at_ms": updated.updated_at_ms
        }))
    })();
    fts_building_flag().store(false, Ordering::SeqCst);
    result
}

fn build_snippet(text: &str, byte_idx: usize) -> (String, usize) {
    let prefix = &text[..byte_idx.min(text.len())];
    let line_num = prefix.bytes().filter(|&b| b == b'\n').count() + 1;
    let chars: Vec<(usize, char)> = text.char_indices().collect();
    let hit_char = chars
        .iter()
        .position(|(b, _)| *b >= byte_idx)
        .unwrap_or(0);
    let start_c = hit_char.saturating_sub(28);
    let end_c = (hit_char + 68).min(chars.len());
    let snippet: String = chars[start_c..end_c]
        .iter()
        .map(|(_, ch)| if *ch == '\n' || *ch == '\r' { ' ' } else { *ch })
        .collect();
    (snippet.trim().to_string(), line_num)
}

pub fn search_in(
    meta_dir: &Path,
    query: &str,
    dir_filter: Option<&str>,
    limit: usize,
) -> Value {
    let q_clean = query.trim();
    if q_clean.is_empty() {
        return json!({ "ok": true, "hits": [], "indexed_docs": 0 });
    }
    let terms: Vec<String> = q_clean
        .split_whitespace()
        .map(|t| t.to_lowercase())
        .filter(|t| !t.is_empty())
        .collect();
    if terms.is_empty() {
        return json!({ "ok": true, "hits": [], "indexed_docs": 0 });
    }
    let norm_filter = dir_filter
        .and_then(normalize_logical_rel_path)
        .filter(|d| d != "/");

    let index = search_index(meta_dir);

    let max_hits = limit.clamp(1, 100);
    let mut hits = Vec::new();
    for doc in index.docs.values() {
        // 查询期按最新隐私目录列表二次强制过滤
        if is_path_always_protected(&doc.rel_path) {
            continue;
        }
        if let Some(ref fdir) = norm_filter {
            if !doc.rel_path.starts_with(&format!("{fdir}/")) && doc.rel_path != *fdir {
                continue;
            }
        }
        for page in &doc.pages {
            let lower = page.text.as_str();
            if terms.iter().all(|t| lower.contains(t)) {
                let first_pos = lower.find(&terms[0]).unwrap_or(0);
                // M9: 在 lower 上切片防 Unicode 变长小写字节偏移错位 Panic
                let (snippet, line_num) = build_snippet(lower, first_pos);
                hits.push(json!({
                    "rel_path": doc.rel_path,
                    "name": doc.name,
                    "kind": doc.kind,
                    "size": doc.size,
                    "page_num": page.page_num,
                    "line_num": line_num,
                    "snippet": snippet
                }));
                break;
            }
        }
        if hits.len() >= max_hits {
            break;
        }
    }

    json!({
        "ok": true,
        "hits": hits,
        "indexed_docs": index.docs.len(),
        "updated_at_ms": index.updated_at_ms
    })
}

pub fn get_status_in(meta_dir: &Path) -> Value {
    let cfg = load_config_in(meta_dir);
    let idx = search_index(meta_dir);
    let index_bytes = fs::metadata(meta_dir.join("fts_index.json"))
        .map(|m| m.len())
        .unwrap_or(0);
    json!({
        "ok": true,
        "building": fts_building_flag().load(Ordering::SeqCst),
        "dirs": cfg.dirs,
        "indexed_docs": idx.docs.len(),
        "skipped_scanned_pdf": idx.skipped_scanned_pdf,
        "skipped_large_or_binary": idx.skipped_large_or_binary,
        "index_bytes": index_bytes,
        "updated_at_ms": idx.updated_at_ms
    })
}

pub fn get_config() -> Value {
    let cfg = load_config_in(&default_fts_dir());
    json!({ "ok": true, "dirs": cfg.dirs })
}

pub fn set_config(dirs: Vec<String>) -> Result<Value, String> {
    let mut validated = Vec::new();
    for d in dirs {
        let abs = resolve_nas_path(&d)?;
        if !abs.is_dir() {
            return Err(format!("目录不存在: {d}"));
        }
        if let Some(norm) = normalize_logical_rel_path(&d) {
            if is_path_always_protected(&norm) {
                return Err(format!("隐私或受保护目录不能加入全文索引: {norm}"));
            }
            validated.push(norm);
        }
    }
    let cfg = save_config_in(&default_fts_dir(), validated)?;
    Ok(json!({ "ok": true, "dirs": cfg.dirs }))
}

pub fn rebuild_index(force_full: bool) -> Result<Value, String> {
    let root = fs::canonicalize(crate::paths::nas_root()).unwrap_or_else(|_| crate::paths::nas_root().to_path_buf());
    rebuild_index_in(&default_fts_dir(), &root, force_full)
}

pub fn search(query: &str, dir_filter: Option<&str>, limit: usize) -> Value {
    search_in(&default_fts_dir(), query, dir_filter, limit)
}

pub fn get_status() -> Value {
    get_status_in(&default_fts_dir())
}

/// C05: 删除或移动后按路径段增量撤下过期索引条目（支持单文件或整目录）。
pub fn remove_path_in(meta_dir: &Path, raw_path: &str) -> Result<Value, String> {
    let norm = normalize_logical_rel_path(raw_path).ok_or_else(|| "非法路径".to_string())?;
    let prefix = format!("{norm}/");
    let _g = fts_lock().lock().unwrap_or_else(|e| e.into_inner());
    let mut idx = load_index_in(meta_dir);
    let before = idx.docs.len();
    idx.docs.retain(|k, _| k != &norm && !k.starts_with(&prefix));
    let removed = before.saturating_sub(idx.docs.len());
    if removed > 0 {
        idx.updated_at_ms = now_epoch_ms();
        let _ = save_index_in(meta_dir, &idx);
    }
    Ok(json!({
        "ok": true,
        "removed": removed,
        "indexed_docs": idx.docs.len()
    }))
}

pub fn remove_path(raw_path: &str) -> Result<Value, String> {
    remove_path_in(&default_fts_dir(), raw_path)
}

#[cfg(test)]
mod tests {
    use super::*;
    use flate2::write::ZlibEncoder;
    use flate2::Compression;

    #[test]
    fn test_fts_md_and_flate_pdf_incremental_search() {
        let base = std::env::temp_dir().join(format!("hub_fts_test_{}", now_epoch_ms()));
        let nas = base.join("nas");
        let meta = base.join("meta");
        fs::create_dir_all(nas.join("study")).unwrap();
        fs::create_dir_all(&meta).unwrap();

        fs::write(
            nas.join("study/ch01.md"),
            "# 机械原理\n渐开线齿轮具有中心距可分性，传动比恒定。\n",
        )
        .unwrap();

        // 构造含 FlateDecode 文字流的合成 PDF
        let mut enc = ZlibEncoder::new(Vec::new(), Compression::default());
        enc.write_all(b"BT (InvoluteGearFormula 2026) Tj ET").unwrap();
        let compressed = enc.finish().unwrap();
        let mut pdf_bytes = Vec::new();
        pdf_bytes.extend_from_slice(b"%PDF-1.4\n1 0 obj << /Filter /FlateDecode >> stream\n");
        pdf_bytes.extend_from_slice(&compressed);
        pdf_bytes.extend_from_slice(b"\nendstream\nendobj\n");
        fs::write(nas.join("study/gear_notes.pdf"), &pdf_bytes).unwrap();

        save_config_in(&meta, vec!["/study".into()]).unwrap();
        let r1 = rebuild_index_in(&meta, &nas, false).unwrap();
        assert_eq!(r1["indexed_docs"], 2);
        assert_eq!(r1["newly_indexed"], 2);

        let hit_zh = search_in(&meta, "渐开线齿轮", None, 20);
        assert_eq!(hit_zh["hits"].as_array().unwrap().len(), 1);
        assert_eq!(hit_zh["hits"][0]["name"], "ch01.md");

        let hit_pdf = search_in(&meta, "involutegearformula", None, 20);
        assert_eq!(hit_pdf["hits"].as_array().unwrap().len(), 1);
        assert_eq!(hit_pdf["hits"][0]["page_num"], 1);

        // 增量刷新未修改时应复用 2 篇
        let r2 = rebuild_index_in(&meta, &nas, false).unwrap();
        assert_eq!(r2["reused_docs"], 2);
        assert_eq!(r2["newly_indexed"], 0);

        let _ = fs::remove_dir_all(&base);
    }
}
