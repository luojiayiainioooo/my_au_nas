#!/usr/bin/env python3
"""
C02: MY AU NAS 独立单向备份与恢复演练工具（纯 Python 3 标准库，零外部依赖）
- 单向增量备份到独立存储（优先电脑 D 盘用户指定目录），源端删除绝不删除已有备份
- 保留批次清单 (manifest.json)、时间、大小、SHA-256 摘要与失败项
- 支持断点继续 (--max-files 可模拟中断)、空间不足检测、按批次恢复到新目录并全量摘要校验
"""

from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
import os
import re
import shutil
import sys
from pathlib import Path


_BATCH_RE = re.compile(r"^[A-Za-z0-9_-]{1,64}$")
_DRIVE_RE = re.compile(r"^[A-Za-z]:")


def _valid_batch_id(value) -> bool:
    return isinstance(value, str) and bool(_BATCH_RE.fullmatch(value))


def _valid_rel_path(rel) -> bool:
    if not isinstance(rel, str) or not rel:
        return False
    if rel.startswith("/") or rel.startswith("\\"):
        return False
    for ch in rel:
        o = ord(ch)
        if o < 0x20 or o == 0x7F:
            return False
    try:
        p = Path(rel)
    except Exception:
        return False
    if p.is_absolute():
        return False
    if _DRIVE_RE.match(rel):
        return False
    for part in p.parts:
        if part == "" or part == "..":
            return False
        if _DRIVE_RE.match(part):
            return False
    return True


def utc_now_iso() -> str:
    return dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def make_batch_id() -> str:
    return dt.datetime.now().strftime("%Y%m%d_%H%M%S_%f")[:19]


def atomic_write_json(path: Path, data: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    text = json.dumps(data, ensure_ascii=False, indent=2)
    with tmp.open("w", encoding="utf-8") as f:
        f.write(text)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, path)


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while True:
            chunk = f.read(1024 * 1024)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def copy_file_atomic_with_sha256(src: Path, dst: Path) -> tuple[int, str]:
    dst.parent.mkdir(parents=True, exist_ok=True)
    tmp = dst.with_name("." + dst.name + ".part")
    h = hashlib.sha256()
    total = 0
    try:
        with src.open("rb") as fin, tmp.open("wb") as fout:
            while True:
                buf = fin.read(1024 * 1024)
                if not buf:
                    break
                fout.write(buf)
                h.update(buf)
                total += len(buf)
            fout.flush()
            os.fsync(fout.fileno())
        os.replace(tmp, dst)
    except Exception:
        if tmp.exists():
            tmp.unlink(missing_ok=True)
        raise
    return total, h.hexdigest()


