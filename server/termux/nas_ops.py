#!/data/data/com.termux/files/usr/bin/python
"""OPPO Find N 轻 NAS 服务端扩展引擎：离线下载、在线压缩/解压、全盘秒搜"""
import hashlib
import json
import os
import re
import shutil
import subprocess
import tarfile
import threading
import time
import urllib.parse
import urllib.request
import uuid
import zipfile

NAS_ROOT = "/storage/emulated/0/NAS"
HOME = "/data/data/com.termux/files/home"
TASKS_FILE = os.path.join(HOME, "nas-service", "logs", "offline_tasks.json")
THUMB_CACHE_DIR = os.path.join(HOME, "nas-service", "thumb_cache")
ARIA2_BIN = shutil.which("aria2c") or "/data/data/com.termux/files/usr/bin/aria2c"
FFMPEG_BIN = shutil.which("ffmpeg") or "/data/data/com.termux/files/usr/bin/ffmpeg"
_THUMB_SEM = threading.Semaphore(3)


def resolve_nas_path(rel_path: str) -> str:
    clean = (rel_path or "/").strip().replace("\\", "/")
    if clean.startswith("/"):
        clean = clean.lstrip("/")
    root_real = os.path.realpath(NAS_ROOT)
    target = os.path.realpath(os.path.join(root_real, clean))
    if target != root_real and not target.startswith(root_real + os.sep):
        raise ValueError("非法路径：越出 NAS 目录范围")
    return target


def to_nas_rel(abs_path: str) -> str:
    root_real = os.path.realpath(NAS_ROOT)
    rel = os.path.relpath(os.path.realpath(abs_path), root_real)
    if rel == ".":
        return "/"
    return "/" + rel.replace("\\", "/")


def _decode_zip_name(info: zipfile.ZipInfo) -> str:
    if info.flag_bits & 0x800:
        return info.filename
    try:
        raw = info.filename.encode("cp437")
        try:
            return raw.decode("utf-8")
        except UnicodeDecodeError:
            return raw.decode("gbk", errors="replace")
    except Exception:
        return info.filename


def extract_archive(rel_path: str, target_dir: str = "") -> dict:
    src = resolve_nas_path(rel_path)
    if not os.path.isfile(src):
        raise FileNotFoundError("压缩包不存在")

    base_name = os.path.basename(src)
    lower = base_name.lower()
    if target_dir:
        out_root = resolve_nas_path(target_dir)
    else:
        stem = base_name
        for suf in (".tar.gz", ".tar.bz2", ".tar.xz", ".tgz", ".zip", ".tar"):
            if lower.endswith(suf):
                stem = base_name[: -len(suf)]
                break
        out_root = os.path.join(os.path.dirname(src), stem or "extracted")
    out_root = os.path.realpath(out_root)
    nas_real = os.path.realpath(NAS_ROOT)
    if out_root != nas_real and not out_root.startswith(nas_real + os.sep):
        raise ValueError("解压目标路径越界")
    os.makedirs(out_root, exist_ok=True)

    count = 0
    if lower.endswith(".zip"):
        with zipfile.ZipFile(src, "r") as zf:
            for info in zf.infolist():
                name = _decode_zip_name(info).replace("\\", "/").lstrip("/")
                if not name or name.startswith("__MACOSX/"):
                    continue
                dest = os.path.realpath(os.path.join(out_root, name))
                if not dest.startswith(out_root + os.sep) and dest != out_root:
                    continue
                if info.is_dir() or name.endswith("/"):
                    os.makedirs(dest, exist_ok=True)
                else:
                    os.makedirs(os.path.dirname(dest), exist_ok=True)
                    with zf.open(info, "r") as r, open(dest, "wb") as w:
                        shutil.copyfileobj(r, w, 64 * 1024)
                    count += 1
    elif lower.endswith((".tar", ".tar.gz", ".tgz", ".tar.bz2", ".tar.xz")):
        with tarfile.open(src, "r:*") as tf:
            for member in tf.getmembers():
                name = member.name.replace("\\", "/").lstrip("/")
                if not name:
                    continue
                dest = os.path.realpath(os.path.join(out_root, name))
                if not dest.startswith(out_root + os.sep) and dest != out_root:
                    continue
                if member.isdir():
                    os.makedirs(dest, exist_ok=True)
                elif member.isfile():
                    os.makedirs(os.path.dirname(dest), exist_ok=True)
                    fobj = tf.extractfile(member)
                    if fobj:
                        with fobj, open(dest, "wb") as w:
                            shutil.copyfileobj(fobj, w, 64 * 1024)
                        count += 1
    else:
        raise ValueError("当前在线解压支持 .zip / .tar / .tar.gz / .tgz 格式")

    return {"ok": True, "extracted_count": count, "target_dir": to_nas_rel(out_root)}


