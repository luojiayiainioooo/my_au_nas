#![windows_subsystem = "windows"]

use std::collections::HashSet;
use std::net::{SocketAddr, TcpStream};
use std::os::windows::process::CommandExt;
use std::path::PathBuf;
use std::process::{Command, Stdio};
use std::sync::Arc;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use axum::body::Body;
use axum::extract::State;
use axum::http::{header, HeaderMap, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use base64::Engine;
use futures_util::{SinkExt, StreamExt};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use tokio::sync::{Mutex, RwLock};
use tokio_tungstenite::tungstenite::Message;

const CREATE_NO_WINDOW: u32 = 0x0800_0000;
fn root_dir() -> PathBuf {
    if let Ok(v) = std::env::var("VOICE_ENGINE_ROOT") {
        let trimmed = v.trim();
        if !trimmed.is_empty() {
            return PathBuf::from(trimmed);
        }
    }
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            return dir.to_path_buf();
        }
    }
    std::env::current_dir().unwrap_or_else(|_| PathBuf::from("."))
}
const XASR_WS_PORT: u16 = 5246;
const GENIE_PORT: u16 = 9881;
const GPTSOVITS_PORT: u16 = 9880;
const MAX_MODEL_VRAM_MB: i32 = 1950;
const MIN_FREE_VRAM_MB: i32 = 2400;
const MAX_GPU_UTIL_PCT: i32 = 70;
const RECOVERY_COOLDOWN_SEC: u64 = 45;
const MAX_TEMPLATES: usize = 3;

const GAME_PROCESSES: &[&str] = &[
    "starrail.exe",
    "zenlesszonezero.exe",
    "yuanshen.exe",
    "genshinimpact.exe",
    "client-win64-shipping.exe",
    "wutheringwaves.exe",
    "b1-win64-shipping.exe",
    "cyberpunk2077.exe",
    "eldenring.exe",
    "cs2.exe",
    "valorant-win64-shipping.exe",
    "blender.exe",
    "adobe premiere pro.exe",
];

#[derive(Clone, Debug, Serialize)]
struct GpuGuardState {
    gpu_name: String,
    vram_total_mb: i32,
    vram_used_mb: i32,
    vram_free_mb: i32,
    gpu_util_pct: i32,
    active_games: Vec<String>,
    avoid_gpu: bool,
    reason: String,
    max_model_vram_mb: i32,
    updated_at: u64,
}

impl Default for GpuGuardState {
    fn default() -> Self {
        Self {
            gpu_name: "Unknown".to_string(),
            vram_total_mb: 0,
            vram_used_mb: 0,
            vram_free_mb: 0,
            gpu_util_pct: 0,
            active_games: Vec::new(),
            avoid_gpu: false,
            reason: "initializing".to_string(),
            max_model_vram_mb: MAX_MODEL_VRAM_MB,
            updated_at: 0,
        }
    }
}

struct AppState {
    http: reqwest::Client,
    guard: RwLock<GpuGuardState>,
    last_avoid_ts: Mutex<u64>,
    genie_child: Mutex<Option<std::process::Child>>,
}

fn now_sec() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn now_ms() -> u128 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis())
        .unwrap_or(0)
}

fn is_port_open(port: u16, timeout_ms: u64) -> bool {
    let addr = SocketAddr::from(([127, 0, 0, 1], port));
    TcpStream::connect_timeout(&addr, Duration::from_millis(timeout_ms)).is_ok()
}

fn genie_python_path() -> PathBuf {
    root_dir().join(".venv_genie").join("Scripts").join("python.exe")
}

fn main_python_path() -> PathBuf {
    let venv_py = root_dir().join(".venv").join("Scripts").join("python.exe");
    if venv_py.is_file() {
        venv_py
    } else {
        PathBuf::from("python")
    }
}

fn is_genie_installed() -> bool {
    let root = root_dir();
    genie_python_path().is_file()
        && root.join("genie_worker.py").is_file()
        && root.join("models").join("firefly_onnx").join("vits_fp32.onnx").is_file()
}

fn wake_template_dir() -> PathBuf {
    std::env::var("WAKE_TEMPLATE_DIR")
        .map(PathBuf::from)
        .unwrap_or_else(|_| root_dir().join("wake_templates"))
}