def cmd_backup(args: argparse.Namespace) -> int:
    source = Path(args.source).resolve()
    dest = Path(args.dest).resolve()
    if not source.is_dir():
        print(json.dumps({"ok": False, "error": f"源目录不存在: {source}"}, ensure_ascii=False))
        return 1

    # S5: 拒绝源目录与目标目录互相嵌套（防止递归自我备份）
    if dest.is_relative_to(source):
        print(json.dumps({"ok": False, "error": f"目标目录不能位于源目录内部: {dest}"}, ensure_ascii=False))
        return 1
    if source.is_relative_to(dest):
        print(json.dumps({"ok": False, "error": f"源目录不能位于目标目录内部: {source}"}, ensure_ascii=False))
        return 1

    dest.mkdir(parents=True, exist_ok=True)
    free_mb = shutil.disk_usage(dest).free // (1024 * 1024)
    if free_mb < args.min_free_mb:
        print(json.dumps({"ok": False, "error": f"目标磁盘剩余空间不足 ({free_mb} MB < {args.min_free_mb} MB)"}, ensure_ascii=False))
        return 1

    latest_index_path = dest / "latest_index.json"
    latest_index: dict = {}
    if latest_index_path.is_file():
        latest_index = json.loads(latest_index_path.read_text(encoding="utf-8"))

    in_progress_path = dest / "in_progress.json"
    state: dict | None = None
    if in_progress_path.is_file():
        loaded = json.loads(in_progress_path.read_text(encoding="utf-8"))
        if loaded.get("source") == str(source):
            if not _valid_batch_id(loaded.get("batch_id")):
                print(json.dumps({"ok": False, "error": "in_progress.json 中的 batch_id 非法"}, ensure_ascii=False))
                return 1
            state = loaded

    if state is None:
        batch_id = make_batch_id()
        if not _valid_batch_id(batch_id):
            print(json.dumps({"ok": False, "error": "无法生成合法的 batch_id"}, ensure_ascii=False))
            return 1
        state = {
            "batch_id": batch_id,
            "source": str(source),
            "started_at": utc_now_iso(),
            "done_map": {},
            "failed": [],
        }
    else:
        batch_id = state["batch_id"]

    batch_dir = dest / "batches" / batch_id
    files_root = batch_dir / "files"
    done_map: dict = state.setdefault("done_map", {})
    failed: list = []

    # S5: 跳过符号链接（文件与目录），绝不跟随链接
    all_src_files: list[tuple[str, Path]] = []
    for root, dirs, filenames in os.walk(source, followlinks=False):
        dirs[:] = [d for d in sorted(dirs) if not (Path(root) / d).is_symlink()]
        for fn in sorted(filenames):
            full = Path(root) / fn
            if full.is_symlink():
                continue
            try:
                rel = full.relative_to(source).as_posix()
            except ValueError:
                continue
            all_src_files.append((rel, full))
    all_src_files.sort(key=lambda x: x[0])

    copied_now = 0
    interrupted = False
    diskspace_error: str | None = None

    for rel, full in all_src_files:
        try:
            st = full.stat()
        except OSError as e:
            failed.append({"rel_path": rel, "error": str(e)})
            continue

        # 断点继续：本批次已完成且未变化则跳过
        prev_in_batch = done_map.get(rel)
        if prev_in_batch and prev_in_batch.get("size") == st.st_size and prev_in_batch.get("mtime_ns") == st.st_mtime_ns:
            continue

        # 跨批次增量：与 latest_index 匹配且对应 blob 存在则直接引用
        prev_idx = latest_index.get(rel)
        if (
            prev_idx
            and prev_idx.get("size") == st.st_size
            and prev_idx.get("mtime_ns") == st.st_mtime_ns
            and _valid_batch_id(prev_idx.get("blob_batch"))
            and _valid_rel_path(rel)
        ):
            blob_path = dest / "batches" / prev_idx["blob_batch"] / "files" / Path(rel)
            if blob_path.is_file():
                done_map[rel] = {
                    "rel_path": rel,
                    "size": st.st_size,
                    "mtime_ns": st.st_mtime_ns,
                    "sha256": prev_idx["sha256"],
                    "blob_batch": prev_idx["blob_batch"],
                    "status": "unchanged",
                }
                atomic_write_json(in_progress_path, state)
                continue

        if args.max_files > 0 and copied_now >= args.max_files:
            interrupted = True
            break

        # M10: 每次复制前检查目标磁盘剩余空间
        try:
            free_bytes = shutil.disk_usage(dest).free
        except OSError as e:
            diskspace_error = f"无法检测目标磁盘空间: {e}"
            break
        if free_bytes < args.min_free_mb * 1024 * 1024:
            now_mb = free_bytes // (1024 * 1024)
            diskspace_error = f"目标磁盘剩余空间不足 ({now_mb} MB < {args.min_free_mb} MB)，已停止"
            break

        try:
            dst_file = files_root / Path(rel)
            size, digest = copy_file_atomic_with_sha256(full, dst_file)
            done_map[rel] = {
                "rel_path": rel,
                "size": size,
                "mtime_ns": st.st_mtime_ns,
                "sha256": digest,
                "blob_batch": batch_id,
                "status": "copied",
            }
            copied_now += 1
            atomic_write_json(in_progress_path, state)
        except Exception as e:
            failed.append({"rel_path": rel, "error": str(e)})

    if diskspace_error:
        state["failed"] = failed
        atomic_write_json(in_progress_path, state)
        print(json.dumps({
            "ok": False,
            "error": diskspace_error,
            "batch_id": batch_id,
            "copied_this_run": copied_now,
            "done_so_far": len(done_map),
            "total_source_files": len(all_src_files),
        }, ensure_ascii=False))
        return 1

    if interrupted:
        state["failed"] = failed
        atomic_write_json(in_progress_path, state)
        print(json.dumps({
            "ok": False,
            "interrupted": True,
            "batch_id": batch_id,
            "copied_this_run": copied_now,
            "done_so_far": len(done_map),
            "total_source_files": len(all_src_files),
        }, ensure_ascii=False))
        return 2

    records = [done_map[k] for k in sorted(done_map.keys())]
    copied_count = sum(1 for r in records if r["status"] == "copied")
    unchanged_count = sum(1 for r in records if r["status"] == "unchanged")
    total_bytes = sum(int(r["size"]) for r in records)

    manifest = {
        "batch_id": batch_id,
        "source": str(source),
        "started_at": state["started_at"],
        "finished_at": utc_now_iso(),
        "copied_count": copied_count,
        "unchanged_count": unchanged_count,
        "failed_count": len(failed),
        "total_bytes": total_bytes,
        "files": records,
        "failed": failed,
    }
    atomic_write_json(batch_dir / "manifest.json", manifest)

    # 更新 latest_index（源端删除绝不删除旧批次文件）
    for r in records:
        latest_index[r["rel_path"]] = {
            "size": r["size"],
            "mtime_ns": r["mtime_ns"],
            "sha256": r["sha256"],
            "blob_batch": r["blob_batch"],
        }
    atomic_write_json(latest_index_path, latest_index)
    in_progress_path.unlink(missing_ok=True)

    print(json.dumps({
        "ok": len(failed) == 0,
        "batch_id": batch_id,
        "copied_count": copied_count,
        "unchanged_count": unchanged_count,
        "failed_count": len(failed),
        "total_bytes": total_bytes,
    }, ensure_ascii=False))
    return 0 if len(failed) == 0 else 1


