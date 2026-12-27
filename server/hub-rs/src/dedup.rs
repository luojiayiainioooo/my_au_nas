//! 管理员上传查重：省掉的是网络传输，不是内容校验，也不是第二份文件的磁盘空间。
//!
//! 1. 上传完成时登记摘要。磁盘索引只是“去哪里找”的提示，读到旧记录或假记录也不能跳过验算。
//! 2. 探测时优先核对目标本身；只有目标不存在、候选内容确实相同，才签发短期随机票据。
//! 3. 兑换先原子取走票据，再把源内容一边复制一边重新计算摘要。发布前再查权限和文件身份。
//!    客户端既看不到候选路径，也不能在兑换时替换目标、长度或摘要。失败必须重新探测。
//!
//! 与只读 MCP 共用 PublicNas：逻辑路径先过隐私策略，再从可信根逐层打开目录。
//! 针对 Hub 的 Linux / Android 环境，用已打开的目录描述符固定父目录，避免“先检查路径、
//! 再按字符串重新打开”期间链接被调包。没有 procfs 或不支持独占改名时拒绝，不走弱化分支。

use crate::{auth::AuthRole, nas_ops, paths};
use axum::body::to_bytes;
use axum::extract::Request;
use axum::http::{header, Method, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::{Extension, Json};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::collections::{HashMap, VecDeque};
use std::ffi::CString;
use std::fs::{self, File, Metadata, OpenOptions};
use std::io::{self, Read, Seek, SeekFrom, Write};
use std::os::fd::AsRawFd;
use std::os::unix::fs::{MetadataExt, OpenOptionsExt};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};
use tokio::sync::Semaphore;

const MAX_FILES: usize = 20_000;
const MAX_TICKETS: usize = 512;
const TTL: Duration = Duration::from_secs(300);
const INDEX_BYTES: u64 = 32 * 1024 * 1024;
static WORKERS: Semaphore = Semaphore::const_new(2);

type Privacy = HashMap<String, String>;

pub(crate) struct PublicNas {
    root: PathBuf,
    privacy: fn() -> Arc<Privacy>,
}

fn denied() -> io::Error {
    io::ErrorKind::PermissionDenied.into()
}

/// 只接受普通逻辑名，不做 URL 解码、去空白或折叠父目录。否则鉴权和磁盘可能看到两个名字。
/// 额外逐段排除隐藏项、保险箱后缀；动态隐私根和损坏配置的封锁哨兵由项目的统一策略处理。
fn public_path(raw: &str, private: &Privacy) -> io::Result<String> {
    let name = raw.strip_prefix('/').unwrap_or(raw);
    if name.is_empty() {
        if nas_ops::is_protected_in("/", private) {
            return Err(denied());
        }
        return Ok("/".into());
    }
    if name.len() > 1023 || name.contains(['%', '\\', ':']) || name.chars().any(char::is_control) {
        return Err(denied());
    }
    for part in name.split('/') {
        let lower = part.to_ascii_lowercase();
        if part.is_empty() || part.len() > 255 || part.trim() != part || part.starts_with('.')
            || lower.ends_with(".vault.zip") || lower.ends_with(".auvault")
        {
            return Err(denied());
        }
    }
    let rel = format!("/{name}");
    if nas_ops::is_protected_in(&rel, private) {
        return Err(denied());
    }
    Ok(rel)
}

pub(crate) fn fd_path(dir: &File) -> PathBuf {
    PathBuf::from(format!("/proc/self/fd/{}", dir.as_raw_fd()))
}

fn open_node(path: &Path, directory: bool) -> io::Result<File> {
    let mut flags = libc::O_NOFOLLOW | libc::O_NONBLOCK | libc::O_NOCTTY;
    if directory {
        flags |= libc::O_DIRECTORY;
    } else {
        let meta = fs::symlink_metadata(path)?;
        if !meta.is_dir() && !(meta.is_file() && meta.nlink() == 1) {
            return Err(denied());
        }
    }
    let file = OpenOptions::new().read(true).custom_flags(flags).open(path)?;
    let meta = file.metadata()?;
    if meta.is_dir() || (meta.is_file() && meta.nlink() == 1) {
        Ok(file)
    } else {
        Err(denied())
    }
}

