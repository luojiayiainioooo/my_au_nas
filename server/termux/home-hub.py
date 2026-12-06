#!/data/data/com.termux/files/usr/bin/python
"""OPPO Find N Home Hub 家庭终端实时控制面板 (:5245)"""
import json
import os
import subprocess
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import nas_ops as nas_ops_mod  # noqa: E402
import firefly_agent as firefly_mod  # noqa: E402

HOME = "/data/data/com.termux/files/home"
ENV_FILE = os.path.join(HOME, "nas-service", "nas.env")
CTL_SCRIPT = os.path.join(HOME, "nas-service", "pc-power-ctl.py")
PYTHON_BIN = "/data/data/com.termux/files/usr/bin/python"
PORT = 5245
BATTERY_POLICY_FILE = "/data/local/tmp/oppo_battery_policy.json"
BATTERY_STATE_FILE = "/data/local/tmp/oppo_battery_guard.json"
CHARGE_NODE_CANDIDATES = (
    "/sys/devices/virtual/oplus_chg/battery/mmi_charging_enable",
    "/sys/class/power_supply/battery/mmi_charging_enable",
    "/sys/class/power_supply/battery/charging_enabled",
)


def _detect_root_charge_node():
    """检测本机是否具备 Root 权限及可写充电控制节点（无 Root 返回 False, ''）"""
    try:
        cmd = (
            "for p in " + " ".join(CHARGE_NODE_CANDIDATES) + "; do "
            "if [ -w \"$p\" ] || [ -f \"$p\" ]; then echo \"$p\"; exit 0; fi; done"
        )
        out = subprocess.check_output(["su", "-c", cmd], timeout=2, stderr=subprocess.DEVNULL).decode("utf-8", errors="ignore").strip()
        if out:
            return True, out
        # 有 su 但未找到充电节点时，仍区分是否具备 root
        uid = subprocess.check_output(["su", "-c", "id -u"], timeout=2, stderr=subprocess.DEVNULL).decode("utf-8", errors="ignore").strip()
        return (uid == "0"), ""
    except Exception:
        return False, ""


def _read_battery_policy_state():
    policy = {"enabled": True, "min_cap": 45, "max_cap": 60, "max_temp_c": 41.0}
    if os.path.isfile(BATTERY_POLICY_FILE):
        try:
            with open(BATTERY_POLICY_FILE, "r", encoding="utf-8") as f:
                raw = json.load(f)
            if isinstance(raw, dict):
                policy["enabled"] = bool(raw.get("enabled", True))
                policy["min_cap"] = int(raw.get("min_cap", 45))
                policy["max_cap"] = int(raw.get("max_cap", 60))
                policy["max_temp_c"] = float(raw.get("max_temp_c", 41.0))
        except Exception:
            pass
    live = {}
    if os.path.isfile(BATTERY_STATE_FILE):
        try:
            with open(BATTERY_STATE_FILE, "r", encoding="utf-8") as f:
                live = json.load(f)
        except Exception:
            live = {}
    root_ok, node = _detect_root_charge_node()
    return {
        "ok": True,
        "root_supported": bool(root_ok and node),
        "has_root": root_ok,
        "charge_node": node,
        "policy": policy,
        "live_battery": live,
    }


