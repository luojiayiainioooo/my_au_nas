//! 所有入口先鉴权再提取 JSON。局域网沿用 401，公网沿用隐藏式 404；
//! 凭据、角色和签名来自同一份配置快照，业务处理器不能自行放宽权限。
use crate::security::{constant_time_eq, sha256_hex, verify_hmac_signature, SecurityGuard};
use crate::{backup, load_env, AppState};
use axum::body::Body;
use axum::extract::{ConnectInfo, Request, State};
use axum::http::{header, HeaderMap, Method, StatusCode};
use axum::middleware::Next;
use axum::response::{IntoResponse, Response};
use axum::Json;
use serde_json::json;
use std::net::SocketAddr;
use std::sync::Arc;
use tokio::sync::Semaphore;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum AuthRole {
    Admin,
    Viewer,
}

/// 只有本模块可以构造；恢复处理器不能仅凭普通管理员令牌执行。
#[derive(Clone, Copy)]
pub struct SignedAdmin(());

#[derive(Clone)]
pub struct Gate {
    security: Arc<SecurityGuard>,
    tls_conn_sem: Arc<Semaphore>,
    strict_hmac: bool,
    tls: bool,
    config: fn() -> Arc<std::collections::HashMap<String, String>>,
}

impl Gate {
    pub fn new(state: &AppState, tls: bool) -> Self {
        Self {
            security: state.security.clone(),
            tls_conn_sem: state.tls_conn_sem.clone(),
            strict_hmac: state.strict_hmac,
            tls,
            config: load_env,
        }
    }
}

/// X-Hub-Token 与 OpenList 自己的 Authorization 可以共存。显式 Hub 凭据错误时
/// 不再尝试 Cookie，防止访客请求意外继承浏览器中管理员的权限。
fn identify(headers: &HeaderMap, cookie_ok: bool, admin: &str, viewer: &str) -> Option<AuthRole> {
    if admin.trim().is_empty() || (!viewer.is_empty() && constant_time_eq(admin, viewer))
        || headers.get_all("x-hub-token").iter().count() > 1 {
        return None;
    }
    let token = if let Some(h) = headers.get("x-hub-token") {
        h.to_str().ok()?.trim()
    } else if let Some(t) = headers.get(header::AUTHORIZATION)
        .and_then(|h| h.to_str().ok()).and_then(|s| s.trim().strip_prefix("Bearer ")) {
        t
    } else if cookie_ok {
        headers.get(header::COOKIE)?.to_str().ok()?.split(';')
            .find_map(|part| part.trim().strip_prefix("hub_token="))?
    } else {
        return None;
    };
    if constant_time_eq(token, admin) {
        Some(AuthRole::Admin)
    } else if !viewer.trim().is_empty() && constant_time_eq(token, viewer) {
        Some(AuthRole::Viewer)
    } else {
        None
    }
}

/// 只列可核实语义的读操作。/api/stream 虽然是 GET，却能唤醒或关闭电脑。
pub(crate) fn viewer_allowed(method: &Method, path: &str) -> bool {
    match method.as_str() {
        "GET" | "HEAD" => matches!(path, "/api/ping" | "/api/status" | "/api/nas/thumb"
            | "/api/nas/pdf/meta" | "/api/nas/pdf/page")
            || path.starts_with("/nas/d/") || path.starts_with("/nas/p/"),
        "POST" => matches!(path, "/nas/api/fs/list" | "/nas/api/fs/search" | "/nas/api/fs/get" | "/api/mcp"),
        _ => false,
    }
}