def compress_items(src_dir: str, names: list, output_name: str = "") -> dict:
    if not names:
        raise ValueError("未指定要压缩的文件")
    base = resolve_nas_path(src_dir)
    if not os.path.isdir(base):
        raise FileNotFoundError("源目录不存在")

    if not output_name:
        if len(names) == 1:
            output_name = f"{names[0]}.zip"
        else:
            output_name = f"archive_{time.strftime('%Y%m%d_%H%M%S')}.zip"
    if not output_name.lower().endswith(".zip"):
        output_name += ".zip"
    safe_out = re.sub(r'[\\/:*?"<>|]', "_", output_name)
    out_path = os.path.join(base, safe_out)
    resolve_nas_path(to_nas_rel(out_path))

    file_count = 0
    with zipfile.ZipFile(out_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as zf:
        for item_name in names:
            item_path = os.path.realpath(os.path.join(base, item_name))
            if not item_path.startswith(base + os.sep):
                continue
            if os.path.isfile(item_path):
                zf.write(item_path, arcname=item_name)
                file_count += 1
            elif os.path.isdir(item_path):
                for root, _, files in os.walk(item_path):
                    for fn in files:
                        fp = os.path.join(root, fn)
                        arc = os.path.relpath(fp, base)
                        zf.write(fp, arcname=arc)
                        file_count += 1

    return {
        "ok": True,
        "output_path": to_nas_rel(out_path),
        "file_count": file_count,
        "size": os.path.getsize(out_path) if os.path.exists(out_path) else 0,
    }


def search_files(query: str, base_dir: str = "/", limit: int = 120) -> list:
    q = (query or "").strip().lower()
    if not q:
        return []
    start = resolve_nas_path(base_dir)
    results = []
    for root, dirs, files in os.walk(start):
        # 跳过回收站和隐藏目录
        dirs[:] = [d for d in dirs if not d.startswith(".")]
        rel_dir = to_nas_rel(root)
        for d in dirs:
            if q in d.lower():
                fp = os.path.join(root, d)
                st = os.stat(fp)
                results.append({
                    "name": d,
                    "dir": rel_dir,
                    "path": ("" if rel_dir == "/" else rel_dir) + "/" + d,
                    "is_dir": True,
                    "size": 0,
                    "modified": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(st.st_mtime)),
                })
                if len(results) >= limit:
                    return results
        for f in files:
            if f.startswith("."):
                continue
            if q in f.lower():
                fp = os.path.join(root, f)
                try:
                    st = os.stat(fp)
                except OSError:
                    continue
                results.append({
                    "name": f,
                    "dir": rel_dir,
                    "path": ("" if rel_dir == "/" else rel_dir) + "/" + f,
                    "is_dir": False,
                    "size": st.st_size,
                    "modified": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(st.st_mtime)),
                })
                if len(results) >= limit:
                    return results
    return results


