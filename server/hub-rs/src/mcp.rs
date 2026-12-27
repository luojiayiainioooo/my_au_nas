//! 受控只读 AI MCP Server 端点（`POST /api/mcp`，JSON-RPC 2.0）。
//!
//! 设计红线（Fail-Closed）：
//! 1. **默认关闭**：仅当 `nas.env` 显式配置 `HUB_MCP_ENABLED=1` 时启用，未配置一律返回 403；
//! 2. **严格继承角色与隐私隔离**：由外层 `auth::guard` 注入 `AuthRole`，拒绝携带浏览器 `Origin`；
//!    全工具复用 `dedup::PublicNas` 逐级安全路径检查，隐私目录、隐藏目录与保险箱永不可见；
//! 3. **纯只读与资源预算**：禁止写文件、删文件、执行命令或拉起外部网络；
//!    单次请求 ≤32 KiB、响应 ≤64 KiB、全局最多 2 路并发、扫描硬预算 2 秒防拖慢旧手机。

use crate::{
    auth::AuthRole,
    dedup::PublicNas,
    fts, health_history, load_env, nas_ops,
};
use axum::{
    body::to_bytes,
    extract::Request,
    http::{header, Method, StatusCode},
    response::{IntoResponse, Response},
    Extension, Json,
};
use serde::Deserialize;
use serde_json::{json, Value};
use std::{
    fs,
    time::{Duration, Instant},
};
use tokio::sync::Semaphore;

const MAX_REQ_BYTES: usize = 32 * 1024;
const MAX_RESP_BYTES: usize = 64 * 1024;
const SCAN_BUDGET: Duration = Duration::from_secs(2);
static MCP_SLOTS: Semaphore = Semaphore::const_new(2);

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct RpcRequest {
    jsonrpc: String,
    #[serde(default)]
    id: Option<Value>,
    method: String,
    #[serde(default)]
    params: Value,
}

fn rpc_ok(id: Value, result: Value) -> Response {
    let payload = json!({
        "jsonrpc": "2.0",
        "id": id,
        "result": result
    });
    let text = payload.to_string();
    if text.len() > MAX_RESP_BYTES {
        return rpc_err(id, -32002, "响应体积超出 64 KiB 安全上限");
    }
    (
        StatusCode::OK,
        [
            (header::CONTENT_TYPE, "application/json; charset=utf-8"),
            (header::CACHE_CONTROL, "no-store"),
        ],
        text,
    )
        .into_response()
}

fn rpc_err(id: Value, code: i32, message: &str) -> Response {
    (
        StatusCode::OK,
        [(header::CACHE_CONTROL, "no-store")],
        Json(json!({
            "jsonrpc": "2.0",
            "id": id,
            "error": { "code": code, "message": message }
        })),
    )
        .into_response()
}

fn tool_definitions(role: AuthRole) -> Value {
    let mut tools = vec![
        json!({
            "name": "nas_list",
            "description": "列出非隐私 NAS 目录下的文件与子目录（每页最多 30 项，自动屏蔽隐藏与隐私目录）",
            "inputSchema": {
                "type": "object",
                "properties": {
                    "dir": { "type": "string", "description": "逻辑目录路径，默认 /" },
                    "limit": { "type": "integer", "minimum": 1, "maximum": 30 }
                },
                "additionalProperties": false
            }
        }),
        json!({
            "name": "nas_search",
            "description": "按文件名关键词检索非隐私文件（最多返回 20 条，2 秒扫描预算）",
            "inputSchema": {
                "type": "object",
                "properties": {
                    "query": { "type": "string", "minLength": 1 },
                    "dir": { "type": "string" },
                    "limit": { "type": "integer", "minimum": 1, "maximum": 20 }
                },
                "required": ["query"],
                "additionalProperties": false
            }
        }),
        json!({
            "name": "nas_stat",
            "description": "查询单个非隐私文件或目录的基础元数据（类型、体积、修改时间）",
            "inputSchema": {
                "type": "object",
                "properties": {
                    "path": { "type": "string", "minLength": 1 }
                },
                "required": ["path"],
                "additionalProperties": false
            }
        }),
        json!({
            "name": "nas_health",
            "description": "读取手机 NAS 健康快照（容量、电池温度；Viewer 角色仅返回脱敏摘要）",
            "inputSchema": {
                "type": "object",
                "properties": {},
                "additionalProperties": false
            }
        }),
    ];
    // 全文内容检索仅向 Admin 开放，防止只读访客通过正文片段探测敏感文档。
    if role == AuthRole::Admin {
        tools.push(json!({
            "name": "nas_fts",
            "description": "在已建立全文索引的非隐私学习资料中搜索正文片段（仅管理员，最多 10 条）",
            "inputSchema": {
                "type": "object",
                "properties": {
                    "query": { "type": "string", "minLength": 1 },
                    "limit": { "type": "integer", "minimum": 1, "maximum": 10 }
                },
                "required": ["query"],
                "additionalProperties": false
            }
        }));
    }
    json!({ "tools": tools })
}