fn list_wake_templates() -> Value {
    let dir = wake_template_dir();
    let mut files: Vec<String> = Vec::new();
    if let Ok(rd) = std::fs::read_dir(&dir) {
        for entry in rd.flatten() {
            let name = entry.file_name().to_string_lossy().to_string();
            if name.to_lowercase().ends_with(".wav") {
                files.push(name);
            }
        }
    }
    files.sort();
    let cnt = files.len();
    json!({
        "count": cnt,
        "enrolled": cnt > 0,
        "files": files
    })
}

fn query_nvidia_smi() -> Option<(String, i32, i32, i32, i32)> {
    let out = Command::new("nvidia-smi")
        .args([
            "--query-gpu=name,memory.total,memory.used,memory.free,utilization.gpu",
            "--format=csv,noheader,nounits",
        ])
        .creation_flags(CREATE_NO_WINDOW)
        .output()
        .ok()?;
    if !out.status.success() {
        return None;
    }
    let line = String::from_utf8_lossy(&out.stdout).lines().next()?.trim().to_string();
    let parts: Vec<&str> = line.split(',').map(|s| s.trim()).collect();
    if parts.len() < 5 {
        return None;
    }
    Some((
        parts[0].to_string(),
        parts[1].parse().unwrap_or(0),
        parts[2].parse().unwrap_or(0),
        parts[3].parse().unwrap_or(0),
        parts[4].parse().unwrap_or(0),
    ))
}

fn detect_active_games() -> Vec<String> {
    let out = match Command::new("tasklist")
        .args(["/FO", "CSV", "/NH"])
        .creation_flags(CREATE_NO_WINDOW)
        .output()
    {
        Ok(o) if o.status.success() => o,
        _ => return Vec::new(),
    };
    let text = String::from_utf8_lossy(&out.stdout);
    let mut found = HashSet::new();
    for line in text.lines() {
        if let Some(first) = line.split(',').next() {
            let proc_name = first.trim().trim_matches('"').to_lowercase();
            if GAME_PROCESSES.contains(&proc_name.as_str()) {
                found.insert(proc_name);
            }
        }
    }
    let mut v: Vec<String> = found.into_iter().collect();
    v.sort();
    v
}

async fn refresh_gpu_guard(state: &Arc<AppState>) {
    let (nv, games) = tokio::task::spawn_blocking(|| (query_nvidia_smi(), detect_active_games()))
        .await
        .unwrap_or((None, Vec::new()));

    let now = now_sec();
    let (gpu_name, total, used, free, util) = nv.unwrap_or(("Unknown".into(), 0, 0, 0, 0));

    let mut avoid = false;
    let mut reason = "gpu_ready".to_string();
    let mut last_avoid = state.last_avoid_ts.lock().await;

    if !games.is_empty() {
        avoid = true;
        reason = format!("game_running:{}", games.join(","));
        *last_avoid = now;
    } else if total > 0 && free < MIN_FREE_VRAM_MB {
        avoid = true;
        reason = format!("low_free_vram:{}MB", free);
        *last_avoid = now;
    } else if util >= MAX_GPU_UTIL_PCT {
        avoid = true;
        reason = format!("high_gpu_util:{}%", util);
        *last_avoid = now;
    } else if *last_avoid > 0 && now.saturating_sub(*last_avoid) < RECOVERY_COOLDOWN_SEC {
        avoid = true;
        reason = "recovery_cooldown".to_string();
    }
    drop(last_avoid);

    let prev_avoid = {
        let mut g = state.guard.write().await;
        let prev = g.avoid_gpu;
        *g = GpuGuardState {
            gpu_name,
            vram_total_mb: total,
            vram_used_mb: used,
            vram_free_mb: free,
            gpu_util_pct: util,
            active_games: games,
            avoid_gpu: avoid,
            reason,
            max_model_vram_mb: MAX_MODEL_VRAM_MB,
            updated_at: now,
        };
        prev
    };

    if avoid && !prev_avoid && is_port_open(GENIE_PORT, 60) {
        let _ = state
            .http
            .post(format!("http://127.0.0.1:{GENIE_PORT}/shutdown"))
            .timeout(Duration::from_secs(2))
            .send()
            .await;
    }
}

async fn is_genie_alive(http: &reqwest::Client) -> bool {
    if !is_port_open(GENIE_PORT, 55) {
        return false;
    }
    match http
        .get(format!("http://127.0.0.1:{GENIE_PORT}/health"))
        .timeout(Duration::from_millis(600))
        .send()
        .await
    {
        Ok(resp) => resp.status().is_success(),
        Err(_) => false,
    }
}