_STAT_IMAGE_EXTS = {
    ".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".heic", ".heif", ".avif",
    ".raw", ".dng", ".svg", ".cr2", ".cr3", ".nef", ".arw", ".raf", ".orf", ".rw2",
}
_STAT_VIDEO_EXTS = {
    ".mp4", ".mkv", ".mov", ".avi", ".webm", ".m4v", ".flv", ".wmv", ".ts", ".3gp", ".rmvb",
}
_STAT_AUDIO_EXTS = {
    ".mp3", ".flac", ".wav", ".aac", ".ogg", ".m4a", ".opus", ".wma", ".ape",
}
_STAT_DOC_EXTS = {
    ".pdf", ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx", ".txt", ".md", ".csv", ".json", ".xml", ".epub",
}
_STAT_ARCHIVE_EXTS = {
    ".zip", ".rar", ".7z", ".tar", ".gz", ".tgz", ".bz2", ".xz", ".apk", ".iso",
}


def _classify_ext(filename: str) -> str:
    ext = os.path.splitext(filename)[1].lower()
    if ext in _STAT_IMAGE_EXTS:
        return "image"
    if ext in _STAT_VIDEO_EXTS:
        return "video"
    if ext in _STAT_AUDIO_EXTS:
        return "audio"
    if ext in _STAT_DOC_EXTS:
        return "doc"
    if ext in _STAT_ARCHIVE_EXTS:
        return "archive"
    return "other"


def get_path_stats(rel_path: str) -> dict:
    """快速统计文件夹或单文件的总大小、子目录数、文件数及图片/视频/音频/文档/压缩包分类统计。"""
    target_abs = resolve_nas_path(rel_path or "/")
    if not os.path.exists(target_abs):
        raise FileNotFoundError("路径不存在")

    norm_rel = to_nas_rel(target_abs)
    name = os.path.basename(target_abs.rstrip("/")) or "NAS 根目录"
    st = os.stat(target_abs)
    modified = time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(st.st_mtime))

    categories = {
        "image": {"count": 0, "size": 0},
        "video": {"count": 0, "size": 0},
        "audio": {"count": 0, "size": 0},
        "doc": {"count": 0, "size": 0},
        "archive": {"count": 0, "size": 0},
        "other": {"count": 0, "size": 0},
    }
    ext_counts = {}

    if os.path.isfile(target_abs):
        cat = _classify_ext(name)
        sz = st.st_size
        categories[cat]["count"] = 1
        categories[cat]["size"] = sz
        ext = os.path.splitext(name)[1].lower().lstrip(".") or "无扩展名"
        return {
            "ok": True,
            "path": norm_rel,
            "name": name,
            "is_dir": False,
            "total_size": sz,
            "file_count": 1,
            "dir_count": 0,
            "modified": modified,
            "categories": categories,
            "top_exts": [{"ext": ext, "count": 1}],
        }

    total_size = 0
    file_count = 0
    dir_count = 0
    for root, dirs, files in os.walk(target_abs):
        if norm_rel != "/.Trash":
            dirs[:] = [d for d in dirs if d not in (".Trash", ".thumbnails")]
        dir_count += len(dirs)
        for fn in files:
            if fn == ".nomedia":
                continue
            fp = os.path.join(root, fn)
            try:
                fst = os.stat(fp)
                sz = fst.st_size
            except OSError:
                continue
            file_count += 1
            total_size += sz
            cat = _classify_ext(fn)
            categories[cat]["count"] += 1
            categories[cat]["size"] += sz
            ext = os.path.splitext(fn)[1].lower().lstrip(".") or "其他"
            ext_counts[ext] = ext_counts.get(ext, 0) + 1

    top_exts = [
        {"ext": k, "count": v}
        for k, v in sorted(ext_counts.items(), key=lambda kv: kv[1], reverse=True)[:8]
    ]
    return {
        "ok": True,
        "path": norm_rel,
        "name": name,
        "is_dir": True,
        "total_size": total_size,
        "file_count": file_count,
        "dir_count": dir_count,
        "modified": modified,
        "categories": categories,
        "top_exts": top_exts,
    }