impl PublicNas {
    pub(crate) fn live() -> Self {
        Self { root: paths::nas_root().to_owned(), privacy: nas_ops::load_private_map }
    }

    #[cfg(test)]
    pub(crate) fn fixture(root: PathBuf) -> Self {
        Self {
            root,
            privacy: || Arc::new(HashMap::from([("/Private".into(), String::new())])),
        }
    }

    pub(crate) fn check(&self, raw: &str) -> io::Result<String> {
        public_path(raw, &(self.privacy)())
    }

    pub(crate) fn open(&self, raw: &str) -> io::Result<File> {
        let rel = self.check(raw)?;
        let mut node = open_node(&self.root, true)?;
        let mut parts = rel[1..].split_terminator('/').peekable();
        while let Some(name) = parts.next() {
            node = open_node(&fd_path(&node).join(name), parts.peek().is_some())?;
        }
        Ok(node)
    }

    /// 上传不隐式创建上级目录；先验证整个目标，不能只验证其父目录。
    fn destination(&self, raw: &str) -> io::Result<(File, String)> {
        let rel = self.check(raw)?;
        let (parent, name) = rel.rsplit_once('/').ok_or_else(denied)?;
        let dir = self.open(parent)?;
        if name.is_empty() || !dir.metadata()?.is_dir() {
            return Err(denied());
        }
        Ok((dir, name.to_owned()))
    }
}

#[derive(Clone, Deserialize, Serialize)]
struct Entry {
    rel_path: String,
    size: u64,
    mtime_sec: i64,
}

#[derive(Default, Deserialize, Serialize)]
struct Catalog {
    files: HashMap<String, Entry>,
    fifo: VecDeque<String>,
}

impl Catalog {
    fn insert(&mut self, hash: String, entry: Entry) {
        if !self.files.contains_key(&hash) {
            while self.fifo.len() >= MAX_FILES {
                if let Some(old) = self.fifo.pop_front() {
                    self.files.remove(&old);
                }
            }
            self.fifo.push_back(hash.clone());
        }
        self.files.insert(hash, entry);
    }

    /// 不信任持久化队列的计数、顺序和路径；重新构造有界表，孤儿记录一律丢弃。
    fn load(path: &Path, nas: &PublicNas) -> io::Result<Self> {
        let file = open_node(path, false)?;
        if file.metadata()?.len() > INDEX_BYTES {
            return Err(denied());
        }
        let mut data = Vec::new();
        file.take(INDEX_BYTES + 1).read_to_end(&mut data)?;
        if data.len() as u64 > INDEX_BYTES {
            return Err(denied());
        }
        let mut old: Self = serde_json::from_slice(&data).map_err(|_| denied())?;
        let private = (nas.privacy)();
        let mut clean = Self::default();
        for hash in old.fifo {
            if let Some(entry) = old.files.remove(&hash) {
                if valid_hex(&hash) && public_path(&entry.rel_path, &private).is_ok() {
                    clean.insert(hash, entry);
                }
            }
        }
        Ok(clean)
    }

    fn save(&self, path: &Path) -> io::Result<()> {
        let dir = path.parent().ok_or_else(denied)?;
        let mut temp = Temp::new(dir)?;
        serde_json::to_writer(&mut temp.file, self).map_err(io::Error::other)?;
        temp.file.sync_all()?;
        // 服务私有目录里的索引允许原子替换；用户文件的发布必须走下面的禁止覆盖分支。
        fs::rename(&temp.path, path)?;
        temp.published = true;
        Ok(())
    }
}

struct UploadTicket {
    dest_path: String,
    source: Entry,
    sha256: String,
    expires: Instant,
}

pub struct DedupIndex {
    nas: PublicNas,
    path: PathBuf,
    catalog: Mutex<Catalog>,
    tickets: Mutex<HashMap<String, UploadTicket>>,
}