def cmd_list(args: argparse.Namespace) -> int:
    dest = Path(args.dest).resolve()
    batches_dir = dest / "batches"
    items = []
    if batches_dir.is_dir():
        for d in sorted(batches_dir.iterdir(), reverse=True):
            mf = d / "manifest.json"
            if mf.is_file():
                m = json.loads(mf.read_text(encoding="utf-8"))
                items.append({
                    "batch_id": m["batch_id"],
                    "finished_at": m.get("finished_at"),
                    "copied_count": m.get("copied_count", 0),
                    "unchanged_count": m.get("unchanged_count", 0),
                    "failed_count": m.get("failed_count", 0),
                    "total_bytes": m.get("total_bytes", 0),
                })
    print(json.dumps({"ok": True, "batches": items}, ensure_ascii=False))
    return 0


def cmd_restore(args: argparse.Namespace) -> int:
    dest = Path(args.dest).resolve()
    target = Path(args.target).resolve()
    if target.exists() and any(target.iterdir()) and not args.force:
        print(json.dumps({"ok": False, "error": f"恢复目标目录非空（请指定新目录）: {target}"}, ensure_ascii=False))
        return 1

    batches_dir = dest / "batches"
    batch_id = args.batch
    if batch_id == "latest":
        candidates = sorted(
            [d.name for d in batches_dir.iterdir() if (d / "manifest.json").is_file()],
            reverse=True,
        ) if batches_dir.is_dir() else []
        if not candidates:
            print(json.dumps({"ok": False, "error": "未找到任何已完成的备份批次"}, ensure_ascii=False))
            return 1
        batch_id = candidates[0]

    # S3: batch_id 必须匹配安全字符集
    if not _valid_batch_id(batch_id):
        print(json.dumps({"ok": False, "error": f"非法 batch_id: {batch_id!r}"}, ensure_ascii=False))
        return 1

    batch_dir = batches_dir / batch_id
    if not batch_dir.resolve().is_relative_to(batches_dir.resolve()):
        print(json.dumps({"ok": False, "error": "批次目录越界"}, ensure_ascii=False))
        return 1
    mf = batch_dir / "manifest.json"
    if not mf.is_file():
        print(json.dumps({"ok": False, "error": f"批次清单不存在: {mf}"}, ensure_ascii=False))
        return 1

    manifest = json.loads(mf.read_text(encoding="utf-8"))
    target.mkdir(parents=True, exist_ok=True)
    target_resolved = target.resolve()
    restored = 0
    mismatches: list = []

    for entry in manifest.get("files", []):
        if not isinstance(entry, dict):
            mismatches.append({"rel_path": None, "reason": "invalid_entry"})
            continue
        rel = entry.get("rel_path")
        # S3: rel_path 合法性校验
        if not _valid_rel_path(rel):
            mismatches.append({"rel_path": rel if isinstance(rel, str) else None, "reason": "invalid_rel_path"})
            continue
        blob_batch = entry.get("blob_batch")
        if not _valid_batch_id(blob_batch):
            mismatches.append({"rel_path": rel, "reason": "invalid_blob_batch"})
            continue
        expected_sha = entry.get("sha256")
        if not isinstance(expected_sha, str) or not expected_sha:
            mismatches.append({"rel_path": rel, "reason": "missing_sha256"})
            continue

        blobs_root = batches_dir / blob_batch / "files"
        blob = blobs_root / Path(rel)
        out_path = target / Path(rel)

        # S3: 解析后必须仍位于各自根目录内
        try:
            blob_resolved = blob.resolve()
            out_resolved = out_path.resolve()
            out_resolved.is_relative_to(target_resolved)
            blob_resolved.is_relative_to(blobs_root.resolve())
        except Exception:
            mismatches.append({"rel_path": rel, "reason": "path_resolve_error"})
            continue

        if not out_resolved.is_relative_to(target_resolved):
            mismatches.append({"rel_path": rel, "reason": "out_escape"})
            continue
        if not blob_resolved.is_relative_to(blobs_root.resolve()):
            mismatches.append({"rel_path": rel, "reason": "blob_escape"})
            continue

        if not blob.is_file():
            mismatches.append({"rel_path": rel, "reason": "missing_blob"})
            continue

        # M10: 先复制到 .part，校验 SHA-256 后再 os.replace，绝不留下损坏文件
        tmp = out_path.with_name("." + out_path.name + ".part")
        h = hashlib.sha256()
        try:
            out_path.parent.mkdir(parents=True, exist_ok=True)
            try:
                with blob.open("rb") as fin, tmp.open("wb") as fout:
                    while True:
                        buf = fin.read(1024 * 1024)
                        if not buf:
                            break
                        fout.write(buf)
                        h.update(buf)
                    fout.flush()
                    os.fsync(fout.fileno())
                actual_sha = h.hexdigest()
                if actual_sha != expected_sha:
                    tmp.unlink(missing_ok=True)
                    mismatches.append({"rel_path": rel, "expected": expected_sha, "actual": actual_sha})
                    continue
                os.replace(tmp, out_path)
                restored += 1
            except Exception:
                tmp.unlink(missing_ok=True)
                raise
        except Exception as e:
            mismatches.append({"rel_path": rel, "error": str(e)})

    ok = len(mismatches) == 0
    print(json.dumps({
        "ok": ok,
        "batch_id": batch_id,
        "target": str(target),
        "restored_count": restored,
        "verified_ok": ok,
        "mismatches": mismatches,
    }, ensure_ascii=False))
    return 0 if ok else 1


def main() -> int:
    parser = argparse.ArgumentParser(description="MY AU NAS 独立单向备份与恢复演练工具 (C02)")
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_bak = sub.add_parser("backup", help="执行增量单向备份")
    p_bak.add_argument("--source", required=True)
    p_bak.add_argument("--dest", required=True)
    p_bak.add_argument("--max-files", type=int, default=0)
    p_bak.add_argument("--min-free-mb", type=int, default=256)

    p_ls = sub.add_parser("list", help="列出所有备份批次")
    p_ls.add_argument("--dest", required=True)

    p_res = sub.add_parser("restore", help="按批次恢复到新目录并校验 SHA-256")
    p_res.add_argument("--dest", required=True)
    p_res.add_argument("--batch", default="latest")
    p_res.add_argument("--target", required=True)
    p_res.add_argument("--force", action="store_true")

    args = parser.parse_args()
    if args.cmd == "backup":
        return cmd_backup(args)
    if args.cmd == "list":
        return cmd_list(args)
    return cmd_restore(args)


if __name__ == "__main__":
    sys.exit(main())