def _save_battery_policy(body):
    root_ok, node = _detect_root_charge_node()
    if not (root_ok and node):
        return {"ok": False, "root_supported": False, "error": "本机未检测到可用 Root 充电控制节点"}
    cur = _read_battery_policy_state()["policy"]
    enabled = bool(body.get("enabled", cur["enabled"]))
    min_cap = max(20, min(85, int(body.get("min_cap", cur["min_cap"]))))
    max_cap = max(30, min(100, int(body.get("max_cap", cur["max_cap"]))))
    if max_cap < min_cap + 5:
        max_cap = min(100, min_cap + 5)
    max_temp_c = round(max(35.0, min(45.0, float(body.get("max_temp_c", cur["max_temp_c"])))), 1)
    new_policy = {
        "enabled": enabled,
        "min_cap": min_cap,
        "max_cap": max_cap,
        "max_temp_c": max_temp_c,
        "updated_at": int(time.time()),
    }
    payload_str = json.dumps(new_policy, ensure_ascii=False)
    # 原子写入策略文件并立即同步当前充电节点状态
    shell_cmd = (
        f"cat > {BATTERY_POLICY_FILE}.tmp <<'EOF'\n{payload_str}\nEOF\n"
        f"chmod 644 {BATTERY_POLICY_FILE}.tmp && mv {BATTERY_POLICY_FILE}.tmp {BATTERY_POLICY_FILE}\n"
    )
    if not enabled:
        shell_cmd += f"echo 1 > {node} 2>/dev/null || true\n"
    else:
        shell_cmd += (
            f"CAP=$(cat /sys/class/power_supply/battery/capacity 2>/dev/null || echo 50); "
            f"if [ \"$CAP\" -ge {max_cap} ]; then echo 0 > {node} 2>/dev/null || true; "
            f"elif [ \"$CAP\" -le {min_cap} ]; then echo 1 > {node} 2>/dev/null || true; fi\n"
        )
    subprocess.run(["su", "-c", shell_cmd], timeout=4, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    res = _read_battery_policy_state()
    res["policy"] = new_policy
    return res


def load_hub_token():
    if os.path.exists(ENV_FILE):
        try:
            with open(ENV_FILE, "r", encoding="utf-8") as f:
                for line in f:
                    line = line.strip()
                    if line.startswith("HUB_API_TOKEN="):
                        return line.split("=", 1)[1].strip().strip('"').strip("'")
        except Exception:
            pass
    return ""

HTML_PAGE = """<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no" />
<meta name="theme-color" content="#0b1020" />
<title>格拉默终端 · 控制中枢</title>
<link rel="icon" type="image/png" href="/avatar.png" />
<style>
  :root {
    --bg: #0b1020; --card: rgba(20, 28, 52, 0.78); --border: rgba(255,255,255,0.09);
    --text: #eef2ff; --muted: #94a3b8; --green: #22c55e; --amber: #f59e0b;
    --red: #ef4444; --blue: #3b82f6; --cyan: #06b6d4;
  }
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body {
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif;
    background: radial-gradient(circle at 15% 15%, #172554 0%, #0b1020 55%, #070b14 100%);
    color: var(--text); min-height: 100vh; padding: 18px; display: flex; justify-content: center;
  }
  .wrap { width: 100%; max-width: 780px; display: flex; flex-direction: column; gap: 14px; }
  .header { display: flex; justify-content: space-between; align-items: center; padding: 4px 2px; gap: 12px; }
  .brand { display: flex; align-items: center; gap: 12px; }
  .avatar { width: 44px; height: 44px; border-radius: 50%; object-fit: cover; border: 2px solid rgba(16, 185, 129, 0.7); box-shadow: 0 0 16px rgba(16, 185, 129, 0.35); }
  .title { font-size: 20px; font-weight: 700; letter-spacing: .3px; }
  .sub { font-size: 12px; color: var(--muted); margin-top: 2px; }
  .pill { font-size: 12px; padding: 5px 10px; border-radius: 999px; background: rgba(255,255,255,0.07); color: var(--muted); }
  .card {
    background: var(--card); border: 1px solid var(--border); border-radius: 18px;
    padding: 18px; backdrop-filter: blur(16px); box-shadow: 0 12px 30px rgba(0,0,0,0.32);
  }
  .pc-head { display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap; }
  .status-badge { display: flex; align-items: center; gap: 10px; font-size: 18px; font-weight: 700; }
  .dot { width: 13px; height: 13px; border-radius: 50%; background: var(--muted); box-shadow: 0 0 12px currentColor; }
  .dot.ONLINE { background: var(--green); color: var(--green); }
  .dot.BOOTING { background: var(--amber); color: var(--amber); animation: pulse 1s infinite; }
  .dot.OFFLINE { background: #64748b; color: transparent; box-shadow: none; }
  @keyframes pulse { 0%,100% { opacity: 1; transform: scale(1); } 50% { opacity: .45; transform: scale(1.25); } }
  .btns { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; margin-top: 16px; }
  button, a.btn {
    border: none; border-radius: 13px; padding: 13px 16px; font-size: 15px; font-weight: 600;
    cursor: pointer; text-align: center; text-decoration: none; color: #fff; transition: transform .12s, opacity .15s;
    display: inline-flex; align-items: center; justify-content: center; gap: 7px;
  }
  button:active, a.btn:active { transform: scale(0.98); }
  button:disabled { opacity: 0.45; cursor: not-allowed; }
  .btn-wake { background: linear-gradient(135deg, #2563eb, #06b6d4); }
  .btn-sleep { background: linear-gradient(135deg, #475569, #334155); }
  .btn-nas { background: linear-gradient(135deg, #059669, #10b981); width: 100%; margin-top: 12px; }
  .progress-box {
    margin-top: 14px; background: rgba(0,0,0,0.28); border: 1px solid var(--border);
    border-radius: 12px; padding: 12px 14px; display: none;
  }
  .progress-box.show { display: block; }
  .prog-text { font-size: 14px; line-height: 1.5; }
  .bar-bg { height: 7px; background: rgba(255,255,255,0.08); border-radius: 99px; overflow: hidden; margin-top: 9px; }
  .bar-fill { height: 100%; width: 0%; background: linear-gradient(90deg, #3b82f6, #22c55e); transition: width .35s ease; }
  .grid2 { display: grid; grid-template-columns: repeat(auto-fit, minmax(260px, 1fr)); gap: 14px; }
  .metric-title { font-size: 13px; color: var(--muted); margin-bottom: 8px; display: flex; justify-content: space-between; }
  .metric-val { font-size: 26px; font-weight: 700; }
  .metric-sub { font-size: 13px; color: var(--muted); margin-top: 6px; }
  .svc-row { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 10px; }
  .svc { font-size: 12px; padding: 5px 10px; border-radius: 8px; background: rgba(255,255,255,0.06); }
  .svc.ok { color: #86efac; border: 1px solid rgba(34,197,94,0.3); }
  .svc.bad { color: #fca5a5; border: 1px solid rgba(239,68,68,0.3); }
</style>
</head>
<body>
<div class="wrap">
  <div class="header">
    <div class="brand">
      <img class="avatar" src="/avatar.png" alt="格拉默终端" onerror="this.style.display='none'" />
      <div>
        <div class="title">格拉默终端</div>
        <div class="sub">轻 NAS + 电脑远程电源闭环中枢</div>
      </div>
    </div>
    <div class="pill" id="refreshTime">连接中...</div>
  </div>

  <div class="card">
    <div class="pc-head">
      <div class="status-badge">
        <span class="dot OFFLINE" id="pcDot"></span>
        <span id="pcStateText">正在探测 Windows 电脑...</span>
      </div>
      <div class="pill" id="pcMeta">--</div>
    </div>
    <div class="btns">
      <button class="btn-wake" id="btnWake" onclick="runAction('wake-wait')">⚡ 唤醒电脑并监测</button>
      <button class="btn-sleep" id="btnSleep" onclick="confirmSleep()">💤 休眠并确认下线</button>
    </div>
    <div class="progress-box" id="progBox">
      <div class="prog-text" id="progText">准备中...</div>
      <div class="bar-bg"><div class="bar-fill" id="progBar"></div></div>
    </div>
  </div>

  <div class="grid2">
    <div class="card">
      <div class="metric-title"><span>🔋 折叠屏智能停充保护</span><span id="batGuardTag">--</span></div>
      <div class="metric-val" id="batCap">--%</div>
      <div class="metric-sub" id="batDetail">温度 --°C · 状态 --</div>
    </div>
    <div class="card">
      <div class="metric-title"><span>💾 轻 NAS 存储空间</span><span id="nasPct">--%</span></div>
      <div class="metric-val" id="nasFree">-- GB 可用</div>
      <div class="bar-bg"><div class="bar-fill" id="nasBar" style="background:linear-gradient(90deg,#10b981,#06b6d4)"></div></div>
      <div class="metric-sub" id="nasDetail">路径 /storage/emulated/0/NAS</div>
    </div>
  </div>

  <div class="card">
    <div class="metric-title"><span>🧩 终端服务健康状态</span><span>端口隔离 · 零公网暴露</span></div>
    <div class="svc-row" id="svcRow"></div>
    <a class="btn btn-nas" id="openlistLink" href="#" target="_blank">📁 打开格拉默终端 · 轻 NAS 网盘 (:5244)</a>
  </div>
</div>

<script>
const openlistUrl = `${location.protocol}//${location.hostname}:5244/`;
document.getElementById('openlistLink').href = openlistUrl;

let busy = false;
async function pollStatus() {
  try {
    const r = await fetch('/api/status', { cache: 'no-store' });
    const d = await r.json();
    const dot = document.getElementById('pcDot');
    dot.className = 'dot ' + d.pc_state;
    const mapText = {
      ONLINE: 'Windows 电脑已就绪（可直连 UU 远程）',
      BOOTING: '主板已通电，正在启动 Windows...',
      OFFLINE: 'Windows 电脑处于睡眠 / 关机状态'
    };
    document.getElementById('pcStateText').textContent = mapText[d.pc_state] || d.pc_state;
    document.getElementById('pcMeta').textContent = d.ping_ok ? `${d.pc_ip} · ${d.ping_ms} ms` : `${d.pc_ip} · 离线`;

    const b = d.battery || {};
    document.getElementById('batCap').textContent = b.capacity != null ? `${b.capacity}%` : '--%';
    const guardMap = {
      paused_limit: `🛡️ 已停充保护 (${b.min_cap || 45}-${b.max_cap || 60}%)`,
      paused_overheat: '🔥 高温暂停充电保护',
      charging: `⚡ 补电中 (${b.min_cap || 45}-${b.max_cap || 60}%)`
    };
    document.getElementById('batGuardTag').textContent = guardMap[b.guard_action] || '监测中';
    document.getElementById('batDetail').textContent = `温度 ${b.temp_c ?? '--'}°C · ${b.status || '--'} · 电流 ${b.current_now ?? 0}`;

    const s = d.storage || {};
    document.getElementById('nasFree').textContent = `${s.free_gb ?? '--'} GB 可用`;
    document.getElementById('nasPct').textContent = `${s.used_gb ?? 0} / ${s.total_gb ?? 0} GB (${s.percent ?? 0}%)`;
    document.getElementById('nasBar').style.width = `${Math.min(100, s.percent || 0)}%`;

    const svcs = d.services || {};
    const names = [
      ['wol_sshd_8022', 'WoL 唤醒 :8022'],
      ['sftp_sshd_8023', 'SFTP 盘符 :8023'],
      ['openlist_5244', 'OpenList :5244'],
      ['home_hub_5245', 'Home Hub :5245']
    ];
    document.getElementById('svcRow').innerHTML = names.map(([k, label]) =>
      `<span class="svc ${svcs[k] ? 'ok' : 'bad'}">${svcs[k] ? '●' : '○'} ${label}</span>`
    ).join('');

    const now = new Date();
    document.getElementById('refreshTime').textContent = '更新于 ' + now.toTimeString().slice(0, 8);
  } catch (e) {
    document.getElementById('refreshTime').textContent = '连接波动，重试中...';
  }
}

function confirmSleep() {
  if (confirm('确认让家中 Windows 电脑进入睡眠状态？')) runAction('sleep-wait');
}

function runAction(act) {
  if (busy) return;
  busy = true;
  document.getElementById('btnWake').disabled = true;
  document.getElementById('btnSleep').disabled = true;
  const box = document.getElementById('progBox');
  const txt = document.getElementById('progText');
  const bar = document.getElementById('progBar');
  box.classList.add('show');
  bar.style.width = '15%';
  txt.textContent = act === 'wake-wait' ? '⚡ 正在发送 WoL 魔术包...' : '💤 正在发送休眠指令...';

  const es = new EventSource(`/api/stream?action=${encodeURIComponent(act)}`);
  es.onmessage = (ev) => {
    const line = ev.data || '';
    if (line === 'DONE') {
      es.close(); busy = false;
      document.getElementById('btnWake').disabled = false;
      document.getElementById('btnSleep').disabled = false;
      pollStatus();
      return;
    }
    const parts = line.split('|');
    const stage = parts[0];
    const sec = parts[1] || '0';
    if (stage === 'STAGE:ALREADY_ONLINE') { bar.style.width = '100%'; txt.textContent = '✅ 电脑本来就已在线就绪，可直接打开 UU 远程！'; }
    else if (stage === 'STAGE:WOL_SENT') { bar.style.width = '30%'; txt.textContent = '⚡ [1/3] 已连发 3 次唤醒包，等待电脑主板通电...'; }
    else if (stage === 'STAGE:WOL_RETRY') { bar.style.width = '45%'; txt.textContent = `🔁 [${sec}s] 尚未收到 Ping，已自动补发 WoL 包...`; }
    else if (stage === 'STAGE:PING_UP') { bar.style.width = '65%'; txt.textContent = `🔄 [2/3] 电脑主板已通电 (${sec}s)，正在启动 Windows 服务...`; }
    else if (stage === 'STAGE:SSH_READY') { bar.style.width = '88%'; txt.textContent = `🚀 [3/3] Windows 服务已就绪 (${sec}s)，等待 UU 远程上线...`; }
    else if (stage === 'STAGE:UU_READY') { bar.style.width = '100%'; txt.textContent = `✅ 电脑已完全就绪！(总耗时 ${sec}s)，现在打开 UU 远程即可秒连！`; }
    else if (stage === 'STAGE:TIMEOUT') { bar.style.width = '100%'; txt.textContent = `❌ 唤醒超时 (${sec}s 未响应)，请检查家中供电或 BIOS 网卡设置。`; }
    else if (stage === 'STAGE:ALREADY_ASLEEP') { bar.style.width = '100%'; txt.textContent = '💤 电脑当前已经处于睡眠/离线状态。'; }
    else if (stage === 'STAGE:SLEEP_SENT') { bar.style.width = '45%'; txt.textContent = '🌙 已下发睡眠命令，正在确认电脑网卡断网...'; }
    else if (stage === 'STAGE:ASLEEP') { bar.style.width = '100%'; txt.textContent = `💤 已确认电脑成功进入睡眠！(耗时 ${sec}s)`; }
    else if (stage === 'STAGE:STILL_AWAKE') { bar.style.width = '100%'; txt.textContent = `⚠️ ${sec}s 后电脑仍在线，可能有程序阻止休眠。`; }
  };
  es.onerror = () => {
    es.close(); busy = false;
    document.getElementById('btnWake').disabled = false;
    document.getElementById('btnSleep').disabled = false;
    pollStatus();
  };
}

pollStatus();
setInterval(pollStatus, 3500);
</script>
</body>
</html>
"""


class HubHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def end_headers(self):
        self.send_header("Connection", "close")
        super().end_headers()

    def log_message(self, fmt, *args):
        return

    def _send_json(self, data, code=200):
        body = json.dumps(data, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _check_auth(self, parsed):
        expected = load_hub_token()
        if not expected:
            return True
        hdr = self.headers.get("X-Hub-Token", "").strip()
        if hdr == expected:
            return True
        auth = self.headers.get("Authorization", "").strip()
        if auth == f"Bearer {expected}":
            return True
        for kv in parsed.query.split("&"):
            if kv.startswith("token=") and kv.split("=", 1)[1] == expected:
                return True
        cookie = self.headers.get("Cookie", "")
        for part in cookie.split(";"):
            part = part.strip()
            if part.startswith("hub_token=") and part.split("=", 1)[1] == expected:
                return True
        return False

    def do_GET(self):
        parsed = urlparse(self.path)
        if parsed.path == "/api/ping":
            self._send_json({"ok": True, "service": "grammer-hub"})
            return

        if parsed.path in ("/", "/index.html"):
            body = HTML_PAGE.encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return

        if parsed.path == "/avatar.png":
            av = os.path.join(HOME, "nas-service", "firefly-avatar.png")
            if os.path.exists(av):
                with open(av, "rb") as f:
                    data = f.read()
                self.send_response(200)
                self.send_header("Content-Type", "image/png")
                self.send_header("Cache-Control", "public, max-age=86400")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)
                return
            self.send_response(404)
            self.end_headers()
            return

        if parsed.path == "/api/status":
            if not self._check_auth(parsed):
                self._send_json({"error": "unauthorized"}, code=401)
                return
            try:
                out = subprocess.check_output([PYTHON_BIN, CTL_SCRIPT, "status"], text=True, timeout=8)
                self._send_json(json.loads(out))
            except Exception as e:
                self._send_json({"error": str(e)}, code=500)
            return

        if parsed.path == "/api/stream":
            if not self._check_auth(parsed):
                self._send_json({"error": "unauthorized"}, code=401)
                return
            act = ""
            for kv in parsed.query.split("&"):
                if kv.startswith("action="):
                    act = kv.split("=", 1)[1]
            if act not in ("wake-wait", "sleep-wait"):
                self._send_json({"error": "invalid action"}, code=400)
                return

            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream; charset=utf-8")
            self.send_header("Cache-Control", "no-cache")
            self.send_header("Connection", "close")
            self.send_header("X-Accel-Buffering", "no")
            self.end_headers()
            self.close_connection = True

            proc = subprocess.Popen(
                [PYTHON_BIN, "-u", CTL_SCRIPT, act],
                stdout=subprocess.PIPE,
                stderr=subprocess.STDOUT,
                text=True,
                bufsize=1,
            )
            try:
                for line in proc.stdout:
                    msg = f"data: {line.strip()}\n\n".encode("utf-8")
                    self.wfile.write(msg)
                    self.wfile.flush()
                proc.wait(timeout=75)
            except Exception:
                proc.kill()
            finally:
                try:
                    self.wfile.write(b"data: DONE\n\n")
                    self.wfile.flush()
                except Exception:
                    pass
            return

        if parsed.path == "/api/nas/offline/list":
            if not self._check_auth(parsed):
                self._send_json({"error": "unauthorized"}, code=401)
                return
            self._send_json(nas_ops_mod.OFFLINE_MGR.list_tasks())
            return

        if parsed.path == "/api/nas/search":
            if not self._check_auth(parsed):
                self._send_json({"error": "unauthorized"}, code=401)
                return
            qs = parse_qs(parsed.query)
            q = (qs.get("q") or [""])[0]
            base_dir = (qs.get("dir") or ["/"])[0]
            try:
                items = nas_ops_mod.search_files(q, base_dir)
                self._send_json({"ok": True, "items": items})
            except Exception as e:
                self._send_json({"error": str(e)}, code=400)
            return

        if parsed.path == "/api/nas/stats":
            if not self._check_auth(parsed):
                self._send_json({"error": "unauthorized"}, code=401)
                return
            qs = parse_qs(parsed.query)
            rel_path = (qs.get("path") or ["/"])[0]
            try:
                res = nas_ops_mod.get_path_stats(rel_path)
                self._send_json(res)
            except Exception as e:
                self._send_json({"error": str(e)}, code=400)
            return

        if parsed.path == "/api/nas/thumb":
            if not self._check_auth(parsed):
                self.send_response(401)
                self.end_headers()
                return
            qs = parse_qs(parsed.query)
            rel_path = (qs.get("path") or [""])[0]
            try:
                data, ctype = nas_ops_mod.get_or_create_thumb(rel_path)
                self.send_response(200)
                self.send_header("Content-Type", ctype)
                self.send_header("Cache-Control", "public, max-age=86400")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)
            except Exception:
                self.send_response(404)
                self.end_headers()
            return

        if parsed.path == "/api/hub/battery_policy":
            if not self._check_auth(parsed):
                self._send_json({"error": "unauthorized"}, code=401)
                return
            self._send_json(_read_battery_policy_state())
            return

        if parsed.path == "/api/ai/status":
            if not self._check_auth(parsed):
                self._send_json({"error": "unauthorized"}, code=401)
                return
            self._send_json(firefly_mod.AGENT.get_status())
            return

        if parsed.path == "/api/ai/models":
            if not self._check_auth(parsed):
                self._send_json({"error": "unauthorized"}, code=401)
                return
            try:
                self._send_json(firefly_mod.AGENT.fetch_relay_models())
            except Exception as e:
                self._send_json({"ok": False, "error": str(e)}, code=502)
            return

        if parsed.path == "/api/ai/history":
            if not self._check_auth(parsed):
                self._send_json({"error": "unauthorized"}, code=401)
                return
            qs = parse_qs(parsed.query)
            limit = int((qs.get("limit") or ["40"])[0] or "40")
            self._send_json({"ok": True, "items": firefly_mod.AGENT.list_history(limit=limit)})
            return

        if parsed.path == "/api/ai/memories":
            if not self._check_auth(parsed):
                self._send_json({"error": "unauthorized"}, code=401)
                return
            self._send_json({"ok": True, "items": firefly_mod.AGENT.list_memories(limit=50)})
            return

        if parsed.path == "/api/ai/tts_stream":
            if not self._check_auth(parsed):
                self.send_response(401)
                self.end_headers()
                return
            qs = parse_qs(parsed.query)
            msg_id = int((qs.get("id") or ["0"])[0] or "0")
            text = (qs.get("text") or [""])[0]
            if not text and msg_id > 0:
                text = firefly_mod.AGENT.get_message_text(msg_id)
            if not text:
                self.send_response(400)
                self.end_headers()
                return
            self.send_response(200)
            self.send_header("Content-Type", "audio/pcm")
            self.send_header("X-Sample-Rate", "32000")
            self.send_header("X-Channels", "1")
            self.send_header("X-Bits", "16")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Transfer-Encoding", "chunked")
            self.end_headers()
            try:
                for chunk in firefly_mod.AGENT.stream_tts_pcm_via_pc(text, msg_id=msg_id):
                    if not chunk:
                        continue
                    self.wfile.write(f"{len(chunk):x}\r\n".encode("ascii"))
                    self.wfile.write(chunk)
                    self.wfile.write(b"\r\n")
                    self.wfile.flush()
                self.wfile.write(b"0\r\n\r\n")
                self.wfile.flush()
            except (BrokenPipeError, ConnectionResetError):
                pass
            return

        if parsed.path.startswith("/api/ai/audio/"):
            if not self._check_auth(parsed):
                self.send_response(401)
                self.end_headers()
                return
            rel_audio = parsed.path[len("/api/ai/audio/"):]
            full_path = firefly_mod.AGENT.get_audio_path(rel_audio)
            if not full_path:
                self.send_response(404)
                self.end_headers()
                return
            ctype = "audio/wav" if full_path.endswith(".wav") else "audio/mpeg"
            with open(full_path, "rb") as af:
                adata = af.read()
            self.send_response(200)
            self.send_header("Content-Type", ctype)
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(adata)))
            self.end_headers()
            self.wfile.write(adata)
            return

        self.send_response(404)
        self.end_headers()

    def _read_json_body(self):
        length = int(self.headers.get("Content-Length", "0") or "0")
        raw = self.rfile.read(length) if length > 0 else b"{}"
        return json.loads(raw.decode("utf-8") or "{}")

    def do_POST(self):
        parsed = urlparse(self.path)
        if not self._check_auth(parsed):
            self._send_json({"error": "unauthorized"}, code=401)
            return
        try:
            body = self._read_json_body()
            if parsed.path == "/api/nas/offline/add":
                task = nas_ops_mod.OFFLINE_MGR.add_task(
                    body.get("url", ""),
                    body.get("target_dir", "/Inbox/Downloads"),
                    body.get("name", ""),
                )
                self._send_json({"ok": True, "task": task})
                return
            if parsed.path == "/api/nas/offline/cancel":
                res = nas_ops_mod.OFFLINE_MGR.cancel_task(body.get("id", ""))
                self._send_json(res)
                return
            if parsed.path == "/api/nas/archive/extract":
                res = nas_ops_mod.extract_archive(body.get("path", ""), body.get("target_dir", ""))
                self._send_json(res)
                return
            if parsed.path == "/api/nas/archive/compress":
                res = nas_ops_mod.compress_items(
                    body.get("dir", "/"),
                    body.get("names", []),
                    body.get("output_name", ""),
                )
                self._send_json(res)
                return
            if parsed.path == "/api/hub/battery_policy":
                res = _save_battery_policy(body)
                self._send_json(res, code=200 if res.get("ok") else 400)
                return
            if parsed.path == "/api/ai/chat":
                res = firefly_mod.AGENT.chat(
                    text=body.get("text", ""),
                    audio_b64=body.get("audio_b64", ""),
                    source=body.get("source", "k80u"),
                    want_audio=bool(body.get("want_audio", True)),
                    async_audio=bool(body.get("async_audio", False)),
                )
                self._send_json(res, code=200 if res.get("ok") else 400)
                return
            if parsed.path == "/api/ai/tts_msg":
                res = firefly_mod.AGENT.synthesize_for_message(int(body.get("id", 0) or 0))
                self._send_json(res, code=200 if res.get("ok") else 400)
                return
            if parsed.path == "/api/ai/bench":
                res = firefly_mod.AGENT.benchmark_models(body.get("models"))
                self._send_json(res, code=200 if res.get("ok") else 400)
                return
            if parsed.path == "/api/ai/asr":
                txt, eng, spk_ok, spk_score = firefly_mod.AGENT._transcribe_via_pc(
                    body.get("audio_b64", ""),
                    verify_owner=bool(body.get("verify_owner", True)),
                )
                self._send_json({
                    "ok": bool(txt) and spk_ok,
                    "text": txt if spk_ok else "",
                    "engine": eng,
                    "speaker_ok": spk_ok,
                    "speaker_score": round(spk_score, 3),
                })
                return
            if parsed.path == "/api/ai/memories/delete":
                self._send_json(firefly_mod.AGENT.delete_memory(int(body.get("id", 0) or 0)))
                return
            if parsed.path == "/api/ai/wake/check":
                res = firefly_mod.AGENT.proxy_wake_pc("/api/wake/check", {"audio_b64": body.get("audio_b64", "")})
                self._send_json(res)
                return
            if parsed.path == "/api/ai/wake/enroll":
                res = firefly_mod.AGENT.proxy_local_speaker("/speaker/enroll", {"audio_b64": body.get("audio_b64", "")})
                self._send_json(res)
                return
            if parsed.path == "/api/ai/wake/clear":
                res = firefly_mod.AGENT.proxy_local_speaker("/speaker/clear", {})
                self._send_json(res)
                return
            if parsed.path == "/api/ai/warmup_pc":
                res = firefly_mod.AGENT.warmup_pc_voice()
                self._send_json(res)
                return
            if parsed.path == "/api/ai/ui/wake_jump":
                self._send_json(firefly_mod.AGENT.wake_jump_ui())
                return
            if parsed.path == "/api/ai/ui/return_prev":
                self._send_json(firefly_mod.AGENT.return_prev_ui())
                return
            if parsed.path == "/api/ai/config":
                cfg = firefly_mod.AGENT.save_config(body)
                self._send_json({"ok": True, "config": cfg})
                return
            if parsed.path == "/api/ai/clear":
                self._send_json(firefly_mod.AGENT.clear_history())
                return
            self.send_response(404)
            self.end_headers()
        except Exception as e:
            self._send_json({"error": str(e)}, code=400)


if __name__ == "__main__":
    srv = ThreadingHTTPServer(("0.0.0.0", PORT), HubHandler)
    print(f"Home Hub listening on 0.0.0.0:{PORT}", flush=True)
    srv.serve_forever()