fn index() -> &'static DedupIndex {
    static INDEX: OnceLock<DedupIndex> = OnceLock::new();
    INDEX.get_or_init(|| DedupIndex::new(PublicNas::live(), paths::service_dir()))
}

fn valid_hex(s: &str) -> bool {
    s.len() == 64 && s.bytes().all(|b| b.is_ascii_hexdigit())
}

fn random_hex() -> io::Result<String> {
    let mut bytes = [0u8; 32];
    File::open("/dev/urandom")?.read_exact(&mut bytes)?;
    Ok(hex::encode(bytes))
}

/// 临时文件仅在独占创建成功后才取得清理权。任何提前返回都清理本次创建的临时文件。
struct Temp {
    path: PathBuf,
    file: File,
    published: bool,
}

impl Temp {
    fn new(dir: &Path) -> io::Result<Self> {
        let path = dir.join(format!(".dedup-{}.tmp", random_hex()?));
        // 开启 read(true) 以支持 Android FUSE 不支持 renameat2(RENAME_NOREPLACE) 时的安全独占复制回退。
        let file = OpenOptions::new().read(true).write(true).create_new(true).mode(0o600).open(&path)?;
        Ok(Self { path, file, published: false })
    }

    fn publish(&mut self, dir: &File, name: &str) -> io::Result<()> {
        let meta = self.file.metadata()?;
        if meta.nlink() != 1 || !same_node(&meta, &fs::symlink_metadata(&self.path)?) {
            return Err(denied());
        }
        let from = self.path.file_name().and_then(|s| s.to_str()).ok_or_else(denied)?;
        let from = CString::new(from).map_err(|_| denied())?;
        let to = CString::new(name).map_err(|_| denied())?;
        let fd = dir.as_raw_fd();
        // 安全性：两个名称都是无斜杠的单段 C 字符串，目录和字符串在系统调用返回前保持存活。
        // RENAME_NOREPLACE = 1；普通 rename 会覆盖探测后其他请求刚写好的文件，不能作为回退。
        let rc = unsafe {
            libc::syscall(libc::SYS_renameat2, fd, from.as_ptr(), fd, to.as_ptr(), 1u32)
        };
        if rc == 0 {
            self.published = true;
            return Ok(());
        }
        let err = io::Error::last_os_error();
        // Android /storage/emulated/0 (FUSE) 对 renameat2(RENAME_NOREPLACE) 返回 EINVAL/ENOSYS/EOPNOTSUPP；
        // 回退到固定目录描述符下的 O_CREAT|O_EXCL 独占创建，仍由内核保证绝不覆盖已有目标文件。
        if matches!(err.raw_os_error(), Some(libc::EINVAL | libc::ENOSYS | libc::EOPNOTSUPP)) {
            let dest = fd_path(dir).join(name);
            let mut dst = OpenOptions::new().write(true).create_new(true).mode(0o600).open(&dest)?;
            let copy_res = (|| -> io::Result<()> {
                self.file.seek(SeekFrom::Start(0))?;
                io::copy(&mut self.file, &mut dst)?;
                dst.sync_all()
            })();
            if let Err(copy_err) = copy_res {
                drop(dst);
                let _ = fs::remove_file(&dest);
                return Err(copy_err);
            }
            // 保持 self.published = false，让 Drop 自动删除临时文件 .dedup-*.tmp。
            return Ok(());
        }
        Err(err)
    }
}

impl Drop for Temp {
    fn drop(&mut self) {
        if !self.published {
            if let (Ok(a), Ok(b)) = (self.file.metadata(), fs::symlink_metadata(&self.path)) {
                if same_node(&a, &b) {
                    let _ = fs::remove_file(&self.path);
                }
            }
        }
    }
}

fn same_node(a: &Metadata, b: &Metadata) -> bool {
    a.dev() == b.dev() && a.ino() == b.ino()
}

