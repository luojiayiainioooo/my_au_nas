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
    #[serde(skip_serializing_if = "Option::is_none")]
    pub dedupe_key: Option<String>,
}

#[derive(Clone, Debug, Serialize)]
#[serde(tag = "op", rename_all = "snake_case")]
pub enum AiWireFrame {
    Snapshot { events: Vec<AiEvent> },
    Created { event: AiEvent },
    Acked { ids: Vec<String>, all: bool },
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

fn truncate(value: &str, max: usize) -> String {
    value.trim().chars().take(max).collect()
}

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

impl AiEventCenter {
    pub fn new() -> Self {
        let (tx, _) = broadcast::channel::<AiWireFrame>(BROADCAST_CAPACITY);
        Self {
            inner: Arc::new(Inner {
                state: Mutex::new(State {
                    events: Vec::new(),
                    seq: 0,
                }),
                tx,
            }),
        }
    }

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
            dedupe_key,
        };

        state.events.insert(0, event.clone());
        if state.events.len() > MAX_EVENTS {
            state.events.truncate(MAX_EVENTS);
        }
        let _ = self.inner.tx.send(AiWireFrame::Created {
            event: event.clone(),
        });

        (event, false)
    }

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

    pub fn delete(&self, id: Option<&str>, all: bool) -> serde_json::Value {
        let mut state = self
            .inner
            .state
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        let mut ids: Vec<String> = Vec::new();
        if all {
            ids = state.events.iter().map(|event| event.id.clone()).collect();
            state.events.clear();
        } else if let Some(target) = id {
            state.events.retain(|event| {
                if event.id.as_str() == target {
                    ids.push(event.id.clone());
                    false
                } else {
                    true
                }
            });
        }
        if !ids.is_empty() {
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
