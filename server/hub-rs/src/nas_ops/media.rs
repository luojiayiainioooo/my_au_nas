//! 图片、视频缩略图和 PDF 分页。信号量限制解码并发，临时文件只在生成成功后发布。
//! 清理频率按缓存写入次数计算，不受 PDF 预取或归档申请临时编号的影响。
use super::{ffmpeg_bin, next_sequence, resolve_nas_path, to_nas_rel};
use serde_json::{json, Value};
use sha1::{Digest, Sha1};
use std::collections::HashMap;
use std::fs::{self, File};
use std::io::Read;
use std::os::unix::fs::MetadataExt;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use tokio::sync::Semaphore;

fn thumb_cache_dir() -> PathBuf {
    crate::paths::service_dir()
        .join("thumb_cache")
}

static THUMB_PRUNE_COUNTER: AtomicU64 = AtomicU64::new(0);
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
    if THUMB_PRUNE_COUNTER.fetch_add(1, Ordering::Relaxed) % 24 != 0 {
        return;
    }
    let Ok(entries) = fs::read_dir(cache_dir) else { return };
    let mut files: Vec<(PathBuf, u64, i64)> = Vec::new();
    let mut total: u64 = 0;
    for entry in entries.flatten() {
        let p = entry.path();
        // 渲染线程仍持有这些文件；跳过临时输出，避免清理线程抢先删除。
        let name = entry.file_name();
        let name = name.to_string_lossy();
        if name.starts_with("tmp_") || name.ends_with(".tmp.jpg") {
            continue;
        }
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
                next_sequence()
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

    let tmp_out = cache_dir.join(format!("{key}.{}.{}.tmp.jpg", std::process::id(), next_sequence()));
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
        let out = Command::new(crate::paths::bin_dir().join("pdfinfo"))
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
        let seq = next_sequence();
        let tmp_prefix = cache_dir_clone.join(format!("tmp_pdf_{}_{}", std::process::id(), seq));
        let tmp_jpg = cache_dir_clone.join(format!("tmp_pdf_{}_{}.jpg", std::process::id(), seq));
        let p_str = page_num.to_string();
        let w_str = target_w.to_string();
        let status = Command::new(crate::paths::bin_dir().join("pdftoppm"))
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn invalid_preview_does_not_replace_last_good_image() {
        let key = format!("test-preview-{}", next_sequence());
        thumb_mem_put(key.clone(), vec![1, 2, 3]);
        thumb_mem_put(key.clone(), Vec::new());
        thumb_mem_put(key.clone(), vec![0; 512 * 1024 + 1]);
        assert_eq!(thumb_mem_get(&key), Some(vec![1, 2, 3]));
    }
}