fn call_tool_sync(nas: &PublicNas, role: AuthRole, name: &str, args: &Value) -> Result<Value, (i32, &'static str)> {
    let deadline = Instant::now() + SCAN_BUDGET;
    match name {
        "nas_list" => {
            let dir_raw = args.get("dir").and_then(|v| v.as_str()).unwrap_or("/");
            let limit = args.get("limit").and_then(|v| v.as_u64()).unwrap_or(30).clamp(1, 30) as usize;
            let rel = nas.check(dir_raw).map_err(|_| (-32001, "目录不存在或受隐私策略保护"))?;
            let dir_file = nas.open(&rel).map_err(|_| (-32001, "无法打开目标目录"))?;
            let fd_dir = crate::dedup::fd_path(&dir_file);
            let mut items = Vec::new();
            let entries = fs::read_dir(&fd_dir).map_err(|_| (-32001, "无法列举目录"))?;
            for entry in entries.flatten() {
                if Instant::now() > deadline || items.len() >= limit {
                    break;
                }
                let fname = entry.file_name().to_string_lossy().into_owned();
                let child_rel = if rel == "/" {
                    format!("/{fname}")
                } else {
                    format!("{rel}/{fname}")
                };
                if nas.check(&child_rel).is_err() {
                    continue;
                }
                if let Ok(meta) = entry.metadata() {
                    if meta.file_type().is_symlink() {
                        continue;
                    }
                    items.push(json!({
                        "name": fname,
                        "path": child_rel,
                        "is_dir": meta.is_dir(),
                        "size": if meta.is_dir() { 0 } else { meta.len() }
                    }));
                }
            }
            Ok(json!({
                "content": [{ "type": "text", "text": json!({ "dir": rel, "items": items }).to_string() }]
            }))
        }
        "nas_search" => {
            let query = args
                .get("query")
                .and_then(|v| v.as_str())
                .map(str::trim)
                .filter(|s| !s.is_empty() && s.len() <= 120)
                .ok_or((-32602, "缺少有效的搜索关键词 query"))?;
            let dir_raw = args.get("dir").and_then(|v| v.as_str()).unwrap_or("/");
            let limit = args.get("limit").and_then(|v| v.as_u64()).unwrap_or(20).clamp(1, 20) as usize;
            let base_rel = nas.check(dir_raw).map_err(|_| (-32001, "目录不存在或受隐私策略保护"))?;
            let q_lower = query.to_lowercase();
            let mut hits = Vec::new();
            let mut stack = vec![base_rel];
            while let Some(cur_rel) = stack.pop() {
                if Instant::now() > deadline || hits.len() >= limit {
                    break;
                }
                let Ok(dir_file) = nas.open(&cur_rel) else { continue };
                let Ok(rd) = fs::read_dir(crate::dedup::fd_path(&dir_file)) else { continue };
                for entry in rd.flatten() {
                    if Instant::now() > deadline || hits.len() >= limit {
                        break;
                    }
                    let fname = entry.file_name().to_string_lossy().into_owned();
                    let child_rel = if cur_rel == "/" {
                        format!("/{fname}")
                    } else {
                        format!("{cur_rel}/{fname}")
                    };
                    if nas.check(&child_rel).is_err() {
                        continue;
                    }
                    let Ok(meta) = entry.metadata() else { continue };
                    if meta.file_type().is_symlink() {
                        continue;
                    }
                    if fname.to_lowercase().contains(&q_lower) {
                        hits.push(json!({
                            "name": fname,
                            "path": child_rel,
                            "is_dir": meta.is_dir(),
                            "size": if meta.is_dir() { 0 } else { meta.len() }
                        }));
                    }
                    if meta.is_dir() && stack.len() < 256 {
                        stack.push(child_rel);
                    }
                }
            }
            Ok(json!({
                "content": [{ "type": "text", "text": json!({ "query": query, "hits": hits }).to_string() }]
            }))
        }
        "nas_stat" => {
            let path_raw = args
                .get("path")
                .and_then(|v| v.as_str())
                .ok_or((-32602, "缺少 path 参数"))?;
            let rel = nas.check(path_raw).map_err(|_| (-32001, "路径不存在或受隐私策略保护"))?;
            let f = nas.open(&rel).map_err(|_| (-32001, "目标不可读取"))?;
            let meta = f.metadata().map_err(|_| (-32001, "读取元数据失败"))?;
            let modified = meta
                .modified()
                .ok()
                .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
                .map(|d| d.as_secs())
                .unwrap_or(0);
            Ok(json!({
                "content": [{
                    "type": "text",
                    "text": json!({
                        "path": rel,
                        "is_dir": meta.is_dir(),
                        "size": if meta.is_dir() { 0 } else { meta.len() },
                        "modified_sec": modified
                    }).to_string()
                }]
            }))
        }
        "nas_fts" => {
            if role != AuthRole::Admin {
                return Err((-32003, "仅管理员角色可使用全文正文检索"));
            }
            let query = args
                .get("query")
                .and_then(|v| v.as_str())
                .map(str::trim)
                .filter(|s| !s.is_empty() && s.len() <= 120)
                .ok_or((-32602, "缺少有效关键词 query"))?;
            let limit = args.get("limit").and_then(|v| v.as_u64()).unwrap_or(10).clamp(1, 10) as usize;
            let raw_res = fts::search(query, None, limit);
            let mut safe_hits = Vec::new();
            if let Some(arr) = raw_res.get("hits").and_then(|v| v.as_array()) {
                for h in arr {
                    let p = h
                        .get("rel_path")
                        .or_else(|| h.get("path"))
                        .and_then(|v| v.as_str())
                        .unwrap_or("");
                    if nas_ops::is_path_always_protected(p) || nas.check(p).is_err() {
                        continue;
                    }
                    let snippet: String = h
                        .get("snippet")
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .chars()
                        .take(256)
                        .collect();
                    safe_hits.push(json!({
                        "path": p,
                        "name": h.get("name").and_then(|v| v.as_str()).unwrap_or(""),
                        "snippet": snippet
                    }));
                }
            }
            Ok(json!({
                "content": [{ "type": "text", "text": json!({ "hits": safe_hits }).to_string() }]
            }))
        }
        "nas_health" => {
            let hist = health_history::get_history(1).ok();
            let latest = hist.as_ref().and_then(|h| h.samples.last());
            let summary = match (role, latest) {
                (AuthRole::Admin, Some(s)) => json!({
                    "role": "admin",
                    "free_gb": (s.free_bytes as f64 / 1073741824.0 * 100.0).round() / 100.0,
                    "total_gb": (s.total_bytes as f64 / 1073741824.0 * 100.0).round() / 100.0,
                    "battery_temp_c": s.temp_c,
                    "charge_anomaly": s.charge_anomaly
                }),
                (_, Some(s)) => json!({
                    "role": "viewer",
                    "free_gb": (s.free_bytes as f64 / 1073741824.0 * 100.0).round() / 100.0,
                    "battery_temp_c": s.temp_c
                }),
                _ => json!({ "status": "ok", "samples": 0 }),
            };
            Ok(json!({
                "content": [{ "type": "text", "text": summary.to_string() }]
            }))
        }
        _ => Err((-32601, "未授权或不存在的工具名")),
    }
}

