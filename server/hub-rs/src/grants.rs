//! 临时授权的公共账本。分享与投递共用同一把锁、同一个容量上限。
//!
//! 给访客的长随机串相当于钥匙，只有创建时交付一次。管理员拿到的短编号
//! 来自另一段随机字节，只能用来管理，不能拼出钥匙。磁盘上只有钥匙摘要。
//! 单进程的所有监听端口必须共用同一份 Arc；目录锁防止第二个实例覆盖账本。
//!
//! 修改在同步临界区内完成：先写同目录临时文件并同步，再原子替换，最后
//! 同步目录。替换前失败可丢弃副本；替换后若无法确认持久性，立即停用，
//! 绝不拿旧内存继续发放额度。耗时操作由处理器送往阻塞线程池，不跨 await 持锁。
//! 投递预留只在进程内有效，重启后清理本模块的残片，已提交额度从账本恢复。

use crate::{auth::AuthRole, nas_ops, paths, security};
use axum::{
    http::{header, HeaderValue, StatusCode},
    response::{IntoResponse, Response},
    Extension, Json,
};
use hmac::{Hmac, Mac};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::Sha256;
use std::{
    collections::{HashMap, HashSet},
    fs::{self, File, OpenOptions},
    io::{self, Read, Write},
    path::{Path, PathBuf},
    sync::{atomic::{AtomicBool, Ordering}, Arc, Mutex},
};
use subtle::ConstantTimeEq;
use tokio::sync::Semaphore;

#[cfg(unix)]
use std::os::unix::{fs::{DirBuilderExt, MetadataExt, OpenOptionsExt}, io::{AsRawFd, FromRawFd}};

const ROUNDS: u32 = 120_000;
const MAX_GRANTS: usize = 512;
pub(crate) const MIB: u64 = 1 << 20;
pub(crate) const STAGING_LIMIT: u64 = 2048 * MIB;
pub(crate) type Api<T> = Result<T, StatusCode>;
pub(crate) const IO_ERROR: StatusCode = StatusCode::INTERNAL_SERVER_ERROR;
pub(crate) const HIDDEN: StatusCode = StatusCode::NOT_FOUND;

fn random<const N: usize>() -> io::Result<[u8; N]> {
    let mut bytes = [0; N];
    File::open("/dev/urandom")?.read_exact(&mut bytes)?;
    Ok(bytes)
}

/// 前 24 字节为访客凭据，后 6 字节为独立管理编号，不截断凭据当编号。
pub fn generate_grant_id() -> io::Result<(String, String)> {
    let bytes = random::<30>()?;
    Ok((hex::encode(&bytes[..24]), hex::encode(&bytes[24..])))
}

pub(crate) fn item_id() -> Api<String> {
    random::<16>().map(hex::encode).map_err(|_| IO_ERROR)
}

pub(crate) fn is_hex(s: &str, len: usize) -> bool {
    s.len() == len && s.bytes().all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b))
}

pub(crate) fn digest(id: &str) -> Api<String> {
    if !is_hex(id, 48) {
        return Err(HIDDEN);
    }
    Ok(security::sha256_hex(id.as_bytes()))
}

#[derive(Clone, Serialize, Deserialize)]
pub struct PasswordHash {
    salt: [u8; 16],
    rounds: u32,
    key: [u8; 32],
}

/// PBKDF2 的输出恰好一个 SHA-256 块。U1 的块序号必须是大端整数 1；
/// 后续每一轮以「上一轮的输出」为输入，而不是用已经异或的累计结果。
fn derive(password: &str, salt: &[u8], rounds: u32) -> [u8; 32] {
    let base = Hmac::<Sha256>::new_from_slice(password.as_bytes())
        .expect("HMAC 接受任意长度的密钥");
    let mut first = base.clone();
    first.update(salt);
    first.update(&1u32.to_be_bytes());
    let mut u = first.finalize().into_bytes();
    let mut key: [u8; 32] = u.into();
    for _ in 1..rounds {
        let mut next = base.clone();
        next.update(&u);
        u = next.finalize().into_bytes();
        for (a, b) in key.iter_mut().zip(u.iter()) {
            *a ^= *b;
        }
    }
    key
}

