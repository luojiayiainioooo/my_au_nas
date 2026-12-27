//! 管理 AI 通知的近期列表，向订阅端提供快照和后续变更。
//! 列表按新到旧排列，最多保留 50 条；广播缓冲区的 64 个位置按消息帧计数。
use std::sync::{Arc, Mutex};

use serde::{Deserialize, Serialize};
use tokio::sync::broadcast;

pub const MAX_EVENTS: usize = 50;
pub const BROADCAST_CAPACITY: usize = 64;
pub const DEDUPE_WINDOW_MS: u64 = 3000;

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct AiEvent {
    pub id: String,
    pub source: String,
    pub kind: String,
    pub title: String,
    pub summary: String,
    pub detail: Option<String>,
    pub project: Option<String>,
    pub created_at_ms: u64,
    pub acked: bool,
    pub acked_at_ms: Option<u64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub decision: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub decided_at_ms: Option<u64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub dedupe_key: Option<String>,
}

/// 客户端按 `op` 区分帧类型。`snapshot` 给出完整列表，增量帧只描述一次变更。
/// `resync` 表示订阅端落后，`lagged` 是错过的帧数，不能据此推算缺了几条事件。
#[derive(Clone, Debug, Serialize)]
#[serde(tag = "op", rename_all = "snake_case")]
pub enum AiWireFrame {
    Snapshot { events: Vec<AiEvent> },
    Created { event: AiEvent },
    Acked { ids: Vec<String>, all: bool },
    Decided {
        id: String,
        source: String,
        action: String,
        decided_at_ms: u64,
    },
    Deleted { ids: Vec<String>, all: bool },
    Resync { lagged: u64 },
}

#[derive(Debug, Deserialize)]
pub struct NotifyAiEventReq {
    #[serde(default)]
    pub source: String,
    #[serde(default)]
    pub kind: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub summary: String,
    pub detail: Option<String>,
    pub project: Option<String>,
    pub dedupe_key: Option<String>,
}

struct State {
    events: Vec<AiEvent>,
    seq: u64,
}

// 同一事件中心的所有克隆共用一把锁。写操作持锁更新列表、尝试写盘并广播，
// 使各次变更的发送顺序与修改顺序一致；磁盘慢时也会阻塞列表读取。
struct Inner {
    state: Mutex<State>,
    tx: broadcast::Sender<AiWireFrame>,
}

#[derive(Clone)]
pub struct AiEventCenter {
    inner: Arc<Inner>,
}

fn now_ms() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

// 字段限额按去除首尾空白后的 Unicode 标量值计数，不按 UTF-8 字节数计。
fn truncate(value: &str, max: usize) -> String {
    value.trim().chars().take(max).collect()
}

// 来源由上报方填写，归一化只用于分类，不能证明发送者身份。
fn normalize_source(raw: &str) -> String {
    let normalized: String = raw
        .trim()
        .to_ascii_lowercase()
        .chars()
        .map(|c| if c == '-' || c == '.' || c == ' ' || c == '\t' { '_' } else { c })
        .collect();
    match normalized.as_str() {
        "codex" | "antigravity" | "claude_code" | "dsh" | "custom" => normalized,
        other => {
            if other.contains("antigravity") {
                "antigravity".to_string()
            } else if other.contains("claude") {
                "claude_code".to_string()
            } else if other.contains("codex") {
                "codex".to_string()
            } else if other.contains("dsh") {
                "dsh".to_string()
            } else {
                "custom".to_string()
            }
        }
    }
}

fn normalize_kind(raw: &str) -> String {
    let normalized: String = raw
        .trim()
        .to_ascii_lowercase()
        .chars()
        .map(|c| if c == '-' || c == '.' || c == ' ' || c == '\t' { '_' } else { c })
        .collect();
    match normalized.as_str() {
        "approval" | "completed" | "error" | "info" => normalized,
        other => {
            if other.contains("approv") || other.contains("permission") || other.contains("confirm") {
                "approval".to_string()
            } else if other.contains("complete")
                || other.contains("success")
                || other.contains("done")
                || other.contains("finish")
            {
                "completed".to_string()
            } else if other.contains("error")
                || other.contains("fail")
                || other.contains("exception")
                || other.contains("denied")
            {
                "error".to_string()
            } else {
                "info".to_string()
            }
        }
    }
}

