//! 反代只连接两个固定的回环地址，客户端不能指定上游，也不跟随上游重定向。
//! 下载、Range 与大文件上传保持流式；仅文件操作 JSON 和访客目录结果允许有界缓冲。
use crate::auth::AuthRole;
use crate::{extract_vault_session, nas_ops, vault_forbidden, AppState};
use axum::body::{to_bytes, Body};
use axum::extract::{Request, State};
use axum::http::{header, Method, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::{Extension, Json};
use serde_json::{json, Value};

const FS_LIMIT: usize = 256 * 1024;
const LIST_LIMIT: usize = 8 * 1024 * 1024;

pub async fn openlist(
    State(st): State<AppState>, Extension(role): Extension<AuthRole>, req: Request,
) -> Response {
    forward(st, role, req, false).await
}

pub async fn adguard(
    State(st): State<AppState>, Extension(role): Extension<AuthRole>, req: Request,
) -> Response {
    if role != AuthRole::Admin {
        return StatusCode::FORBIDDEN.into_response();
    }
    forward(st, role, req, true).await
}

fn admin_path(path: &str) -> bool {
    let path = path.to_ascii_lowercase();
    path == "/api/admin" || path.starts_with("/api/admin/")
}

/// Go 上游按大小写不敏感的字段名绑定。拒绝混合拼写，避免检查和执行读取不同的值。
/// 重序列化后才转发，重复 JSON 键也不会有第二种解释。
fn check_fs(body: &Value, op: &str, blocked: impl Fn(&str) -> bool) -> Result<String, StatusCode> {
    let obj = body.as_object().ok_or(StatusCode::BAD_REQUEST)?;
    for (key, value) in obj {
        let lower = key.to_ascii_lowercase();
        if matches!(lower.as_str(), "path" | "parent" | "src_dir" | "dst_dir" | "dir" | "names") {
            if key != &lower {
                return Err(StatusCode::BAD_REQUEST);
            }
            if key != "names" && blocked(value.as_str().ok_or(StatusCode::BAD_REQUEST)?) {
                return Err(StatusCode::FORBIDDEN);
            }
        }
    }
    if let Some(names) = obj.get("names") {
        let base = obj.get("src_dir").or_else(|| obj.get("dir"))
            .and_then(Value::as_str).unwrap_or("/").trim_end_matches('/');
        for name in names.as_array().ok_or(StatusCode::BAD_REQUEST)? {
            let name = name.as_str().ok_or(StatusCode::BAD_REQUEST)?;
            if blocked(&format!("{base}/{name}")) {
                return Err(StatusCode::FORBIDDEN);
            }
        }
    }
    let key = if op == "/api/fs/search" { "parent" } else { "path" };
    let base = obj.get(key).and_then(Value::as_str).unwrap_or("/");
    if blocked(base) {
        return Err(StatusCode::FORBIDDEN);
    }
    Ok(base.to_owned())
}

/// 搜索结果的 parent 是每一项的父目录，不能用请求根目录替代；缺失时宁可隐藏。
/// 不信任上游 total，避免通过原始总数泄漏隐私条目数量。
fn filter_listing(
    reply: &mut Value, base: &str, search: bool, blocked: impl Fn(&str) -> bool,
) -> Result<(), ()> {
    if reply.get("data").is_some_and(Value::is_null) {
        return Ok(());
    }
    let data = reply.get_mut("data").and_then(Value::as_object_mut).ok_or(())?;
    let count = match data.get_mut("content") {
        Some(Value::Array(items)) => {
            items.retain(|item| {
                let Some(name) = item.get("name").and_then(Value::as_str) else { return false };
                if name.is_empty() || name.contains('/') || name.contains('\\') || matches!(name, "." | "..") {
                    return false;
                }
                let parent = match item.get("parent") {
                    Some(Value::String(p)) if search => p.as_str(),
                    None if !search => base,
                    Some(Value::String(_)) if !search => base,
                    _ => return false,
                };
                if let Some(path) = item.get("path") {
                    if !path.as_str().is_some_and(|s| !blocked(s)) {
                        return false;
                    }
                }
                !blocked(&format!("{}/{name}", parent.trim_end_matches('/')))
            });
            items.len()
        }
        Some(Value::Null) => 0,
        _ => return Err(()),
    };
    data.insert("total".into(), json!(count));
    Ok(())
}

fn hop_header(name: &str) -> bool {
    matches!(name, "connection" | "keep-alive" | "proxy-authenticate" | "proxy-authorization"
        | "transfer-encoding" | "te" | "trailer" | "upgrade" | "proxy-connection")
}

async fn forward(state: AppState, role: AuthRole, req: Request, adguard: bool) -> Response {
    let (parts, body) = req.into_parts();
    let viewer = role == AuthRole::Viewer;
    let (prefix, origin) = if adguard {
        ("/suite/adguard", "http://127.0.0.1:3000")
    } else {
        ("/nas", "http://127.0.0.1:5244")
    };
    let Some(raw) = parts.uri.path().strip_prefix(prefix) else {
        return StatusCode::BAD_REQUEST.into_response();
    };
    let raw = if raw.is_empty() { "/" } else { raw };
    let Some(path) = nas_ops::normalize_logical_rel_path(raw) else {
        return StatusCode::BAD_REQUEST.into_response();
    };
    // 规范化后的剩余编码、非规范 API 路径可能被上游再次解析。文件名仍允许普通转义。
    if !adguard && (path.starts_with("/api/") && raw.trim_end_matches('/') != path.as_str()
        || path.as_bytes().windows(3).any(|w| w[0] == b'%' && w[1].is_ascii_hexdigit() && w[2].is_ascii_hexdigit()))
    {
        return StatusCode::FORBIDDEN.into_response();
    }
    let vault = if viewer { None } else { extract_vault_session(&parts.headers) };
    let blocked = |name: &str| {
        if viewer {
            nas_ops::is_path_always_protected(name)
        } else {
            nas_ops::is_private_path_blocked(name, vault)
        }
    };
    if !adguard {
        if admin_path(raw) || admin_path(&path) || (viewer && !crate::auth::viewer_allowed(&parts.method, &format!("/nas{path}"))) {
            return StatusCode::FORBIDDEN.into_response();
        }
        if matches!(path.as_str(), "/api/fs/form" | "/api/fs/put")
            && !matches!(parts.method.as_str(), "GET" | "HEAD" | "OPTIONS")
            && parts.headers.get_all("file-path").iter().count() != 1 {
            return StatusCode::BAD_REQUEST.into_response();
        }
        if let Some(rel) = path.strip_prefix("/d/").or_else(|| path.strip_prefix("/p/"))
            .or_else(|| path.strip_prefix("/dav/")).or_else(|| (path == "/dav").then_some(""))
        {
            if blocked(rel) {
                return vault_forbidden();
            }
        }
        for value in parts.headers.get_all("file-path").iter() {
            if !value.to_str().is_ok_and(|s| !blocked(s)) {
                return vault_forbidden();
            }
        }
        // WebDAV COPY/MOVE 防越权：严格检查 Destination 头目标路径，禁止写入或覆盖隐私目录。
        for value in parts.headers.get_all("destination").iter() {
            let Ok(dest_raw) = value.to_str() else {
                return StatusCode::BAD_REQUEST.into_response();
            };
            let dest_path = dest_raw
                .parse::<axum::http::Uri>()
                .ok()
                .map(|u| u.path().to_string())
                .unwrap_or_else(|| dest_raw.to_string());
            let clean_dest = dest_path
                .strip_prefix("/nas/dav/")
                .or_else(|| dest_path.strip_prefix("/dav/"))
                .or_else(|| dest_path.strip_prefix("/nas/"))
                .unwrap_or(&dest_path);
            if blocked(clean_dest) {
                return vault_forbidden();
            }
        }
    }
    let mut target = format!("{origin}{raw}");
    if let Some(query) = parts.uri.query() {
        target.push('?');
        target.push_str(query);
    }
    let mut builder = state.proxy_http.request(parts.method.clone(), target);
    for (key, val) in &parts.headers {
        let name = key.as_str();
        if hop_header(name) || matches!(name, "host" | "content-length" | "x-hub-token"
            | "x-timestamp" | "x-nonce" | "x-signature" | "x-content-sha256" | "x-vault-session"
            | "x-http-method-override" | "x-method-override" | "forwarded" | "x-real-ip")
            || name.starts_with("x-forwarded-") || (viewer && name == "accept-encoding") {
            continue;
        }
        // 保留 OpenList 自己的 Authorization，但不能把 Hub 的 Bearer 或 Cookie 发给上游。
        if name == "authorization" && val.to_str().is_ok_and(|s| s.trim().starts_with("Bearer "))
            && !parts.headers.contains_key("x-hub-token") {
            continue;
        }
        if name == "cookie" {
            let cookies = val.to_str().unwrap_or("").split(';').map(str::trim)
                .filter(|s| !s.starts_with("hub_token=")).collect::<Vec<_>>().join("; ");
            if !cookies.is_empty() {
                builder = builder.header(header::COOKIE, cookies);
            }
            continue;
        }
        builder = builder.header(key, val);
    }

    let mut listing = None;
    if !adguard && parts.method == Method::POST && path.starts_with("/api/fs/")
        && !matches!(path.as_str(), "/api/fs/put" | "/api/fs/form")
    {
        let Ok(bytes) = to_bytes(body, FS_LIMIT).await else {
            return StatusCode::PAYLOAD_TOO_LARGE.into_response();
        };
        let Ok(value) = serde_json::from_slice::<Value>(&bytes) else {
            return (StatusCode::BAD_REQUEST, Json(json!({"code":400,"message":"无效的 JSON 请求体"}))).into_response();
        };
        let base = match check_fs(&value, &path, blocked) {
            Ok(base) => base,
            Err(StatusCode::FORBIDDEN) => return vault_forbidden(),
            Err(status) => return status.into_response(),
        };
        if viewer && matches!(path.as_str(), "/api/fs/list" | "/api/fs/search") {
            listing = Some((base, path == "/api/fs/search"));
        }
        builder = builder.body(value.to_string());
    } else if parts.method != Method::GET && parts.method != Method::HEAD {
        builder = builder.body(reqwest::Body::wrap_stream(body.into_data_stream()));
    }

    let Ok(upstream) = builder.send().await else {
        return StatusCode::BAD_GATEWAY.into_response();
    };
    let status = upstream.status();
    if let Some((base, search)) = listing {
        // 不认识的压缩、结构、过大或截断的响应都不能回退成原样透传。
        let Ok(bytes) = to_bytes(Body::from_stream(upstream.bytes_stream()), LIST_LIMIT).await else {
            return StatusCode::BAD_GATEWAY.into_response();
        };
        let result = tokio::task::spawn_blocking(move || {
            let mut reply = serde_json::from_slice::<Value>(&bytes).ok()?;
            let map = nas_ops::load_private_map();
            if nas_ops::is_protected_in(&base, &map) {
                return None;
            }
            filter_listing(&mut reply, &base, search, |p| nas_ops::is_protected_in(p, &map)).ok()?;
            Some(reply)
        }).await;
        return match result {
            Ok(Some(value)) => (status, [(header::CACHE_CONTROL, "private, no-store")], Json(value)).into_response(),
            _ => StatusCode::BAD_GATEWAY.into_response(),
        };
    }
    let mut response = Response::builder().status(status);
    for (key, value) in upstream.headers() {
        if hop_header(key.as_str()) {
            continue;
        }
        if adguard && key.as_str() == "location" {
            if let Ok(loc) = value.to_str() {
                if loc.starts_with('/') && !loc.starts_with("//") {
                    response = response.header(key, format!("{prefix}{loc}"));
                }
            }
            continue;
        }
        response = response.header(key, value);
    }
    response.body(Body::from_stream(upstream.bytes_stream()))
        .unwrap_or_else(|_| StatusCode::BAD_GATEWAY.into_response())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn hidden(s: &str) -> bool {
        let path = nas_ops::normalize_logical_rel_path(s).unwrap().to_ascii_lowercase();
        path == "/secret" || path.starts_with("/secret/")
    }

    #[test]
    fn search_parent_and_admin_are_checked_after_normalization() {
        let v = json!({"parent":"/%2553ecret/x", "path":"/public"});
        assert_eq!(check_fs(&v, "/api/fs/search", hidden), Err(StatusCode::FORBIDDEN));
        assert!(check_fs(&json!({"parent":3}), "/api/fs/search", hidden).is_err());
        assert!(check_fs(&json!({"parent":"/docs"}), "/api/fs/search", hidden).is_ok());
        for p in ["/api/admin", "/api//%61dmin/user", "/x/../api/ADMIN/a"] {
            assert!(admin_path(&nas_ops::normalize_logical_rel_path(p).unwrap()));
        }
        assert!(!admin_path("/api/administrator"));
    }

    #[test]
    fn viewer_list_and_recursive_search_filter_names_and_totals() {
        let mut list = json!({"data":{"total":9,"content":[{"name":"secret"},{"name":"ok"}]}});
        filter_listing(&mut list, "/", false, hidden).unwrap();
        assert_eq!(list["data"], json!({"total":1,"content":[{"name":"ok"}]}));
        let mut search = json!({"data":{"content":[{"name":"x","parent":"/secret"},
            {"name":"y","parent":"/docs"},{"name":"unknown"}]}});
        filter_listing(&mut search, "/", true, hidden).unwrap();
        assert_eq!(search["data"]["total"], 1);
        assert_eq!(search["data"]["content"][0]["name"], "y");
        assert!(filter_listing(&mut json!({"data":{"content":"?"}}), "/", true, hidden).is_err());
    }
}