fn hash_with_rounds(password: &str, rounds: u32) -> io::Result<PasswordHash> {
    let salt = random::<16>()?;
    Ok(PasswordHash { salt, rounds, key: derive(password, &salt, rounds) })
}

pub fn hash_password(password: &str) -> io::Result<PasswordHash> {
    hash_with_rounds(password, ROUNDS)
}

pub fn verify_password(password: &str, saved: &PasswordHash) -> bool {
    if saved.rounds != ROUNDS && !(cfg!(test) && (1..ROUNDS).contains(&saved.rounds)) {
        return false;
    }
    let actual = derive(password, &saved.salt, saved.rounds);
    bool::from(actual.as_slice().ct_eq(saved.key.as_slice()))
}

#[derive(Clone, Serialize, Deserialize, PartialEq, Eq)]
pub(crate) struct Snapshot {
    pub len: u64,
    mtime: (i64, i64),
    changed: (i64, i64),
    device: u64,
    inode: u64,
}

#[derive(Clone, Serialize, Deserialize)]
pub(crate) struct Share {
    pub rel_path: String,
    pub snapshot: Snapshot,
    pub max_downloads: u32,
    pub used: u32,
    pub password: Option<PasswordHash>,
}

#[derive(Clone, Serialize, Deserialize)]
pub(crate) struct Item {
    pub item_id: String,
    pub name: String,
    pub bytes: u64,
}

#[derive(Clone, Serialize, Deserialize)]
pub(crate) struct Inbox {
    pub max_files: u32,
    pub max_file_bytes: u64,
    pub max_total_bytes: u64,
    // 审核移走文件只会释放全局空间，不会让同一个链接反复获得新额度。
    pub used_files: u32,
    pub used_bytes: u64,
    pub items: Vec<Item>,
}

impl Inbox {
    pub(crate) fn valid_limits(&self) -> bool {
        (1..=200).contains(&self.max_files)
            && self.max_file_bytes > 0
            && self.max_file_bytes <= 256 * MIB
            && self.max_total_bytes >= self.max_file_bytes
            && self.max_total_bytes <= 1024 * MIB
    }
}

#[derive(Clone, Serialize, Deserialize)]
pub(crate) enum Kind {
    Share(Share),
    Drop(Inbox),
}

#[derive(Clone, Serialize, Deserialize)]
pub(crate) struct Grant {
    pub admin_ref: String,
    id_hash: String,
    pub expires_at: i64,
    pub revoked: bool,
    pub kind: Kind,
}

impl Grant {
    pub fn live(&self) -> bool {
        !self.revoked && self.expires_at > chrono::Utc::now().timestamp()
    }

    fn active(&self) -> bool {
        self.live() && match &self.kind {
            Kind::Share(s) => s.used < s.max_downloads,
            Kind::Drop(d) => d.used_files < d.max_files && d.used_bytes < d.max_total_bytes,
        }
    }
}

#[derive(Default, Clone, Serialize, Deserialize)]
pub(crate) struct Ledger {
    pub records: Vec<Grant>,
    /// item_id → (收件箱编号, 声明长度)。检查与占位必须共用账本锁。
    #[serde(skip)]
    pub pending: HashMap<String, (String, u64)>,
    /// 崩溃后可能存在未登记的成品。保留并计费，不能当作空闲空间或公开文件。
    #[serde(skip)]
    pub orphan_bytes: u64,
}

impl Ledger {
    pub fn lookup(&self, hash: &str) -> Api<&Grant> {
        self.records.iter().find(|g| g.id_hash == hash && g.live()).ok_or(HIDDEN)
    }

    pub fn staged(&self) -> u64 {
        self.records.iter().filter_map(|g| match &g.kind {
            Kind::Drop(d) => Some(&d.items),
            _ => None,
        }).flatten().map(|item| item.bytes)
            .chain(self.pending.values().map(|p| p.1))
            .fold(self.orphan_bytes, u64::saturating_add)
    }

    // 历史记录满时只淘汰失效且没有待审/在途文件的条目，绝不丢掉管理员的审核入口。
    fn make_room(&mut self) -> Api<()> {
        if self.records.len() >= MAX_GRANTS {
            let index = self.records.iter().position(|g| {
                !g.active()
                    && !matches!(&g.kind, Kind::Drop(d) if !d.items.is_empty())
                    && !self.pending.values().any(|(r, _)| r == &g.admin_ref)
            }).ok_or(StatusCode::INSUFFICIENT_STORAGE)?;
            self.records.remove(index);
        }
        Ok(())
    }
}