async fn warmup_genie_async(state: &Arc<AppState>, allow_gpu: bool) -> bool {
    if !allow_gpu || !is_genie_installed() {
        return false;
    }
    if is_genie_alive(&state.http).await {
        return true;
    }
    let mut slot = state.genie_child.lock().await;
    if is_genie_alive(&state.http).await {
        return true;
    }
    // 严格校验子进程是否仍在启动或运行中，100% 杜绝并发拉起两个 Genie 抢占显存
    if let Some(child) = slot.as_mut() {
        if let Ok(None) = child.try_wait() {
            return false;
        }
    }
    let py = genie_python_path();
    let root = root_dir();
    let script = root.join("genie_worker.py");
    if let Ok(child) = Command::new(py)
        .arg(script)
        .current_dir(&root)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .creation_flags(CREATE_NO_WINDOW)
        .spawn()
    {
        *slot = Some(child);
    }
    false
}

async fn ensure_genie_alive(state: &Arc<AppState>, allow_gpu: bool, wait_ms: u64) -> bool {
    if !allow_gpu {
        return false;
    }
    if is_genie_alive(&state.http).await {
        return true;
    }
    warmup_genie_async(state, true).await;
    let deadline = tokio::time::Instant::now() + Duration::from_millis(wait_ms);
    while tokio::time::Instant::now() < deadline {
        if is_genie_alive(&state.http).await {
            return true;
        }
        tokio::time::sleep(Duration::from_millis(250)).await;
    }
    is_genie_alive(&state.http).await
}

fn ensure_xasr_ws_started() {
    if is_port_open(XASR_WS_PORT, 80) {
        return;
    }
    let root = root_dir();
    let script = root.join("xasr_ws_server.py");
    if !script.is_file() {
        return;
    }
    let _ = Command::new(main_python_path())
        .arg(script)
        .current_dir(&root)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .creation_flags(CREATE_NO_WINDOW)
        .spawn();
}

async fn ws_call_xasr(payload: Value, expect_reply: bool) -> Option<Value> {
    if !is_port_open(XASR_WS_PORT, 100) {
        return None;
    }
    let url = format!("ws://127.0.0.1:{XASR_WS_PORT}/ws/asr");
    let (mut ws, _) = tokio::time::timeout(Duration::from_secs(2), tokio_tungstenite::connect_async(url))
        .await
        .ok()?
        .ok()?;
    // 消费首条 ready 消息
    let _ = tokio::time::timeout(Duration::from_secs(2), ws.next()).await;
    ws.send(Message::Text(payload.to_string())).await.ok()?;
    if !expect_reply {
        let _ = ws.close(None).await;
        return Some(json!({"ok": true}));
    }
    let reply = tokio::time::timeout(Duration::from_secs(8), ws.next()).await.ok()??.ok()?;
    let _ = ws.close(None).await;
    match reply {
        Message::Text(t) => serde_json::from_str(&t).ok(),
        _ => None,
    }
}

async fn get_gpu_status(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    let g = state.guard.read().await.clone();
    let genie_alive = is_genie_alive(&state.http).await;
    let genie_standby = !genie_alive && is_genie_installed() && !g.avoid_gpu;
    let xasr_ready = is_port_open(XASR_WS_PORT, 55);
    let gptsovits_ready = is_port_open(GPTSOVITS_PORT, 50);
    let wake_templates = list_wake_templates();
    let wake_cnt = wake_templates.get("count").and_then(|v| v.as_u64()).unwrap_or(0);

    let mode = if genie_alive {
        "firefly_onnx_ready"
    } else if genie_standby {
        "firefly_onnx_standby_low_ram"
    } else if g.avoid_gpu {
        "game_avoid_zero_vram"
    } else if gptsovits_ready {
        "rtx5060_firefly_gpu"
    } else {
        "zero_vram_neural_ready"
    };

    let mut obj = serde_json::to_value(&g).unwrap_or_else(|_| json!({}));
    if let Some(m) = obj.as_object_mut() {
        m.insert("genie_firefly_ready".into(), json!(genie_alive || genie_standby));
        m.insert("genie_firefly_loaded".into(), json!(genie_alive));
        m.insert("genie_firefly_standby".into(), json!(genie_standby));
        m.insert("tts_stream_ready".into(), json!(genie_alive || genie_standby));
        m.insert("gptsovits_firefly_ready".into(), json!(gptsovits_ready));
        m.insert("xasr_ws_ready".into(), json!(xasr_ready));
        m.insert("asr_sensevoice_ready".into(), json!(xasr_ready));
        m.insert("xasr_ws_port".into(), json!(XASR_WS_PORT));
        m.insert("wake_templates".into(), wake_templates);
        m.insert("speaker_lock_active".into(), json!(xasr_ready && wake_cnt > 0));
        m.insert("mode".into(), json!(mode));
        m.insert("gateway".into(), json!("rust_firefly_gateway_v2"));
    }
    Json(obj)
}

