//! 限时文件分享。管理入口只接受鉴权中间件注入的管理员身份；公开入口
//! 只认随机能力凭据，不继承 Cookie 权限，不读取保险箱会话，也不返回真实路径。
//!
//! GET 只做确认，预览器和 HEAD 请求不会扣次。POST 分两段：先在锁外做慢速
//! 口令校验，再拿隐私配置锁与账本锁复核授权、文件身份和余量。只有扣次落盘
//! 成功才把已校验的文件描述符交给响应流。断网不退下载次数，否则部分下载
//! 可以被反复重试，突破单次限制。响应流不再按文件名二次打开，也不整文件缓存。

use crate::{
    auth::AuthRole,
    grants::{admin, blocking, digest, hash_password, reply, revoke_kind, secure,
        verify_password, Api, GrantStore, Kind, Revoke, Share, HIDDEN, IO_ERROR},
    nas_ops,
};
use axum::{
    body::{to_bytes, Body, Bytes},
    extract::{FromRequest, Path, Request, State},
    http::{header, HeaderValue, StatusCode},
    response::{Html, IntoResponse, Response},
    routing::{get, post},
    Extension, Form, Json, Router,
};
use futures_util::stream;
use serde::Deserialize;
use serde_json::{json, Value};
use std::{fs::File, io, sync::Arc};
use tokio::io::AsyncReadExt;

const PAGE: &str = include_str!("web/share.html");

/// 只把这一组并入受 auth::guard 保护的管理路由。
pub fn admin_routes() -> Router<Arc<GrantStore>> {
    Router::new()
        .route("/api/share/create", post(create))
        .route("/api/share/list", get(list))
        .route("/api/share/revoke", post(revoke))
}