pub struct GrantStore {
    dir: PathBuf,
    root: PathBuf,
    directory: File,
    ledger: Mutex<Ledger>,
    stopped: AtomicBool,
    pub(crate) passwords: Arc<Semaphore>,
    pub(crate) accepts: Semaphore,
}

fn invalid() -> io::Error {
    io::Error::new(io::ErrorKind::InvalidData, "授权目录或账本异常")
}

fn private_dir(p: &Path) -> io::Result<()> {
    let mut builder = fs::DirBuilder::new();
    #[cfg(unix)]
    builder.mode(0o700);
    if let Err(e) = builder.create(p) {
        if e.kind() != io::ErrorKind::AlreadyExists {
            return Err(e);
        }
    }
    let m = fs::symlink_metadata(p)?;
    if !m.is_dir() {
        return Err(invalid());
    }
    #[cfg(unix)]
    if m.mode() & 0o022 != 0 || m.uid() != unsafe { libc::geteuid() } {
        return Err(invalid());
    }
    Ok(())
}

pub(crate) fn new_private_file(p: &Path) -> io::Result<File> {
    let mut opts = OpenOptions::new();
    opts.write(true).create_new(true);
    #[cfg(unix)]
    opts.mode(0o600).custom_flags(libc::O_NOFOLLOW);
    opts.open(p)
}

impl GrantStore {
    pub fn open() -> io::Result<Self> {
        Self::open_at(paths::service_dir(), paths::nas_root().to_owned())
    }

    pub(crate) fn open_at(dir: PathBuf, root: PathBuf) -> io::Result<Self> {
        private_dir(&dir)?;
        let directory = File::open(&dir)?;
        // 锁跟随打开的目录描述符，不受 grants.json 原子替换影响。
        #[cfg(unix)]
        if unsafe { libc::flock(directory.as_raw_fd(), libc::LOCK_EX | libc::LOCK_NB) } != 0 {
            return Err(io::Error::last_os_error());
        }
        let dir = dir.canonicalize()?;
        if let Ok(real) = root.canonicalize() {
            if dir.starts_with(&real) || real.starts_with(&dir) {
                return Err(invalid());
            }
        }
        let path = dir.join("grants.json");
        let mut ledger: Ledger = match fs::symlink_metadata(&path) {
            Ok(m) if m.is_file() => serde_json::from_reader(File::open(path)?)
                .map_err(|_| invalid())?,
            Err(e) if e.kind() == io::ErrorKind::NotFound => Ledger::default(),
            _ => return Err(invalid()),
        };
        let inbox = dir.join("drop-inbox");
        private_dir(&inbox)?;
        ledger.recover(&inbox)?;
        directory.sync_all()?;
        Ok(Self {
            dir, root, directory, ledger: Mutex::new(ledger),
            stopped: AtomicBool::new(false),
            passwords: Arc::new(Semaphore::new(2)),
            accepts: Semaphore::new(1),
        })
    }

    pub(crate) fn inbox_dir(&self, reference: &str) -> Api<PathBuf> {
        if !is_hex(reference, 12) {
            return Err(HIDDEN);
        }
        let parent = self.dir.join("drop-inbox");
        private_dir(&parent).map_err(|_| IO_ERROR)?;
        let path = parent.join(reference);
        private_dir(&path).map_err(|_| IO_ERROR)?;
        File::open(parent).and_then(|f| f.sync_all()).map_err(|_| IO_ERROR)?;
        Ok(path)
    }

    pub(crate) fn stop(&self) {
        self.stopped.store(true, Ordering::Release);
    }

    pub(crate) fn stopped(&self) -> bool {
        self.stopped.load(Ordering::Acquire)
    }

    /// 仅用于读取和管理短期预留；所有永久字段的变更都必须走 update。
    pub(crate) fn locked<T>(&self, f: impl FnOnce(&mut Ledger) -> Api<T>) -> Api<T> {
        let mut guard = self.ledger.lock().map_err(|_| IO_ERROR)?;
        if self.stopped() {
            return Err(IO_ERROR);
        }
        f(&mut guard)
    }

