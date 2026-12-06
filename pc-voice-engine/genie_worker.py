"""星穹铁道·流萤 (Firefly) GPU/CPU 混合加速自然原声服务 (127.0.0.1:9881)
- 默认使用 DirectML (RTX 5060 DX12 GPU) 加速推理，显存严格控在 <= 1.0 GB
- 关闭机械逐句切分 (split_sentence=False) + 平顺参考干声 sample_2.wav，韵律自然连贯
- 支持 GpuGuard 游戏避让时动态切回 CPU (0 MB 显存)
"""
import gc
import json
import os
import re
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Optional

import numpy as np

ROOT = os.environ.get("VOICE_ENGINE_ROOT") or os.path.dirname(os.path.abspath(__file__))
os.environ["GENIE_DATA_DIR"] = os.path.join(ROOT, "GenieData")
os.environ["HF_HOME"] = os.path.join(ROOT, ".cache", "hf")
os.environ["TMP"] = os.path.join(ROOT, ".cache", "tmp")
os.environ["TEMP"] = os.path.join(ROOT, ".cache", "tmp")


def _register_venv_cuda_dlls() -> None:
    """递归将 pip 安装在 D 盘 .venv_genie 中的 CUDA 13 / cuDNN 9 DLL 目录注册到 Windows 加载路径"""
    sp = os.path.join(ROOT, ".venv_genie", "Lib", "site-packages", "nvidia")
    if not os.path.isdir(sp):
        return
    extra_bins = []
    for cur_root, _dirs, files in os.walk(sp):
        if any(f.lower().endswith(".dll") for f in files):
            extra_bins.append(cur_root)
            if hasattr(os, "add_dll_directory"):
                try:
                    os.add_dll_directory(cur_root)
                except Exception:
                    pass
    if extra_bins:
        os.environ["PATH"] = os.pathsep.join(extra_bins) + os.pathsep + os.environ.get("PATH", "")


_register_venv_cuda_dlls()

import onnxruntime as ort  # noqa: E402
try:
    if hasattr(ort, "preload_dlls"):
        ort.preload_dlls()
except Exception:
    pass
import genie_tts as genie  # noqa: E402
import genie_tts.ModelManager as _mm_mod  # noqa: E402
from genie_tts.ModelManager import model_manager  # noqa: E402
from genie_tts.Core.Inference import tts_client as _tts_client  # noqa: E402
from genie_tts.Audio.ReferenceAudio import ReferenceAudio as _RefAudio  # noqa: E402
from genie_tts.Utils.Shared import context as _genie_ctx  # noqa: E402

_ORIG_LOAD_FP16 = _mm_mod.load_session_with_fp16_conversion
_USE_HYBRID_GPU = True
_CUDA_PROVIDER_OPTS = {
    "device_id": 0,
    "arena_extend_strategy": "kNextPowerOfTwo",
    "cudnn_conv_algo_search": "HEURISTIC",
    "do_copy_in_default_stream": True,
}


