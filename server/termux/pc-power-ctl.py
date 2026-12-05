#!/data/data/com.termux/files/usr/bin/python
"""OPPO Find N 家庭终端：Windows 电脑电源闭环控制器与硬件状态探针"""
import json
import os
import shutil
import socket
import subprocess
import sys
import time

HOME = "/data/data/com.termux/files/home"
ENV_FILE = os.path.join(HOME, "nas-service", "nas.env")
WOL_SCRIPT = os.path.join(HOME, "wol.py")
SLEEP_KEY = os.path.join(HOME, ".ssh", "id_ed25519_sleep_pc")
BATTERY_STATE_FILE = "/data/local/tmp/oppo_battery_guard.json"
NAS_DIR = "/storage/emulated/0/NAS"


def load_env():
    cfg = {
        "PC_LAN_IP": "192.168.1.10",
        "PC_MAC": "",
        "PC_SSH_PORT": "22",
        "PC_SLEEP_USER": "pc-sleep",
        "UU_BUFFER_SEC": "3",
    }
    if os.path.exists(ENV_FILE):
        with open(ENV_FILE, "r", encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if not line or line.startswith("#") or "=" not in line:
                    continue
                k, v = line.split("=", 1)
                cfg[k.strip()] = v.strip().strip('"').strip("'")
    return cfg


def emit(line):
    sys.stdout.write(line + "\n")
    sys.stdout.flush()


def ping_pc(ip, timeout_s=1):
    t0 = time.monotonic()
    try:
        res = subprocess.run(
            ["/system/bin/ping", "-c", "1", "-W", str(timeout_s), ip],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            timeout=timeout_s + 1,
        )
        if res.returncode == 0:
            return True, round((time.monotonic() - t0) * 1000, 1)
    except Exception:
        pass
    return False, None


def check_ssh_banner(ip, port, timeout_s=1.5):
    t0 = time.monotonic()
    try:
        with socket.create_connection((ip, int(port)), timeout=timeout_s) as sock:
            sock.settimeout(timeout_s)
            banner = sock.recv(64)
            if banner.startswith(b"SSH-"):
                return True, round((time.monotonic() - t0) * 1000, 1)
    except Exception:
        pass
    return False, None


def check_local_port(port):
    try:
        with socket.create_connection(("127.0.0.1", int(port)), timeout=0.4):
            return True
    except Exception:
        return False


def get_battery_info():
    if os.path.exists(BATTERY_STATE_FILE):
        try:
            with open(BATTERY_STATE_FILE, "r", encoding="utf-8") as f:
                return json.load(f)
        except Exception:
            pass
    # 免 Root 兜底：尝试 termux-battery-status 或 sysfs
    try:
        out = subprocess.check_output(["termux-battery-status"], text=True, timeout=2, stderr=subprocess.DEVNULL)
        d = json.loads(out)
        return {
            "capacity": int(d.get("percentage", 0)),
            "temp_c": round(float(d.get("temperature", 0.0)), 1),
            "status": str(d.get("status", "Normal")),
            "guard_action": "noroot",
        }
    except Exception:
        pass
    try:
        with open("/sys/class/power_supply/battery/capacity", "r", encoding="utf-8") as f:
            cap = int(f.read().strip())
        return {"capacity": cap, "temp_c": 0.0, "status": "免 Root 模式", "guard_action": "noroot"}
    except Exception:
        pass
    return {"capacity": 0, "temp_c": 0.0, "status": "免 Root 运行中", "guard_action": "noroot"}


def get_storage_info():
    target = NAS_DIR if os.path.exists(NAS_DIR) else "/storage/emulated/0"
    try:
        du = shutil.disk_usage(target)
        return {
            "path": NAS_DIR,
            "total_gb": round(du.total / (1024 ** 3), 1),
            "used_gb": round(du.used / (1024 ** 3), 1),
            "free_gb": round(du.free / (1024 ** 3), 1),
            "percent": round(du.used * 100.0 / du.total, 1) if du.total else 0.0,
        }
    except Exception:
        return {"path": NAS_DIR, "total_gb": 0, "used_gb": 0, "free_gb": 0, "percent": 0}


def get_status(cfg):
    ip = cfg["PC_LAN_IP"]
    port = int(cfg["PC_SSH_PORT"])
    # 优先直连 TCP :22 探测（穿透 Windows 默认禁 Ping 防火墙）
    ssh_ok, tcp_ms = check_ssh_banner(ip, port, timeout_s=1.2)
    if ssh_ok:
        pc_state = "ONLINE"
        ping_ok, ping_ms = True, tcp_ms
    else:
        ping_ok, ping_ms = ping_pc(ip, timeout_s=1)
        pc_state = "BOOTING" if ping_ok else "OFFLINE"

    return {
        "pc_ip": ip,
        "pc_state": pc_state,
        "ping_ok": ping_ok,
        "ping_ms": ping_ms,
        "ssh_ready": ssh_ok,
        "battery": get_battery_info(),
        "storage": get_storage_info(),
        "services": {
            "wol_sshd_8022": check_local_port(8022),
            "sftp_sshd_8023": check_local_port(8023),
            "openlist_5244": check_local_port(5244),
            "home_hub_5245": check_local_port(5245),
        },
        "timestamp": int(time.time()),
    }


def _send_native_wol(mac_str):
    clean = (mac_str or "").replace(":", "").replace("-", "").strip()
    if len(clean) != 12:
        return False
    payload = b"\xff" * 6 + bytes.fromhex(clean) * 16
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        s.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        s.sendto(payload, ("255.255.255.255", 9))
    return True


def send_wol_burst(times=3):
    cfg = load_env()
    mac = cfg.get("PC_MAC", "")
    ok = False
    for i in range(times):
        if os.path.exists(WOL_SCRIPT):
            res = subprocess.run(
                ["/data/data/com.termux/files/usr/bin/python", WOL_SCRIPT],
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
            )
            if res.returncode == 0:
                ok = True
        elif mac:
            try:
                if _send_native_wol(mac):
                    ok = True
            except Exception:
                pass
        if i + 1 < times:
            time.sleep(0.3)
    return ok


def wake_wait(cfg, max_wait=65):
    ip = cfg["PC_LAN_IP"]
    port = int(cfg["PC_SSH_PORT"])
    uu_buf = int(cfg.get("UU_BUFFER_SEC", "3"))

    # 先快速检测是不是已经开机了（直连 TCP :22 不依赖 Ping）
    ssh_ok, tcp_ms = check_ssh_banner(ip, port, timeout_s=1.0)
    if ssh_ok:
        emit(f"STAGE:ALREADY_ONLINE|0|{tcp_ms}")
        return 0

    t0 = time.monotonic()
    if not send_wol_burst(3):
        emit("STAGE:WOL_ERROR|0|failed_to_send_wol")
        return 1
    emit("STAGE:WOL_SENT|0|3_packets")

    ping_seen = False
    resent = False

    while True:
        elapsed = round(time.monotonic() - t0, 1)
        if elapsed > max_wait:
            emit(f"STAGE:TIMEOUT|{elapsed}|no_response")
            return 2

        s_ok, s_ms = check_ssh_banner(ip, port, timeout_s=1.2)
        if s_ok:
            emit(f"STAGE:SSH_READY|{elapsed}|{s_ms}")
            if uu_buf > 0:
                time.sleep(uu_buf)
            total_sec = round(time.monotonic() - t0, 1)
            emit(f"STAGE:UU_READY|{total_sec}|{s_ms}")
            return 0

        p_ok, p_ms = ping_pc(ip, timeout_s=1)
        if p_ok and not ping_seen:
            ping_seen = True
            emit(f"STAGE:PING_UP|{elapsed}|{p_ms}")
        elif not p_ok and not resent and elapsed >= 20.0:
            resent = True
            send_wol_burst(2)
            emit(f"STAGE:WOL_RETRY|{elapsed}|2_packets")

        time.sleep(1.0)


def sleep_wait(cfg, max_wait=30):
    ip = cfg["PC_LAN_IP"]
    port = int(cfg["PC_SSH_PORT"])
    user = cfg["PC_SLEEP_USER"]

    s_ok, _ = check_ssh_banner(ip, port, timeout_s=1.0)
    p_ok, _ = ping_pc(ip, timeout_s=1)
    if not s_ok and not p_ok:
        emit("STAGE:ALREADY_ASLEEP|0|offline")
        return 0

    t0 = time.monotonic()
    emit("STAGE:SLEEP_SENT|0|triggering")
    log_path = os.path.join(HOME, "nas-service", "logs", "sleep-debug.log")
    ssh_proc = subprocess.Popen(
        [
            "/data/data/com.termux/files/usr/bin/ssh",
            "-T", "-n",
            "-i", SLEEP_KEY,
            "-o", "IdentitiesOnly=yes",
            "-o", "BatchMode=yes",
            "-o", "StrictHostKeyChecking=accept-new",
            "-o", "ConnectTimeout=10",
            f"{user}@{ip}",
        ],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
    )

    down_streak = 0
    logged_exit = False
    while True:
        elapsed = round(time.monotonic() - t0, 1)
        if not logged_exit and ssh_proc.poll() is not None:
            logged_exit = True
            out_s, err_s = ssh_proc.communicate()
            with open(log_path, "a", encoding="utf-8") as lf:
                lf.write(f"[{int(time.time())}] rc={ssh_proc.returncode} out={out_s.strip()!r} err={err_s.strip()!r}\n")

        if elapsed > max_wait:
            if ssh_proc.poll() is None:
                ssh_proc.kill()
            emit(f"STAGE:STILL_AWAKE|{elapsed}|pc_did_not_suspend")
            return 2

        s_ok, _ = check_ssh_banner(ip, port, timeout_s=0.8)
        p_ok, _ = ping_pc(ip, timeout_s=1) if not s_ok else (True, 0)
        if not s_ok and not p_ok:
            down_streak += 1
            if down_streak >= 3:
                if ssh_proc.poll() is None:
                    ssh_proc.kill()
                emit(f"STAGE:ASLEEP|{elapsed}|confirmed_offline")
                return 0
        else:
            down_streak = 0

        time.sleep(1.0)


def main():
    cfg = load_env()
    action = sys.argv[1] if len(sys.argv) > 1 else "status"
    if action == "status":
        emit(json.dumps(get_status(cfg), ensure_ascii=False))
        return 0
    if action == "wake-wait":
        return wake_wait(cfg)
    if action == "sleep-wait":
        return sleep_wait(cfg)
    emit(f"Unsupported action: {action}")
    return 64


if __name__ == "__main__":
    sys.exit(main())