    pub(crate) fn update<T>(&self, change: impl FnOnce(&mut Ledger) -> Api<T>) -> Api<T> {
        self.locked(|current| {
            let mut next = current.clone();
            let value = change(&mut next)?;
            let tmp = self.dir.join(format!(".grants-{}.tmp", item_id()?));
            let mut file = new_private_file(&tmp).map_err(|_| IO_ERROR)?;
            let write = (|| -> io::Result<()> {
                file.write_all(&serde_json::to_vec(&next)?)?;
                file.sync_all()?;
                fs::rename(&tmp, self.dir.join("grants.json"))
            })();
            if write.is_err() {
                let _ = fs::remove_file(tmp);
                return Err(IO_ERROR);
            }
            *current = next;
            if self.directory.sync_all().is_err() {
                self.stop();
                return Err(IO_ERROR);
            }
            Ok(value)
        })
    }

    pub(crate) fn issue(&self, ttl: u64, kind: Kind) -> Api<Value> {
        if !(60..=604800).contains(&ttl) {
            return Err(StatusCode::BAD_REQUEST);
        }
        let (id, reference) = generate_grant_id().map_err(|_| IO_ERROR)?;
        let hash = digest(&id)?;
        let prefix = match &kind { Kind::Share(_) => "s", Kind::Drop(_) => "d" };
        self.update(|ledger| {
            if ledger.records.iter().any(|g| g.admin_ref == reference || g.id_hash == hash) {
                return Err(IO_ERROR);
            }
            ledger.make_room()?;
            let expires_at = chrono::Utc::now().timestamp() + ttl as i64;
            ledger.records.push(Grant {
                admin_ref: reference.clone(), id_hash: hash, expires_at, revoked: false, kind,
            });
            Ok(json!({"ok":true,"ref":reference,"id":id,
                "path_url":format!("/{prefix}/{id}"),"expires_at":expires_at}))
        })
    }

    /// 故意不接受已编码路径：旧规范化器会解码并折叠父目录，事后再查已来不及。
    /// 对每一级祖先也检查，防止把保险箱保留名当成普通目录。
    pub(crate) fn logical(&self, raw: &str) -> Api<String> {
        if raw.is_empty() || raw.len() > 4096 || raw.trim() != raw
            || raw.contains("..") || raw.contains(['%', '\\', ':'])
            || raw.chars().any(char::is_control)
            || raw.split('/').any(|s| s == "." || s.trim() != s)
        {
            return Err(HIDDEN);
        }
        let path = nas_ops::normalize_logical_rel_path(raw).ok_or(HIDDEN)?;
        if nas_ops::is_path_always_protected(&path) {
            return Err(HIDDEN);
        }
        let map = nas_ops::load_private_map();
        for (i, _) in path.match_indices('/').skip(1) {
            if nas_ops::is_protected_in(&path[..i], &map) {
                return Err(HIDDEN);
            }
        }
        // 单测使用独立根，不重写进程环境或 OnceLock。生产始终走项目的路径检查。
        if !cfg!(test) || self.root == paths::nas_root() {
            nas_ops::resolve_nas_path(&path).map_err(|_| HIDDEN)?;
        }
        Ok(path)
    }

    /// 检查通过也不能直接用完整路径打开。逐级固定父目录，末级也禁止跟随链接，
    /// 最终读取的就是做快照的那个描述符。非阻塞打开避免被替换成管道后挂起。
    #[cfg(unix)]
    pub(crate) fn open_nas(&self, raw: &str, directory: bool) -> Api<(String, File)> {
        let rel = self.logical(raw)?;
        let flags = libc::O_RDONLY | libc::O_NOFOLLOW | libc::O_CLOEXEC | libc::O_NONBLOCK;
        let mut file = OpenOptions::new().read(true).custom_flags(flags | libc::O_DIRECTORY)
            .open(&self.root).map_err(|_| HIDDEN)?;
        let root = self.root.canonicalize().map_err(|_| HIDDEN)?;
        if self.dir.starts_with(&root) || root.starts_with(&self.dir) {
            return Err(HIDDEN);
        }
        let mut parts = rel.split('/').filter(|s| !s.is_empty()).peekable();
        while let Some(part) = parts.next() {
            let name = std::ffi::CString::new(part).map_err(|_| HIDDEN)?;
            let must_dir = directory || parts.peek().is_some();
            // SAFETY: 父描述符和以零结尾的名称在调用期间均有效，不传 O_CREAT。
            let fd = unsafe { libc::openat(file.as_raw_fd(), name.as_ptr(),
                flags | if must_dir { libc::O_DIRECTORY } else { 0 }) };
            if fd < 0 {
                return Err(HIDDEN);
            }
            // SAFETY: openat 返回的新描述符仅在此转交一次所有权。
            file = unsafe { File::from_raw_fd(fd) };
        }
        Ok((rel, file))
    }