/// 公开短链单独合并，不能由需要 Hub 令牌的中间件拦住。
pub fn public_routes() -> Router<Arc<GrantStore>> {
    Router::new().route("/s/:id", get(page).post(download))
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Create {
    path: String,
    ttl_sec: u64,
    max_downloads: u32,
    password: Option<String>,
}

async fn issue(store: Arc<GrantStore>, input: Create) -> Api<Value> {
    if !(60..=604800).contains(&input.ttl_sec) || !(1..=100).contains(&input.max_downloads)
        || input.password.as_ref().is_some_and(|s| s.trim().is_empty() || s.len() > 256)
    {
        return Err(StatusCode::BAD_REQUEST);
    }
    blocking(move || {
        let password = match input.password {
            Some(plain) => {
                let _slot = store.passwords.try_acquire().map_err(|_| StatusCode::TOO_MANY_REQUESTS)?;
                Some(hash_password(&plain).map_err(|_| IO_ERROR)?)
            }
            None => None,
        };
        let _privacy = nas_ops::private_map_lock().lock().map_err(|_| IO_ERROR)?;
        let (rel_path, file) = store.open_nas(&input.path, false)?;
        let snapshot = GrantStore::snapshot(&file)?;
        store.issue(input.ttl_sec, Kind::Share(Share {
            rel_path, snapshot, max_downloads: input.max_downloads, used: 0, password,
        }))
    }).await
}

pub async fn create(
    State(store): State<Arc<GrantStore>>, role: Option<Extension<AuthRole>>, Json(input): Json<Create>,
) -> Response {
    if let Err(status) = admin(role) {
        return reply(Err(status));
    }
    reply(issue(store, input).await)
}

pub async fn list(State(store): State<Arc<GrantStore>>, role: Option<Extension<AuthRole>>) -> Response {
    if let Err(status) = admin(role) {
        return reply(Err(status));
    }
    reply(blocking(move || store.locked(|ledger| {
        let items: Vec<_> = ledger.records.iter().filter_map(|g| {
            let Kind::Share(s) = &g.kind else { return None };
            // 明列允许输出的字段，不能把授权结构体直接序列化给管理端。
            Some(json!({
                "ref":g.admin_ref, "rel_path":s.rel_path, "expires_at":g.expires_at,
                "max_downloads":s.max_downloads, "used":s.used,
                "has_password":s.password.is_some(), "revoked":g.revoked
            }))
        }).collect();
        Ok(json!({"ok":true,"items":items}))
    })).await)
}

pub async fn revoke(
    State(store): State<Arc<GrantStore>>, role: Option<Extension<AuthRole>>, Json(input): Json<Revoke>,
) -> Response {
    if let Err(status) = admin(role) {
        return reply(Err(status));
    }
    reply(revoke_kind(store, input, true).await)
}

fn unavailable() -> Response {
    secure((HIDDEN, "链接不可用或口令不正确，请联系分享者。").into_response())
}

fn available(kind: &Kind) -> Api<&Share> {
    match kind {
        Kind::Share(s) if s.used < s.max_downloads => Ok(s),
        _ => Err(HIDDEN),
    }
}

fn checked_file(store: &GrantStore, share: &Share) -> Api<File> {
    let (_, file) = store.open_nas(&share.rel_path, false)?;
    if GrantStore::snapshot(&file)? != share.snapshot {
        return Err(HIDDEN);
    }
    Ok(file)
}

pub async fn page(State(store): State<Arc<GrantStore>>, Path(id): Path<String>) -> Response {
    let result = blocking(move || {
        let hash = digest(&id)?;
        let _privacy = nas_ops::private_map_lock().lock().map_err(|_| IO_ERROR)?;
        store.locked(|ledger| {
            let s = available(&ledger.lookup(&hash)?.kind)?;
            checked_file(&store, s)?;
            Ok(s.password.is_some())
        })
    }).await;
    match result {
        // 模板只插入固定的布尔属性，不插入文件名、口令或 URL。
        Ok(required) => secure(Html(PAGE.replace("{{password_attr}}",
            if required { "required" } else { "disabled" })).into_response()),
        Err(_) => unavailable(),
    }
}

#[derive(Deserialize, Default)]
#[serde(deny_unknown_fields)]
struct Credentials {
    password: Option<String>,
}

/// 浏览器直接交给下载管理器，避免 JS 把大文件整体转换为 Blob。只接受
/// 一小段 JSON 或普通表单，禁止通过查询串传口令，防止进入访问日志。
async fn credentials(request: Request) -> Api<Credentials> {
    if request.uri().query().is_some() || request.headers().get("sec-fetch-site")
        .is_some_and(|value| value != "same-origin" && value != "none")
    {
        return Err(HIDDEN);
    }
    let (parts, body) = request.into_parts();
    let bytes = to_bytes(body, 4096).await.map_err(|_| HIDDEN)?;
    if bytes.is_empty() {
        return Ok(Credentials::default());
    }
    let json_type = parts.headers.get(header::CONTENT_TYPE).and_then(|h| h.to_str().ok())
        .and_then(|s| s.split(';').next()).is_some_and(|s| s.trim().eq_ignore_ascii_case("application/json"));
    if json_type {
        serde_json::from_slice(&bytes).map_err(|_| HIDDEN)
    } else {
        let req = Request::from_parts(parts, Body::from(bytes));
        Form::<Credentials>::from_request(req, &()).await.map(|f| f.0).map_err(|_| HIDDEN)
    }
}

fn take(store: &GrantStore, id: &str, password: Option<&str>) -> Api<(File, u64, String)> {
    let hash = digest(id)?;
    let saved = store.locked(|ledger| Ok(available(&ledger.lookup(&hash)?.kind)?.password.clone()))?;
    if let Some(saved) = saved {
        let plain = password
            .filter(|s| !s.is_empty() && s.len() <= 256)
            .ok_or(StatusCode::UNAUTHORIZED)?;
        let _slot = store.passwords.try_acquire().map_err(|_| StatusCode::TOO_MANY_REQUESTS)?;
        if !verify_password(plain, &saved) {
            return Err(StatusCode::UNAUTHORIZED);
        }
    }

    // 口令运算期间可能刚好撤销、耗尽或变成隐私文件。按相同锁顺序重新检查；
    // 授权不支持原地换口令，重建会使用新的随机摘要，不会沿用上次校验。
    let _privacy = nas_ops::private_map_lock().lock().map_err(|_| IO_ERROR)?;
    store.update(|ledger| {
        let reference = ledger.lookup(&hash)?.admin_ref.clone();
        let g = ledger.records.iter_mut().find(|g| g.admin_ref == reference).ok_or(HIDDEN)?;
        let Kind::Share(s) = &mut g.kind else { return Err(HIDDEN) };
        if s.used >= s.max_downloads {
            return Err(HIDDEN);
        }
        let file = checked_file(store, s)?;
        let name = s.rel_path.rsplit('/').next().ok_or(HIDDEN)?.to_owned();
        if g.expires_at <= chrono::Utc::now().timestamp() {
            return Err(HIDDEN);
        }
        s.used += 1;
        Ok((file, s.snapshot.len, name))
    })
}

fn attachment(file: File, len: u64, name: String) -> Response {
    // 始终限制到原始长度。若传输途中被截短则让连接报错而不是伪报完整下载。
    let source = tokio::fs::File::from_std(file);
    let chunks = stream::try_unfold((source, len), |(mut file, left)| async move {
        if left == 0 {
            return Ok::<_, io::Error>(None);
        }
        let mut chunk = vec![0; left.min(65536) as usize];
        let n = file.read(&mut chunk).await?;
        if n == 0 {
            return Err(io::Error::from(io::ErrorKind::UnexpectedEof));
        }
        chunk.truncate(n);
        Ok(Some((Bytes::from(chunk), (file, left - n as u64))))
    });
    // RFC 5987 编码只使用 ASCII 百分号序列，任何原始文件名都不能插入响应头。
    let encoded = name.bytes().map(|b| format!("%{b:02X}")).collect::<String>();
    let disposition = format!("attachment; filename=\"download\"; filename*=UTF-8''{encoded}");
    let mut response = Response::new(Body::from_stream(chunks));
    let headers = response.headers_mut();
    headers.insert(header::CONTENT_TYPE, HeaderValue::from_static("application/octet-stream"));
    headers.insert(header::CONTENT_LENGTH, HeaderValue::from(len));
    headers.insert(header::CONTENT_DISPOSITION, HeaderValue::from_str(&disposition)
        .unwrap_or_else(|_| HeaderValue::from_static("attachment")));
    secure(response)
}

pub async fn download(State(store): State<Arc<GrantStore>>, Path(id): Path<String>, request: Request) -> Response {
    let sec = request.extensions().get::<Arc<crate::security::SecurityGuard>>().cloned();
    let client_ip = request
        .extensions()
        .get::<axum::extract::ConnectInfo<std::net::SocketAddr>>()
        .map(|c| c.0.ip());
    let Ok(credentials) = credentials(request).await else { return unavailable() };
    match blocking(move || take(&store, &id, credentials.password.as_deref())).await {
        Ok((file, len, name)) => attachment(file, len, name),
        Err(StatusCode::TOO_MANY_REQUESTS) => secure(StatusCode::TOO_MANY_REQUESTS.into_response()),
        Err(StatusCode::UNAUTHORIZED) => {
            // 口令错误计入 IP 暴力破解封禁，对外仍统一返回模糊 404 防枚举
            if let (Some(guard), Some(ip)) = (sec, client_ip) {
                guard.record_auth_failure(ip, "share_bad_password");
            }
            unavailable()
        }
        Err(_) => unavailable(),
    }
}

#[cfg(all(test, unix))]
mod tests {
    use super::*;
    use crate::grants::tests::Fixture;
    use std::fs;

    async fn once(f: &Fixture, store: Arc<GrantStore>) -> String {
        fs::write(f.0.join("nas/测试.txt"), b"abc").unwrap();
        let result = issue(store, Create {
            path: "/测试.txt".into(), ttl_sec: 600, max_downloads: 1, password: None,
        }).await.unwrap();
        let id = result["id"].as_str().unwrap().to_string();
        let raw = fs::read_to_string(f.0.join("service/grants.json")).unwrap();
        assert!(!raw.contains(&id));
        assert!(raw.contains(&digest(&id).unwrap()));
        id
    }

    #[tokio::test(flavor = "multi_thread", worker_threads = 4)]
    async fn hundred_downloads_one_winner_and_restart() {
        let f = Fixture::new();
        let store = f.open();
        let id = once(&f, store.clone()).await;
        let preview = page(State(store.clone()), Path(id.clone())).await;
        assert_eq!(preview.status(), StatusCode::OK);
        assert!(!std::str::from_utf8(&to_bytes(preview.into_body(), 32768).await.unwrap())
            .unwrap().contains("测试.txt"));
        let gate = Arc::new(tokio::sync::Barrier::new(100));
        let mut tasks = Vec::new();
        for _ in 0..100 {
            let (store, id, gate) = (store.clone(), id.clone(), gate.clone());
            tasks.push(tokio::spawn(async move {
                gate.wait().await;
                download(State(store), Path(id), Request::new(Body::empty())).await
            }));
        }
        let mut successes = 0;
        for task in tasks {
            let response = task.await.unwrap();
            if response.status() == StatusCode::OK {
                assert_eq!(response.headers()[header::CACHE_CONTROL], "no-store");
                assert_eq!(&to_bytes(response.into_body(), 3).await.unwrap()[..], b"abc");
                successes += 1;
            } else {
                assert_eq!(response.status(), HIDDEN);
            }
        }
        assert_eq!(successes, 1);
        drop(store);
        let restarted = f.open();
        assert!(take(&restarted, &id, None).is_err());
        restarted.locked(|ledger| {
            assert!(matches!(&ledger.records[0].kind, Kind::Share(s) if s.used == 1));
            Ok(())
        }).unwrap();
    }

    #[tokio::test]
    async fn replacement_with_same_size_is_rejected() {
        let f = Fixture::new();
        let store = f.open();
        let id = once(&f, store.clone()).await;
        fs::write(f.0.join("nas/other"), b"xyz").unwrap();
        fs::rename(f.0.join("nas/other"), f.0.join("nas/测试.txt")).unwrap();
        assert!(take(&store, &id, None).is_err());
        assert_eq!(page(State(store), Path(id)).await.status(), HIDDEN);
    }

    #[tokio::test]
    async fn json_and_form_password() {
        for (mime, body) in [("application/json", r#"{"password":"a+b"}"#),
                             ("application/x-www-form-urlencoded", "password=a%2Bb")] {
            let req = Request::builder().method("POST").header(header::CONTENT_TYPE, mime)
                .body(Body::from(body)).unwrap();
            assert_eq!(credentials(req).await.unwrap().password.as_deref(), Some("a+b"));
        }
    }
}
