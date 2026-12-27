//! 临时匿名收件箱（Drop-box）：只允许向独立隔离暂存区单向投递文件，
//! 禁止匿名列目录、读取、覆盖、删除或执行，降低跨设备收文件时的暴露面。
//!
//! 写入流程分三段：
//! 1. 校验链接有效、有效 Content-Length 与单文件/收件箱/全局 2 GiB 暂存配额，
//!    在账本锁内登记 `pending` 预留字节；
//! 2. 在锁外受最多 2 路并发信号量约束，以 64 KiB 缓冲流式写入私有 `.part` 文件，
//!    实时核对实际字节数，超长、断连或写盘失败立即删除 `.part` 并归还预留；
//! 3. `sync_all()` 成功后原子重命名为最终文件并在账本锁内提交 `Item` 记录；
//!    管理员审核后通过 `/api/drop/accept` 移入受控的普通 NAS 目录（拒绝隐私目录）。

use crate::{
    auth::AuthRole,
    grants::{
        admin, blocking, digest, is_hex, item_id, new_private_file, reply, revoke_kind, secure,
        Api, GrantStore, Inbox, Item, Kind, Revoke, HIDDEN, IO_ERROR, MIB, STAGING_LIMIT,
    },
    nas_ops,
};
use axum::{
    extract::{Path, Request, State},
    http::{header, HeaderMap, StatusCode},
    response::{Html, IntoResponse, Response},
    routing::{get, post},
    Extension, Json, Router,
};
use futures_util::StreamExt;
use serde::Deserialize;
use serde_json::{json, Value};
use std::{
    fs,
    io::Write,
    path::PathBuf,
    sync::Arc,
};
use tokio::sync::Semaphore;

const PAGE: &str = include_str!("web/drop.html");
const DEFAULT_TTL_SEC: u64 = 24 * 3600;
const MAX_FILES_LIMIT: u32 = 200;
const MAX_FILE_MIB_LIMIT: u64 = 256;
const MAX_TOTAL_MIB_LIMIT: u64 = 1024;
/// 全局最多同时允许 2 路匿名流式写入，保护旧安卓内存与闪存 I/O。
static UPLOAD_SLOTS: Semaphore = Semaphore::const_new(2);

/// 管理端路由：必须挂在 `auth::guard` 之后，且每个处理器再次核对 `AuthRole::Admin`。
pub fn admin_routes() -> Router<Arc<GrantStore>> {
    Router::new()
        .route("/api/drop/create", post(create))
        .route("/api/drop/list", get(list))
        .route("/api/drop/revoke", post(revoke))
        .route("/api/drop/accept", post(accept))
}