fn denied(tls: bool) -> Response {
    if tls {
        StatusCode::NOT_FOUND.into_response()
    } else {
        (StatusCode::UNAUTHORIZED, Json(json!({"error": "unauthorized"}))).into_response()
    }
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct TlsMode(pub bool);

/// 全站最外层网络防线：在受保护路由与公开能力短链（`/s/:id`、`/d/:id`）合并后统一执行，
/// 保证已被封禁的公网 IP（含 IPv6 /64 桶）及 TLS 128 并发连接闸门绝不可被公开路由绕过，
/// 并将 `Arc<SecurityGuard>` 与 `TlsMode` 注入请求扩展，供分享口令校验失败与反代 Cookie Secure 标志使用。
pub async fn outer_net_guard(
    State(state): State<Gate>,
    ConnectInfo(addr): ConnectInfo<SocketAddr>,
    mut req: Request,
    next: Next,
) -> Response {
    let ip = addr.ip();
    if state.security.is_ip_banned(ip) {
        return StatusCode::TOO_MANY_REQUESTS.into_response();
    }
    let _permit = if state.tls {
        let Ok(permit) = state.tls_conn_sem.clone().try_acquire_owned() else {
            return StatusCode::SERVICE_UNAVAILABLE.into_response();
        };
        Some(permit)
    } else {
        None
    };
    req.extensions_mut().insert(state.security.clone());
    req.extensions_mut().insert(TlsMode(state.tls));
    next.run(req).await
}

pub async fn guard(
    State(state): State<Gate>,
    ConnectInfo(addr): ConnectInfo<SocketAddr>,
    mut req: Request,
    next: Next,
) -> Response {
    let tls = state.tls;
    let ip = addr.ip();
    if state.security.is_ip_banned(ip) {
        return StatusCode::TOO_MANY_REQUESTS.into_response();
    }
    let _permit = if tls && req.extensions().get::<Arc<SecurityGuard>>().is_none() {
        let Ok(permit) = state.tls_conn_sem.clone().try_acquire_owned() else {
            return StatusCode::SERVICE_UNAVAILABLE.into_response();
        };
        Some(permit)
    } else {
        None
    };
    let path = req.uri().path();
    if !tls && path == "/api/ping" && matches!(req.method().as_str(), "GET" | "HEAD") {
        // 公开探活不清空失败计数。
        return next.run(req).await;
    }
    let backup_route = path.starts_with("/api/hub/backup/");
    let cookie_ok = !tls && !backup_route && !path.starts_with("/api/ai/")
        && !path.starts_with("/api/mcp")
        && !path.starts_with("/api/edge/")
        && !path.starts_with("/api/share/")
        && !path.starts_with("/api/drop/")
        && !path.starts_with("/api/nas/upload/")
        && !path.starts_with("/nas/") && path != "/nas";
    let env = (state.config)();
    let credential = |key: &str| env.get(key).map(String::as_str).unwrap_or("");
    let Some(role) = identify(req.headers(), cookie_ok, credential("HUB_API_TOKEN"),
                              credential("HUB_VIEWER_TOKEN")) else {
        state.security.record_auth_failure(ip, "invalid_or_missing_token");
        return denied(tls);
    };
    if role == AuthRole::Viewer {
        if !viewer_allowed(req.method(), path) {
            return StatusCode::FORBIDDEN.into_response();
        }
        // 本地缩略图和 PDF 不经过反代，也不能读取回收站及保险箱。
        if path.starts_with("/api/nas/") {
            let Ok(axum::extract::Query(q)) =
                axum::extract::Query::<std::collections::HashMap<String, String>>::try_from_uri(req.uri())
            else { return StatusCode::BAD_REQUEST.into_response() };
            if !q.get("path").is_some_and(|p| !crate::nas_ops::is_path_always_protected(p)) {
                return StatusCode::FORBIDDEN.into_response();
            }
        }
        req.headers_mut().remove("x-vault-session");
    }
    // 同时存在两类凭据时，只允许上游看到自己的 Authorization。
    if req.headers().get(header::AUTHORIZATION).and_then(|v| v.to_str().ok())
        .and_then(|s| s.trim().strip_prefix("Bearer "))
        .is_some_and(|v| constant_time_eq(v, credential("HUB_API_TOKEN"))
            || constant_time_eq(v, credential("HUB_VIEWER_TOKEN"))) {
        req.headers_mut().remove(header::AUTHORIZATION);
    }
    req.extensions_mut().insert(role);
    // 配置备份包含隐私口令摘要。即使在局域网，也必须真正验签，不能只判断开关。
    if backup_route && !state.strict_hmac {
        return StatusCode::FORBIDDEN.into_response();
    }
    let mut req = if (tls && state.strict_hmac) || backup_route {
        let secret = credential("HUB_HMAC_SECRET");
        if secret.trim().is_empty() {
            state.security.record_auth_failure(ip, "hmac_secret_not_configured");
            return denied(tls);
        }
        // 只持有拥有所有权的头字段副本，不把 Request（正文不可共享）的引用跨过 await。
        let (ts_str, nonce, sig, declared) = {
            let text = |name: &str| req.headers().get(name).and_then(|v| v.to_str().ok())
                .unwrap_or("").trim().to_owned();
            (text("x-timestamp"), text("x-nonce"), text("x-signature"), text("x-content-sha256"))
        };
        let method = req.method().as_str().to_owned();
        let target = req.uri().path_and_query().map(|pq| pq.as_str())
            .unwrap_or(req.uri().path()).to_owned();
        let path = req.uri().path();
        let streaming = matches!(path, "/nas/api/fs/put" | "/nas/api/fs/form" | "/nas/dav")
            || path.starts_with("/nas/dav/");
        let (digest, rebuilt) = if streaming && declared == "STREAMING" {
            (declared, req)
        } else {
            let limit = if backup_route { backup::LIMIT } else { 256 * 1024 };
            let (parts, body) = req.into_parts();
            let Ok(bytes) = axum::body::to_bytes(body, limit).await else {
                return StatusCode::PAYLOAD_TOO_LARGE.into_response();
            };
            let digest = sha256_hex(&bytes);
            if !declared.is_empty() && !constant_time_eq(&digest, &declared.to_ascii_lowercase()) {
                state.security.record_auth_failure(ip, "body_sha256_mismatch");
                return denied(tls);
            }
            (digest, Request::from_parts(parts, Body::from(bytes)))
        };
        // 先验签再占用 nonce，避免错误签名消耗正常请求的重放窗口。
        if !verify_hmac_signature(secret, &method, &target, &ts_str, &nonce, &digest, &sig)
            || !ts_str.parse::<i64>().is_ok_and(|ts| state.security.check_and_store_nonce(ts, &nonce).is_ok())
        {
            state.security.record_auth_failure(ip, "hmac_or_replay_failed");
            return denied(tls);
        }
        rebuilt
    } else {
        req
    };
    if backup_route && role == AuthRole::Admin && state.strict_hmac {
        req.extensions_mut().insert(SignedAdmin(()));
    }
    // 低权限访客不能通过交替发送只读请求清空管理员的失败窗口。
    if role == AuthRole::Admin {
        state.security.record_auth_success(ip);
    }
    let mut response = next.run(req).await;
    if tls {
        SecurityGuard::attach_security_headers(response.headers_mut());
    }
    response
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn credentials_fail_closed_and_viewer_cannot_inherit_admin_cookie() {
        let mut h = HeaderMap::new();
        h.insert(header::COOKIE, "hub_token=admin".parse().unwrap());
        assert_eq!(identify(&h, false, "admin", "guest"), None);
        assert_eq!(identify(&h, true, "admin", ""), Some(AuthRole::Admin));
        h.insert("x-hub-token", "guest".parse().unwrap());
        assert_eq!(identify(&h, true, "admin", ""), None);
        assert_eq!(identify(&h, true, "", "guest"), None);
        assert_eq!(identify(&h, true, "admin", "guest"), Some(AuthRole::Viewer));
        h.append("x-hub-token", "admin".parse().unwrap());
        assert_eq!(identify(&h, true, "admin", "guest"), None);
    }

    #[test]
    fn viewer_uses_method_and_path_together() {
        assert!(viewer_allowed(&Method::POST, "/nas/api/fs/search"));
        assert!(viewer_allowed(&Method::GET, "/nas/d/books/file.pdf"));
        for path in ["/api/stream", "/suite/adguard/", "/api/hub/backup/export",
                     "/nas/api/admin/user/list", "/api/nas/private/list", "/api/ai/events"] {
            assert!(!viewer_allowed(&Method::GET, path));
        }
        assert!(!viewer_allowed(&Method::PUT, "/nas/d/books/file.pdf"));
        assert!(!viewer_allowed(&Method::POST, "/nas/api/fs/remove"));
    }

    /// 走真实 Axum 提取链。测试来源使用文档网段，回环地址本来就不参加封禁。
    #[tokio::test]
    async fn malformed_json_is_counted_before_extraction() {
        use axum::{middleware, routing::post, Extension, Router};
        let log = std::env::temp_dir().join(format!("hub-auth-{}-{}", std::process::id(), crate::nas_ops::next_sequence()));
        let security = Arc::new(SecurityGuard::new(log.clone()));
        let gate = Gate {
            security: security.clone(),
            tls_conn_sem: Arc::new(Semaphore::new(2)),
            strict_hmac: true,
            tls: false,
            config: || Arc::new(std::collections::HashMap::from([
                ("HUB_API_TOKEN".to_owned(), "test-admin".to_owned()),
                ("HUB_VIEWER_TOKEN".to_owned(), "test-viewer".to_owned()),
                ("HUB_HMAC_SECRET".to_owned(), "test-only-signing-key".to_owned()),
            ])),
        };
        let addr = SocketAddr::from(([192, 0, 2, 5], 18000));
        let app = Router::new()
            .route("/write", post(|_: Json<serde_json::Value>| async { StatusCode::OK }))
            .route("/api/hub/backup/restore", post(|_: Extension<SignedAdmin>| async { StatusCode::OK }))
            .layer(middleware::from_fn_with_state(gate, guard))
            .layer(Extension(ConnectInfo(addr)));
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let base = format!("http://{}", listener.local_addr().unwrap());
        let task = tokio::spawn(async move {
            axum::serve(listener, app).await.unwrap();
        });
        let client = reqwest::Client::builder().no_proxy().timeout(std::time::Duration::from_secs(5))
            .build().unwrap();
        let write = || client.post(format!("{base}/write")).header("content-type", "application/json").body("{");
        assert_eq!(write().header("x-hub-token", "test-viewer").send().await.unwrap().status(), StatusCode::FORBIDDEN);
        assert_eq!(write().header("x-hub-token", "test-admin").send().await.unwrap().status(), StatusCode::BAD_REQUEST);
        // 验证真正的签名准入，不调用磁盘恢复。第一次应通过，重复相同 nonce 时必须失败。
        use hmac::{Hmac, Mac};
        let ts = chrono::Utc::now().timestamp().to_string();
        let nonce = "test-nonce";
        let path = "/api/hub/backup/restore";
        let hash = sha256_hex(b"{}");
        let mut mac = Hmac::<sha2::Sha256>::new_from_slice(b"test-only-signing-key").unwrap();
        mac.update(format!("POST|{path}|{ts}|{nonce}|{hash}").as_bytes());
        let signature = hex::encode(mac.finalize().into_bytes());
        let restore = || client.post(format!("{base}{path}")).header("x-hub-token", "test-admin").body("{}");
        let signed = || restore().header("x-timestamp", ts.as_str()).header("x-nonce", nonce)
            .header("x-signature", signature.as_str()).header("x-content-sha256", hash.as_str());
        assert_eq!(restore().send().await.unwrap().status(), StatusCode::UNAUTHORIZED);
        assert_eq!(signed().send().await.unwrap().status(), StatusCode::OK);
        assert_eq!(signed().send().await.unwrap().status(), StatusCode::UNAUTHORIZED);
        for _ in 0..4 {
            assert_eq!(write().send().await.unwrap().status(), StatusCode::UNAUTHORIZED);
        }
        assert!(security.is_ip_banned(addr.ip()));
        assert_eq!(write().send().await.unwrap().status(), StatusCode::TOO_MANY_REQUESTS);
        task.abort();
        std::fs::remove_file(log).unwrap();
    }
}