fn store_file_path() -> std::path::PathBuf {
    crate::paths::home_dir().join(".my_au_nas_ai_events.json")
}

// 读文件失败或整份列表解析失败时，都从空列表启动。
fn load_persisted_events() -> Vec<AiEvent> {
    let path = store_file_path();
    let Ok(raw) = std::fs::read_to_string(&path) else {
        return Vec::new();
    };
    serde_json::from_str::<Vec<AiEvent>>(&raw)
        .map(|mut v| {
            v.truncate(MAX_EVENTS);
            v
        })
        .unwrap_or_default()
}

// 先写临时文件再替换旧列表。写入失败不会回滚内存状态，也不会阻止广播。
fn persist_events(events: &[AiEvent]) {
    let path = store_file_path();
    let tmp = path.with_extension("json.tmp");
    if let Ok(json) = serde_json::to_string(events) {
        if std::fs::write(&tmp, json).is_ok() {
            let _ = std::fs::rename(&tmp, &path);
        }
    }
}

impl AiEventCenter {
    pub fn new() -> Self {
        let (tx, _) = broadcast::channel::<AiWireFrame>(BROADCAST_CAPACITY);
        let loaded = load_persisted_events();
        Self {
            inner: Arc::new(Inner {
                state: Mutex::new(State {
                    events: loaded,
                    seq: 0,
                }),
                tx,
            }),
        }
    }

    /// 返回事件和是否命中去重。命中时沿用原事件，不刷新创建时间，也不重复广播。
    pub fn push_event(&self, req: NotifyAiEventReq) -> (AiEvent, bool) {
        let now = now_ms();
        let source = normalize_source(&req.source);
        let kind = normalize_kind(&req.kind);
        let title = truncate(&req.title, 120);
        let summary = truncate(&req.summary, 500);
        let detail = req
            .detail
            .as_deref()
            .map(|value| truncate(value, 1500))
            .filter(|value| !value.is_empty());
        let project = req
            .project
            .as_deref()
            .map(|value| truncate(value, 64))
            .filter(|value| !value.is_empty());
        let dedupe_key = req
            .dedupe_key
            .as_deref()
            .map(|value| truncate(value, 96))
            .filter(|value| !value.is_empty());

        let mut state = self
            .inner
            .state
            .lock()
            .unwrap_or_else(|e| e.into_inner());

        // 在同一把锁下查重并插入，避免并发上报各自创建一条。
        // 只比较截断后的非空键，不区分来源或项目；距创建恰好 3 秒仍算重复。
        if let Some(key) = dedupe_key.as_deref() {
            let existing = state.events.iter().find(|event| {
                event.dedupe_key.as_deref() == Some(key)
                    && now.saturating_sub(event.created_at_ms) <= DEDUPE_WINDOW_MS
            });
            if let Some(existing) = existing {
                return (existing.clone(), true);
            }
        }

        state.seq = state.seq.wrapping_add(1);
        let id = format!("evt-{}-{}", now, state.seq);
        let event = AiEvent {
            id,
            source,
            kind,
            title,
            summary,
            detail,
            project,
            created_at_ms: now,
            acked: false,
            acked_at_ms: None,
            decision: None,
            decided_at_ms: None,
            dedupe_key,
        };

        state.events.insert(0, event.clone());
        if state.events.len() > MAX_EVENTS {
            state.events.truncate(MAX_EVENTS);
        }
        persist_events(&state.events);
        let _ = self.inner.tx.send(AiWireFrame::Created {
            event: event.clone(),
        });

        (event, false)
    }

    /// 先订阅再复制列表，避免在两步之间漏掉更新。期间的变更可能同时出现在
    /// 快照和广播中，订阅端应按事件 ID 合并，不能把每个创建帧都当作新行追加。
    pub fn subscribe_and_snapshot(&self) -> (broadcast::Receiver<AiWireFrame>, Vec<AiEvent>) {
        let receiver = self.inner.tx.subscribe();
        let state = self
            .inner
            .state
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        let events = state.events.clone();
        (receiver, events)
    }

    pub fn list_summary(&self) -> serde_json::Value {
        let state = self
            .inner
            .state
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        let unread_count = state.events.iter().filter(|event| !event.acked).count();
        let pending_approval_count = state
            .events
            .iter()
            .filter(|event| !event.acked && event.kind == "approval")
            .count();
        serde_json::json!({
            "ok": true,
            "events": state.events,
            "unread_count": unread_count,
            "pending_approval_count": pending_approval_count,
        })
    }