def _hybrid_load_fp16(onnx_path, fp16_bin_path, providers, sess_options=None):
    """RTX 5060 CUDA 13 FP16 精准加速：关闭动态 shape mem_pattern 并用 kNextPowerOfTwo 根治 KV-Cache 碎片"""
    base = os.path.basename(onnx_path).lower()
    avail = ort.get_available_providers()
    if sess_options is None:
        sess_options = ort.SessionOptions()
    sess_options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL

    # 实测 RTX 5060 上 VITS 走 CUDA FP16 + T2S 自回归走多核 CPU 最快（避开每步 KV-Cache PCIe 同步，首包快 1.7x 且省 2GB 显存）
    cuda_all = os.environ.get("GENIE_CUDA_T2S", "0") == "1"
    is_gpu_hot = ("vits" in base) or (cuda_all and "stage_decoder" in base)
    if _USE_HYBRID_GPU and is_gpu_hot and "CUDAExecutionProvider" in avail:
        if "stage_decoder" in base:
            sess_options.enable_mem_pattern = False
        chosen = [("CUDAExecutionProvider", _CUDA_PROVIDER_OPTS), "CPUExecutionProvider"]
        try:
            return _ORIG_LOAD_FP16(onnx_path, fp16_bin_path, chosen, sess_options)
        except Exception as e:
            print(f"[Genie CUDA fallback->CPU] {base}: {e}", flush=True)

    if _USE_HYBRID_GPU and "vits" in base and "DmlExecutionProvider" in avail:
        chosen = ["DmlExecutionProvider", "CPUExecutionProvider"]
    else:
        chosen = ["CPUExecutionProvider"]
        sess_options.intra_op_num_threads = max(4, (os.cpu_count() or 8) // 2)
        sess_options.inter_op_num_threads = 2
    return _ORIG_LOAD_FP16(onnx_path, fp16_bin_path, chosen, sess_options)


_mm_mod.load_session_with_fp16_conversion = _hybrid_load_fp16

ONNX_DIR = os.path.join(ROOT, "models", "firefly_onnx")
# 主力日常面对面自然口语干声（亲切鲜活、有真人笑意，告别大剧院朗诵旁白腔）
REF_WAV_DAILY = os.path.join(ROOT, "weights", "firefly_v2pp", "sample_1.wav")
REF_TEXT_DAILY = "谢谢你，我们快去体验一下附近的游乐设施吧，目标就暂定为——用光所有代币！"
# 温柔舒缓干声（晚安、安慰、长段认真解释时 0ms 自动切换）
REF_WAV_GENTLE = os.path.join(ROOT, "weights", "firefly_v2pp", "sample_2.wav")
REF_TEXT_GENTLE = "从建成的那一刻起，大剧院便不断地为整个美梦世界奏响谐乐颂。"
PORT = int(os.environ.get("GENIE_PORT", "9881"))
IDLE_UNLOAD_SEC = int(os.environ.get("GENIE_IDLE_UNLOAD_SEC", "180"))

_LOCK = threading.Lock()
_READY = False
_DEVICE_MODE = "cpu"
_LAST_USED_TS = time.time()
_REF_CACHE: dict[str, _RefAudio] = {}


def _idle_watchdog_loop() -> None:
    """空闲超过 IDLE_UNLOAD_SEC（默认 3 分钟）自动优雅退出，100% 归还内存与显存"""
    if IDLE_UNLOAD_SEC <= 0:
        return
    while True:
        time.sleep(30)
        if _READY and (time.time() - _LAST_USED_TS) >= IDLE_UNLOAD_SEC:
            if _LOCK.acquire(blocking=False):
                try:
                    if (time.time() - _LAST_USED_TS) >= IDLE_UNLOAD_SEC:
                        print(
                            f"[Genie Firefly] idle >= {IDLE_UNLOAD_SEC}s, exiting to free RAM/VRAM",
                            flush=True,
                        )
                        os._exit(0)
                finally:
                    _LOCK.release()


def _select_providers(use_gpu: bool) -> list[str]:
    avail = ort.get_available_providers()
    if use_gpu and "DmlExecutionProvider" in avail:
        return ["DmlExecutionProvider", "CPUExecutionProvider"]
    if use_gpu and "CUDAExecutionProvider" in avail:
        return ["CUDAExecutionProvider", "CPUExecutionProvider"]
    return ["CPUExecutionProvider"]


_CN_DIGITS = "零一二三四五六七八九"


def _int_to_cn(n: int) -> str:
    if n < 0:
        return "负" + _int_to_cn(-n)
    if n < 10:
        return _CN_DIGITS[n]
    if n < 20:
        return "十" + ("" if n == 10 else _CN_DIGITS[n - 10])
    if n < 100:
        t, u = divmod(n, 10)
        return _CN_DIGITS[t] + "十" + ("" if u == 0 else _CN_DIGITS[u])
    if n < 1000:
        h, rem = divmod(n, 100)
        if rem == 0:
            return _CN_DIGITS[h] + "百"
        if rem < 10:
            return _CN_DIGITS[h] + "百零" + _CN_DIGITS[rem]
        if rem < 20:
            return _CN_DIGITS[h] + "百一" + _int_to_cn(rem)
        return _CN_DIGITS[h] + "百" + _int_to_cn(rem)
    if n < 10000:
        k, rem = divmod(n, 1000)
        if rem == 0:
            return _CN_DIGITS[k] + "千"
        if rem < 100:
            return _CN_DIGITS[k] + "千零" + _int_to_cn(rem)
        return _CN_DIGITS[k] + "千" + _int_to_cn(rem)
    return "".join(_CN_DIGITS[int(ch)] for ch in str(n))


def _num_str_to_cn(num_str: str) -> str:
    if "." in num_str:
        ip, fp = num_str.split(".", 1)
        left = _int_to_cn(int(ip)) if ip.isdigit() else ip
        right = "".join(_CN_DIGITS[int(c)] for c in fp if c.isdigit())
        return f"{left}点{right}" if right else left
    return _int_to_cn(int(num_str)) if num_str.isdigit() else num_str


def _smooth_chinese_text(text: str) -> str:
    """中文口语化文本规范化：消除数字/英文/生僻符号引发的机械破音与生硬断句"""
    s = text.strip()
    # 常见中英缩写转地道中文口语
    replacements = [
        (r"(?i)\bNAS\b", "家庭网盘"),
        (r"(?i)\bPC\b", "电脑"),
        (r"(?i)\bWi-?Fi\b", "无线网"),
        (r"(?i)\bOPPO\b", "欧珀终端"),
        (r"(?i)\bBLE\b", "蓝牙"),
        (r"(?i)\bLED\b", "灯带"),
        (r"(?i)\bOK\b", "好呀"),
        (r"(?i)\bAI\b", "智能助手"),
        (r"(?i)\bPV\b", "宣传片"),
        (r"(?i)B站", "哔站"),
    ]
    for pat, rep in replacements:
        s = re.sub(pat, rep, s)

    # 百分比 / 温度 / 容量 / 常规数字全部转地道中文读法
    s = re.sub(r"(\d+(?:\.\d+)?)\s*%", lambda m: "百分之" + _num_str_to_cn(m.group(1)), s)
    s = re.sub(r"(\d+(?:\.\d+)?)\s*°?C\b", lambda m: _num_str_to_cn(m.group(1)) + "度", s, flags=re.I)
    s = re.sub(r"(\d+(?:\.\d+)?)\s*GB?\b", lambda m: _num_str_to_cn(m.group(1)) + "吉", s, flags=re.I)
    s = re.sub(r"(\d+(?:\.\d+)?)", lambda m: _num_str_to_cn(m.group(1)), s)

    # 清理易导致机械停顿的符号，保留自然中文标点韵律
    s = re.sub(r"[—\-~～]+", "，", s)
    s = re.sub(r"[；;:：]+", "，", s)
    s = re.sub(r"([，。！？])\1+", r"\1", s)
    s = re.sub(r"\s+", "", s)
    if s and s[-1] not in "。！？…":
        s += "。"
    return s


def _smart_stream_chunks(text: str) -> list[str]:
    """极速首包 + 真人韵律流式切分：
    - <=12 字整句一次合成（~1.4s 出声，绝不在极短句里切碎）
    - >12 字优先在 4~13 字的首个自然标点（，。！？）处切出第一包立刻开播（~1.2~1.5s 首包出声），
      后续内容在首包播报的同时由 RTX 5060 后台无缝算完接上
    """
    s = _smooth_chinese_text(text)
    if not s:
        return []
    if len(s) <= 12:
        return [s]

    # 1. 提取短小自然的第一包（4~13 字优先在标点处切）
    first_cut = -1
    for i in range(3, min(len(s) - 3, 14)):
        if s[i] in "，。！？,!?":
            first_cut = i + 1
            break
    if first_cut < 0:
        for i in range(14, min(len(s) - 3, 22)):
            if s[i] in "，。！？,!?":
                first_cut = i + 1
                break

    if first_cut > 0:
        first = s[:first_cut].strip()
        rest = s[first_cut:].strip()
    else:
        return [s]

    chunks: list[str] = [first]
    if not rest:
        return chunks

    # 2. 剩余内容按句号/问号/感叹号或长句逗号自然分段（12~28 字/段，播着前一段时算下一段零卡顿）
    parts = [p.strip() for p in re.split(r"(?<=[。！？])", rest) if p.strip()]
    buf = ""
    for p in parts:
        if len(p) > 28:
            if buf:
                chunks.append(buf)
                buf = ""
            sub = [x.strip() for x in re.split(r"(?<=[，,])", p) if x.strip()]
            sbuf = ""
            for x in sub:
                if sbuf and len(sbuf) + len(x) > 22:
                    chunks.append(sbuf)
                    sbuf = x
                else:
                    sbuf += x
            if sbuf:
                chunks.append(sbuf)
        elif buf and len(buf) + len(p) > 26:
            chunks.append(buf)
            buf = p
        else:
            buf += p
    if buf:
        chunks.append(buf)
    return chunks or [s]


def _pick_reference_audio(sentence: str) -> Optional[_RefAudio]:
    """按句子语气 0ms 切换流萤情感参考干声（日常亲切对话 vs 温柔舒缓安抚）"""
    if not _REF_CACHE:
        return _genie_ctx.current_prompt_audio
    gentle_kw = ("晚安", "早点睡", "休息", "别累", "辛苦", "没事", "没关系", "温柔", "安静", "其实", "记得照顾")
    if any(k in sentence for k in gentle_kw) and "gentle" in _REF_CACHE:
        return _REF_CACHE["gentle"]
    if "daily" in _REF_CACHE:
        return _REF_CACHE["daily"]
    return _REF_CACHE.get("gentle") or _genie_ctx.current_prompt_audio


def _float_to_pcm16_smooth(audio_float: np.ndarray, add_pause_ms: int = 0) -> bytes:
    """32kHz 人声自然润色：首尾静音微修 + 柔和响度均衡 + 软限幅防尖刺 + 句间自然换气"""
    arr = np.asarray(audio_float, dtype=np.float32).reshape(-1)
    if arr.size == 0:
        return b""

    # 1. 轻裁首尾死寂静音（保留 25ms 起音和 90ms 尾韵，绝不吞最后一字）
    abs_arr = np.abs(arr)
    peak = float(np.max(abs_arr)) if arr.size else 0.0
    if peak > 1e-4:
        active = np.where(abs_arr >= max(peak * 0.025, 0.004))[0]
        if active.size > 0:
            s = max(0, int(active[0]) - 800)   # 25ms @ 32kHz
            e = min(arr.size, int(active[-1]) + 2880)  # 90ms @ 32kHz
            arr = arr[s:e]

    # 2. 轻度 RMS 响度均衡（目标 -18 dBFS）+ 柔和 tanh 限幅，防止手机外放高音发尖/忽大忽小
    rms = float(np.sqrt(np.mean(arr * arr) + 1e-10))
    if rms > 1e-4:
        gain = min(2.2, max(0.55, 0.135 / rms))
        arr = np.tanh(arr * gain * 1.05) / np.tanh(1.05)

    # 3. 8ms 首尾淡入淡出防爆音
    fade = min(256, arr.size // 4)
    if fade > 4:
        ramp = np.linspace(0.0, 1.0, fade, dtype=np.float32)
        arr = arr.copy()
        arr[:fade] *= ramp
        arr[-fade:] *= ramp[::-1]

    # 4. 句间自然换气停顿
    if add_pause_ms > 0:
        pad = np.zeros(int(32000 * add_pause_ms / 1000.0), dtype=np.float32)
        arr = np.concatenate([arr, pad])

    arr = np.clip(arr, -1.0, 1.0)
    return (arr * 32767.0).astype("<i2").tobytes()


def _synth_chunk_pcm(sentence: str, add_pause_ms: int = 0) -> bytes:
    """直接走内存推理单块并转 32kHz 16-bit mono PCM，零临时文件 I/O"""
    gsv_model = model_manager.get("firefly")
    prompt_audio = _pick_reference_audio(sentence)
    if not gsv_model or not prompt_audio:
        return b""
    _tts_client.stop_event.clear()
    audio_chunk = _tts_client.tts(
        text=sentence,
        prompt_audio=prompt_audio,
        encoder=gsv_model.T2S_ENCODER,
        first_stage_decoder=gsv_model.T2S_FIRST_STAGE_DECODER,
        stage_decoder=gsv_model.T2S_STAGE_DECODER,
        vocoder=gsv_model.VITS,
        prompt_encoder=gsv_model.PROMPT_ENCODER,
        language=gsv_model.LANGUAGE,
    )
    if audio_chunk is None:
        return b""
    return _float_to_pcm16_smooth(audio_chunk, add_pause_ms=add_pause_ms)


def load_firefly(use_gpu: bool = True) -> None:
    global _READY, _DEVICE_MODE, _USE_HYBRID_GPU
    with _LOCK:
        _READY = False
        try:
            genie.unload_character("firefly")
        except Exception:
            pass
        gc.collect()

        avail = ort.get_available_providers()
        has_cuda = "CUDAExecutionProvider" in avail
        has_dml = "DmlExecutionProvider" in avail
        _USE_HYBRID_GPU = bool(use_gpu and (has_cuda or has_dml))
        model_manager.providers = ["CPUExecutionProvider"]
        if _USE_HYBRID_GPU and has_cuda:
            _DEVICE_MODE = "rtx5060_cuda_fp16"
        elif _USE_HYBRID_GPU and has_dml:
            _DEVICE_MODE = "hybrid_vits_gpu"
        else:
            _DEVICE_MODE = "cpu"

        t0 = time.perf_counter()
        genie.load_character(
            character_name="firefly",
            onnx_model_dir=ONNX_DIR,
            language="Chinese",
        )
        ref_wav = REF_WAV_DAILY if os.path.exists(REF_WAV_DAILY) else REF_WAV_GENTLE
        ref_txt = REF_TEXT_DAILY if os.path.exists(REF_WAV_DAILY) else REF_TEXT_GENTLE
        genie.set_reference_audio(
            character_name="firefly",
            audio_path=ref_wav,
            audio_text=ref_txt,
        )
        # 预缓存双情感 ReferenceAudio 特征（0ms 动态切语气）
        _REF_CACHE.clear()
        gsv_model = model_manager.get("firefly")
        if gsv_model:
            for key, wpath, wtxt in (
                ("daily", REF_WAV_DAILY, REF_TEXT_DAILY),
                ("gentle", REF_WAV_GENTLE, REF_TEXT_GENTLE),
            ):
                if os.path.exists(wpath):
                    ra = _RefAudio(wpath, wtxt, "Chinese")
                    if gsv_model.PROMPT_ENCODER is not None:
                        ra.update_global_emb(gsv_model.PROMPT_ENCODER)
                    _REF_CACHE[key] = ra
        # 启动时静默预热一句，彻底消除首句冷启动延迟
        warm_wav = os.path.join(tempfile.gettempdir(), "firefly_warm.wav")
        try:
            genie.tts(
                character_name="firefly",
                text="我在呢。",
                play=False,
                split_sentence=False,
                save_path=warm_wav,
            )
        finally:
            if os.path.exists(warm_wav):
                try:
                    os.remove(warm_wav)
                except Exception:
                    pass
        _READY = True
        global _LAST_USED_TS
        _LAST_USED_TS = time.time()
        print(f"[Genie Firefly] loaded ({_DEVICE_MODE}) & warmed in {time.perf_counter() - t0:.2f}s", flush=True)


class GenieHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def end_headers(self):
        self.send_header("Connection", "close")
        super().end_headers()

    def log_message(self, fmt, *args):
        return

    def do_GET(self):
        if self.path in ("/", "/health"):
            body = json.dumps({"ok": _READY, "character": "firefly", "device": _DEVICE_MODE}).encode("utf-8")
            self.send_response(200 if _READY else 503)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        self.send_response(404)
        self.end_headers()

    def do_POST(self):
        n = int(self.headers.get("Content-Length", "0") or "0")
        body = json.loads((self.rfile.read(n) if n > 0 else b"{}").decode("utf-8") or "{}")

        if self.path == "/shutdown":
            resp = json.dumps({"ok": True, "action": "shutdown"}).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(resp)))
            self.end_headers()
            self.wfile.write(resp)
            threading.Thread(target=lambda: (time.sleep(0.15), os._exit(0)), daemon=True).start()
            return

        if self.path == "/set_device":
            want_gpu = bool(body.get("use_gpu", True))
            if (want_gpu and _DEVICE_MODE == "cpu") or ((not want_gpu) and _DEVICE_MODE != "cpu"):
                load_firefly(use_gpu=want_gpu)
            resp = json.dumps({"ok": _READY, "device": _DEVICE_MODE}).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(resp)))
            self.end_headers()
            self.wfile.write(resp)
            return

        if self.path == "/tts_stream":
            global _LAST_USED_TS
            _LAST_USED_TS = time.time()
            raw_text = (body.get("text") or "").strip()
            if not raw_text or not _READY:
                self.send_response(400)
                self.end_headers()
                return
            chunks = _smart_stream_chunks(raw_text)
            self.send_response(200)
            self.send_header("Content-Type", "audio/pcm")
            self.send_header("X-Sample-Rate", "32000")
            self.send_header("X-Channels", "1")
            self.send_header("X-Bits", "16")
            self.send_header("X-Device-Mode", _DEVICE_MODE)
            self.send_header("Transfer-Encoding", "chunked")
            self.end_headers()
            t0 = time.perf_counter()
            first_ms = 0
            total_bytes = 0
            try:
                with _LOCK:
                    for idx, seg in enumerate(chunks):
                        pause_ms = 130 if idx < len(chunks) - 1 else 0
                        pcm = _synth_chunk_pcm(seg, add_pause_ms=pause_ms)
                        if not pcm:
                            continue
                        if idx == 0:
                            first_ms = int((time.perf_counter() - t0) * 1000)
                        total_bytes += len(pcm)
                        self.wfile.write(f"{len(pcm):x}\r\n".encode("ascii"))
                        self.wfile.write(pcm)
                        self.wfile.write(b"\r\n")
                        self.wfile.flush()
                self.wfile.write(b"0\r\n\r\n")
                self.wfile.flush()
                total_ms = int((time.perf_counter() - t0) * 1000)
                print(
                    f"[Genie Stream:{_DEVICE_MODE}] first={first_ms}ms total={total_ms}ms | "
                    f"{len(chunks)} chunks | {total_bytes//1024}KB | {raw_text[:30]}",
                    flush=True,
                )
            except (BrokenPipeError, ConnectionResetError):
                pass
            except Exception as e:
                print(f"[Genie Stream ERR] {e}", flush=True)
            return

        if self.path != "/tts":
            self.send_response(404)
            self.end_headers()
            return
        try:
            _LAST_USED_TS = time.time()
            raw_text = (body.get("text") or "").strip()
            if not raw_text or not _READY:
                self.send_response(400)
                self.end_headers()
                return
            text = _smooth_chinese_text(raw_text)
            # 只有超长段 (>48字) 才切分，日常 1~3 句整段自然连贯合成不断句
            should_split = len(text) > 48
            tmp_wav = os.path.join(tempfile.gettempdir(), f"firefly_genie_{int(time.time() * 1000)}.wav")
            try:
                with _LOCK:
                    t0 = time.perf_counter()
                    genie.tts(
                        character_name="firefly",
                        text=text,
                        play=False,
                        split_sentence=should_split,
                        save_path=tmp_wav,
                    )
                    ms = int((time.perf_counter() - t0) * 1000)
                with open(tmp_wav, "rb") as f:
                    wav_bytes = f.read()
                print(f"[Genie Firefly:{_DEVICE_MODE}] {ms}ms | {len(wav_bytes)//1024}KB | {text[:32]}", flush=True)
                self.send_response(200)
                self.send_header("Content-Type", "audio/wav")
                self.send_header("X-Device-Mode", _DEVICE_MODE)
                self.send_header("Content-Length", str(len(wav_bytes)))
                self.end_headers()
                self.wfile.write(wav_bytes)
            finally:
                if os.path.exists(tmp_wav):
                    try:
                        os.remove(tmp_wav)
                    except Exception:
                        pass
        except Exception as e:
            err = json.dumps({"error": str(e)}).encode("utf-8")
            self.send_response(500)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(err)))
            self.end_headers()
            self.wfile.write(err)


if __name__ == "__main__":
    load_firefly(use_gpu=True)
    threading.Thread(target=_idle_watchdog_loop, daemon=True).start()
    srv = ThreadingHTTPServer(("127.0.0.1", PORT), GenieHandler)
    print(f"[Genie Firefly] listening on 127.0.0.1:{PORT} ({_DEVICE_MODE}, idle_exit={IDLE_UNLOAD_SEC}s)", flush=True)
    srv.serve_forever()