async fn get_wake_status() -> impl IntoResponse {
    Json(list_wake_templates())
}

#[derive(Deserialize)]
struct TtsReq {
    #[serde(default)]
    text: String,
}

async fn post_tts_warmup(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    let g = state.guard.read().await;
    let allow_gpu = !g.avoid_gpu && g.vram_total_mb > 0;
    drop(g);
    let already = warmup_genie_async(&state, allow_gpu).await;
    Json(json!({ "ok": true, "already_ready": already, "allow_gpu": allow_gpu }))
}

async fn post_tts(State(state): State<Arc<AppState>>, Json(req): Json<TtsReq>) -> Response {
    let text = req.text.trim().to_string();
    if text.is_empty() {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": "empty text" }))).into_response();
    }
    let allow_gpu = {
        let g = state.guard.read().await;
        !g.avoid_gpu && g.vram_total_mb > 0
    };
    if !ensure_genie_alive(&state, allow_gpu, 3500).await {
        return (
            StatusCode::SERVICE_UNAVAILABLE,
            Json(json!({ "ok": false, "error": "genie_unavailable", "gpu_avoided": !allow_gpu })),
        )
            .into_response();
    }
    match state
        .http
        .post(format!("http://127.0.0.1:{GENIE_PORT}/tts"))
        .json(&json!({ "text": text }))
        .timeout(Duration::from_secs(30))
        .send()
        .await
    {
        Ok(resp) if resp.status().is_success() => {
            let dev = resp
                .headers()
                .get("X-Device-Mode")
                .and_then(|v| v.to_str().ok())
                .unwrap_or("gpu")
                .to_string();
            let bytes = resp.bytes().await.unwrap_or_default();
            let b64 = base64::engine::general_purpose::STANDARD.encode(&bytes);
            Json(json!({
                "ok": true,
                "engine": format!("genie_firefly_{dev}"),
                "format": "wav",
                "audio_b64": b64,
                "gpu_avoided": !allow_gpu
            }))
            .into_response()
        }
        _ => (
            StatusCode::BAD_GATEWAY,
            Json(json!({ "ok": false, "error": "genie_tts_failed", "gpu_avoided": !allow_gpu })),
        )
            .into_response(),
    }
}

async fn post_tts_stream(State(state): State<Arc<AppState>>, Json(req): Json<TtsReq>) -> Response {
    let text = req.text.trim().to_string();
    let allow_gpu = {
        let g = state.guard.read().await;
        !g.avoid_gpu && g.vram_total_mb > 0
    };
    // 热态 0ms 放行；冷启动中只等 1.2s 即快速返回 503，让 OPPO 立刻用本机 TTS 兜底本句，同时后台继续热身供下一句秒享流萤原声
    if text.is_empty() || !ensure_genie_alive(&state, allow_gpu, 1200).await {
        return (
            StatusCode::SERVICE_UNAVAILABLE,
            Json(json!({ "error": "tts stream warming_up_or_unavailable" })),
        )
            .into_response();
    }
    let upstream = match state
        .http
        .post(format!("http://127.0.0.1:{GENIE_PORT}/tts_stream"))
        .json(&json!({ "text": text }))
        .timeout(Duration::from_secs(35))
        .send()
        .await
    {
        Ok(r) if r.status().is_success() => r,
        _ => {
            return (
                StatusCode::BAD_GATEWAY,
                Json(json!({ "error": "genie_stream_failed" })),
            )
                .into_response();
        }
    };

    let mut headers = HeaderMap::new();
    headers.insert(header::CONTENT_TYPE, HeaderValue::from_static("audio/pcm"));
    headers.insert("X-Sample-Rate", HeaderValue::from_static("32000"));
    headers.insert("X-Channels", HeaderValue::from_static("1"));
    headers.insert("X-Bits", HeaderValue::from_static("16"));
    if let Some(dev) = upstream.headers().get("X-Device-Mode") {
        headers.insert("X-Device-Mode", dev.clone());
    }
    let body = Body::from_stream(upstream.bytes_stream());
    (StatusCode::OK, headers, body).into_response()
}