    /// 仅将未读事件标为已读。已读的审批通知不再计入待审批数，但这不等于批准或拒绝。
    /// 只广播本次从未读变为已读的 ID，重复确认不会改写首次确认时间。
    pub fn ack(&self, id: Option<&str>, all: bool) -> serde_json::Value {
        let now = now_ms();
        let mut state = self
            .inner
            .state
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        let mut ids: Vec<String> = Vec::new();
        for event in state.events.iter_mut() {
            let hit = if all {
                true
            } else {
                match id {
                    Some(target) => event.id.as_str() == target,
                    None => false,
                }
            };
            if hit && !event.acked {
                event.acked = true;
                event.acked_at_ms = Some(now);
                ids.push(event.id.clone());
            }
        }
        if !ids.is_empty() {
            persist_events(&state.events);
            let _ = self.inner.tx.send(AiWireFrame::Acked {
                ids: ids.clone(),
                all,
            });
        }
        serde_json::json!({
            "ok": true,
            "acked": ids.len(),
            "ids": ids,
            "all": all,
        })
    }

    /// 决策会移除事件，而不是把结果写回列表。这里只校验动作和 ID，不检查事件类型或已读状态。
    /// 返回成功表示中心已处理该事件，不代表遥控端已收到或执行动作。
    pub fn decide(&self, id: &str, raw_action: &str) -> Result<serde_json::Value, &'static str> {
        let action = match raw_action.trim().to_ascii_lowercase().as_str() {
            "approve" | "allow" | "yes" => "approve",
            "deny" | "reject" | "no" => "deny",
            "skip" | "ignore" => "skip",
            _ => return Err("invalid_action"),
        };
        let target = id.trim();
        if target.is_empty() {
            return Err("missing_id");
        }
        let now = now_ms();
        let mut state = self
            .inner
            .state
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        let Some(pos) = state.events.iter().position(|e| e.id == target) else {
            return Err("not_found");
        };
        let removed = state.events.remove(pos);
        let source = removed.source.clone();
        persist_events(&state.events);
        // 1. 先广播 decided 给 PC 遥控器执行批准/拒绝动作
        let _ = self.inner.tx.send(AiWireFrame::Decided {
            id: target.to_string(),
            source: source.clone(),
            action: action.to_string(),
            decided_at_ms: now,
        });
        // 2. 紧接着广播 deleted（点完即焚，K80U 通知栏与服务端均零堆积）
        let _ = self.inner.tx.send(AiWireFrame::Deleted {
            ids: vec![target.to_string()],
            all: false,
        });
        Ok(serde_json::json!({
            "ok": true,
            "id": target,
            "source": source,
            "action": action,
            "decided_at_ms": now,
            "deleted": true,
        }))
    }

    /// 删除条件按全选、非空 ID、非空去重键的顺序择一使用。按键删除不受创建时的去重窗口限制。
    pub fn delete(&self, id: Option<&str>, dedupe_key: Option<&str>, all: bool) -> serde_json::Value {
        let mut state = self
            .inner
            .state
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        let mut ids: Vec<String> = Vec::new();
        if all {
            ids = state.events.iter().map(|event| event.id.clone()).collect();
            state.events.clear();
        } else if let Some(target) = id.map(str::trim).filter(|s| !s.is_empty()) {
            state.events.retain(|event| {
                if event.id.as_str() == target {
                    ids.push(event.id.clone());
                    false
                } else {
                    true
                }
            });
        } else if let Some(dk) = dedupe_key.map(str::trim).filter(|s| !s.is_empty()) {
            state.events.retain(|event| {
                if event.dedupe_key.as_deref() == Some(dk) {
                    ids.push(event.id.clone());
                    false
                } else {
                    true
                }
            });
        }
        if !ids.is_empty() {
            persist_events(&state.events);
            let _ = self.inner.tx.send(AiWireFrame::Deleted {
                ids: ids.clone(),
                all,
            });
        }
        serde_json::json!({
            "ok": true,
            "deleted": ids.len(),
            "ids": ids,
            "all": all,
        })
    }
}

impl Default for AiEventCenter {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unicode_limits_and_compatibility_labels() {
        assert_eq!(truncate("  通知正文  ", 2), "通知");
        assert_eq!(normalize_source("unknown"), "custom");
        assert_eq!(normalize_kind("permission-request"), "approval");
    }
}