/// 处理 `POST /api/mcp` 请求（不支持 GET/SSE 时返回 405）。
pub async fn handle_mcp(role: Option<Extension<AuthRole>>, req: Request) -> Response {
    let Some(Extension(role)) = role else {
        return StatusCode::FORBIDDEN.into_response();
    };
    if req.method() != Method::POST {
        return StatusCode::METHOD_NOT_ALLOWED.into_response();
    }
    if req.headers().contains_key(header::ORIGIN) {
        return StatusCode::FORBIDDEN.into_response();
    }
    let enabled = load_env()
        .get("HUB_MCP_ENABLED")
        .map(|v| v.trim() == "1" || v.trim().eq_ignore_ascii_case("true"))
        .unwrap_or(false);
    if !enabled {
        return (
            StatusCode::FORBIDDEN,
            Json(json!({ "error": "mcp_disabled", "hint": "请在 nas.env 中设置 HUB_MCP_ENABLED=1" })),
        )
            .into_response();
    }
    let Ok(permit) = MCP_SLOTS.try_acquire() else {
        return StatusCode::TOO_MANY_REQUESTS.into_response();
    };
    let Ok(bytes) = to_bytes(req.into_body(), MAX_REQ_BYTES).await else {
        return StatusCode::PAYLOAD_TOO_LARGE.into_response();
    };
    // 禁止 JSON-RPC 批量数组请求，防止单请求放大资源消耗
    if bytes.first().copied() == Some(b'[') {
        return rpc_err(Value::Null, -32600, "不支持 JSON-RPC 批量调用");
    }
    let rpc: RpcRequest = match serde_json::from_slice::<RpcRequest>(&bytes) {
        Ok(r) if r.jsonrpc == "2.0" => r,
        _ => return rpc_err(Value::Null, -32700, "无效的 JSON-RPC 2.0 请求"),
    };
    if rpc.method == "notifications/initialized" {
        return StatusCode::ACCEPTED.into_response();
    }
    let id = rpc.id.unwrap_or(Value::Null);
    match rpc.method.as_str() {
        "initialize" => rpc_ok(
            id,
            json!({
                "protocolVersion": "2025-03-26",
                "capabilities": { "tools": { "listChanged": false } },
                "serverInfo": {
                    "name": "my_au_nas-mcp",
                    "version": env!("CARGO_PKG_VERSION")
                }
            }),
        ),
        "ping" => rpc_ok(id, json!({})),
        "tools/list" => rpc_ok(id, tool_definitions(role)),
        "tools/call" => {
            let tool_name = rpc
                .params
                .get("name")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            let args = rpc.params.get("arguments").cloned().unwrap_or_else(|| json!({}));
            let res = tokio::task::spawn_blocking(move || {
                let _permit = permit;
                let nas = PublicNas::live();
                call_tool_sync(&nas, role, &tool_name, &args)
            })
            .await;
            match res {
                Ok(Ok(v)) => rpc_ok(id, v),
                Ok(Err((code, msg))) => rpc_err(id, code, msg),
                Err(_) => rpc_err(id, -32603, "内部执行异常"),
            }
        }
        _ => rpc_err(id, -32601, "不支持的 MCP 方法"),
    }
}