/// 公开匿名投递路由：仅凭 192-bit 随机能力 ID 访问，不经 Hub Token 鉴权中间件。
pub fn public_routes() -> Router<Arc<GrantStore>> {
    Router::new().route("/d/:id", get(page).put(upload))
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Create {
    #[serde(default = "default_ttl")]
    ttl_sec: u64,
    #[serde(default = "default_max_files")]
    max_files: u32,
    #[serde(default = "default_max_file_mb")]
    max_file_mb: u64,
    #[serde(default = "default_max_total_mb")]
    max_total_mb: u64,
}

fn default_ttl() -> u64 { DEFAULT_TTL_SEC }
fn default_max_files() -> u32 { 20 }
fn default_max_file_mb() -> u64 { 256 }
fn default_max_total_mb() -> u64 { 1024 }

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct AcceptReq {
    #[serde(rename = "ref")]
    reference: String,
    item_id: String,
    dest_dir: String,
}

/// 将用户提交的原始文件名净化为仅作展示与归档的安全单段名称（绝不含路径分隔符或控制字符）。
fn sanitize_display_name(raw: Option<&str>, fallback_id: &str) -> String {
    let decoded = raw
        .map(|s| percent_decode_utf8(s.trim()))
        .unwrap_or_default();
    let cleaned: String = decoded
        .chars()
        .filter(|c| !c.is_control() && !matches!(c, '/' | '\\' | ':' | '\0'))
        .take(120)
        .collect();
    let trimmed = cleaned.trim().trim_matches('.');
    if trimmed.is_empty() || trimmed == "." || trimmed == ".." {
        format!("drop-{}.bin", &fallback_id[..8.min(fallback_id.len())])
    } else {
        trimmed.to_string()
    }
}

fn percent_decode_utf8(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let Ok(hex_str) = std::str::from_utf8(&bytes[i + 1..i + 3]) {
                if let Ok(v) = u8::from_str_radix(hex_str, 16) {
                    out.push(v);
                    i += 3;
                    continue;
                }
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8(out).unwrap_or_else(|_| input.to_string())
}

pub async fn create(
    State(store): State<Arc<GrantStore>>,
    role: Option<Extension<AuthRole>>,
    Json(input): Json<Create>,
) -> Response {
    if let Err(status) = admin(role) {
        return reply(Err(status));
    }
    if !(60..=604800).contains(&input.ttl_sec)
        || !(1..=MAX_FILES_LIMIT).contains(&input.max_files)
        || !(1..=MAX_FILE_MIB_LIMIT).contains(&input.max_file_mb)
        || !(1..=MAX_TOTAL_MIB_LIMIT).contains(&input.max_total_mb)
        || input.max_file_mb > input.max_total_mb
    {
        return reply(Err(StatusCode::BAD_REQUEST));
    }
    let res = blocking(move || {
        store.issue(
            input.ttl_sec,
            Kind::Drop(Inbox {
                max_files: input.max_files,
                max_file_bytes: input.max_file_mb * MIB,
                max_total_bytes: input.max_total_mb * MIB,
                used_files: 0,
                used_bytes: 0,
                items: Vec::new(),
            }),
        )
    })
    .await;
    reply(res)
}

pub async fn list(
    State(store): State<Arc<GrantStore>>,
    role: Option<Extension<AuthRole>>,
) -> Response {
    if let Err(status) = admin(role) {
        return reply(Err(status));
    }
    let res = blocking(move || {
        store.locked(|ledger| {
            let items: Vec<Value> = ledger
                .records
                .iter()
                .filter_map(|g| match &g.kind {
                    Kind::Drop(d) => Some(json!({
                        "ref": g.admin_ref,
                        "expires_at": g.expires_at,
                        "max_files": d.max_files,
                        "accepted_files": d.used_files,
                        "max_file_bytes": d.max_file_bytes,
                        "max_total_bytes": d.max_total_bytes,
                        "committed_bytes": d.used_bytes,
                        "revoked": g.revoked,
                        "pending_items": d.items.iter().map(|it| json!({
                            "item_id": it.item_id,
                            "name": it.name,
                            "bytes": it.bytes
                        })).collect::<Vec<_>>()
                    })),
                    _ => None,
                })
                .collect();
            Ok(json!({ "ok": true, "items": items }))
        })
    })
    .await;
    reply(res)
}

pub async fn revoke(
    State(store): State<Arc<GrantStore>>,
    role: Option<Extension<AuthRole>>,
    Json(input): Json<Revoke>,
) -> Response {
    if let Err(status) = admin(role) {
        return reply(Err(status));
    }
    reply(revoke_kind(store, input, false).await)
}

/// 管理员审核后将隔离暂存区中的单个投递文件移入普通 NAS 目录（拒绝隐私目录与路径穿越）。
pub async fn accept(
    State(store): State<Arc<GrantStore>>,
    role: Option<Extension<AuthRole>>,
    Json(input): Json<AcceptReq>,
) -> Response {
    if let Err(status) = admin(role) {
        return reply(Err(status));
    }
    if !is_hex(&input.reference, 12) || !is_hex(&input.item_id, 32) {
        return reply(Err(StatusCode::BAD_REQUEST));
    }
    let res = blocking(move || {
        let _guard = store
            .accepts
            .try_acquire()
            .map_err(|_| StatusCode::TOO_MANY_REQUESTS)?;
        let _privacy = nas_ops::private_map_lock().lock().map_err(|_| IO_ERROR)?;
        // 确认目标目录存在且为普通非隐私目录
        let (dest_rel, _dir_file) = store.open_nas(&input.dest_dir, true)?;
        let item_meta = store.locked(|ledger| {
            let g = ledger
                .records
                .iter()
                .find(|r| r.admin_ref == input.reference)
                .ok_or(HIDDEN)?;
            let Kind::Drop(inbox) = &g.kind else {
                return Err(HIDDEN);
            };
            inbox
                .items
                .iter()
                .find(|it| it.item_id == input.item_id)
                .cloned()
                .ok_or(HIDDEN)
        })?;

        let src_dir = store.inbox_dir(&input.reference)?;
        let src_path = src_dir.join(format!("{}.bin", item_meta.item_id));
        let safe_name = sanitize_display_name(Some(&item_meta.name), &item_meta.item_id);
        let dst_rel_file = if dest_rel == "/" {
            format!("/{safe_name}")
        } else {
            format!("{dest_rel}/{safe_name}")
        };
        // 再次校验最终文件逻辑路径不受隐私/保险箱策略拦截
        let _ = store.logical(&dst_rel_file)?;
        let dst_fs_dir = nas_ops::resolve_nas_path(&dest_rel).map_err(|_| HIDDEN)?;
        let dst_fs_file = dst_fs_dir.join(&safe_name);
        if fs::symlink_metadata(&dst_fs_file).is_ok() {
            return Err(StatusCode::CONFLICT);
        }
        // 先尝试原子 rename，跨分区则安全复制（CREATE_NEW 防覆盖）再删暂存源文件
        if fs::rename(&src_path, &dst_fs_file).is_err() {
            let mut src_f = fs::File::open(&src_path).map_err(|_| IO_ERROR)?;
            let mut dst_f = new_private_file(&dst_fs_file).map_err(|_| IO_ERROR)?;
            if std::io::copy(&mut src_f, &mut dst_f).is_err() || dst_f.sync_all().is_err() {
                let _ = fs::remove_file(&dst_fs_file);
                return Err(IO_ERROR);
            }
            let _ = fs::remove_file(&src_path);
        }
        store.update(|ledger| {
            if let Some(g) = ledger
                .records
                .iter_mut()
                .find(|r| r.admin_ref == input.reference)
            {
                if let Kind::Drop(inbox) = &mut g.kind {
                    inbox.items.retain(|it| it.item_id != item_meta.item_id);
                }
            }
            Ok(json!({ "ok": true, "saved_path": dst_rel_file }))
        })
    })
    .await;
    reply(res)
}

/// 匿名上传确认页：仅在链接有效且未满额时展示，绝不暴露任何已有文件或路径。
pub async fn page(State(store): State<Arc<GrantStore>>, Path(id): Path<String>) -> Response {
    let ok = blocking(move || {
        let hash = digest(&id)?;
        store.locked(|ledger| {
            let g = ledger.lookup(&hash)?;
            match &g.kind {
                Kind::Drop(d) if d.used_files < d.max_files && d.used_bytes < d.max_total_bytes => {
                    Ok(())
                }
                _ => Err(HIDDEN),
            }
        })
    })
    .await;
    match ok {
        Ok(()) => secure(Html(PAGE).into_response()),
        Err(_) => secure((HIDDEN, "收件箱链接无效、已过期或已满额").into_response()),
    }
}

fn parse_content_length(headers: &HeaderMap) -> Api<u64> {
    let val = headers
        .get(header::CONTENT_LENGTH)
        .and_then(|v| v.to_str().ok())
        .ok_or(StatusCode::LENGTH_REQUIRED)?;
    let len = val
        .trim()
        .parse::<u64>()
        .map_err(|_| StatusCode::BAD_REQUEST)?;
    if len == 0 {
        return Err(StatusCode::BAD_REQUEST);
    }
    Ok(len)
}

/// RAII 预留守卫：只要上传未显式 commit，Drop 时自动清理 `.part` 文件并释放账本 pending 预留。
struct ReservationGuard {
    store: Arc<GrantStore>,
    item_id: String,
    part_path: PathBuf,
    committed: bool,
}

impl Drop for ReservationGuard {
    fn drop(&mut self) {
        if !self.committed {
            let _ = fs::remove_file(&self.part_path);
            let _ = self.store.locked(|ledger| {
                ledger.pending.remove(&self.item_id);
                Ok(())
            });
        }
    }
}

/// 匿名流式投递：强制有效 Content-Length、原子预留配额、流式复核长度、失败全回滚。
pub async fn upload(
    State(store): State<Arc<GrantStore>>,
    Path(id): Path<String>,
    request: Request,
) -> Response {
    let Ok(_slot) = UPLOAD_SLOTS.try_acquire() else {
        return secure(StatusCode::TOO_MANY_REQUESTS.into_response());
    };
    let (parts, body) = request.into_parts();
    let expected_len = match parse_content_length(&parts.headers) {
        Ok(n) => n,
        Err(st) => return secure(st.into_response()),
    };
    let raw_name = parts
        .headers
        .get("x-file-name")
        .and_then(|v| v.to_str().ok())
        .map(|s| s.to_string());

    // 阶段 1：原子校验配额并登记 pending 预留
    let store_res = store.clone();
    let id_clone = id.clone();
    let reserve = blocking(move || {
        let hash = digest(&id_clone)?;
        let new_id = item_id()?;
        let (admin_ref, inbox_dir) = store_res.locked(|ledger| {
            let g = ledger.lookup(&hash)?;
            let Kind::Drop(d) = &g.kind else {
                return Err(HIDDEN);
            };
            let in_flight_count = ledger
                .pending
                .values()
                .filter(|(r, _)| r == &g.admin_ref)
                .count() as u32;
            let in_flight_bytes: u64 = ledger
                .pending
                .values()
                .filter(|(r, _)| r == &g.admin_ref)
                .map(|(_, b)| *b)
                .sum();
            if expected_len > d.max_file_bytes {
                return Err(StatusCode::PAYLOAD_TOO_LARGE);
            }
            if d.used_files.saturating_add(in_flight_count) >= d.max_files {
                return Err(StatusCode::PAYLOAD_TOO_LARGE);
            }
            if d.used_bytes
                .saturating_add(in_flight_bytes)
                .saturating_add(expected_len)
                > d.max_total_bytes
            {
                return Err(StatusCode::PAYLOAD_TOO_LARGE);
            }
            if ledger.staged().saturating_add(expected_len) > STAGING_LIMIT {
                return Err(StatusCode::INSUFFICIENT_STORAGE);
            }
            let r = g.admin_ref.clone();
            ledger.pending.insert(new_id.clone(), (r.clone(), expected_len));
            Ok((r, PathBuf::new()))
        })?;
        let dir = match store_res.inbox_dir(&admin_ref) {
            Ok(d) => d,
            Err(e) => {
                let _ = store_res.locked(|l| {
                    l.pending.remove(&new_id);
                    Ok(())
                });
                return Err(e);
            }
        };
        let _ = inbox_dir;
        Ok((admin_ref, new_id, dir))
    })
    .await;

    let (admin_ref, new_item_id, inbox_dir) = match reserve {
        Ok(v) => v,
        Err(st) => return secure(st.into_response()),
    };

    let part_path = inbox_dir.join(format!("{new_item_id}.part"));
    // 成品名必须为 `{item_id}.bin`，与 grants::Ledger::recover() 重启一致性校验完全对齐。
    let final_path = inbox_dir.join(format!("{new_item_id}.bin"));
    let mut guard = ReservationGuard {
        store: store.clone(),
        item_id: new_item_id.clone(),
        part_path: part_path.clone(),
        committed: false,
    };

    // 阶段 2：流式 64 KiB 落盘，单 chunk 15 秒空闲超时防慢速占槽 DoS，并严格复核实际字节数
    let mut file = match new_private_file(&part_path) {
        Ok(f) => f,
        Err(_) => return secure(IO_ERROR.into_response()),
    };
    let mut written: u64 = 0;
    let mut stream = body.into_data_stream();
    while let Ok(next_item) = tokio::time::timeout(std::time::Duration::from_secs(15), stream.next()).await {
        let Some(chunk) = next_item else {
            break;
        };
        let Ok(bytes) = chunk else {
            return secure(StatusCode::BAD_REQUEST.into_response());
        };
        written = written.saturating_add(bytes.len() as u64);
        if written > expected_len {
            return secure(StatusCode::PAYLOAD_TOO_LARGE.into_response());
        }
        if file.write_all(&bytes).is_err() {
            return secure(IO_ERROR.into_response());
        }
    }
    if written != expected_len || file.sync_all().is_err() {
        return secure(StatusCode::REQUEST_TIMEOUT.into_response());
    }
    drop(file);

    // 阶段 3：原子重命名 + 账本持久化提交
    let display_name = sanitize_display_name(raw_name.as_deref(), &new_item_id);
    let commit_store = store.clone();
    let commit_id = new_item_id.clone();
    let commit_ref = admin_ref.clone();
    let p_part = part_path.clone();
    let p_final = final_path.clone();
    let commit = blocking(move || {
        if fs::rename(&p_part, &p_final).is_err() {
            return Err(IO_ERROR);
        }
        let res = commit_store.update(|ledger| {
            ledger.pending.remove(&commit_id);
            let g = ledger
                .records
                .iter_mut()
                .find(|r| r.admin_ref == commit_ref && r.live())
                .ok_or(HIDDEN)?;
            let Kind::Drop(d) = &mut g.kind else {
                return Err(HIDDEN);
            };
            if d.used_files >= d.max_files
                || d.used_bytes.saturating_add(written) > d.max_total_bytes
            {
                return Err(StatusCode::PAYLOAD_TOO_LARGE);
            }
            d.used_files += 1;
            d.used_bytes += written;
            d.items.push(Item {
                item_id: commit_id.clone(),
                name: display_name,
                bytes: written,
            });
            Ok(())
        });
        if res.is_err() {
            let _ = fs::remove_file(&p_final);
        }
        res
    })
    .await;

    match commit {
        Ok(()) => {
            guard.committed = true;
            secure((StatusCode::CREATED, Json(json!({ "ok": true }))).into_response())
        }
        Err(st) => secure(st.into_response()),
    }
}

#[cfg(all(test, unix))]
mod tests {
    use super::*;
    use crate::grants::tests::Fixture;
    use axum::body::Body;

    #[tokio::test]
    async fn dropbox_upload_quota_and_rollback() {
        let f = Fixture::new();
        let store = f.open();
        let created = store
            .issue(
                600,
                Kind::Drop(Inbox {
                    max_files: 1,
                    max_file_bytes: 10,
                    max_total_bytes: 10,
                    used_files: 0,
                    used_bytes: 0,
                    items: Vec::new(),
                }),
            )
            .unwrap();
        let id = created["id"].as_str().unwrap().to_string();

        // 1) 超出单文件配额必须返 413 且不占配额
        let over_req = Request::builder()
            .method("PUT")
            .header(header::CONTENT_LENGTH, "11")
            .body(Body::from("01234567890"))
            .unwrap();
        assert_eq!(
            upload(State(store.clone()), Path(id.clone()), over_req)
                .await
                .status(),
            StatusCode::PAYLOAD_TOO_LARGE
        );

        // 2) 声明长度与实际正文不符必须拒绝且回滚 pending
        let mismatch = Request::builder()
            .method("PUT")
            .header(header::CONTENT_LENGTH, "8")
            .body(Body::from("abc"))
            .unwrap();
        let st_mis = upload(State(store.clone()), Path(id.clone()), mismatch)
            .await
            .status();
        assert!(st_mis == StatusCode::BAD_REQUEST || st_mis == StatusCode::REQUEST_TIMEOUT);
        store
            .locked(|l| {
                assert!(l.pending.is_empty());
                Ok(())
            })
            .unwrap();

        // 3) 正常投递返回 201，重启重新打开 GrantStore 必须通过 recover() 校验，第二次满额返 413
        let ok_req = Request::builder()
            .method("PUT")
            .header(header::CONTENT_LENGTH, "5")
            .header("x-file-name", "notes%201.txt")
            .body(Body::from("hello"))
            .unwrap();
        assert_eq!(
            upload(State(store.clone()), Path(id.clone()), ok_req)
                .await
                .status(),
            StatusCode::CREATED
        );
        drop(store);
        let restarted = f.open();
        let second = Request::builder()
            .method("PUT")
            .header(header::CONTENT_LENGTH, "1")
            .body(Body::from("x"))
            .unwrap();
        assert_eq!(
            upload(State(restarted), Path(id), second).await.status(),
            StatusCode::PAYLOAD_TOO_LARGE
        );
    }
}
