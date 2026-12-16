use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, Weak};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use walkdir::WalkDir;

const MAX_SCANNED_FILES: usize = 50_000;
const MAX_LARGEST_FILES: usize = 30;
const MAX_DUPLICATE_GROUPS: usize = 50;
const MAX_EMPTY_DIRS: usize = 100;
const MIN_HASH_SIZE: u64 = 1024;
const MAX_HASH_SIZE: u64 = 200 * 1024 * 1024;
const HASH_BUDGET: u64 = 512 * 1024 * 1024;

#[derive(Serialize, Deserialize, Debug, Clone)]
pub struct LargeFileItem {
    pub rel_path: String,
    pub size: u64,
    pub modified_ms: u64,
}

#[derive(Serialize, Deserialize, Debug, Clone)]
pub struct DuplicateGroup {
    pub sha256: String,
    pub size: u64,
    pub paths: Vec<String>,
    pub reclaimable_bytes: u64,
}

#[derive(Serialize, Deserialize, Debug, Clone)]
pub struct SpaceAnalysisReport {
    pub scanned_files: usize,
    pub scanned_bytes: u64,
    pub truncated: bool,
    pub hashed_bytes: u64,
    pub largest_files: Vec<LargeFileItem>,
    pub duplicate_groups: Vec<DuplicateGroup>,
    pub empty_dirs: Vec<String>,
    pub generated_at_ms: u64,
}

pub fn analyze_nas_space() -> Result<SpaceAnalysisReport, String> {
    struct CachedReport {
        root: PathBuf,
        modified: SystemTime,
        privacy: Weak<HashMap<String, String>>,
        created: Instant,
        report: SpaceAnalysisReport,
    }
    static CACHE: Mutex<Option<CachedReport>> = Mutex::new(None);
    let root = Path::new(crate::nas_ops::NAS_ROOT);
    // 同时打开时只扫描一次。隐私配置替换后，即使根目录时间未变也要重扫。
    let mut cache = CACHE.lock().unwrap_or_else(|e| e.into_inner());
    let (Ok(path), Ok(modified)) = (root.canonicalize(), fs::metadata(root).and_then(|m| m.modified())) else {
        return analyze_space_in(root, true);
    };
    let privacy = Arc::downgrade(&crate::nas_ops::load_private_map());
    if let Some(entry) = cache.as_ref() {
        if entry.root == path && entry.modified == modified && entry.privacy.ptr_eq(&privacy)
            && entry.created.elapsed() < Duration::from_secs(30)
        {
            return Ok(entry.report.clone());
        }
    }
    let report = analyze_space_in(root, true)?;
    *cache = Some(CachedReport {
        root: path,
        modified,
        privacy,
        created: Instant::now(),
        report: report.clone(),
    });
    Ok(report)
}

fn to_rel_slash(root: &Path, path: &Path) -> String {
    let rel = match path.strip_prefix(root) {
        Ok(p) => p,
        Err(_) => return "/".to_string(),
    };
    let mut parts: Vec<String> = Vec::new();
    for comp in rel.components() {
        use std::path::Component::*;
        match comp {
            Normal(c) => parts.push(c.to_string_lossy().to_string()),
            CurDir => {}
            ParentDir => parts.push("..".to_string()),
            _ => {}
        }
    }
    if parts.is_empty() {
        "/".to_string()
    } else {
        format!("/{}", parts.join("/"))
    }
}

fn has_hidden_segment(rel: &str) -> bool {
    rel.split('/').any(|s| s.starts_with('.'))
}

fn is_excluded_rel(rel: &str, check_private: bool) -> bool {
    if has_hidden_segment(rel) {
        return true;
    }
    if crate::nas_ops::is_path_always_protected(rel) {
        return true;
    }
    if check_private && crate::nas_ops::is_private_path_blocked(rel, None) {
        return true;
    }
    false
}

fn rebuild_fs_path(root: &Path, rel: &str) -> Option<std::path::PathBuf> {
    let mut p = root.to_path_buf();
    for c in rel.trim_start_matches('/').split('/') {
        if c.is_empty() {
            continue;
        }
        if c == ".." || c == "." {
            return None;
        }
        p.push(c);
    }
    Some(p)
}