    #[cfg(not(unix))]
    pub(crate) fn open_nas(&self, _: &str, _: bool) -> Api<(String, File)> {
        Err(HIDDEN)
    }

    #[cfg(unix)]
    pub(crate) fn snapshot(file: &File) -> Api<Snapshot> {
        let m = file.metadata().map_err(|_| HIDDEN)?;
        if !m.is_file() || m.nlink() != 1 {
            return Err(HIDDEN);
        }
        Ok(Snapshot {
            len: m.len(), device: m.dev(), inode: m.ino(),
            mtime: (m.mtime(), m.mtime_nsec()), changed: (m.ctime(), m.ctime_nsec()),
        })
    }

    #[cfg(not(unix))]
    pub(crate) fn snapshot(_: &File) -> Api<Snapshot> {
        Err(HIDDEN)
    }
}

impl Ledger {
    fn recover(&mut self, inbox: &Path) -> io::Result<()> {
        let mut refs = HashSet::new();
        let mut hashes = HashSet::new();
        let mut expected = HashMap::new();
        if self.records.len() > MAX_GRANTS {
            return Err(invalid());
        }
        for g in &self.records {
            if !is_hex(&g.admin_ref, 12) || !is_hex(&g.id_hash, 64)
                || !refs.insert(&g.admin_ref) || !hashes.insert(&g.id_hash)
            {
                return Err(invalid());
            }
            match &g.kind {
                Kind::Share(s) => {
                    if !(1..=100).contains(&s.max_downloads) || s.used > s.max_downloads {
                        return Err(invalid());
                    }
                }
                Kind::Drop(d) => {
                    if !d.valid_limits() || d.used_files > d.max_files || d.used_bytes > d.max_total_bytes
                        || d.items.len() > d.used_files as usize
                    {
                        return Err(invalid());
                    }
                    let mut bytes = 0u64;
                    for item in &d.items {
                        let path = inbox.join(&g.admin_ref).join(format!("{}.bin", item.item_id));
                        if !is_hex(&item.item_id, 32) || item.bytes > d.max_file_bytes
                            || expected.insert(path, item.bytes).is_some()
                        {
                            return Err(invalid());
                        }
                        bytes = bytes.saturating_add(item.bytes);
                    }
                    if bytes > d.used_bytes {
                        return Err(invalid());
                    }
                }
            }
        }
        // 只清理完全匹配本模块命名规则的未完成文件。成品缺失或大小不符不能悄悄重置。
        for entry in fs::read_dir(inbox)? {
            let entry = entry?;
            if !entry.file_type()?.is_dir() || !is_hex(&entry.file_name().to_string_lossy(), 12) {
                return Err(invalid());
            }
            for child in fs::read_dir(entry.path())? {
                let child = child?;
                if !child.file_type()?.is_file() {
                    return Err(invalid());
                }
                let name = child.file_name();
                let name = name.to_string_lossy();
                if name.strip_suffix(".part").is_some_and(|v| is_hex(v, 32)) {
                    fs::remove_file(child.path())?;
                } else if let Some(size) = expected.remove(&child.path()) {
                    if child.metadata()?.len() != size {
                        return Err(invalid());
                    }
                } else {
                    self.orphan_bytes = self.orphan_bytes.saturating_add(child.metadata()?.len());
                }
            }
        }
        if !expected.is_empty() || self.staged() > STAGING_LIMIT {
            return Err(invalid());
        }
        Ok(())
    }
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Revoke {
    #[serde(rename = "ref")]
    pub reference: String,
}

pub(crate) fn admin(role: Option<Extension<AuthRole>>) -> Api<()> {
    match role {
        Some(Extension(AuthRole::Admin)) => Ok(()),
        _ => Err(StatusCode::FORBIDDEN),
    }
}

pub(crate) async fn blocking<T: Send + 'static>(
    work: impl FnOnce() -> Api<T> + Send + 'static,
) -> Api<T> {
    tokio::task::spawn_blocking(work).await.map_err(|_| IO_ERROR)?
}

