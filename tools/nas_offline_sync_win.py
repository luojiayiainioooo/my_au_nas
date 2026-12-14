#!/usr/bin/env python3
"""nas_offline_sync_win.py

One-way offline retention tool for Windows.

Pull-only semantics: source -> dest. The source is treated as strictly
read-only; nothing in `source` is ever modified, written to, or deleted.

Maintains a manifest (`.offline_sync_manifest.json`) inside `dest` so that
local user edits in the offline copy are NEVER overwritten. Deletions in
`source` are also honored by keeping the offline copy (nothing is removed
from `dest`).
"""

import argparse
import hashlib
import json
import os
import sys
from datetime import datetime, timezone

MANIFEST_NAME = ".offline_sync_manifest.json"
HIDDEN_DIRS_LOWER = {".trash", ".versions", ".git", ".nas_private", ".fts_index"}
FREE_SPACE_MARGIN = 64 * 1024 * 1024   # 64 MB headroom per file
CHUNK_SIZE = 1024 * 1024               # 1 MB streaming chunks


# ---------------------------------------------------------------------------
# Hashing / IO helpers
# ---------------------------------------------------------------------------
def sha256_of_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while True:
            chunk = f.read(CHUNK_SIZE)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def atomic_copy(src_path, dest_path, src_size):
    """Stream copy src -> dest via a same-dir temp file, fsync, os.replace."""
    dest_dir = os.path.dirname(dest_path) or "."
    free = get_free_space(dest_dir)
    needed = src_size + FREE_SPACE_MARGIN
    if free and free < needed:
        raise IOError(
            "insufficient disk space: need {} bytes, have {} bytes".format(
                needed, free))

    os.makedirs(dest_dir, exist_ok=True)
    tmp = dest_path + ".nas_tmp_{}".format(os.getpid())
    try:
        with open(src_path, "rb") as fsrc, open(tmp, "wb") as fdst:
            while True:
                chunk = fsrc.read(CHUNK_SIZE)
                if not chunk:
                    break
                fdst.write(chunk)
            fdst.flush()
            try:
                os.fsync(fdst.fileno())
            except Exception:
                pass
        os.replace(tmp, dest_path)
    except Exception:
        try:
            if os.path.exists(tmp):
                os.unlink(tmp)
        except Exception:
            pass
        raise


def get_free_space(path):
    try:
        if os.name == "nt":
            import ctypes
            free = ctypes.c_ulonglong(0)
            ctypes.windll.kernel32.GetDiskFreeSpaceExW(
                ctypes.c_wchar_p(path),
                ctypes.byref(free),
                None,
                None,
            )
            return free.value
        st = os.statvfs(path)
        return st.f_bavail * st.f_frsize
    except Exception:
        return 0


# ---------------------------------------------------------------------------
# Path safety helpers
# ---------------------------------------------------------------------------
def validate_rel_path(rel):
    """Reject anything that could escape dest: .., abs, drive letters, NUL."""
    if not rel:
        return False
    if "\x00" in rel:
        return False
    if os.path.isabs(rel):
        return False
    if os.name == "nt":
        parts = rel.replace("\\", "/").split("/")
    else:
        parts = rel.split("/")
    for part in parts:
        if part in ("", ".", ".."):
            return False
        # Windows drive-letter style prefixes ("C:", "C:foo")
        if len(part) >= 2 and part[1] == ":":
            return False
    return True


def _path_is_inside(child, parent):
    if not parent.endswith(os.sep):
        parent += os.sep
    return child.startswith(parent)


def check_dest_safety(source, dest):
    src_real = os.path.realpath(source)
    dst_real = os.path.realpath(dest)
    if os.name == "nt":
        src_cmp = os.path.normcase(src_real)
        dst_cmp = os.path.normcase(dst_real)
    else:
        src_cmp = src_real
        dst_cmp = dst_real

    if src_cmp == dst_cmp:
        raise SystemExit(
            "ERROR: source and dest resolve to the same directory")
    if _path_is_inside(dst_cmp, src_cmp):
        raise SystemExit("ERROR: dest is inside source")
    if _path_is_inside(src_cmp, dst_cmp):
        raise SystemExit("ERROR: source is inside dest")


