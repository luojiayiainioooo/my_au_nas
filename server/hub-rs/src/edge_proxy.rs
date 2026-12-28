//! 户外边缘 HTTP 子路径反向代理（`/edge-proxy/:app_id` 与 `/edge-proxy/:app_id/*path`）。
//!
//! 职责边界与安全不变式（已通过独立红队审计并清零全部高/中危项）：
//! 1. **隐身 404**：未知 `app_id`、非 `http_proxy` 类型或已禁用应用一律返回空正文 `404 Not Found`。
//! 2. **原始编码路径防走私与防穿越**：直接基于 `req.uri().path()` 保留原始 `%xx` 编码，
//!    严格拒绝 `..`、`\`、控制字符及 `%2e`/`%2f`/`%5c`，杜绝 Path-to-Query/Fragment 走私。
//! 3. **双向 Cookie 与凭据强隔离**：
//!    - 请求侧无论 `public_mode` 真假，统一合并并彻底剥离 `hub_token` 及所有 `edge_tok_*`；
//!    - 响应侧丢弃上游返回的 `hub_token` / `edge_tok_*`，其余 `Set-Cookie` 剥离 `Domain=`、
//!      重写 `Path=/edge-proxy/{app_id}` 并在 TLS 下强制追加 `; Secure`；
//!    - 网关自带 Cookie 在 TLS 下自动附加 `; Secure`，且 `?edge_token=` 首次校验后立即 302 剥离。
//! 4. **防双头欺骗、动态逐跳头与慢速请求体 DoS**：
//!    - 强制剥离客户端伪造的 `X-Real-IP` / `X-Forwarded-*` 及 `Connection` 声明的动态逐跳头；
//!    - 占槽后读取请求体包裹 15 秒超时，超时返 `408` 并立即归还并发槽位。

use crate::auth::TlsMode;
use crate::edge_gateway::{self, EdgeAppRecord};
use crate::security::SecurityGuard;
use axum::body::{to_bytes, Body};
use axum::extract::{ConnectInfo, Path, Request};
use axum::http::header::{HeaderName, HeaderValue};
use axum::http::{header, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::any;
use axum::{Extension, Router};
use futures_util::TryStreamExt;
use std::collections::HashSet;
use std::net::SocketAddr;
use std::sync::{Arc, OnceLock};
use std::time::Duration;

const MAX_REQ_BODY_BYTES: usize = 16 * 1024 * 1024;
const REQ_BODY_READ_TIMEOUT: Duration = Duration::from_secs(15);
const UPSTREAM_TIMEOUT: Duration = Duration::from_secs(30);

fn proxy_client() -> &'static reqwest::Client {
    static CLIENT: OnceLock<reqwest::Client> = OnceLock::new();
    CLIENT.get_or_init(|| {
        reqwest::Client::builder()
            .no_proxy()
            .tcp_nodelay(true)
            .pool_max_idle_per_host(8)
            .redirect(reqwest::redirect::Policy::none())
            .connect_timeout(Duration::from_secs(5))
            .timeout(UPSTREAM_TIMEOUT)
            .build()
            .expect("无法创建 edge_proxy 反代客户端")
    })
}

pub fn routes() -> Router {
    Router::new()
        .route("/edge-proxy/:app_id", any(handle_root))
        .route("/edge-proxy/:app_id/", any(handle_root))
        .route("/edge-proxy/:app_id/*rest", any(handle_sub))
}

async fn handle_root(
    Path(app_id): Path<String>,
    ConnectInfo(peer): ConnectInfo<SocketAddr>,
    security: Option<Extension<Arc<SecurityGuard>>>,
    tls_mode: Option<Extension<TlsMode>>,
    req: Request,
) -> Response {
    forward(app_id, peer, security, tls_mode.map(|e| e.0.0).unwrap_or(false), req).await
}

async fn handle_sub(
    Path((app_id, _rest)): Path<(String, String)>,
    ConnectInfo(peer): ConnectInfo<SocketAddr>,
    security: Option<Extension<Arc<SecurityGuard>>>,
    tls_mode: Option<Extension<TlsMode>>,
    req: Request,
) -> Response {
    forward(app_id, peer, security, tls_mode.map(|e| e.0.0).unwrap_or(false), req).await
}