#[derive(Deserialize)]
struct AsrReq {
    #[serde(default)]
    audio_b64: String,
    #[serde(default = "default_true")]
    verify_owner: bool,
}

fn default_true() -> bool {
    true
}

async fn post_asr(Json(req): Json<AsrReq>) -> Response {
    if req.audio_b64.is_empty() {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": "empty audio" }))).into_response();
    }
    match ws_call_xasr(
        json!({
            "cmd": "transcribe_wav",
            "audio_b64": req.audio_b64,
            "verify_owner": req.verify_owner
        }),
        true,
    )
    .await
    {
        Some(res) => {
            let text = res.get("text").and_then(|v| v.as_str()).unwrap_or("").trim();
            let spk_ok = res.get("speaker_ok").and_then(|v| v.as_bool()).unwrap_or(true);
            let spk_score = res.get("speaker_score").and_then(|v| v.as_f64()).unwrap_or(1.0);
            Json(json!({
                "text": text,
                "engine": "pc_cpu_xasr_3dspeaker_0vram",
                "speaker_ok": spk_ok,
                "speaker_score": (spk_score * 1000.0).round() / 1000.0
            }))
            .into_response()
        }
        None => (
            StatusCode::SERVICE_UNAVAILABLE,
            Json(json!({ "error": "xasr_ws_offline" })),
        )
            .into_response(),
    }
}

#[derive(Deserialize)]
struct AudioReq {
    #[serde(default)]
    audio_b64: String,
}

async fn post_wake_check(Json(req): Json<AudioReq>) -> Response {
    if req.audio_b64.is_empty() {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": "empty audio" }))).into_response();
    }
    let res = ws_call_xasr(
        json!({
            "cmd": "transcribe_wav",
            "audio_b64": req.audio_b64,
            "verify_owner": true
        }),
        true,
    )
    .await;
    let (txt, ok, score) = match res {
        Some(v) => (
            v.get("text").and_then(|x| x.as_str()).unwrap_or("").trim().to_string(),
            v.get("speaker_ok").and_then(|x| x.as_bool()).unwrap_or(false),
            v.get("speaker_score").and_then(|x| x.as_f64()).unwrap_or(0.0),
        ),
        None => (String::new(), false, 0.0),
    };
    let matched = ok && (txt.contains("流萤") || txt.contains("刘盈") || txt.contains("留影"));
    let cnt = list_wake_templates().get("count").and_then(|v| v.as_u64()).unwrap_or(0);
    Json(json!({
        "matched": matched,
        "mode": if matched { "rust_xasr_3dspeaker" } else { "rejected" },
        "score": (score * 1000.0).round() / 1000.0,
        "text": txt,
        "command": "",
        "enrolled_count": cnt,
        "asr_engine": "pc_cpu_xasr_3dspeaker_0vram"
    }))
    .into_response()
}