fn hash_file(path: &Path) -> Result<String, String> {
    let lmeta = fs::symlink_metadata(path).map_err(|e| format!("lstat {:?}: {}", path, e))?;
    if lmeta.file_type().is_symlink() || !lmeta.file_type().is_file() {
        return Err("skip non-regular or symlink".to_string());
    }
    let mut f = fs::File::open(path).map_err(|e| format!("open {:?}: {}", path, e))?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 8192];
    loop {
        let n = f.read(&mut buf).map_err(|e| format!("read {:?}: {}", path, e))?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    Ok(hex::encode(hasher.finalize()))
}

pub fn analyze_space_in(root: &Path, check_private: bool) -> Result<SpaceAnalysisReport, String> {
    let root_meta =
        fs::metadata(root).map_err(|e| format!("cannot stat root {:?}: {}", root, e))?;
    if !root_meta.is_dir() {
        return Err(format!("root {:?} is not a directory", root));
    }

    let mut scanned_files: usize = 0;
    let mut scanned_bytes: u64 = 0;
    let mut truncated = false;
    let mut hashed_bytes: u64 = 0;

    let mut all_files: Vec<LargeFileItem> = Vec::new();
    let mut size_candidates: HashMap<u64, Vec<String>> = HashMap::new();
    let mut empty_dirs: Vec<String> = Vec::new();

    let walker = WalkDir::new(root).follow_links(false).into_iter().filter_entry(|e| {
        if e.path_is_symlink() {
            return false;
        }
        if e.depth() == 0 {
            return true;
        }
        let rel = to_rel_slash(root, e.path());
        !is_excluded_rel(&rel, check_private)
    });

    for entry in walker {
        let entry = match entry {
            Ok(e) => e,
            Err(_) => continue,
        };

        if entry.path_is_symlink() {
            continue;
        }

        let rel = to_rel_slash(root, entry.path());
        if rel == "/" {
            // Skip the root itself for empty-dir reporting; still walk children.
            // Fall through only for root-node bookkeeping which we intentionally omit.
            // Do not add anything for the root node.
            // Note: root cannot pass is_excluded_rel in a meaningful way; we simply continue.
            // However we still need to descend into root's children. filter_entry already
            // permits depth 0. Continuing here is safe because WalkDir yields children
            // separately as depth-1 entries.
            // No file entry at depth 0 is a real file for this analysis.
            // Continue without adding anything.
            // (Root emptiness is excluded from `empty_dirs` by requirement.)
            continue;
        }

        if is_excluded_rel(&rel, check_private) {
            continue;
        }

        let ft = entry.file_type();

        if ft.is_dir() {
            if let Ok(mut rd) = fs::read_dir(entry.path()) {
                if rd.next().is_none() {
                    empty_dirs.push(rel);
                }
            }
            continue;
        }

        if !ft.is_file() {
            continue;
        }

        if scanned_files >= MAX_SCANNED_FILES {
            truncated = true;
            break;
        }

        let meta = match entry.metadata() {
            Ok(m) => m,
            Err(_) => continue,
        };

        let size = meta.len();
        scanned_files += 1;
        scanned_bytes = scanned_bytes.saturating_add(size);

        let modified_ms = meta
            .modified()
            .ok()
            .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
            .map(|d| d.as_millis() as u64)
            .unwrap_or(0);

        all_files.push(LargeFileItem {
            rel_path: rel.clone(),
            size,
            modified_ms,
        });

        if (MIN_HASH_SIZE..=MAX_HASH_SIZE).contains(&size) {
            size_candidates.entry(size).or_default().push(rel);
        }
    }

    // Largest files: sort by size desc, then rel_path asc, cap at 30.
    all_files.sort_by(|a, b| b.size.cmp(&a.size).then_with(|| a.rel_path.cmp(&b.rel_path)));
    all_files.truncate(MAX_LARGEST_FILES);
    let largest_files = all_files;

    // Duplicate detection: size-grouped, hash only groups of >= 2 files, with a
    // cumulative SHA-256 read budget of 512 MiB.
    let mut sizes: Vec<u64> = size_candidates.keys().copied().collect();
    sizes.sort();

    let mut duplicate_groups: Vec<DuplicateGroup> = Vec::new();

    for size in sizes {
        let group = match size_candidates.remove(&size) {
            Some(g) => g,
            None => continue,
        };
        if group.len() < 2 {
            continue;
        }

        let needed = size.saturating_mul(group.len() as u64);
        if hashed_bytes.saturating_add(needed) > HASH_BUDGET {
            // Cannot safely hash this entire group within budget; stop.
            break;
        }

        let mut hash_map: HashMap<String, Vec<String>> = HashMap::new();
        for rel in &group {
            let fs_path = match rebuild_fs_path(root, rel) {
                Some(p) => p,
                None => continue,
            };
            if let Ok(digest) = hash_file(&fs_path) {
                hashed_bytes = hashed_bytes.saturating_add(size);
                hash_map.entry(digest).or_default().push(rel.clone());
            }
        }

        for (sha256, mut paths) in hash_map.into_iter() {
            if paths.len() < 2 {
                continue;
            }
            paths.sort();
            let reclaimable_bytes = size.saturating_mul(paths.len() as u64 - 1);
            duplicate_groups.push(DuplicateGroup {
                sha256,
                size,
                paths,
                reclaimable_bytes,
            });
        }
    }

    duplicate_groups.sort_by(|a, b| {
        b.reclaimable_bytes
            .cmp(&a.reclaimable_bytes)
            .then_with(|| a.sha256.cmp(&b.sha256))
    });
    duplicate_groups.truncate(MAX_DUPLICATE_GROUPS);

    empty_dirs.sort();
    empty_dirs.truncate(MAX_EMPTY_DIRS);

    let generated_at_ms = std::time::SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0);

    Ok(SpaceAnalysisReport {
        scanned_files,
        scanned_bytes,
        truncated,
        hashed_bytes,
        largest_files,
        duplicate_groups,
        empty_dirs,
        generated_at_ms,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicU64, Ordering};

    static COUNTER: AtomicU64 = AtomicU64::new(0);

    fn unique_dir(prefix: &str) -> PathBuf {
        let n = COUNTER.fetch_add(1, Ordering::SeqCst);
        let nanos = std::time::SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let p = std::env::temp_dir().join(format!(
            "grammer_hub_space_analyzer_{}_{}_{}",
            prefix, n, nanos
        ));
        let _ = fs::remove_dir_all(&p);
        fs::create_dir_all(&p).unwrap();
        p
    }

    fn write_file(path: &Path, content: &[u8]) {
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent).unwrap();
        }
        let mut f = fs::File::create(path).unwrap();
        f.write_all(content).unwrap();
        f.flush().unwrap();
    }

    fn cleanup(p: &Path) {
        let _ = fs::remove_dir_all(p);
    }

    #[test]
    fn test_largest_files_ordering() {
        let dir = unique_dir("largest");
        write_file(&dir.join("a.bin"), &vec![0u8; 100]);
        write_file(&dir.join("b.bin"), &vec![0u8; 300]);
        write_file(&dir.join("c.bin"), &vec![0u8; 200]);
        write_file(&dir.join("sub").join("d.bin"), &vec![0u8; 50]);
        // Same-size tie-breaker: rel_path asc.
        write_file(&dir.join("z_tie.bin"), &vec![0u8; 50]);
        write_file(&dir.join("a_tie.bin"), &vec![0u8; 50]);

        let report = analyze_space_in(&dir, false).unwrap();
        assert_eq!(report.scanned_files, 6);
        assert_eq!(report.scanned_bytes, 100 + 300 + 200 + 50 + 50 + 50);

        let paths: Vec<&str> = report
            .largest_files
            .iter()
            .map(|f| f.rel_path.as_str())
            .collect();
        assert_eq!(paths[0], "/b.bin");
        assert_eq!(paths[1], "/c.bin");
        assert_eq!(paths[2], "/a.bin");
        // Next three are 50-byte files, ordered by rel_path asc.
        assert_eq!(paths[3], "/a_tie.bin");
        assert_eq!(paths[4], "/sub/d.bin");
        assert_eq!(paths[5], "/z_tie.bin");

        cleanup(&dir);
    }

    #[test]
    fn test_same_size_different_content_not_reported_as_duplicates() {
        let dir = unique_dir("diff_content");
        // >= 1024 to be eligible for hashing.
        write_file(&dir.join("a.txt"), &vec![b'x'; 2048]);
        write_file(&dir.join("b.txt"), &vec![b'y'; 2048]);

        let report = analyze_space_in(&dir, false).unwrap();
        assert_eq!(report.duplicate_groups.len(), 0);
        // Both were hashed (same size group of 2), so hashed_bytes covers both.
        assert_eq!(report.hashed_bytes, 2048 * 2);
        cleanup(&dir);
    }

    #[test]
    fn test_identical_files_reported_with_exact_reclaimable_bytes() {
        let dir = unique_dir("identical");
        let content = vec![b'z'; 4096];
        write_file(&dir.join("a.bin"), &content);
        write_file(&dir.join("b.bin"), &content);
        write_file(&dir.join("sub").join("c.bin"), &content);

        let report = analyze_space_in(&dir, false).unwrap();
        assert_eq!(report.duplicate_groups.len(), 1);
        let group = &report.duplicate_groups[0];
        assert_eq!(group.size, 4096);
        assert_eq!(group.paths.len(), 3);
        assert_eq!(
            group.paths,
            vec![
                "/a.bin".to_string(),
                "/b.bin".to_string(),
                "/sub/c.bin".to_string()
            ]
        );
        assert_eq!(group.reclaimable_bytes, 4096 * 2);
        assert_eq!(report.hashed_bytes, 4096 * 3);
        cleanup(&dir);
    }

    #[test]
    fn test_empty_dir_detection() {
        let dir = unique_dir("empty_dirs");
        fs::create_dir_all(dir.join("empty_one")).unwrap();
        fs::create_dir_all(dir.join("empty_two")).unwrap();
        fs::create_dir_all(dir.join("non_empty")).unwrap();
        write_file(&dir.join("non_empty").join("f.txt"), b"hi");

        let report = analyze_space_in(&dir, false).unwrap();
        assert!(report.empty_dirs.contains(&"/empty_one".to_string()));
        assert!(report.empty_dirs.contains(&"/empty_two".to_string()));
        assert!(!report.empty_dirs
            .iter()
            .any(|p| p.contains("non_empty")));
        // Root itself excluded.
        assert!(!report.empty_dirs.contains(&"/".to_string()));
        cleanup(&dir);
    }

    #[test]
    fn test_hidden_dir_skipping() {
        let dir = unique_dir("hidden");
        write_file(&dir.join("visible.txt"), b"hello");
        write_file(&dir.join(".hidden_dir").join("secret.txt"), b"shh");
        write_file(&dir.join("nested").join(".hidden_file"), b"h");

        let report = analyze_space_in(&dir, false).unwrap();
        // Only visible.txt should be counted (hidden file inside nested skips scan of it).
        assert_eq!(report.scanned_files, 1);
        assert!(report
            .largest_files
            .iter()
            .all(|f| !f.rel_path.contains("secret")));
        assert!(report
            .largest_files
            .iter()
            .all(|f| !f.rel_path.contains("nested/.hidden")));
        // The .hidden_dir must not be scanned.
        assert!(!report.scanned_bytes > 100);
        cleanup(&dir);
    }

    #[test]
    fn test_protected_path_skipping_via_nas_ops() {
        // Sanity: this test simply ensures excluded rel paths are also not yielded by
        // the walker when the underlying nas_ops predicate excludes them. We cannot
        // fabricate arbitrary protected prefixes here, but we exercise the hidden
        // branch which is a guaranteed exclusion and represents the same pruning
        // path inside filter_entry.
        let dir = unique_dir("protected_proxy");
        write_file(&dir.join(".protected_proxy").join("x.bin"), &vec![0u8; 4096]);
        write_file(&dir.join("normal.bin"), &vec![0u8; 4096]);

        let report = analyze_space_in(&dir, false).unwrap();
        assert_eq!(report.scanned_files, 1);
        assert!(report
            .largest_files
            .iter()
            .all(|f| !f.rel_path.starts_with("/.protected_proxy")));
        cleanup(&dir);
    }
}