fn is_static_hop_or_spoofable(name: &str, is_request: bool) -> bool {
    let hop = matches!(
        name,
        "connection"
            | "keep-alive"
            | "proxy-authenticate"
            | "proxy-authorization"
            | "te"
            | "trailers"
            | "transfer-encoding"
            | "upgrade"
            | "host"
            | "content-length"
    );
    if hop {
        return true;
    }
    if is_request {
        matches!(
            name,
            "x-edge-token"
                | "x-real-ip"
                | "x-forwarded-for"
                | "x-forwarded-host"
                | "x-forwarded-proto"
                | "x-forwarded-prefix"
        )
    } else {
        false
    }
}

fn collect_connection_headers(headers: &axum::http::HeaderMap) -> HashSet<String> {
    let mut set = HashSet::new();
    for val in headers.get_all(header::CONNECTION) {
        if let Ok(s) = val.to_str() {
            for token in s.split(',') {
                let t = token.trim().to_ascii_lowercase();
                if !t.is_empty() {
                    set.insert(t);
                }
            }
        }
    }
    set
}

fn collect_reqwest_connection_headers(headers: &reqwest::header::HeaderMap) -> HashSet<String> {
    let mut set = HashSet::new();
    for val in headers.get_all(reqwest::header::CONNECTION) {
        if let Ok(s) = val.to_str() {
            for token in s.split(',') {
                let t = token.trim().to_ascii_lowercase();
                if !t.is_empty() {
                    set.insert(t);
                }
            }
        }
    }
    set
}

/// 从原始编码 URI path 中安全提取 `/edge-proxy/{app_id}` 之后的子路径（保留 `%xx`，拒绝穿越与非法字符）。
fn extract_safe_raw_subpath(raw_uri_path: &str, app_id: &str) -> Option<String> {
    let prefix = format!("/edge-proxy/{app_id}");
    let tail = raw_uri_path.strip_prefix(&prefix)?;
    if !tail.is_empty() && !tail.starts_with('/') {
        return None;
    }
    let normalized = if tail.is_empty() { "/" } else { tail };
    if normalized.contains('\\')
        || normalized.contains('?')
        || normalized.contains('#')
        || normalized.bytes().any(|b| b < 0x20 || b == 0x7f)
    {
        return None;
    }
    let lower = normalized.to_ascii_lowercase();
    if lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c") {
        return None;
    }
    for seg in normalized.split('/') {
        if seg == ".." || seg == "." {
            return None;
        }
    }
    Some(normalized.to_string())
}

fn cookie_name(app_id: &str) -> String {
    format!("edge_tok_{app_id}")
}

fn extract_cookie_token(headers: &axum::http::HeaderMap, name: &str) -> Option<String> {
    for val in headers.get_all(header::COOKIE) {
        let Ok(s) = val.to_str() else { continue };
        for part in s.split(';') {
            if let Some((k, v)) = part.trim().split_once('=') {
                if k.trim() == name {
                    let tok = v.trim();
                    if !tok.is_empty() {
                        return Some(tok.to_string());
                    }
                }
            }
        }
    }
    None
}

/// 无论 `public_mode` 真假，统一剥离 `hub_token` 与所有 `edge_tok_*` 网关 Cookie，防止跨应用或管理员凭据泄露。
fn sanitize_request_cookies(headers: &axum::http::HeaderMap) -> Option<String> {
    let mut kept = Vec::new();
    for val in headers.get_all(header::COOKIE) {
        let Ok(s) = val.to_str() else { continue };
        for part in s.split(';') {
            let trimmed = part.trim();
            if trimmed.is_empty() {
                continue;
            }
            if let Some((k, _)) = trimmed.split_once('=') {
                let kl = k.trim().to_ascii_lowercase();
                if kl == "hub_token" || kl.starts_with("edge_tok_") {
                    continue;
                }
            }
            kept.push(trimmed.to_string());
        }
    }
    if kept.is_empty() {
        None
    } else {
        Some(kept.join("; "))
    }
}