# ---------------------------------------------------------------------------
# Manifest
# ---------------------------------------------------------------------------
def load_manifest(dest):
    path = os.path.join(dest, MANIFEST_NAME)
    if not os.path.exists(path):
        return {
            "version": 1,
            "source": None,
            "last_sync_iso": None,
            "files": {},
        }
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
    except Exception as e:
        raise SystemExit("ERROR: failed to load manifest {}: {}".format(
            path, e))
    if not isinstance(data, dict):
        raise SystemExit("ERROR: manifest is not a JSON object")
    if data.get("version") != 1:
        raise SystemExit(
            "ERROR: unsupported manifest version: {!r}".format(
                data.get("version")))
    data.setdefault("source", None)
    data.setdefault("last_sync_iso", None)
    if not isinstance(data.get("files"), dict):
        data["files"] = {}
    return data


def save_manifest(dest, manifest):
    path = os.path.join(dest, MANIFEST_NAME)
    tmp = path + ".nas_tmp_{}".format(os.getpid())
    try:
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(manifest, f, indent=2, sort_keys=True)
            f.flush()
            try:
                os.fsync(f.fileno())
            except Exception:
                pass
        os.replace(tmp, path)
    except Exception:
        try:
            if os.path.exists(tmp):
                os.unlink(tmp)
        except Exception:
            pass
        raise


# ---------------------------------------------------------------------------
# Source walker (read-only)
# ---------------------------------------------------------------------------
def walk_source(source):
    """Yield (rel_path, abs_path, stat) for regular files, no symlinks."""
    for root, dirs, items in os.walk(source, followlinks=False):
        kept = []
        for d in dirs:
            if d.startswith(".") or d.lower() in HIDDEN_DIRS_LOWER:
                continue
            full = os.path.join(root, d)
            if os.path.islink(full):
                continue
            kept.append(d)
        dirs[:] = kept

        for fname in items:
            full = os.path.join(root, fname)
            if os.path.islink(full):
                continue
            try:
                if not os.path.isfile(full):
                    continue
                st = os.stat(full)
            except OSError:
                continue
            rel = os.path.relpath(full, source)
            if not validate_rel_path(rel):
                continue
            yield rel, full, st


