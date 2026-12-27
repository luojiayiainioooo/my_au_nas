//! 归档与保险箱。普通压缩不销毁输入；保险箱只有在完整写入、落盘和复查后才允许清理。
//! 所有临时输出与最终文件位于同一目录，避免跨文件系统移动时暴露半成品。
use super::{next_sequence, resolve_nas_path, to_nas_rel};
use chrono::Local;
use flate2::read::GzDecoder;
use serde_json::{json, Value};
use std::fs::{self, File};
use std::io::{self, BufWriter, Read, Write};
use std::os::unix::fs::OpenOptionsExt;
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Mutex, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};
use tar::Archive;
use walkdir::WalkDir;
use zip::result::ZipError;
use zip::write::SimpleFileOptions;
use zip::{AesMode, CompressionMethod, ZipArchive, ZipWriter};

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
        src.parent().unwrap_or(crate::paths::nas_root()).join(stem)
    };
    let created_fresh = !out_root.exists();
    fs::create_dir_all(&out_root).map_err(|e| e.to_string())?;

    let mut count: u64 = 0;
    if lower.ends_with(".zip") {
        let f = File::open(&src).map_err(|e| e.to_string())?;
        let mut archive = ZipArchive::new(f).map_err(|e| e.to_string())?;
        let mut total_uncompressed = 0u64;
        for i in 0..archive.len() {
            let item = archive.by_index_raw(i).map_err(|e| e.to_string())?;
            total_uncompressed = total_uncompressed.checked_add(item.size()).ok_or("归档长度溢出")?;
        }
        begin_archive_progress("extract", total_uncompressed);
        // 即使中途通过 ? 返回，也必须结束进度展示。
        struct ExtractProgress;
        impl Drop for ExtractProgress {
            fn drop(&mut self) { end_archive_progress(); }
        }
        let _progress = ExtractProgress;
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
                    if created_fresh && count == 0 {
                        let _ = fs::remove_dir_all(&out_root);
                    }
                    return Err("NEED_PASSWORD:该压缩包已加密，请输入解压密码".to_string());
                }
                Err(ZipError::InvalidPassword) => {
                    if created_fresh && count == 0 {
                        let _ = fs::remove_dir_all(&out_root);
                    }
                    return Err("NEED_PASSWORD:密码错误，请重新输入".to_string());
                }
                Err(e) => {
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
                if created_fresh {
                    let _ = fs::remove_dir_all(&out_root);
                }
                return Err("压缩包条目数超过安全上限（20,000）".to_string());
            }
            let Some(enclosed) = file.enclosed_name() else {
                return Err("压缩包包含非法路径，已保留原归档".into());
            };
            let name_s = enclosed.to_string_lossy();
            if !lower.ends_with(".vault.zip") && name_s.starts_with("__MACOSX/") {
                continue;
            }
            set_archive_current_file(&name_s);
            let out_p = out_root.join(enclosed);
            if file.is_dir() {
                fs::create_dir_all(&out_p).map_err(|e| e.to_string())?;
            } else {
                if let Some(par) = out_p.parent() {
                    fs::create_dir_all(par).map_err(|e| e.to_string())?;
                }
                let mut out_f = BufWriter::with_capacity(512 * 1024, File::create(&out_p).map_err(|e| e.to_string())?);
                let expected = file.size();
                let write_result = copy_large_buf(&mut file, &mut out_f).and_then(|n| {
                    if n != expected {
                        return Err(io::Error::new(io::ErrorKind::UnexpectedEof, "文件解压不完整"));
                    }
                    out_f.flush()?;
                    if lower.ends_with(".vault.zip") {
                        out_f.get_ref().sync_all()?;
                    }
                    Ok(())
                });
                if let Err(e) = write_result {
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
            for entry in WalkDir::new(&item).follow_links(false) {
                let entry = entry.map_err(|e| e.to_string())?;
                if entry.file_type().is_file() {
                    total_bytes = total_bytes.saturating_add(entry.metadata().map(|m| m.len()).unwrap_or(0));
                }
            }
        }
    }


    let (tmp_path, tmp) = create_temp(&base, "zip")?;
    begin_archive_progress("compress", total_bytes);
    let write_res = (|| -> Result<u64, String> {
        let out_f = BufWriter::with_capacity(512 * 1024, tmp);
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
                for entry in WalkDir::new(&item).follow_links(false) {
                    let entry = entry.map_err(|e| e.to_string())?;
                    if entry.depth() == 0 {
                        continue;
                    }
                    let p = entry.path();
                    let rel = p.strip_prefix(&base).unwrap_or(p);
                    let rel_s = rel.to_string_lossy().replace('\\', "/");
                    if entry.file_type().is_dir() {
                        zip.add_directory(format!("{rel_s}/"), opts_stored).map_err(|e| e.to_string())?;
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
                    zip.add_directory(format!("{name}/"), opts_stored).map_err(|e| e.to_string())?;
                }
            }
        }
        let mut bw = zip.finish().map_err(|e| e.to_string())?;
        bw.flush().and_then(|_| bw.get_ref().sync_all()).map_err(|e| e.to_string())?;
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

/// 先取得独占文件，再进入清理逻辑。创建冲突时不能误删其他任务的临时文件。
fn create_temp(parent: &Path, kind: &str) -> Result<(PathBuf, File), String> {
    let name = format!(".tmp_{kind}_{}_{}_{}.zip", std::process::id(), now_epoch_ms(), next_sequence());
    let path = parent.join(name);
    let file = File::options().write(true).create_new(true).mode(0o600)
        .open(&path).map_err(|e| e.to_string())?;
    Ok((path, file))
}

#[derive(PartialEq)]
struct VaultEntry {
    name: String,
    directory: bool,
    stamp: crate::FileStamp,
}

/// 不跟随链接，也不把非法文件名有损转换成另一个名字。根目录本身也纳入快照。
fn manifest(src: &Path) -> Result<Vec<VaultEntry>, String> {
    let mut entries = Vec::new();
    for item in WalkDir::new(src).follow_links(false).follow_root_links(false).sort_by_file_name() {
        let item = item.map_err(|e| format!("遍历保险箱失败：{e}"))?;
        let path = item.path();
        let directory = item.file_type().is_dir();
        if !directory && (!item.file_type().is_file() || item.depth() == 0) {
            return Err("保险箱不支持链接或特殊文件，已保留原件".into());
        }
        let name = path.strip_prefix(src).ok().and_then(Path::to_str)
            .filter(|n| !n.contains('\\')).ok_or("文件名不能无损还原")?;
        entries.push(VaultEntry {
            name: name.to_owned(),
            directory,
            stamp: crate::file_stamp(path).map_err(|e| e.to_string())?,
        });
        // 与解锁端限额对齐，避免生成无法还原的保险箱。
        if entries.len() > 20_001 {
            return Err("保险箱条目超过 20,000，已保留原件".into());
        }
    }
    Ok(entries)
}

fn write_vault(src: &Path, dest: &Path, password: &str, remove: bool) -> Result<(u64, bool), String> {
    // 同一进程不能同时对同一目录加锁，尤其不能让后完成的写入覆盖已发布的保险箱。
    static LOCK: Mutex<()> = Mutex::new(());
    let _guard = LOCK.try_lock().map_err(|_| "已有保险箱正在写入，请稍后重试")?;
    let parent = dest.parent().ok_or("保险箱路径无效")?;
    let before = manifest(src)?;
    let (temp, file) = create_temp(parent, "vault")?;
    let result = (|| -> Result<u64, String> {
        let mut zip = ZipWriter::new(BufWriter::with_capacity(512 * 1024, file));
        let opts = SimpleFileOptions::default()
            .compression_method(CompressionMethod::Stored)
            .with_aes_encryption(AesMode::Aes256, password);
        let mut count = 0;
        for item in before.iter().skip(1) {
            if item.directory {
                zip.add_directory(format!("{}/", item.name), SimpleFileOptions::default())
                    .map_err(|e| e.to_string())?;
                continue;
            }
            let mut input = File::options().read(true).custom_flags(libc::O_NOFOLLOW)
                .open(src.join(&item.name)).map_err(|e| e.to_string())?;
            zip.start_file(item.name.as_str(), opts.large_file(item.stamp.1 >= 0xffff_0000))
                .map_err(|e| e.to_string())?;
            let copied = copy_large_buf(&mut input, &mut zip).map_err(|e| e.to_string())?;
            if copied != item.stamp.1 {
                return Err("写入时文件长度变化，已保留原件".into());
            }
            count += 1;
        }
        // finish 写中央目录，flush 清用户态缓冲，sync_all 才能发现延迟写回错误。
        let mut out = zip.finish().map_err(|e| e.to_string())?;
        out.flush().map_err(|e| e.to_string())?;
        out.get_ref().sync_all().map_err(|e| e.to_string())?;
        drop(out);
        let mut archive = ZipArchive::new(File::open(&temp).map_err(|e| e.to_string())?)
            .map_err(|e| e.to_string())?;
        if archive.len() + 1 != before.len() || manifest(src)? != before {
            return Err("归档不完整或源目录发生变化，已保留原件".into());
        }
        for (index, expected) in before.iter().skip(1).enumerate() {
            let item = archive.by_index_raw(index).map_err(|e| e.to_string())?;
            if item.name().trim_end_matches('/') != expected.name.as_str()
                || item.is_dir() != expected.directory
                || (!expected.directory && item.size() != expected.stamp.1)
            {
                return Err("归档目录与文件清单不一致，已保留原件".into());
            }
        }
        drop(archive);
        if dest.try_exists().map_err(|e| e.to_string())? {
            return Err("同名保险箱已存在".into());
        }
        fs::rename(&temp, dest).map_err(|e| e.to_string())?;
        Ok(count)
    })();
    let count = result.map_err(|e| {
        let _ = fs::remove_file(&temp);
        e
    })?;

    // 此时归档已提交。只清理清单中的原文件，不递归删除期间新加入的文件。
    // 清理中断仍保留有效归档，并通过 source_removed=false 告知调用端。
    // 先提交目录项再删原件；某些 FUSE 不支持目录同步，失败时保留明文并如实返回。
    let published = !remove || File::open(parent).and_then(|dir| dir.sync_all()).is_ok();
    let removed = remove && published && before.iter().rev().all(|item| {
        let path = src.join(&item.name);
        if item.directory {
            fs::remove_dir(path).is_ok()
        } else {
            crate::file_stamp(&path).ok() == Some(item.stamp) && fs::remove_file(path).is_ok()
        }
    });
    Ok((count, removed))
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
    let root = fs::canonicalize(crate::paths::nas_root()).unwrap_or_else(|_| crate::paths::nas_root().to_path_buf());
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

    let (file_count, source_removed) = write_vault(&src, &vault_path, password, remove_source)?;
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
    let parent = src.parent().unwrap_or(crate::paths::nas_root());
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn vault_rejects_links_then_round_trips_all_files() {
        let root = std::env::temp_dir().join(format!("vault-{}-{}", std::process::id(), next_sequence()));
        fs::create_dir(&root).unwrap();
        let src = root.join("明文");
        let out = root.join("保险箱.zip");
        fs::create_dir_all(src.join("空目录")).unwrap();
        fs::write(src.join("内容"), b"original").unwrap();
        std::os::unix::fs::symlink("内容", src.join("链接")).unwrap();
        assert!(write_vault(&src, &out, "test", true).is_err());
        assert!(!out.exists());
        assert_eq!(fs::read(src.join("内容")).unwrap(), b"original");
        fs::remove_file(src.join("链接")).unwrap();
        assert_eq!(write_vault(&src, &out, "test", true).unwrap(), (1, true));
        assert!(!src.exists());
        let mut zip = ZipArchive::new(File::open(&out).unwrap()).unwrap();
        assert_eq!(zip.len(), 2);
        let mut bytes = Vec::new();
        for i in 0..zip.len() {
            let mut item = zip.by_index_decrypt(i, b"test").unwrap();
            if !item.is_dir() {
                assert_eq!(item.name(), "内容");
                item.read_to_end(&mut bytes).unwrap();
            }
        }
        assert_eq!(bytes, b"original");
        fs::remove_dir_all(root).unwrap();
    }
}
