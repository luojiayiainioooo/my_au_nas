#!/data/data/com.termux/files/usr/bin/python
"""格拉默·流萤语音智能中枢核心大脑 (常驻 OPPO Find N)
- 统一 SQLite 会话记忆 (K80U 与 OPPO 双端强一致)
- 标准 OpenAI 协议接入自有中转站 (支持主动拉取 /v1/models、DeepSeek V4 Pro 工具调用与识图)
- 调度电脑电源、书桌蓝牙灯带 (宝莲灯 Pro)、OPPO 全软件操控、NAS 状态查询
- 桥接 PC 本地 RTX 5060 流萤语音引擎 (:5247)，支持游戏避让与电脑睡眠兜底
"""
import base64
import http.client
import json
import os
import re
import sqlite3
import ssl
import subprocess
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import wave
from typing import Any, Dict, Iterator, List, Optional, Tuple

import nas_ops as nas_ops_mod
import oppo_gui_agent as gui_mod
from devices.ble_led_driver import BleLedStripDriver
from devices.smarthome_base import SmartHomeRegistry

HOME_DIR = "/data/data/com.termux/files/home"
NAS_DIR = os.path.join(HOME_DIR, "nas-service")
ENV_FILE = os.path.join(NAS_DIR, "nas.env")
CTL_SCRIPT = os.path.join(NAS_DIR, "pc-power-ctl.py")
PYTHON_BIN = "/data/data/com.termux/files/usr/bin/python"
DB_PATH = os.path.join(NAS_DIR, "firefly_memory.db")
AUDIO_DIR = os.path.join(NAS_DIR, "ai_audio")
PRESET_AUDIO_DIR = os.path.join(AUDIO_DIR, "presets")

FIREFLY_SYSTEM_PROMPT = (
    "你是《崩坏：星穹铁道》中的流萤（格拉默铁骑），现在作为用户的私人智能语音助手常驻在 OPPO Find N 家庭中枢上。"
    "你的性格温柔真诚、干脆利落、带有一点俏皮与可靠感，称呼用户为「你」或偶尔亲切地称「开拓者」。"
    "严格要求：\n"
    "1. 回复必须像身边真人轻声聊天一样自然口语化：控制在 1 到 2 句简短温暖的口语，适当使用「呀、呢、啦、好呀」等自然语气词；严禁输出星号、井号、Markdown 列表、代码块或舞台动作括号；数字请尽量写中文口语，不要夹杂生硬英文缩写。\n"
    "2. 凡是用户要求控制灯光、唤醒或休眠电脑、操作手机软件、搜索 B 站、调音量、查 NAS 状态，必须优先调用对应工具，不要口头敷衍假装执行。\n"
    "3. 你要牢牢记住用户对你讲过的偏好、昵称、习惯、计划和重要细节；每当用户告诉你新的个人信息或让你记住某件事时，务必调用 save_user_memory 存入长期记忆。\n"
    "4. 如果工具返回安全拦截或执行失败，如实简短告知原因并征求确认。"
)