# ---------------------------------------------------------------------------
# sync subcommand
# ---------------------------------------------------------------------------
def cmd_sync(args):
    source = args.source
    dest = args.dest
    dry_run = args.dry_run
    json_mode = args.json

    if not os.path.isdir(source):
        raise SystemExit("ERROR: source is not a directory: {}".format(source))
    if os.path.exists(dest) and not os.path.isdir(dest):
        raise SystemExit("ERROR: dest exists and is not a directory: {}".format(dest))

    check_dest_safety(source, dest)
    if not dry_run:
        os.makedirs(dest, exist_ok=True)

    src_real = os.path.realpath(source)
    manifest = load_manifest(dest)

    prior_src = manifest.get("source")
    if prior_src:
        if os.name == "nt":
            same = os.path.normcase(prior_src) == os.path.normcase(src_real)
        else:
            same = prior_src == src_real
        if not same:
            print("WARNING: manifest was built from a different source: "
                  "{}".format(prior_src), file=sys.stderr)

    tracked = manifest["files"]

    report = {
        "ok": True,
        "dry_run": dry_run,
        "source": source,
        "dest": dest,
        "copied": [],
        "up_to_date": [],
        "manifest_registered": [],
        "local_modified_skipped": [],
        "source_removed_kept": [],
        "errors": [],
        "last_sync_iso": None,
    }

    seen_rel = set()

    for rel, src_path, st in walk_source(source):
        seen_rel.add(rel)
        src_size = int(st.st_size)
        src_mtime_ns = int(st.st_mtime_ns)
        dest_path = os.path.join(dest, rel)
        entry = tracked.get(rel)

        try:
            if os.path.islink(dest_path):
                report["local_modified_skipped"].append({
                    "path": rel,
                    "reason": "dest path is a symlink (skipped)",
                })
                continue

            if not os.path.isfile(dest_path):
                # ---- Not present in dest: copy fresh ---------------------
                src_sha = sha256_of_file(src_path)
                if dry_run:
                    report["copied"].append({
                        "path": rel, "size": src_size, "sha256": src_sha})
                else:
                    atomic_copy(src_path, dest_path, src_size)
                    try:
                        os.utime(dest_path, ns=(src_mtime_ns, src_mtime_ns))
                    except Exception:
                        pass
                    tracked[rel] = {
                        "size": src_size,
                        "mtime_ns": src_mtime_ns,
                        "sha256": src_sha,
                    }
                    report["copied"].append({
                        "path": rel, "size": src_size, "sha256": src_sha})
                continue

            dest_size = int(os.path.getsize(dest_path))

            # ---- No manifest entry, but dest exists --------------------
            if entry is None:
                src_sha = sha256_of_file(src_path)
                dest_sha = sha256_of_file(dest_path)
                if src_sha != dest_sha:
                    report["local_modified_skipped"].append({
                        "path": rel,
                        "reason": "no manifest entry and differs from "
                                  "source (preserving local file)",
                    })
                    continue
                if not dry_run:
                    tracked[rel] = {
                        "size": src_size,
                        "mtime_ns": src_mtime_ns,
                        "sha256": src_sha,
                    }
                report["manifest_registered"].append({
                    "path": rel, "sha256": src_sha})
                continue

            # ---- Manifest entry exists; check local integrity ----------
            if dest_size != entry.get("size", -1):
                report["local_modified_skipped"].append({
                    "path": rel,
                    "reason": "dest size differs from manifest",
                })
                continue
            dest_sha = sha256_of_file(dest_path)
            if dest_sha != entry.get("sha256", ""):
                report["local_modified_skipped"].append({
                    "path": rel,
                    "reason": "dest sha256 differs from manifest "
                              "(local modification)",
                })
                continue

            # local clean -> check whether source changed
            if (entry.get("size") == src_size and
                    entry.get("mtime_ns") == src_mtime_ns):
                report["up_to_date"].append({"path": rel})
                continue

            # source changed -> refresh
            src_sha = sha256_of_file(src_path)
            if dry_run:
                report["copied"].append({
                    "path": rel, "size": src_size, "sha256": src_sha})
            else:
                atomic_copy(src_path, dest_path, src_size)
                try:
                    os.utime(dest_path, ns=(src_mtime_ns, src_mtime_ns))
                except Exception:
                    pass
                tracked[rel] = {
                    "size": src_size,
                    "mtime_ns": src_mtime_ns,
                    "sha256": src_sha,
                }
                report["copied"].append({
                    "path": rel, "size": src_size, "sha256": src_sha})

        except Exception as e:
            report["errors"].append({"path": rel, "error": str(e)})

    # Nothing is deleted from dest: mark any tracked files that are no longer
    # present in source, but leave them intact for offline reading.
    for rel in list(tracked.keys()):
        if rel not in seen_rel:
            report["source_removed_kept"].append({"path": rel})

    # Persist manifest (only when not dry-run)
    if not dry_run:
        manifest["version"] = 1
        manifest["source"] = src_real
        manifest["last_sync_iso"] = datetime.now(timezone.utc).isoformat()
        try:
            save_manifest(dest, manifest)
            report["last_sync_iso"] = manifest["last_sync_iso"]
        except Exception as e:
            report["errors"].append({"path": MANIFEST_NAME,
                                     "error": str(e)})

    if json_mode:
        print(json.dumps(report, indent=2))
    else:
        _print_sync_report(report)

    return 0 if not report["errors"] else 1


def _print_sync_report(report):
    tag = "[DRY RUN] " if report["dry_run"] else ""
    print("{}sync summary".format(tag))
    print("  source: {}".format(report["source"]))
    print("  dest:   {}".format(report["dest"]))
    print("  copied:                {}".format(len(report["copied"])))
    print("  up_to_date:            {}".format(len(report["up_to_date"])))
    print("  manifest_registered:   {}".format(
        len(report["manifest_registered"])))
    print("  local_modified_skipped: {}".format(
        len(report["local_modified_skipped"])))
    for item in report["local_modified_skipped"]:
        print("    ! {} ({})".format(item["path"], item["reason"]))
    print("  source_removed_kept:   {}".format(
        len(report["source_removed_kept"])))
    for item in report["source_removed_kept"]:
        print("    + {} (kept offline)".format(item["path"]))
    print("  errors:                {}".format(len(report["errors"])))
    for item in report["errors"]:
        print("    X {}: {}".format(item["path"], item["error"]))
    if report.get("last_sync_iso"):
        print("  last_sync_iso:         {}".format(report["last_sync_iso"]))