/// 净化上游返回的 `Set-Cookie`：丢弃 `hub_token` / `edge_tok_*`，其余重写 `Path=/edge-proxy/{app_id}`、剥离 `Domain=`、TLS 下强制 `Secure`。
fn sanitize_upstream_set_cookie(raw: &str, app_id: &str, is_tls: bool) -> Option<String> {
    let mut parts = raw.split(';');
    let first = parts.next()?.trim();
    let (name, _) = first.split_once('=')?;
    let name_l = name.trim().to_ascii_lowercase();
    if name_l.is_empty() || name_l == "hub_token" || name_l.starts_with("edge_tok_") {
        return None;
    }
    let mut attrs = vec![first.to_string()];
    let mut has_secure = false;
    for attr in parts {
        let a = attr.trim();
        if a.is_empty() {
            continue;
        }
        let al = a.to_ascii_lowercase();
        if al.starts_with("path=") || al.starts_with("domain=") {
            continue;
        }
        if al == "secure" {
            has_secure = true;
        }
        attrs.push(a.to_string());
    }
    attrs.push(format!("Path=/edge-proxy/{app_id}"));
    if is_tls && !has_secure {
        attrs.push("Secure".to_string());
    }
    Some(attrs.join("; "))
}

fn split_edge_token_query(query: &str) -> (Option<String>, String) {
    let mut token = None;
    let mut kept = Vec::new();
    for pair in query.split('&') {
        if pair.is_empty() {
            continue;
        }
        if let Some((k, v)) = pair.split_once('=') {
            if k == "edge_token" {
                let v = v.trim();
                if !v.is_empty() {
                    token = Some(v.to_string());
                }
                continue;
            }
        }
        kept.push(pair);
    }
    (token, kept.join("&"))
}

fn extract_bearer(val: &HeaderValue) -> Option<&str> {
    let s = val.to_str().ok()?.trim();
    let (scheme, rest) = s.split_once(' ')?;
    if scheme.eq_ignore_ascii_case("bearer") {
        let tok = rest.trim();
        if !tok.is_empty() {
            return Some(tok);
        }
    }
    None
}

fn authenticate_private(rec: &EdgeAppRecord, req: &Request) -> Result<Option<String>, ()> {
    let headers = req.headers();
    let edge_hdrs: Vec<_> = headers.get_all("x-edge-token").iter().collect();
    if !edge_hdrs.is_empty() {
        if edge_hdrs.len() > 1 {
            return Err(());
        }
        let provided = edge_hdrs[0].to_str().unwrap_or("").trim();
        return if edge_gateway::EdgeGatewayStore::verify_app_token(rec, provided) {
            Ok(None)
        } else {
            Err(())
        };
    }

    if let Some(auth) = headers.get(header::AUTHORIZATION) {
        if let Some(tok) = extract_bearer(auth) {
            if edge_gateway::EdgeGatewayStore::verify_app_token(rec, tok) {
                return Ok(None);
            }
        }
    }

    let cname = cookie_name(&rec.id);
    if let Some(tok) = extract_cookie_token(headers, &cname) {
        if edge_gateway::EdgeGatewayStore::verify_app_token(rec, &tok) {
            return Ok(None);
        }
    }

    if let Some(q) = req.uri().query() {
        let (q_tok, _) = split_edge_token_query(q);
        if let Some(tok) = q_tok {
            if edge_gateway::EdgeGatewayStore::verify_app_token(rec, &tok) {
                return Ok(Some(tok));
            }
        }
    }

    Err(())
}