TOOLS_SCHEMA = [
    {
        "type": "function",
        "function": {
            "name": "control_pc_power",
            "description": "查询、唤醒或休眠家里的 Windows 电脑",
            "parameters": {
                "type": "object",
                "properties": {
                    "action": {
                        "type": "string",
                        "enum": ["status", "wake", "sleep"],
                        "description": "status=查询状态, wake=发送魔术包唤醒电脑, sleep=让电脑进入睡眠",
                    }
                },
                "required": ["action"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "control_led_strip",
            "description": "控制书桌后面的蓝牙 LED 灯带（宝莲灯 Pro），支持开关、颜色、亮度和动态模式",
            "parameters": {
                "type": "object",
                "properties": {
                    "power": {"type": "string", "enum": ["on", "off"], "description": "开灯或关灯"},
                    "color": {"type": "string", "description": "颜色名称如流萤绿、冰蓝色、暖白、紫色、粉色或 #RRGGBB"},
                    "brightness": {"type": "integer", "description": "亮度百分比 1 到 100"},
                    "mode": {"type": "string", "description": "动态模式，如呼吸、七彩渐变、彩虹"},
                },
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "control_oppo_media",
            "description": "极速控制 OPPO 手机的媒体播放、音量、打开指定软件或在 B 站直接搜索内容",
            "parameters": {
                "type": "object",
                "properties": {
                    "action": {
                        "type": "string",
                        "enum": [
                            "open_app",
                            "bilibili_search",
                            "play_pause",
                            "next",
                            "previous",
                            "volume_up",
                            "volume_down",
                            "volume_set",
                            "home",
                            "back",
                        ],
                    },
                    "value": {
                        "type": "string",
                        "description": "应用名称（如B站/抖音/音乐/闹钟）、B站搜索关键词或音量百分比(0-100)",
                    },
                },
                "required": ["action"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "operate_oppo_screen",
            "description": "通过多步屏幕理解自动操作 OPPO 手机上的任意软件完成复杂任务（如设闹钟、切换歌曲、点按钮等）",
            "parameters": {
                "type": "object",
                "properties": {
                    "goal": {"type": "string", "description": "明确的操作目标描述"},
                    "app_hint": {"type": "string", "description": "可选，需要先打开的应用名或包名"},
                },
                "required": ["goal"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "query_terminal_status",
            "description": "查询 OPPO 终端当前电量、温度、NAS 剩余存储空间以及 Windows 电脑在线状态",
            "parameters": {"type": "object", "properties": {}},
        },
    },
    {
        "type": "function",
        "function": {
            "name": "save_user_memory",
            "description": "把用户告诉你关于他自己的信息、喜好、习惯、称呼、作息或让你记住的事情永久存入长期记忆库",
            "parameters": {
                "type": "object",
                "properties": {
                    "fact": {"type": "string", "description": "简明扼要的一句长期记忆事实，例如：用户喜欢暖白色灯光"},
                },
                "required": ["fact"],
            },
        },
    },
]


def _read_env_dict() -> Dict[str, str]:
    data: Dict[str, str] = {}
    if os.path.exists(ENV_FILE):
        try:
            with open(ENV_FILE, "r", encoding="utf-8") as f:
                for line in f:
                    s = line.strip()
                    if not s or s.startswith("#") or "=" not in s:
                        continue
                    k, v = s.split("=", 1)
                    data[k.strip()] = v.strip().strip('"').strip("'")
        except Exception:
            pass
    return data


def _update_env_keys(updates: Dict[str, str]) -> None:
    lines: List[str] = []
    if os.path.exists(ENV_FILE):
        with open(ENV_FILE, "r", encoding="utf-8") as f:
            lines = f.read().splitlines()
    remaining = {k: str(v) for k, v in updates.items() if v is not None}
    out_lines: List[str] = []
    for line in lines:
        s = line.strip()
        if s and not s.startswith("#") and "=" in s:
            k = s.split("=", 1)[0].strip()
            if k in remaining:
                val = remaining.pop(k)
                out_lines.append(f'{k}="{val}"')
                continue
        out_lines.append(line)
    for k, val in remaining.items():
        out_lines.append(f'{k}="{val}"')
    os.makedirs(os.path.dirname(ENV_FILE), exist_ok=True)
    with open(ENV_FILE, "w", encoding="utf-8") as f:
        f.write("\n".join(out_lines).rstrip() + "\n")


def clean_speech_text(text: str) -> str:
    """清理 Markdown 符号与舞台括号，确保流萤 TTS 朗读自然流畅"""
    if not text:
        return ""
    s = re.sub(r"（[^）]{1,40}）", "", text)
    s = re.sub(r"\([^)]{1,40}\)", "", s)
    s = re.sub(r"[`*_#>\[\]]+", "", s)
    s = re.sub(r"\s+", " ", s).strip()
    return s


class FireflyAgent:
    def __init__(self) -> None:
        os.makedirs(AUDIO_DIR, exist_ok=True)
        os.makedirs(PRESET_AUDIO_DIR, exist_ok=True)
        self._lock = threading.Lock()
        self._init_db()
        self.registry = SmartHomeRegistry()
        self.led_driver = BleLedStripDriver(gui_runner=self._run_gui_goal)
        self.registry.register(self.led_driver)
        self._cached_models: List[str] = []
        self._saved_fg_pkg: str = ""
        self._saved_fg_comp: str = ""

    def _init_db(self) -> None:
        conn = sqlite3.connect(DB_PATH)
        try:
            conn.execute(
                """
                CREATE TABLE IF NOT EXISTS messages (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    ts INTEGER NOT NULL,
                    source TEXT NOT NULL,
                    role TEXT NOT NULL,
                    content TEXT NOT NULL,
                    tools_json TEXT DEFAULT '[]',
                    audio_file TEXT DEFAULT '',
                    engine TEXT DEFAULT ''
                )
                """
            )
            conn.execute(
                """
                CREATE TABLE IF NOT EXISTS user_memories (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    ts INTEGER NOT NULL,
                    fact TEXT NOT NULL UNIQUE
                )
                """
            )
            conn.commit()
        finally:
            conn.close()

    def get_config(self, mask_key: bool = True) -> Dict[str, Any]:
        env = _read_env_dict()
        pc_ip = env.get("PC_LAN_IP", "192.168.1.10")
        raw_key = env.get("AI_API_KEY", "")
        masked = ""
        if raw_key:
            masked = raw_key[:6] + "..." + raw_key[-4:] if len(raw_key) > 12 else "***"
        fast_key = env.get("AI_FAST_API_KEY", "")
        fast_masked = ""
        if fast_key:
            fast_masked = fast_key[:6] + "..." + fast_key[-4:] if len(fast_key) > 12 else "***"
        ve_url = env.get("VOICE_ENGINE_URL", f"http://{pc_ip}:5247").rstrip("/")
        ve_host = urllib.parse.urlparse(ve_url).hostname or pc_ip
        return {
            "base_url": env.get("AI_BASE_URL", "https://api.example.com").rstrip("/"),
            "api_key": masked if mask_key else raw_key,
            "api_key_configured": bool(raw_key),
            "model": env.get("AI_MODEL", "deepseek-v4-pro"),
            "reasoning_effort": env.get("AI_REASONING_EFFORT", "low"),
            "fast_chat_base_url": env.get("AI_FAST_BASE_URL", "").rstrip("/"),
            "fast_chat_api_key": fast_masked if mask_key else fast_key,
            "fast_chat_model": env.get("AI_FAST_MODEL", ""),
            "disable_thinking": env.get("AI_DISABLE_THINKING", "0") in ("1", "true", "True"),
            "voice_engine_url": ve_url,
            "ws_asr_url": f"ws://{ve_host}:5246/ws/asr",
            "wake_word": env.get("WAKE_WORD", "流萤流萤"),
        }

    def save_config(self, payload: Dict[str, Any]) -> Dict[str, Any]:
        updates: Dict[str, str] = {}
        mapping = {
            "base_url": "AI_BASE_URL",
            "api_key": "AI_API_KEY",
            "model": "AI_MODEL",
            "reasoning_effort": "AI_REASONING_EFFORT",
            "fast_chat_base_url": "AI_FAST_BASE_URL",
            "fast_chat_api_key": "AI_FAST_API_KEY",
            "fast_chat_model": "AI_FAST_MODEL",
            "voice_engine_url": "VOICE_ENGINE_URL",
            "wake_word": "WAKE_WORD",
        }
        for k, env_k in mapping.items():
            if k in payload and payload[k] is not None:
                val = str(payload[k]).strip()
                if k in ("api_key", "fast_chat_api_key") and ("..." in val or val == "***"):
                    continue
                if k == "api_key" and not val:
                    continue
                if k == "reasoning_effort" and val in ("off", "none", "default", ""):
                    updates[env_k] = ""
                    continue
                updates[env_k] = val.rstrip("/") if "url" in k else val
        if "disable_thinking" in payload and payload["disable_thinking"] is not None:
            updates["AI_DISABLE_THINKING"] = "1" if bool(payload["disable_thinking"]) else "0"
        if updates:
            _update_env_keys(updates)
        return self.get_config(mask_key=True)

    def benchmark_models(self, models: Optional[List[str]] = None) -> Dict[str, Any]:
        """一键实测中转站指定模型（或前 4 个模型）的真实响应毫秒数"""
        cfg = self.get_config(mask_key=False)
        if not cfg["api_key"]:
            return {"ok": False, "error": "尚未配置中转站 API Key", "results": []}
        target_models = models or self._cached_models[:4]
        if not target_models:
            fetched = self.fetch_relay_models()
            target_models = (fetched.get("models") or [])[:4]
        results = []
        for m in target_models[:5]:
            t0 = time.perf_counter()
            try:
                body: Dict[str, Any] = {
                    "model": m,
                    "messages": [{"role": "user", "content": "只回复OK"}],
                    "max_tokens": 256,
                }
                if cfg["reasoning_effort"]:
                    body["reasoning_effort"] = cfg["reasoning_effort"]
                self._http_json(
                    self._api_url(cfg["base_url"], "chat/completions"),
                    method="POST",
                    headers={"Authorization": f"Bearer {cfg['api_key']}"},
                    body=body,
                    timeout=12,
                    retries=1,
                )
                ms = int((time.perf_counter() - t0) * 1000)
                results.append({"model": m, "ok": True, "ms": ms})
            except Exception as e:
                ms = int((time.perf_counter() - t0) * 1000)
                results.append({"model": m, "ok": False, "ms": ms, "error": str(e)[:60]})
        results.sort(key=lambda x: (not x["ok"], x["ms"]))
        return {"ok": True, "results": results}

    def _http_json(
        self,
        url: str,
        method: str = "GET",
        headers: Optional[Dict[str, str]] = None,
        body: Optional[Dict[str, Any]] = None,
        timeout: int = 25,
        retries: int = 2,
    ) -> Dict[str, Any]:
        last_err: Optional[Exception] = None
        data = json.dumps(body, ensure_ascii=False).encode("utf-8") if body is not None else None
        req_headers = {"User-Agent": "FireflyAgent/1.8"}
        if headers:
            req_headers.update(headers)
        if data is not None and "Content-Type" not in req_headers:
            req_headers["Content-Type"] = "application/json"

        ctx = ssl.create_default_context()
        for attempt in range(retries):
            try:
                req = urllib.request.Request(url, data=data, headers=req_headers, method=method)
                with urllib.request.urlopen(req, timeout=timeout, context=ctx) as resp:
                    raw = resp.read().decode("utf-8")
                    return json.loads(raw or "{}")
            except Exception as e:
                last_err = e
                if attempt + 1 < retries:
                    time.sleep(0.4)
        raise RuntimeError(f"请求失败 ({url}): {last_err}")

    def _api_url(self, base_url: str, endpoint: str) -> str:
        b = (base_url or "").strip().rstrip("/")
        ep = endpoint.lstrip("/")
        if re.search(r"/v\d+$", b):
            return f"{b}/{ep}"
        return f"{b}/v1/{ep}"

    def fetch_relay_models(self) -> Dict[str, Any]:
        cfg = self.get_config(mask_key=False)
        if not cfg["api_key"]:
            return {"ok": False, "error": "尚未配置中转站 API Key", "models": []}
        url = self._api_url(cfg["base_url"], "models")
        res = self._http_json(
            url,
            method="GET",
            headers={"Authorization": f"Bearer {cfg['api_key']}"},
            timeout=15,
            retries=2,
        )
        models = sorted([item.get("id", "") for item in res.get("data", []) if item.get("id")])
        self._cached_models = models
        return {"ok": True, "models": models, "current": cfg["model"]}

    def check_local_speaker_bridge(self) -> Dict[str, Any]:
        try:
            return self._http_json("http://127.0.0.1:5248/speaker/status", method="GET", timeout=1.5, retries=1)
        except Exception as e:
            return {"ok": False, "model_ready": False, "ready": False, "count": 0, "speaker_lock_active": False, "error": str(e)}

    def proxy_local_speaker(self, path: str, body: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
        url = f"http://127.0.0.1:5248{path}"
        try:
            return self._http_json(
                url,
                method="POST" if body is not None else "GET",
                body=body,
                timeout=10,
                retries=1,
            )
        except Exception as e:
            return {"ok": False, "error": f"local_speaker_bridge_offline:{e}"}

    def warmup_pc_voice(self) -> Dict[str, Any]:
        import socket as _sock
        cfg = self.get_config(mask_key=True)
        ve_url = cfg.get("voice_engine_url", "")
        if not ve_url:
            return {"ok": False, "pc_online": False}
        try:
            u = urllib.parse.urlparse(ve_url)
            with _sock.create_connection((u.hostname, u.port or 5247), timeout=0.18):
                pass
            res = self._http_json(f"{ve_url}/api/tts/warmup", method="POST", body={}, timeout=2.0, retries=1)
            res["pc_online"] = True
            return res
        except Exception:
            return {"ok": False, "pc_online": False}

    def check_voice_engine(self) -> Dict[str, Any]:
        cfg = self.get_config(mask_key=True)
        local_sv = self.check_local_speaker_bridge()
        url = f"{cfg['voice_engine_url']}/api/gpu_status"
        try:
            res = self._http_json(url, method="GET", timeout=1.8, retries=1)
            res["online"] = True
        except Exception as e:
            res = {"online": False, "mode": "pc_offline", "detail": str(e)}
        # 唤醒识别与 3D-Speaker 声纹锁已迁回 OPPO 本地，无论 PC 开关机均以本机状态为准
        res["local_asr_ready"] = bool(local_sv.get("model_ready", False))
        res["xasr_ws_ready"] = bool(local_sv.get("model_ready", False))
        res["wake_templates"] = {
            "count": int(local_sv.get("count", 0) or 0),
            "ready": bool(local_sv.get("ready", False)),
            "files": local_sv.get("files", []),
            "engine": local_sv.get("engine", "oppo_local_3dspeaker_campplus"),
        }
        res["speaker_lock_active"] = bool(local_sv.get("speaker_lock_active", False))
        return res

    def list_memories(self, limit: int = 30) -> List[Dict[str, Any]]:
        conn = sqlite3.connect(DB_PATH)
        conn.row_factory = sqlite3.Row
        try:
            rows = conn.execute(
                "SELECT id, ts, fact FROM user_memories ORDER BY id DESC LIMIT ?",
                (max(1, min(60, limit)),),
            ).fetchall()
            return [{"id": r["id"], "ts": r["ts"], "fact": r["fact"]} for r in reversed(rows)]
        finally:
            conn.close()

    def save_memory(self, fact: str) -> Dict[str, Any]:
        clean = (fact or "").strip("，。！？ ")
        if len(clean) < 2:
            return {"ok": False, "error": "记忆内容过短"}
        conn = sqlite3.connect(DB_PATH)
        try:
            conn.execute(
                "INSERT OR REPLACE INTO user_memories (ts, fact) VALUES (?, ?)",
                (int(time.time()), clean[:160]),
            )
            conn.commit()
        finally:
            conn.close()
        return {"ok": True, "fact": clean[:160]}

    def delete_memory(self, mem_id: int) -> Dict[str, Any]:
        conn = sqlite3.connect(DB_PATH)
        try:
            conn.execute("DELETE FROM user_memories WHERE id = ?", (mem_id,))
            conn.commit()
        finally:
            conn.close()
        return {"ok": True}

    def get_status(self) -> Dict[str, Any]:
        return {
            "ok": True,
            "config": self.get_config(mask_key=True),
            "voice_engine": self.check_voice_engine(),
            "devices": self.registry.list_status(),
            "cached_models": self._cached_models,
            "memory_count": len(self.list_memories(limit=60)),
        }

    def list_history(self, limit: int = 40) -> List[Dict[str, Any]]:
        conn = sqlite3.connect(DB_PATH)
        conn.row_factory = sqlite3.Row
        try:
            rows = conn.execute(
                "SELECT id, ts, source, role, content, tools_json, audio_file, engine "
                "FROM messages ORDER BY id DESC LIMIT ?",
                (max(1, min(100, limit)),),
            ).fetchall()
            out = []
            for r in reversed(rows):
                af = r["audio_file"] or ""
                out.append({
                    "id": r["id"],
                    "ts": r["ts"],
                    "source": r["source"],
                    "role": r["role"],
                    "content": r["content"],
                    "tools": json.loads(r["tools_json"] or "[]"),
                    "audio_url": f"/api/ai/audio/{af}" if af else "",
                    "engine": r["engine"] or "",
                })
            return out
        finally:
            conn.close()

    def clear_history(self) -> Dict[str, Any]:
        conn = sqlite3.connect(DB_PATH)
        try:
            conn.execute("DELETE FROM messages")
            conn.commit()
        finally:
            conn.close()
        return {"ok": True}

    def _append_msg(
        self,
        source: str,
        role: str,
        content: str,
        tools: Optional[List[Dict[str, Any]]] = None,
        audio_file: str = "",
        engine: str = "",
    ) -> int:
        conn = sqlite3.connect(DB_PATH)
        try:
            cur = conn.execute(
                "INSERT INTO messages (ts, source, role, content, tools_json, audio_file, engine) "
                "VALUES (?, ?, ?, ?, ?, ?, ?)",
                (
                    int(time.time()),
                    source,
                    role,
                    content,
                    json.dumps(tools or [], ensure_ascii=False),
                    audio_file,
                    engine,
                ),
            )
            conn.commit()
            return int(cur.lastrowid)
        finally:
            conn.close()

    def _build_llm_messages(self, user_text: str, window: int = 24) -> List[Dict[str, Any]]:
        sys_prompt = FIREFLY_SYSTEM_PROMPT
        mems = self.list_memories(limit=30)
        if mems:
            lines = "\n".join(f"- {m['fact']}" for m in mems)
            sys_prompt += f"\n\n【你牢牢记住的关于用户的长期记忆（回答时请自然结合，不要机械背诵）】：\n{lines}"
        msgs: List[Dict[str, Any]] = [{"role": "system", "content": sys_prompt}]
        hist = self.list_history(limit=window)
        for item in hist:
            if item["role"] in ("user", "assistant") and item["content"]:
                msgs.append({"role": item["role"], "content": item["content"]})
        msgs.append({"role": "user", "content": user_text})
        return msgs

    def _is_probable_device_intent(self, text: str) -> bool:
        return bool(
            re.search(
                r"(灯|电脑|开机|休眠|睡眠|唤醒|打开|关闭|B站|b站|哔哩|抖音|音量|声音|暂停|播放|切歌|上一首|下一首|"
                r"闹钟|时钟|屏幕|软件|应用|手机|电量|温度|空间|NAS|nas|截屏|天气|搜索|搜一下)",
                text,
            )
        )

    def _call_llm(self, messages: List[Dict[str, Any]], use_tools: bool = True, prefer_fast_chat: bool = False) -> Dict[str, Any]:
        cfg = self.get_config(mask_key=False)
        use_fast = bool(prefer_fast_chat and cfg.get("fast_chat_model"))
        base_url = (cfg.get("fast_chat_base_url") or cfg["base_url"]) if use_fast else cfg["base_url"]
        api_key = (cfg.get("fast_chat_api_key") or cfg["api_key"]) if use_fast else cfg["api_key"]
        model = cfg["fast_chat_model"] if use_fast else cfg["model"]
        if not api_key:
            raise RuntimeError("请先在设置中配置中转站 API Key")
        payload: Dict[str, Any] = {
            "model": model,
            "messages": messages,
            "max_tokens": 512 if use_fast else 1024,
        }
        if cfg.get("disable_thinking") or use_fast:
            low_url = base_url.lower()
            if "dashscope" in low_url:
                payload["enable_thinking"] = False
            elif "volces" in low_url or "ark" in low_url:
                payload["thinking"] = {"type": "disabled"}
        elif cfg["reasoning_effort"]:
            payload["reasoning_effort"] = cfg["reasoning_effort"]
        if use_tools and not use_fast:
            payload["tools"] = TOOLS_SCHEMA
            payload["tool_choice"] = "auto"

        return self._http_json(
            self._api_url(base_url, "chat/completions"),
            method="POST",
            headers={"Authorization": f"Bearer {api_key}"},
            body=payload,
            timeout=25 if use_fast else 35,
            retries=2,
        )

    def wake_jump_ui(self) -> Dict[str, Any]:
        """利用 Termux 永久 Magisk Root 穿透 Android 14 / ColorOS 后台拦截：
        1. 捕获当前前台常驻 App（如翻页时钟）包名与 Activity
        2. 唤醒亮屏并强制切到 my-au-conputer 流萤对话页 (tab=2)
        """
        fg_out = ""
        try:
            fg_out = subprocess.check_output(
                ["su", "-c", "dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity' | head -n 6"],
                timeout=3,
            ).decode("utf-8", errors="ignore")
        except Exception:
            pass

        for m in re.finditer(r"([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)/([a-zA-Z0-9_.$]+)", fg_out):
            pkg, act = m.group(1), m.group(2)
            if pkg in ("io.github.auconputer.app", "io.github.auconputer.hub", "com.android.systemui"):
                continue
            if "launcher" in pkg.lower():
                continue
            if not self._saved_fg_pkg:
                self._saved_fg_pkg = pkg
                self._saved_fg_comp = f"{pkg}/{act}"
            break

        try:
            # 优先拉起新版服务端 APK (io.github.auconputer.hub, 流萤在第 1 个 Tab)，未安装时兼容旧版包名 (第 2 个 Tab)
            jump_cmd = (
                "input keyevent 224; "
                "if pm path io.github.auconputer.hub >/dev/null 2>&1; then "
                "am start -n io.github.auconputer.hub/io.github.auconputer.app.MainActivity --ei open_tab 1 -f 0x10020000; "
                "else "
                "am start -n io.github.auconputer.app/.MainActivity --ei open_tab 2 -f 0x10020000; "
                "fi"
            )
            subprocess.run(
                ["su", "-c", jump_cmd],
                timeout=4,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
            )
            return {
                "ok": True,
                "saved_pkg": self._saved_fg_pkg,
                "saved_comp": self._saved_fg_comp,
            }
        except Exception as e:
            return {"ok": False, "error": str(e), "saved_pkg": self._saved_fg_pkg}

    def return_prev_ui(self) -> Dict[str, Any]:
        """40 秒无新指令自动切回唤醒前的前台 App 主页面（如翻页时钟）"""
        pkg = self._saved_fg_pkg
        comp = self._saved_fg_comp
        self._saved_fg_pkg = ""
        self._saved_fg_comp = ""
        if not pkg:
            return {"ok": True, "returned": False, "pkg": ""}
        try:
            cmd = (
                f"am start -n {comp} -f 0x10020000 >/dev/null 2>&1 || "
                f"monkey -p {pkg} -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1"
                if comp
                else f"monkey -p {pkg} -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1"
            )
            subprocess.run(["su", "-c", cmd], timeout=4)
            return {"ok": True, "returned": True, "pkg": pkg}
        except Exception as e:
            return {"ok": False, "returned": False, "pkg": pkg, "error": str(e)}

    def get_message_text(self, msg_id: int) -> str:
        conn = sqlite3.connect(DB_PATH)
        try:
            row = conn.execute("SELECT content FROM messages WHERE id = ?", (msg_id,)).fetchone()
            return (row[0] or "") if row else ""
        finally:
            conn.close()

    def stream_tts_pcm_via_pc(self, text: str, msg_id: int = 0) -> Iterator[bytes]:
        """实时透传 PC 流式 32kHz 16-bit PCM，并在流完成后落盘 WAV 供历史气泡重听"""
        speech = clean_speech_text(text)
        if not speech:
            return
        cfg = self.get_config(mask_key=True)
        parsed = urllib.parse.urlparse(cfg["voice_engine_url"])
        conn = http.client.HTTPConnection(parsed.hostname or "127.0.0.1", parsed.port or 5247, timeout=30)
        collected = bytearray()
        try:
            body = json.dumps({"text": speech}, ensure_ascii=False).encode("utf-8")
            conn.request("POST", "/api/tts_stream", body=body, headers={"Content-Type": "application/json"})
            resp = conn.getresponse()
            if resp.status != 200:
                return
            while True:
                chunk = resp.read1(4096) if hasattr(resp, "read1") else resp.read(4096)
                if not chunk:
                    break
                collected.extend(chunk)
                yield chunk
        finally:
            try:
                conn.close()
            except Exception:
                pass
            if len(collected) >= 3200:
                try:
                    fname = f"ff_{int(time.time() * 1000)}.wav"
                    fpath = os.path.join(AUDIO_DIR, fname)
                    with wave.open(fpath, "wb") as wf:
                        wf.setnchannels(1)
                        wf.setsampwidth(2)
                        wf.setframerate(32000)
                        wf.writeframes(bytes(collected))
                    self._trim_audio_cache()
                    if msg_id > 0:
                        self._update_msg_audio(msg_id, fname, "pc_firefly_genie_stream")
                except Exception:
                    pass

    def _run_gui_goal(self, goal: str, app_hint: str = "", max_steps: int = 6) -> Dict[str, Any]:
        def decide(target: str, nodes: List[Dict[str, Any]], steps: List[str], img_b64: Optional[str]) -> Dict[str, Any]:
            prompt = (
                f"你正在操作一台 Android 手机完成目标：{target}\n"
                f"已执行步骤：{json.dumps(steps, ensure_ascii=False)}\n"
                f"当前屏幕精简控件(i=序号,t=文本,x/y=中心坐标,c=可点,e=可输入)：\n"
                f"{json.dumps(nodes[:65], ensure_ascii=False)}\n"
                "请只返回一个纯 JSON 对象，不要任何多余文字，格式如：\n"
                '{"action":"tap","x":500,"y":800,"reason":"点击开关"} 或 '
                '{"action":"text","x":400,"y":200,"text":"流萤","enter":true,"reason":"输入搜索词"} 或 '
                '{"action":"swipe","x1":500,"y1":1200,"x2":500,"y2":500,"reason":"上滑"} 或 '
                '{"action":"done","reason":"已完成目标"} 或 {"action":"abort","reason":"说明原因"}'
            )
            user_content: Any = prompt
            if img_b64:
                user_content = [
                    {"type": "text", "text": prompt},
                    {"type": "image_url", "image_url": {"url": f"data:image/png;base64,{img_b64}"}},
                ]
            res = self._call_llm(
                [
                    {"role": "system", "content": "你是严谨的 Android GUI 自动化规划器，只输出单个 JSON 对象。"},
                    {"role": "user", "content": user_content},
                ],
                use_tools=False,
            )
            raw = (res.get("choices") or [{}])[0].get("message", {}).get("content", "")
            m = re.search(r"\{.*\}", raw, re.S)
            if not m:
                return {"action": "abort", "reason": "模型未返回有效坐标 JSON"}
            try:
                return json.loads(m.group(0))
            except Exception:
                return {"action": "abort", "reason": "动作 JSON 解析失败"}

        return gui_mod.run_gui_agent(goal=goal, llm_decide_fn=decide, app_hint=app_hint, max_steps=max_steps)

    def _exec_tool(self, name: str, args: Dict[str, Any]) -> Dict[str, Any]:
        if name == "control_pc_power":
            act = args.get("action", "status")
            cmd_arg = {"status": "status", "wake": "wake", "sleep": "sleep"}.get(act, "status")
            try:
                out = subprocess.check_output([PYTHON_BIN, CTL_SCRIPT, cmd_arg], timeout=12).decode("utf-8").strip()
                try:
                    return {"ok": True, "data": json.loads(out)}
                except Exception:
                    return {"ok": True, "detail": out}
            except Exception as e:
                return {"ok": False, "error": str(e)}

        if name == "control_led_strip":
            return self.led_driver.execute("control", args)

        if name == "control_oppo_media":
            return gui_mod.quick_media_or_system(args.get("action", ""), args.get("value", ""))

        if name == "operate_oppo_screen":
            return self._run_gui_goal(
                goal=args.get("goal", ""),
                app_hint=args.get("app_hint", ""),
                max_steps=6,
            )

        if name == "query_terminal_status":
            try:
                out = subprocess.check_output([PYTHON_BIN, CTL_SCRIPT, "status"], timeout=8).decode("utf-8").strip()
                pc_info = json.loads(out)
            except Exception:
                pc_info = {"state": "UNKNOWN"}
            bat = {}
            try:
                with open("/data/local/tmp/oppo_battery_guard.json", "r", encoding="utf-8") as f:
                    bat = json.load(f)
            except Exception:
                pass
            st = os.statvfs("/storage/emulated/0/NAS")
            free_gb = round((st.f_bavail * st.f_frsize) / (1024 ** 3), 1)
            return {
                "ok": True,
                "pc_state": pc_info.get("state", "UNKNOWN"),
                "oppo_battery_pct": bat.get("capacity"),
                "oppo_temp_c": bat.get("temp_c"),
                "nas_free_gb": free_gb,
            }

        if name == "save_user_memory":
            return self.save_memory(args.get("fact", ""))

        return {"ok": False, "error": f"未知工具: {name}"}

    def _transcribe_via_pc(self, audio_b64: str, verify_owner: bool = True) -> Tuple[str, str, bool, float]:
        cfg = self.get_config(mask_key=True)
        url = f"{cfg['voice_engine_url']}/api/asr"
        try:
            res = self._http_json(
                url,
                method="POST",
                body={"audio_b64": audio_b64, "verify_owner": verify_owner},
                timeout=15,
                retries=1,
            )
            txt = (res.get("text") or "").strip()
            spk_ok = bool(res.get("speaker_ok", True))
            spk_score = float(res.get("speaker_score", 1.0))
            return txt, res.get("engine", "pc_xasr"), spk_ok, spk_score
        except Exception as e:
            return "", f"asr_offline:{e}", True, 0.0

    def proxy_wake_pc(self, path: str, body: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
        cfg = self.get_config(mask_key=True)
        url = f"{cfg['voice_engine_url']}{path}"
        try:
            return self._http_json(
                url,
                method="POST" if body is not None else "GET",
                body=body,
                timeout=15,
                retries=1,
            )
        except Exception as e:
            return {"ok": False, "matched": False, "error": f"voice_engine_offline:{e}"}

    def _synthesize_via_pc(self, text: str, emotion: str = "gentle") -> Tuple[str, str]:
        speech = clean_speech_text(text)
        if not speech:
            return "", "empty"
        cfg = self.get_config(mask_key=True)
        url = f"{cfg['voice_engine_url']}/api/tts"
        try:
            res = self._http_json(
                url,
                method="POST",
                body={"text": speech, "emotion": emotion},
                timeout=22,
                retries=1,
            )
            b64 = res.get("audio_b64") or ""
            ext = res.get("ext") or "wav"
            if b64:
                fname = f"ff_{int(time.time() * 1000)}.{ext}"
                fpath = os.path.join(AUDIO_DIR, fname)
                with open(fpath, "wb") as f:
                    f.write(base64.b64decode(b64))
                self._trim_audio_cache()
                return fname, res.get("engine", "pc_rtx5060_firefly")
        except Exception:
            pass

        # PC 睡眠/离线时匹配预置高频流萤原声短语包
        preset_map = {
            "唤醒": "wake_pc.wav",
            "休眠": "sleep_pc.wav",
            "灯": "led_done.wav",
            "收到": "ack.wav",
        }
        for kw, pfile in preset_map.items():
            full = os.path.join(PRESET_AUDIO_DIR, pfile)
            if kw in speech and os.path.exists(full):
                return f"presets/{pfile}", "oppo_preset_firefly"

        return "", "pc_offline_text_only"

    def _trim_audio_cache(self, max_files: int = 50) -> None:
        try:
            files = [
                os.path.join(AUDIO_DIR, f)
                for f in os.listdir(AUDIO_DIR)
                if f.startswith("ff_") and os.path.isfile(os.path.join(AUDIO_DIR, f))
            ]
            files.sort(key=lambda p: os.path.getmtime(p), reverse=True)
            for old in files[max_files:]:
                try:
                    os.remove(old)
                except Exception:
                    pass
        except Exception:
            pass

    def _update_msg_audio(self, msg_id: int, audio_file: str, engine: str) -> None:
        conn = sqlite3.connect(DB_PATH)
        try:
            conn.execute(
                "UPDATE messages SET audio_file = ?, engine = ? WHERE id = ?",
                (audio_file, engine, msg_id),
            )
            conn.commit()
        finally:
            conn.close()

    def synthesize_for_message(self, msg_id: int) -> Dict[str, Any]:
        """文字先行后，客户端异步按消息 ID 合成并绑定流萤语音"""
        conn = sqlite3.connect(DB_PATH)
        conn.row_factory = sqlite3.Row
        try:
            row = conn.execute(
                "SELECT id, content, audio_file, engine FROM messages WHERE id = ?",
                (msg_id,),
            ).fetchone()
        finally:
            conn.close()
        if not row:
            return {"ok": False, "error": "消息不存在"}
        if row["audio_file"]:
            return {
                "ok": True,
                "id": msg_id,
                "audio_url": f"/api/ai/audio/{row['audio_file']}",
                "voice_engine": row["engine"] or "",
            }
        af, eng = self._synthesize_via_pc(row["content"])
        if af:
            self._update_msg_audio(msg_id, af, eng)
        return {
            "ok": bool(af),
            "id": msg_id,
            "audio_url": f"/api/ai/audio/{af}" if af else "",
            "voice_engine": eng,
        }

    def _format_tool_reply(self, tool_logs: List[Dict[str, Any]]) -> str:
        """工具执行完毕后直接 0ms 生成流萤自然口语回复（彻底省去第 2 次大模型往返 4 秒）"""
        if not tool_logs:
            return "任务已经帮你处理好啦。"
        parts: List[str] = []
        for item in tool_logs:
            name = item.get("name", "")
            args = item.get("args") or {}
            res = item.get("result") or {}
            ok = bool(res.get("ok", False))
            if not ok:
                parts.append(f"执行遇到一点小状况，{res.get('error', '请稍后再试')}。")
                continue
            if name == "control_led_strip":
                if args.get("power") == "off":
                    parts.append("书桌后面的灯带已经关好啦。")
                else:
                    desc = []
                    if args.get("color"):
                        desc.append(f"调成{args['color']}")
                    if args.get("brightness") is not None:
                        desc.append(f"亮度{args['brightness']}%")
                    if args.get("mode"):
                        desc.append(f"切换成{args['mode']}模式")
                    suffix = "，".join(desc)
                    parts.append(f"灯带已经打开并{suffix}啦。" if suffix else "书桌后面的灯带已经帮你打开啦。")
            elif name == "control_pc_power":
                act = args.get("action", "status")
                if act == "wake":
                    parts.append("已经给电脑发送唤醒指令啦，很快就会亮屏开机。")
                elif act == "sleep":
                    parts.append("已经通知电脑进入睡眠状态啦。")
                else:
                    st = (res.get("data") or {}).get("pc_state") or "未知"
                    cn = {"ONLINE": "在线", "OFFLINE": "睡眠或离线", "BOOTING": "正在开机"}.get(st, st)
                    parts.append(f"家里电脑目前处于{cn}状态。")
            elif name == "query_terminal_status":
                bat = res.get("oppo_battery_pct", "--")
                temp = res.get("oppo_temp_c", "--")
                free_gb = res.get("nas_free_gb", "--")
                parts.append(f"终端现在电量百分之{bat}，温度{temp}度，家庭网盘还剩{free_gb}G空间，运行得稳稳的。")
            elif name == "control_oppo_media":
                parts.append(f"{res.get('detail', '已经帮你操作好啦')}。")
            elif name == "operate_oppo_screen":
                parts.append(f"{res.get('detail', '手机上的操作已经完成啦')}。")
            elif name == "save_user_memory":
                parts.append(f"好呀，我已经牢牢记住啦：{res.get('fact', '')}。")
        return "".join(parts) or "已经帮你处理好啦。"

    def _try_fast_reflex(self, text: str) -> Optional[Tuple[str, List[Dict[str, Any]]]]:
        """0.1 秒级本地自然语言极速快筛（覆盖 90% 房间高频指令，0 Token 且仍写入双端共享记忆）"""
        s = re.sub(r"^(流萤流萤|你好流萤|流萤|帮我|请帮我|麻烦|把)+", "", text.strip()).strip("，。！？ ")
        if not s:
            return None

        # 0. 显式要求记住的事情直接写入长期记忆库（永不遗忘）
        m_mem = re.match(r"^(?:请)?(?:帮我)?记住[：:，, ]*(.+)$", s)
        if m_mem:
            fact = m_mem.group(1).strip("，。！？ ")
            if len(fact) >= 2:
                res = self.save_memory(fact)
                logs = [{"name": "save_user_memory", "args": {"fact": fact}, "result": res}]
                return self._format_tool_reply(logs), logs

        # 1. 书桌蓝牙灯带（开关 / 颜色 / 亮度 / 模式）
        if any(k in s for k in ("灯", "灯带", "宝莲灯")):
            if any(k in s for k in ("关", "灭")):
                res = self.led_driver.execute("control", {"power": "off"})
                logs = [{"name": "control_led_strip", "args": {"power": "off"}, "result": res}]
                return self._format_tool_reply(logs), logs
            args: Dict[str, Any] = {"power": "on"}
            from devices.ble_led_driver import COLOR_MAP, MODE_MAP
            for cname in COLOR_MAP:
                if cname in s:
                    args["color"] = cname
                    break
            for mname in MODE_MAP:
                if mname in s:
                    args["mode"] = mname
                    break
            m_bri = re.search(r"亮度[^\d]{0,3}(\d{1,3})", s)
            if m_bri:
                args["brightness"] = max(1, min(100, int(m_bri.group(1))))
            if args.get("color") or args.get("mode") or ("brightness" in args) or any(k in s for k in ("开", "亮")):
                res = self.led_driver.execute("control", args)
                logs = [{"name": "control_led_strip", "args": args, "result": res}]
                return self._format_tool_reply(logs), logs

        # 2. 电脑唤醒 / 休眠
        if any(k in s for k in ("唤醒电脑", "打开电脑", "开电脑", "电脑开机")):
            res = self._exec_tool("control_pc_power", {"action": "wake"})
            logs = [{"name": "control_pc_power", "args": {"action": "wake"}, "result": res}]
            return self._format_tool_reply(logs), logs
        if any(k in s for k in ("休眠电脑", "电脑休眠", "让电脑睡", "关闭电脑", "电脑睡眠")):
            res = self._exec_tool("control_pc_power", {"action": "sleep"})
            logs = [{"name": "control_pc_power", "args": {"action": "sleep"}, "result": res}]
            return self._format_tool_reply(logs), logs

        # 3. 终端 / 电脑状态秒查
        if any(k in s for k in ("查终端状态", "终端状态", "状态怎么样", "查一下状态", "查电量", "查温度", "电脑状态")):
            res1 = self._exec_tool("query_terminal_status", {})
            res2 = self._exec_tool("control_pc_power", {"action": "status"})
            logs = [
                {"name": "query_terminal_status", "args": {}, "result": res1},
                {"name": "control_pc_power", "args": {"action": "status"}, "result": res2},
            ]
            return self._format_tool_reply(logs), logs

        # 4. B 站直搜 / 打开常用软件 / 媒体播放与音量
        m_bili = re.match(r"^(?:在)?(?:b站|B站|哔哩哔哩)(?:搜|搜索|找)(.+)$", s)
        if m_bili:
            kw = m_bili.group(1).strip()
            res = gui_mod.quick_media_or_system("bilibili_search", kw)
            logs = [{"name": "control_oppo_media", "args": {"action": "bilibili_search", "value": kw}, "result": res}]
            return self._format_tool_reply(logs), logs

        m_open = re.match(r"^打开(b站|B站|哔哩哔哩|抖音|宝莲灯|音乐|闹钟|时钟|天气|便签|计算器|浏览器|设置|欢太家居)$", s)
        if m_open:
            app = m_open.group(1)
            res = gui_mod.quick_media_or_system("open_app", app)
            logs = [{"name": "control_oppo_media", "args": {"action": "open_app", "value": app}, "result": res}]
            return self._format_tool_reply(logs), logs

        if s in ("暂停", "暂停播放", "继续播放", "播放"):
            res = gui_mod.quick_media_or_system("play_pause")
            logs = [{"name": "control_oppo_media", "args": {"action": "play_pause"}, "result": res}]
            return self._format_tool_reply(logs), logs
        if s in ("下一首", "切歌"):
            res = gui_mod.quick_media_or_system("next")
            logs = [{"name": "control_oppo_media", "args": {"action": "next"}, "result": res}]
            return self._format_tool_reply(logs), logs
        if s in ("上一首",):
            res = gui_mod.quick_media_or_system("previous")
            logs = [{"name": "control_oppo_media", "args": {"action": "previous"}, "result": res}]
            return self._format_tool_reply(logs), logs
        if any(k in s for k in ("音量大", "声音大", "大声点")):
            res = gui_mod.quick_media_or_system("volume_up")
            logs = [{"name": "control_oppo_media", "args": {"action": "volume_up"}, "result": res}]
            return self._format_tool_reply(logs), logs
        if any(k in s for k in ("音量小", "声音小", "小声点")):
            res = gui_mod.quick_media_or_system("volume_down")
            logs = [{"name": "control_oppo_media", "args": {"action": "volume_down"}, "result": res}]
            return self._format_tool_reply(logs), logs
        return None

    def chat(
        self,
        text: str = "",
        audio_b64: str = "",
        source: str = "k80u",
        want_audio: bool = True,
        async_audio: bool = False,
    ) -> Dict[str, Any]:
        with self._lock:
            t0 = time.time()
            asr_engine = ""
            user_text = (text or "").strip()
            if not user_text and audio_b64:
                user_text, asr_engine, spk_ok, spk_score = self._transcribe_via_pc(audio_b64, verify_owner=True)
                if not spk_ok:
                    return {
                        "ok": False,
                        "speaker_rejected": True,
                        "speaker_score": round(spk_score, 3),
                        "error": f"非本人声纹（相似度 {int(spk_score * 100)}%），已自动忽略",
                        "asr_engine": asr_engine,
                    }
                if not user_text:
                    return {
                        "ok": False,
                        "error": "未听清内容或电脑语音识别引擎离线，请再说一遍",
                        "asr_engine": asr_engine,
                    }

            if not user_text:
                return {"ok": False, "error": "输入内容为空"}

            # 自动提取用户自我偏好类陈述存入长期记忆（如「我叫xx」「我喜欢xx」「我平时xx」）
            if re.search(r"^(我叫|我的名字是|我喜欢|我最喜欢|我不喜欢|我平时|我习惯|以后叫我)", user_text) and len(user_text) <= 45:
                self.save_memory(user_text)

            # 1. 高频极速快筛（0.1 秒出字）
            reflex = self._try_fast_reflex(user_text)
            tool_logs: List[Dict[str, Any]] = []
            if reflex is not None:
                reply_text, tool_logs = reflex
            else:
                # 2. 单轮工具调用 / 纯闲聊带 24 条近况记忆 + 长期记忆档案
                messages = self._build_llm_messages(user_text, window=24)
                is_pure_chat = (not self._is_probable_device_intent(user_text)) and ("记住" not in user_text)
                resp = self._call_llm(messages, use_tools=not is_pure_chat, prefer_fast_chat=is_pure_chat)
                choice = (resp.get("choices") or [{}])[0]
                msg = choice.get("message") or {}
                tool_calls = msg.get("tool_calls") or []
                if tool_calls:
                    for tc in tool_calls:
                        fn_name = tc.get("function", {}).get("name", "")
                        raw_args = tc.get("function", {}).get("arguments", "{}")
                        try:
                            parsed_args = json.loads(raw_args) if isinstance(raw_args, str) else raw_args
                        except Exception:
                            parsed_args = {}
                        tool_res = self._exec_tool(fn_name, parsed_args)
                        tool_logs.append({"name": fn_name, "args": parsed_args, "result": tool_res})
                    reply_text = self._format_tool_reply(tool_logs)
                else:
                    reply_text = (msg.get("content") or "").strip() or "收到啦。"

            clean_reply = clean_speech_text(reply_text) or reply_text

            # 3. 若 async_audio=True，先 0ms 返回文字，让客户端并行拉取 /api/ai/tts_msg
            audio_file = ""
            tts_engine = "pending_async" if (want_audio and async_audio) else "text_only"
            if want_audio and not async_audio:
                audio_file, tts_engine = self._synthesize_via_pc(clean_reply)

            # 4. 写入双端共享 SQLite 记忆库
            self._append_msg(source=source, role="user", content=user_text, engine=asr_engine)
            msg_id = self._append_msg(
                source=source,
                role="assistant",
                content=clean_reply,
                tools=tool_logs,
                audio_file=audio_file,
                engine=tts_engine,
            )

            # 快速 120ms TCP 探活 PC 语音引擎是否在线（零阻塞），让户外客户端秒知是否拉流萤原声
            pc_voice_online = False
            try:
                import socket as _sock
                from urllib.parse import urlparse as _up
                _u = _up(self.get_config().get("voice_engine_url", ""))
                if _u.hostname:
                    with _sock.create_connection((_u.hostname, _u.port or 5247), timeout=0.15):
                        pc_voice_online = True
            except Exception:
                pc_voice_online = False

            return {
                "ok": True,
                "id": msg_id,
                "user_text": user_text,
                "reply": clean_reply,
                "tools": tool_logs,
                "audio_url": f"/api/ai/audio/{audio_file}" if audio_file else "",
                "voice_engine": tts_engine,
                "pc_voice_online": pc_voice_online,
                "elapsed_ms": int((time.time() - t0) * 1000),
            }

    def get_audio_path(self, rel_name: str) -> Optional[str]:
        safe = os.path.normpath(rel_name).lstrip("/\\")
        if ".." in safe:
            return None
        full = os.path.join(AUDIO_DIR, safe)
        if os.path.isfile(full):
            return full
        return None


AGENT = FireflyAgent()