#[cfg(all(test, unix))]
mod tests {
    use super::*;
    use crate::grants::tests::Fixture;

    #[test]
    fn mcp_blocks_private_and_viewer_fts() {
        let f = Fixture::new();
        fs::create_dir(f.0.join("nas/Public")).unwrap();
        fs::write(f.0.join("nas/Public/note.md"), b"hello").unwrap();
        fs::create_dir(f.0.join("nas/Private")).unwrap();
        fs::write(f.0.join("nas/Private/secret.md"), b"top-secret").unwrap();
        let nas = PublicNas::fixture(f.0.join("nas"));

        // 公共目录可读，隐私目录被过滤且直查拒绝
        let listed = call_tool_sync(&nas, AuthRole::Viewer, "nas_list", &json!({"dir": "/"})).unwrap();
        let txt = listed["content"][0]["text"].as_str().unwrap();
        assert!(txt.contains("Public"));
        assert!(!txt.contains("Private"));
        assert!(call_tool_sync(&nas, AuthRole::Admin, "nas_stat", &json!({"path": "/Private/secret.md"})).is_err());

        // Viewer 调全文检索必须被拒绝
        let err = call_tool_sync(&nas, AuthRole::Viewer, "nas_fts", &json!({"query": "hello"})).unwrap_err();
        assert_eq!(err.0, -32003);
    }

    #[tokio::test]
    async fn mcp_disabled_by_default_and_method_guarded() {
        let req = Request::builder().method("GET").body(axum::body::Body::empty()).unwrap();
        assert_eq!(handle_mcp(Some(Extension(AuthRole::Admin)), req).await.status(), StatusCode::METHOD_NOT_ALLOWED);

        let req_post = Request::builder()
            .method("POST")
            .body(axum::body::Body::from(r#"{"jsonrpc":"2.0","id":1,"method":"ping"}"#))
            .unwrap();
        assert_eq!(handle_mcp(Some(Extension(AuthRole::Admin)), req_post).await.status(), StatusCode::FORBIDDEN);
    }
}