# ---------------------------------------------------------------------------
# status subcommand
# ---------------------------------------------------------------------------
def cmd_status(args):
    dest = args.dest
    json_mode = args.json

    if not os.path.isdir(dest):
        raise SystemExit("ERROR: dest is not a directory: {}".format(dest))

    manifest = load_manifest(dest)
    tracked = manifest.get("files", {})

    total_bytes = 0
    locally_modified = []
    missing_in_dest = []

    for rel, entry in tracked.items():
        if not validate_rel_path(rel):
            locally_modified.append({
                "path": rel,
                "reason": "invalid path in manifest",
            })
            continue
        try:
            total_bytes += int(entry.get("size") or 0)
        except Exception:
            pass

        dest_path = os.path.join(dest, rel)
        if not os.path.isfile(dest_path):
            missing_in_dest.append({
                "path": rel,
                "reason": "missing from dest",
            })
            continue
        try:
            if os.path.getsize(dest_path) != entry.get("size"):
                locally_modified.append({
                    "path": rel,
                    "reason": "size mismatch with manifest",
                })
                continue
            actual = sha256_of_file(dest_path)
            if actual != entry.get("sha256"):
                locally_modified.append({
                    "path": rel,
                    "reason": "sha256 mismatch with manifest",
                })
        except Exception as e:
            locally_modified.append({
                "path": rel,
                "reason": "error: {}".format(e),
            })

    result = {
        "dest": dest,
        "source": manifest.get("source"),
        "last_sync_iso": manifest.get("last_sync_iso"),
        "tracked_file_count": len(tracked),
        "total_bytes": total_bytes,
        "locally_modified": locally_modified,
        "missing_in_dest": missing_in_dest,
    }

    if json_mode:
        print(json.dumps(result, indent=2))
    else:
        print("dest:            {}".format(dest))
        print("source:          {}".format(result["source"]))
        print("last_sync_iso:   {}".format(result["last_sync_iso"]))
        print("tracked_files:   {}".format(result["tracked_file_count"]))
        print("total_bytes:     {}".format(result["total_bytes"]))
        print("locally_modified: {}".format(len(locally_modified)))
        for item in locally_modified:
            print("  ! {} ({})".format(item["path"], item["reason"]))
        if missing_in_dest:
            print("missing_in_dest: {}".format(len(missing_in_dest)))
            for item in missing_in_dest:
                print("  ? {} ({})".format(item["path"], item["reason"]))

    return 0


# ---------------------------------------------------------------------------
# Entry point
# ---------------------------------------------------------------------------
def main():
    parser = argparse.ArgumentParser(
        prog="nas_offline_sync_win.py",
        description="One-way offline sync from NAS/source to local dest "
                    "(pull only).",
    )
    sub = parser.add_subparsers(dest="command", required=True)

    p_sync = sub.add_parser("sync", help="Pull files from source into dest")
    p_sync.add_argument("--source", required=True,
                        help="Source directory (read-only)")
    p_sync.add_argument("--dest", required=True,
                        help="Destination directory (offline copy)")
    p_sync.add_argument("--dry-run", action="store_true",
                        help="Plan only; do not copy or write manifest")
    p_sync.add_argument("--json", action="store_true",
                        help="Emit the report as JSON")

    p_status = sub.add_parser("status",
                              help="Inspect the dest manifest and local state")
    p_status.add_argument("--dest", required=True,
                          help="Destination directory")
    p_status.add_argument("--json", action="store_true",
                          help="Emit the report as JSON")

    args = parser.parse_args()

    if args.command == "sync":
        rc = cmd_sync(args)
    elif args.command == "status":
        rc = cmd_status(args)
    else:
        parser.print_help()
        rc = 2
    sys.exit(rc)


if __name__ == "__main__":
    main()