async fn forward(
    app_id: String,
    peer: SocketAddr,
    security: Option<Extension<Arc<SecurityGuard>>>,
    is_tls: bool,
    req: Request,
) -> Response {
    let Some(Extension(security)) = security else {
        return StatusCode::NOT_FOUND.into_response();
    };
    if !edge_gateway::is_valid_app_id(&app_id) {
        return StatusCode::NOT_FOUND.into_response();
    }
    let Some(raw_subpath) = extract_safe_raw_subpath(req.uri().path(), &app_id) else {
        return StatusCode::NOT_FOUND.into_response();
    };
    let store = edge_gateway::global();
    let Some(rec) = store.get_enabled(&app_id, "http_proxy") else {
        return StatusCode::NOT_FOUND.into_response();
    };
    let Ok(upstream_addr) = rec.upstream.parse::<SocketAddr>() else {
        return StatusCode::NOT_FOUND.into_response();
    };
    let env = crate::load_env();
    let extra_blocked = edge_gateway::extra_blocked_hub_ports(&env);
    if !edge_gateway::is_allowed_upstream_addr(upstream_addr, &extra_blocked) {
        return StatusCode::NOT_FOUND.into_response();
    }

    let ip = peer.ip();
    if !rec.public_mode {
        match authenticate_private(&rec, &req) {
            Ok(Some(fresh_token)) => {
                let (_, clean_q) = split_edge_token_query(req.uri().query().unwrap_or(""));
                let clean_path = format!("/edge-proxy/{app_id}{raw_subpath}");
                let loc = if clean_q.is_empty() {
                    clean_path
                } else {
                    format!("{clean_path}?{clean_q}")
                };
                let cname = cookie_name(&app_id);
                let secure_flag = if is_tls { "; Secure" } else { "" };
                let cookie_val = format!(
                    "{cname}={fresh_token}; Path=/edge-proxy/{app_id}; HttpOnly; SameSite=Lax{secure_flag}; Max-Age=43200"
                );
                security.record_auth_success(ip);
                let mut resp = StatusCode::FOUND.into_response();
                if let Ok(v) = HeaderValue::from_str(&loc) {
                    resp.headers_mut().insert(header::LOCATION, v);
                }
                if let Ok(v) = HeaderValue::from_str(&cookie_val) {
                    resp.headers_mut().insert(header::SET_COOKIE, v);
                }
                return resp;
            }
            Ok(None) => {
                security.record_auth_success(ip);
            }
            Err(()) => {
                security.record_auth_failure(ip, "edge_proxy_auth_failed");
                return StatusCode::NOT_FOUND.into_response();
            }
        }
    }

    let metrics = store.metrics_for(&app_id);
    let Some(_slot) = metrics.try_acquire_conn(rec.max_conns) else {
        return StatusCode::TOO_MANY_REQUESTS.into_response();
    };

    let method = req.method().clone();
    let req_headers = req.headers().clone();
    let query = req.uri().query().unwrap_or("").to_string();
    let body_bytes = match tokio::time::timeout(
        REQ_BODY_READ_TIMEOUT,
        to_bytes(req.into_body(), MAX_REQ_BODY_BYTES),
    )
    .await
    {
        Ok(Ok(b)) => b,
        Ok(Err(_)) => return StatusCode::PAYLOAD_TOO_LARGE.into_response(),
        Err(_) => return StatusCode::REQUEST_TIMEOUT.into_response(),
    };
    metrics.add_bytes_in(body_bytes.len() as u64);

    let host_part = match upstream_addr {
        SocketAddr::V4(v4) => format!("{}:{}", v4.ip(), v4.port()),
        SocketAddr::V6(v6) => format!("[{}]:{}", v6.ip(), v6.port()),
    };
    let target_url = if query.is_empty() {
        format!("http://{host_part}{raw_subpath}")
    } else {
        format!("http://{host_part}{raw_subpath}?{query}")
    };

    let Ok(req_method) = reqwest::Method::from_bytes(method.as_str().as_bytes()) else {
        return StatusCode::METHOD_NOT_ALLOWED.into_response();
    };
    let mut builder = proxy_client().request(req_method, &target_url);

    let dyn_req_hops = collect_connection_headers(&req_headers);
    for (k, v) in &req_headers {
        let lname = k.as_str().to_ascii_lowercase();
        if is_static_hop_or_spoofable(&lname, true)
            || dyn_req_hops.contains(&lname)
            || lname == "cookie"
        {
            continue;
        }
        if !rec.public_mode && lname == "authorization" {
            if let Some(tok) = extract_bearer(v) {
                if edge_gateway::EdgeGatewayStore::verify_app_token(&rec, tok) {
                    continue;
                }
            }
        }
        builder = builder.header(k.as_str(), v.as_bytes());
    }
    if let Some(cleaned_cookie) = sanitize_request_cookies(&req_headers) {
        builder = builder.header("cookie", cleaned_cookie);
    }
    builder = builder
        .header("x-real-ip", ip.to_string())
        .header("x-forwarded-proto", if is_tls { "https" } else { "http" })
        .header("x-forwarded-prefix", format!("/edge-proxy/{app_id}"));
    if !body_bytes.is_empty() {
        builder = builder.body(body_bytes);
    }

    let upstream_resp = match builder.send().await {
        Ok(r) => r,
        Err(_) => return StatusCode::BAD_GATEWAY.into_response(),
    };

    let status = StatusCode::from_u16(upstream_resp.status().as_u16())
        .unwrap_or(StatusCode::BAD_GATEWAY);
    let mut out_headers = axum::http::HeaderMap::new();
    let dyn_resp_hops = collect_reqwest_connection_headers(upstream_resp.headers());
    for (k, v) in upstream_resp.headers() {
        let lname = k.as_str().to_ascii_lowercase();
        if is_static_hop_or_spoofable(&lname, false) || dyn_resp_hops.contains(&lname) {
            continue;
        }
        if lname == "set-cookie" {
            if let Ok(raw_sc) = v.to_str() {
                if let Some(safe_sc) = sanitize_upstream_set_cookie(raw_sc, &app_id, is_tls) {
                    if let Ok(hv) = HeaderValue::from_str(&safe_sc) {
                        out_headers.append(header::SET_COOKIE, hv);
                    }
                }
            }
            continue;
        }
        if let (Ok(hn), Ok(hv)) = (
            HeaderName::from_bytes(k.as_str().as_bytes()),
            HeaderValue::from_bytes(v.as_bytes()),
        ) {
            out_headers.append(hn, hv);
        }
    }
    out_headers.insert(
        header::X_CONTENT_TYPE_OPTIONS,
        HeaderValue::from_static("nosniff"),
    );
    out_headers.insert(
        header::REFERRER_POLICY,
        HeaderValue::from_static("no-referrer"),
    );
    out_headers.insert(
        header::X_FRAME_OPTIONS,
        HeaderValue::from_static("SAMEORIGIN"),
    );
    if is_tls {
        out_headers.insert(
            header::STRICT_TRANSPORT_SECURITY,
            HeaderValue::from_static("max-age=31536000; includeSubDomains"),
        );
    }

    let metrics_out = Arc::clone(&metrics);
    let stream = upstream_resp.bytes_stream().map_ok(move |chunk| {
        metrics_out.add_bytes_out(chunk.len() as u64);
        chunk
    });
    let mut resp = Response::new(Body::from_stream(stream));
    *resp.status_mut() = status;
    *resp.headers_mut() = out_headers;
    resp
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn raw_subpath_blocks_traversal_and_smuggling() {
        assert_eq!(extract_safe_raw_subpath("/edge-proxy/app1", "app1"), Some("/".into()));
        assert_eq!(extract_safe_raw_subpath("/edge-proxy/app1/v1/items", "app1"), Some("/v1/items".into()));
        assert_eq!(extract_safe_raw_subpath("/edge-proxy/app1/a%20b", "app1"), Some("/a%20b".into()));
        assert!(extract_safe_raw_subpath("/edge-proxy/app1/../secret", "app1").is_none());
        assert!(extract_safe_raw_subpath("/edge-proxy/app1/%2e%2e/secret", "app1").is_none());
        assert!(extract_safe_raw_subpath("/edge-proxy/app1/foo%2fbar", "app1").is_none());
        assert!(extract_safe_raw_subpath("/edge-proxy/app1/foo?bar", "app1").is_none());
    }

    #[test]
    fn upstream_set_cookie_is_scoped_and_blocks_hub_hijack() {
        assert!(sanitize_upstream_set_cookie("hub_token=evil; Path=/", "app1", true).is_none());
        assert!(sanitize_upstream_set_cookie("edge_tok_other=evil; Path=/", "app1", true).is_none());
        let ok = sanitize_upstream_set_cookie("sid=123; Path=/; Domain=evil.com; HttpOnly", "app1", true).unwrap();
        assert!(ok.contains("Path=/edge-proxy/app1"));
        assert!(ok.contains("Secure"));
        assert!(!ok.contains("Domain="));
    }
}