async fn post_wake_enroll(Json(req): Json<AudioReq>) -> Response {
    if req.audio_b64.is_empty() {
        return (StatusCode::BAD_REQUEST, Json(json!({ "ok": false, "error": "empty audio" }))).into_response();
    }
    let raw = match base64::engine::general_purpose::STANDARD.decode(req.audio_b64.trim()) {
        Ok(b) if b.len() >= 4000 => b,
        _ => return (StatusCode::BAD_REQUEST, Json(json!({ "ok": false, "error": "录音太短或数据无效" }))).into_response(),
    };
    // 校验 PCM16 能量避免静音空录
    if raw.len() > 44 {
        let pcm = &raw[44..];
        let mut sum_sq = 0.0_f64;
        let mut n = 0_usize;
        for chunk in pcm.chunks_exact(2) {
            let s = i16::from_le_bytes([chunk[0], chunk[1]]) as f64;
            sum_sq += s * s;
            n += 1;
        }
        let rms = if n > 0 { (sum_sq / n as f64).sqrt() } else { 0.0 };
        if rms < 180.0 {
            return Json(json!({ "ok": false, "error": "声音太小，请靠近再清晰喊一遍「流萤流萤」" })).into_response();
        }
    }

    let dir = wake_template_dir();
    let _ = std::fs::create_dir_all(&dir);
    let mut existing: Vec<PathBuf> = std::fs::read_dir(&dir)
        .ok()
        .into_iter()
        .flatten()
        .flatten()
        .map(|e| e.path())
        .filter(|p| p.extension().and_then(|s| s.to_str()).map(|s| s.eq_ignore_ascii_case("wav")).unwrap_or(false))
        .collect();
    existing.sort();
    while existing.len() >= MAX_TEMPLATES {
        if let Some(old) = existing.first() {
            let _ = std::fs::remove_file(old);
        }
        existing.remove(0);
    }

    let fname = format!("wake_{}.wav", now_ms());
    if let Err(e) = std::fs::write(dir.join(&fname), &raw) {
        return (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "ok": false, "error": e.to_string() }))).into_response();
    }
    let _ = ws_call_xasr(json!({ "cmd": "reload_wake" }), false).await;
    let st = list_wake_templates();
    let cnt = st.get("count").and_then(|v| v.as_u64()).unwrap_or(1);
    Json(json!({
        "ok": true,
        "count": cnt,
        "file": fname,
        "status": st
    }))
    .into_response()
}

async fn post_wake_clear() -> impl IntoResponse {
    let dir = wake_template_dir();
    if let Ok(rd) = std::fs::read_dir(&dir) {
        for e in rd.flatten() {
            let p = e.path();
            if p.extension().and_then(|s| s.to_str()).map(|s| s.eq_ignore_ascii_case("wav")).unwrap_or(false) {
                let _ = std::fs::remove_file(p);
            }
        }
    }
    let _ = ws_call_xasr(json!({ "cmd": "reload_wake" }), false).await;
    Json(json!({ "ok": true, "count": 0 }))
}

#[tokio::main]
async fn main() {
    // 远场唤醒与 3D-Speaker 声纹锁已迁至 OPPO Hub 本地端侧，默认不再常驻启动 xasr_ws_server.py
    if std::env::var("ENABLE_PC_XASR").ok().as_deref() == Some("1") {
        ensure_xasr_ws_started();
    }

    let port: u16 = std::env::var("VOICE_ENGINE_PORT")
        .ok()
        .and_then(|s| s.parse().ok())
        .unwrap_or(5247);

    let state = Arc::new(AppState {
        http: reqwest::Client::builder()
            .pool_idle_timeout(Duration::from_secs(30))
            .build()
            .expect("reqwest client"),
        guard: RwLock::new(GpuGuardState::default()),
        last_avoid_ts: Mutex::new(0),
        genie_child: Mutex::new(None),
    });

    // 启动即刷新一次 GPU 状态，随后每 4 秒异步后台巡检（完全不阻塞 HTTP 响应）
    refresh_gpu_guard(&state).await;
    let bg_state = Arc::clone(&state);
    tokio::spawn(async move {
        loop {
            tokio::time::sleep(Duration::from_secs(4)).await;
            refresh_gpu_guard(&bg_state).await;
        }
    });

    let app = Router::new()
        .route("/", get(get_gpu_status))
        .route("/api/gpu_status", get(get_gpu_status))
        .route("/api/wake/status", get(get_wake_status))
        .route("/api/tts", post(post_tts))
        .route("/api/tts/warmup", post(post_tts_warmup))
        .route("/api/warmup", post(post_tts_warmup))
        .route("/api/tts_stream", post(post_tts_stream))
        .route("/api/asr", post(post_asr))
        .route("/api/wake/check", post(post_wake_check))
        .route("/api/wake/enroll", post(post_wake_enroll))
        .route("/api/wake/clear", post(post_wake_clear))
        .with_state(state);

    let addr = SocketAddr::from(([0, 0, 0, 0], port));
    match tokio::net::TcpListener::bind(addr).await {
        Ok(listener) => {
            println!("Firefly Rust Gateway listening on 0.0.0.0:{port}");
            let _ = axum::serve(listener, app).await;
        }
        Err(e) => {
            eprintln!("Port {port} already in use ({e}), exiting duplicate gateway.");
        }
    }
}