class OfflineDownloadManager:
    def __init__(self):
        self._lock = threading.Lock()
        self._tasks = {}
        self._procs = {}
        self._cancel_flags = set()
        self._load_history()

    def _load_history(self):
        if not os.path.exists(TASKS_FILE):
            return
        try:
            with open(TASKS_FILE, "r", encoding="utf-8") as f:
                data = json.load(f)
            for t in data:
                if t.get("status") == "downloading":
                    t["status"] = "interrupted"
                self._tasks[t["id"]] = t
        except Exception:
            pass

    def _save_history(self):
        try:
            os.makedirs(os.path.dirname(TASKS_FILE), exist_ok=True)
            items = sorted(self._tasks.values(), key=lambda x: x.get("created_at", 0), reverse=True)[:40]
            with open(TASKS_FILE, "w", encoding="utf-8") as f:
                json.dump(items, f, ensure_ascii=False, indent=2)
        except Exception:
            pass

    def has_aria2(self) -> bool:
        return bool(ARIA2_BIN and os.path.exists(ARIA2_BIN))

    def list_tasks(self) -> dict:
        with self._lock:
            items = sorted(self._tasks.values(), key=lambda x: x.get("created_at", 0), reverse=True)
            return {"aria2_available": self.has_aria2(), "tasks": items}

    def add_task(self, url: str, target_dir: str = "/Inbox/Downloads", custom_name: str = "") -> dict:
        url = (url or "").strip()
        if not url:
            raise ValueError("下载链接不能为空")
        is_magnet = url.lower().startswith("magnet:")
        if is_magnet and not self.has_aria2():
            raise ValueError("当前未安装 aria2，暂仅支持 HTTP/HTTPS 直链离线下载")

        dst_abs = resolve_nas_path(target_dir or "/Inbox/Downloads")
        os.makedirs(dst_abs, exist_ok=True)

        tid = uuid.uuid4().hex[:10]
        guess_name = custom_name.strip()
        if not guess_name:
            if is_magnet:
                m = re.search(r"dn=([^&]+)", url)
                guess_name = urllib.parse.unquote(m.group(1)) if m else f"magnet_{tid}"
            else:
                path_part = urllib.parse.urlparse(url).path
                guess_name = urllib.parse.unquote(os.path.basename(path_part)) or f"download_{tid}.bin"
        guess_name = re.sub(r'[\\/:*?"<>|]', "_", guess_name)

        task = {
            "id": tid,
            "url": url,
            "name": guess_name,
            "target_dir": to_nas_rel(dst_abs),
            "status": "downloading",
            "progress": 0.0,
            "downloaded": 0,
            "total": 0,
            "speed_bps": 0,
            "error": "",
            "engine": "aria2" if self.has_aria2() else "python",
            "created_at": int(time.time()),
        }
        with self._lock:
            self._tasks[tid] = task
            self._save_history()

        th = threading.Thread(
            target=self._run_aria2 if self.has_aria2() else self._run_http,
            args=(tid, url, dst_abs, guess_name),
            daemon=True,
        )
        th.start()
        return task

    def cancel_task(self, tid: str) -> dict:
        with self._lock:
            self._cancel_flags.add(tid)
            proc = self._procs.get(tid)
            if proc and proc.poll() is None:
                try:
                    proc.terminate()
                except Exception:
                    pass
            t = self._tasks.get(tid)
            if t and t["status"] == "downloading":
                t["status"] = "canceled"
                t["speed_bps"] = 0
                self._save_history()
            elif t:
                self._tasks.pop(tid, None)
                self._save_history()
        return {"ok": True}

    def _run_aria2(self, tid: str, url: str, dst_abs: str, guess_name: str):
        cmd = [
            ARIA2_BIN,
            "--dir", dst_abs,
            "--allow-overwrite=true",
            "--auto-file-renaming=true",
            "--continue=true",
            "--max-connection-per-server=4",
            "--split=4",
            "--seed-time=0",
            "--summary-interval=1",
            "--console-log-level=notice",
        ]
        if not url.lower().startswith("magnet:") and guess_name:
            cmd += ["-o", guess_name]
        cmd.append(url)
        try:
            proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
            with self._lock:
                self._procs[tid] = proc
            # 解析 aria2 实时进度行，如: [#1a2b3c 12MiB/100MiB(12%) CN:4 DL:5.2MiB]
            prog_re = re.compile(r"\((\d+)%\)")
            dl_re = re.compile(r"DL:([0-9.]+)([KMG]?i?B)")
            for line in proc.stdout:
                if tid in self._cancel_flags:
                    break
                m_pct = prog_re.search(line)
                m_dl = dl_re.search(line)
                if m_pct or m_dl:
                    with self._lock:
                        t = self._tasks.get(tid)
                        if t:
                            if m_pct:
                                t["progress"] = min(1.0, int(m_pct.group(1)) / 100.0)
                            if m_dl:
                                val = float(m_dl.group(1))
                                unit = m_dl.group(2).upper()
                                mult = 1
                                if unit.startswith("K"):
                                    mult = 1024
                                elif unit.startswith("M"):
                                    mult = 1024 * 1024
                                elif unit.startswith("G"):
                                    mult = 1024 * 1024 * 1024
                                t["speed_bps"] = int(val * mult)
            rc = proc.wait()
            with self._lock:
                self._procs.pop(tid, None)
                t = self._tasks.get(tid)
                if t:
                    if tid in self._cancel_flags:
                        t["status"] = "canceled"
                    elif rc == 0:
                        t["status"] = "completed"
                        t["progress"] = 1.0
                        t["speed_bps"] = 0
                    else:
                        t["status"] = "failed"
                        t["error"] = f"aria2 退出码 {rc}"
                        t["speed_bps"] = 0
                    self._save_history()
        except Exception as e:
            with self._lock:
                self._procs.pop(tid, None)
                t = self._tasks.get(tid)
                if t:
                    t["status"] = "failed"
                    t["error"] = str(e)
                    t["speed_bps"] = 0
                    self._save_history()

    def _run_http(self, tid: str, url: str, dst_abs: str, guess_name: str):
        out_path = os.path.join(dst_abs, guess_name)
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0 GrammerNAS/1.5"})
            with urllib.request.urlopen(req, timeout=30) as resp:
                total = int(resp.headers.get("Content-Length") or 0)
                done = 0
                start_ts = time.time()
                last_ts = start_ts
                with open(out_path, "wb") as f:
                    while True:
                        if tid in self._cancel_flags:
                            raise InterruptedError("canceled")
                        chunk = resp.read(64 * 1024)
                        if not chunk:
                            break
                        f.write(chunk)
                        done += len(chunk)
                        now = time.time()
                        if now - last_ts >= 0.6:
                            last_ts = now
                            elapsed = max(0.2, now - start_ts)
                            with self._lock:
                                t = self._tasks.get(tid)
                                if t:
                                    t["downloaded"] = done
                                    t["total"] = total
                                    t["progress"] = (done / total) if total > 0 else 0.0
                                    t["speed_bps"] = int(done / elapsed)
            with self._lock:
                t = self._tasks.get(tid)
                if t:
                    t["status"] = "completed"
                    t["downloaded"] = done
                    t["total"] = total or done
                    t["progress"] = 1.0
                    t["speed_bps"] = 0
                    self._save_history()
        except InterruptedError:
            try:
                if os.path.exists(out_path):
                    os.remove(out_path)
            except OSError:
                pass
            with self._lock:
                t = self._tasks.get(tid)
                if t:
                    t["status"] = "canceled"
                    t["speed_bps"] = 0
                    self._save_history()
        except Exception as e:
            with self._lock:
                t = self._tasks.get(tid)
                if t:
                    t["status"] = "failed"
                    t["error"] = str(e)
                    t["speed_bps"] = 0
                    self._save_history()