/// 只读校验用 sink，兑换用独立临时文件。限制读取量，源文件持续增长也不会导致无限复制。
fn verify(nas: &PublicNas, entry: &Entry, hash: &str, mut out: impl Write) -> io::Result<()> {
    let mut file = nas.open(&entry.rel_path)?;
    let before = file.metadata()?;
    if !before.is_file() || before.len() != entry.size || before.mtime() != entry.mtime_sec {
        return Err(denied());
    }
    let mut digest = Sha256::new();
    let mut buf = [0u8; 64 * 1024];
    let mut remaining = entry.size;
    while remaining > 0 {
        let len = remaining.min(buf.len() as u64) as usize;
        file.read_exact(&mut buf[..len])?;
        digest.update(&buf[..len]);
        out.write_all(&buf[..len])?;
        remaining -= len as u64;
    }
    let after = nas.open(&entry.rel_path)?.metadata()?;
    if !same_node(&before, &after) || after.len() != entry.size
        || before.modified()? != after.modified()? || hex::encode(digest.finalize()) != hash
    {
        return Err(denied());
    }
    Ok(())
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Probe {
    dest_path: String,
    size: u64,
    sha256: String,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Reuse {
    ticket: String,
}

fn answer(status: &str, ticket: &str) -> Value {
    json!({"ok":true, "status":status, "ticket":ticket})
}

impl DedupIndex {
    fn new(nas: PublicNas, service: PathBuf) -> Self {
        let path = service.join("dedup_index.json");
        let catalog = Catalog::load(&path, &nas).unwrap_or_default();
        Self { nas, path, catalog: Mutex::new(catalog), tickets: Mutex::default() }
    }

    fn record(&self, raw: &str, size: u64, hash: &str) -> io::Result<()> {
        if !valid_hex(hash) {
            return Err(denied());
        }
        let rel_path = self.nas.check(raw)?;
        let meta = self.nas.open(&rel_path)?.metadata()?;
        if !meta.is_file() || meta.len() != size {
            return Err(denied());
        }
        // 只把索引修改和写回串行化，大文件验算、复制不占这把锁。
        let mut catalog = self.catalog.lock().map_err(|_| denied())?;
        let private = (self.nas.privacy)();
        public_path(&rel_path, &private)?;
        let Catalog { files, fifo } = &mut *catalog;
        files.retain(|_, e| public_path(&e.rel_path, &private).is_ok());
        fifo.retain(|k| files.contains_key(k));
        catalog.insert(hash.to_ascii_lowercase(), Entry { rel_path, size, mtime_sec: meta.mtime() });
        catalog.save(&self.path)
    }

    fn probe(&self, req: Probe) -> io::Result<Value> {
        if !valid_hex(&req.sha256) || req.size > i64::MAX as u64 {
            return Err(denied());
        }
        let sha256 = req.sha256.to_ascii_lowercase();
        let dest_path = self.nas.check(&req.dest_path)?;
        if dest_path == "/" {
            return Err(denied());
        }
        let upload = answer("upload", "");
        match self.nas.open(&dest_path) {
            Ok(file) => {
                let meta = file.metadata()?;
                let entry = Entry { rel_path: dest_path, size: req.size, mtime_sec: meta.mtime() };
                if verify(&self.nas, &entry, &sha256, io::sink()).is_ok() {
                    let _ = self.record(&entry.rel_path, req.size, &sha256);
                    return Ok(answer("present", ""));
                }
                // 已有不同内容时交还普通上传的冲突处理流程，绝不授权覆盖。
                return Ok(upload);
            }
            Err(e) if e.kind() == io::ErrorKind::NotFound => {}
            Err(e) => return Err(e),
        }
        if self.nas.destination(&dest_path).is_err() {
            return Ok(upload);
        }
        let candidate = self.catalog.lock().map_err(|_| denied())?.files.get(&sha256).cloned();
        let Some(source) = candidate else { return Ok(upload) };
        if source.size != req.size || source.rel_path.eq_ignore_ascii_case(&dest_path)
            || verify(&self.nas, &source, &sha256, io::sink()).is_err()
        {
            return Ok(upload);
        }
        let token = random_hex()?;
        let mut tickets = self.tickets.lock().map_err(|_| denied())?;
        let now = Instant::now();
        tickets.retain(|_, t| t.expires > now);
        if tickets.len() >= MAX_TICKETS || tickets.contains_key(&token) {
            return Ok(upload);
        }
        tickets.insert(token.clone(), UploadTicket { dest_path, source, sha256, expires: now + TTL });
        Ok(answer("reusable", &token))
    }

    fn reuse(&self, token: &str) -> io::Result<Value> {
        if !valid_hex(token) {
            return Err(denied());
        }
        // 唯一的“待用 -> 已消费”转换。先移除再验时效和磁盘状态，失败也不把票据放回去。
        let t = self.tickets.lock().map_err(|_| denied())?.remove(token).ok_or_else(denied)?;
        if Instant::now() >= t.expires {
            return Err(denied());
        }
        let (dir, name) = self.nas.destination(&t.dest_path)?;
        let mut temp = Temp::new(&fd_path(&dir))?;
        verify(&self.nas, &t.source, &t.sha256, &mut temp.file)?;
        temp.file.sync_all()?;
        {
            // 不在大文件复制期间阻塞用户加锁；只在最终复核和提交之间串行化隐私配置变更。
            let _privacy = nas_ops::private_map_lock().lock().map_err(|_| denied())?;
            self.nas.check(&t.source.rel_path)?;
            let (current, _) = self.nas.destination(&t.dest_path)?;
            if !same_node(&dir.metadata()?, &current.metadata()?) {
                return Err(denied());
            }
            temp.publish(&dir, &name)?;
        }
        // 改名是提交点。此后缓存写盘失败不能误报“文件没写入”，更不能诱导客户端重传覆盖。
        if self.record(&t.dest_path, t.source.size, &t.sha256).is_err() {
            eprintln!("秒传已提交，查重索引未持久化");
        }
        Ok(json!({"ok":true, "reused":true}))
    }
}

/// 普通上传在最终文件提交后调用。只传服务端计算的摘要；同步写索引，应在阻塞线程中调用。
pub fn record_file_hash(rel_path: &str, size: u64, sha256: &str) {
    if index().record(rel_path, size, sha256).is_err() {
        eprintln!("跳过查重登记或索引持久化失败");
    }
}

async fn handle(role: Option<Extension<AuthRole>>, req: Request, probe: bool) -> Response {
    if !matches!(role, Some(Extension(AuthRole::Admin))) || req.headers().contains_key(header::ORIGIN) {
        return StatusCode::FORBIDDEN.into_response();
    }
    if req.method() != Method::POST {
        return StatusCode::METHOD_NOT_ALLOWED.into_response();
    }
    if !req.headers().get(header::CONTENT_TYPE).and_then(|v| v.to_str().ok())
        .is_some_and(|v| v.split(';').next().unwrap_or("").trim().eq_ignore_ascii_case("application/json"))
    {
        return StatusCode::UNSUPPORTED_MEDIA_TYPE.into_response();
    }
    let Ok(permit) = WORKERS.try_acquire() else {
        return StatusCode::TOO_MANY_REQUESTS.into_response();
    };
    let Ok(body) = to_bytes(req.into_body(), 8192).await else {
        return StatusCode::PAYLOAD_TOO_LARGE.into_response();
    };
    let result = tokio::task::spawn_blocking(move || {
        let _permit = permit;
        if probe {
            let input = serde_json::from_slice::<Probe>(&body).map_err(|_| denied())?;
            index().probe(input)
        } else {
            let input = serde_json::from_slice::<Reuse>(&body).map_err(|_| denied())?;
            index().reuse(&input.ticket)
        }
    }).await;
    match result {
        Ok(Ok(value)) => ([(header::CACHE_CONTROL, "no-store")], Json(value)).into_response(),
        _ => (StatusCode::BAD_REQUEST, Json(json!({"ok":false, "error":"request_rejected"}))).into_response(),
    }
}

pub async fn handle_probe(role: Option<Extension<AuthRole>>, req: Request) -> Response {
    handle(role, req, true).await
}

pub async fn handle_reuse(role: Option<Extension<AuthRole>>, req: Request) -> Response {
    handle(role, req, false).await
}