pub(crate) async fn revoke_kind(
    store: Arc<GrantStore>, request: Revoke, share: bool,
) -> Api<Value> {
    blocking(move || store.update(|ledger| {
        let g = ledger.records.iter_mut().find(|g| g.admin_ref == request.reference
            && matches!(&g.kind, Kind::Share(_)) == share).ok_or(HIDDEN)?;
        g.revoked = true;
        Ok(json!({"ok":true}))
    })).await
}

/// 短链页面、错误、管理响应和文件都禁止缓存及发送来源。页面自包含，不加载第三方。
pub(crate) fn secure(mut response: Response) -> Response {
    let headers = response.headers_mut();
    headers.insert(header::CACHE_CONTROL, HeaderValue::from_static("no-store"));
    headers.insert(header::REFERRER_POLICY, HeaderValue::from_static("no-referrer"));
    headers.insert(header::X_CONTENT_TYPE_OPTIONS, HeaderValue::from_static("nosniff"));
    headers.insert(header::X_FRAME_OPTIONS, HeaderValue::from_static("DENY"));
    headers.insert(header::CONTENT_SECURITY_POLICY, HeaderValue::from_static(
        "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'"));
    response
}

pub(crate) fn reply(result: Api<Value>) -> Response {
    secure(match result {
        Ok(data) => Json(data).into_response(),
        Err(status) => (status, Json(json!({"ok":false}))).into_response(),
    })
}

#[cfg(all(test, unix))]
pub(crate) mod tests {
    use super::*;

    /// 全部测试各用独立目录，互不修改 HOME、NAS 根或真实隐私配置。
    pub struct Fixture(pub PathBuf);
    impl Fixture {
        pub fn new() -> Self {
            let dir = std::env::temp_dir().join(format!("hub-grants-{}", item_id().unwrap()));
            private_dir(&dir).unwrap();
            fs::create_dir(dir.join("nas")).unwrap();
            Self(dir)
        }
        pub fn open(&self) -> Arc<GrantStore> {
            Arc::new(GrantStore::open_at(self.0.join("service"), self.0.join("nas")).unwrap())
        }
    }
    impl Drop for Fixture {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    #[test]
    fn pbkdf2_vector_and_password() {
        assert_eq!(hex::encode(derive("password", b"salt", 2)),
            "ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43");
        let saved = hash_with_rounds("口令", 7).unwrap();
        assert!(verify_password("口令", &saved));
        assert!(!verify_password("错误", &saved));
        assert_ne!(saved.salt, hash_with_rounds("口令", 7).unwrap().salt);
    }

    #[test]
    fn privacy_links_and_traversal() {
        let f = Fixture::new();
        let store = f.open();
        fs::create_dir(f.0.join("nas/.trash")).unwrap();
        std::os::unix::fs::symlink(f.0.join("nas/.trash"), f.0.join("nas/link")).unwrap();
        for path in ["/.trash", "/.NAS_TRASH/a", "/a.vault.zip", "/a.auvault",
                     "/a/../b", "/a/%252e%252e/b", "/a\0b", "/link"] {
            assert!(store.open_nas(path, true).is_err(), "{path}");
        }
        assert!(store.open_nas("/", true).is_ok());
    }

    #[test]
    fn corrupt_ledger_never_resets() {
        let f = Fixture::new();
        drop(f.open());
        fs::write(f.0.join("service/grants.json"), b"{").unwrap();
        assert!(GrantStore::open_at(f.0.join("service"), f.0.join("nas")).is_err());
        assert!(admin(None).is_err());
        assert!(admin(Some(Extension(AuthRole::Viewer))).is_err());
    }
}