OFFLINE_MGR = OfflineDownloadManager()


IMAGE_EXTS = (".jpg", ".jpeg", ".png", ".webp", ".bmp", ".gif", ".heic")
VIDEO_EXTS = (".mp4", ".mkv", ".mov", ".webm", ".avi", ".flv", ".m4v", ".ts")


def get_or_create_thumb(rel_path: str) -> tuple:
    """
    为图片或视频生成并缓存 320px 轻量 JPEG 缩略图，返回 (bytes, content_type)
    """
    src = resolve_nas_path(rel_path)
    if not os.path.isfile(src):
        raise FileNotFoundError("文件不存在")
    lower = src.lower()
    is_img = lower.endswith(IMAGE_EXTS)
    is_vid = lower.endswith(VIDEO_EXTS)
    if not is_img and not is_vid:
        raise ValueError("不支持缩略图的文件类型")

    st = os.stat(src)
    os.makedirs(THUMB_CACHE_DIR, exist_ok=True)
    key = hashlib.sha1(f"{src}|{st.st_size}|{int(st.st_mtime)}".encode("utf-8")).hexdigest()
    cache_path = os.path.join(THUMB_CACHE_DIR, f"{key}.jpg")

    if os.path.isfile(cache_path) and os.path.getsize(cache_path) > 0:
        with open(cache_path, "rb") as f:
            return f.read(), "image/jpeg"

    ffmpeg = shutil.which("ffmpeg") or FFMPEG_BIN
    if not ffmpeg or not os.path.exists(ffmpeg):
        # 兜底：小体积图片直接原样返回
        if is_img and st.st_size <= 2 * 1024 * 1024:
            ct = "image/png" if lower.endswith(".png") else "image/jpeg"
            with open(src, "rb") as f:
                return f.read(), ct
        raise RuntimeError("ffmpeg 未安装")

    tmp_out = f"{cache_path}.{uuid.uuid4().hex[:6]}.tmp.jpg"
    with _THUMB_SEM:
        # 双重检查缓存
        if os.path.isfile(cache_path) and os.path.getsize(cache_path) > 0:
            with open(cache_path, "rb") as f:
                return f.read(), "image/jpeg"
        try:
            if is_vid:
                # 先尝试截取第 1 秒，失败则回退到第 0 秒
                cmd = [
                    ffmpeg, "-y", "-ss", "00:00:01", "-i", src,
                    "-vframes", "1", "-vf", "scale=360:-2", "-q:v", "5", tmp_out
                ]
                r = subprocess.run(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=15)
                if r.returncode != 0 or not os.path.exists(tmp_out) or os.path.getsize(tmp_out) == 0:
                    cmd2 = [
                        ffmpeg, "-y", "-i", src,
                        "-vframes", "1", "-vf", "scale=360:-2", "-q:v", "5", tmp_out
                    ]
                    subprocess.run(cmd2, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=15)
            else:
                cmd = [
                    ffmpeg, "-y", "-i", src,
                    "-vframes", "1", "-vf", "scale='min(360,iw)':-2", "-q:v", "5", tmp_out
                ]
                subprocess.run(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=12)

            if os.path.isfile(tmp_out) and os.path.getsize(tmp_out) > 0:
                os.replace(tmp_out, cache_path)
                with open(cache_path, "rb") as f:
                    return f.read(), "image/jpeg"
        finally:
            if os.path.exists(tmp_out):
                try:
                    os.remove(tmp_out)
                except OSError:
                    pass

    # 若 ffmpeg 对某些特殊图片失败，直接回退原图
    if is_img and st.st_size <= 5 * 1024 * 1024:
        ct = "image/png" if lower.endswith(".png") else "image/jpeg"
        with open(src, "rb") as f:
            return f.read(), ct
    raise RuntimeError("缩略图生成失败")
