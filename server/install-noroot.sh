#!/data/data/com.termux/files/usr/bin/bash
# my_au_nas 闲置安卓手机免 Root 一键全自动部署脚本（Termux）
# 用法：curl -fsSL https://raw.githubusercontent.com/luojiayiainioooo/my_au_nas/main/server/install-noroot.sh | bash

set -e

REPO_RAW="https://raw.githubusercontent.com/luojiayiainioooo/my_au_nas/main/server/termux"
NAS_DIR="/storage/emulated/0/NAS"
SVC_DIR="$HOME/nas-service"
BIN_DIR="$HOME/.local/bin"

echo "=================================================="
echo "  my_au_nas 免 Root 一键全自动服务端部署 (Termux)"
echo "=================================================="

# 1. 申请存储权限并创建 NAS 目录
if [ ! -d "/storage/emulated/0" ] || [ ! -w "/storage/emulated/0" ]; then
    echo "[1/7] 正在申请存储权限，请在系统弹窗中点击「允许」..."
    termux-setup-storage || true
    sleep 3
fi
mkdir -p "$NAS_DIR/Inbox/Downloads" "$NAS_DIR/Shared" "$NAS_DIR/Media" "$NAS_DIR/Backups/Photos"
touch "$NAS_DIR/.nomedia"
mkdir -p "$SVC_DIR/logs" "$SVC_DIR/openlist-data" "$BIN_DIR" "$HOME/.termux/boot"

# 2. 切换清华镜像源（如当前未切）并安装依赖
echo "[2/7] 安装依赖 (python, openssh, aria2, ffmpeg, curl)..."
if ! grep -q "mirrors.tuna.tsinghua.edu.cn" "$PREFIX/etc/apt/sources.list" 2>/dev/null; then
    printf "deb https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main stable main\n" > "$PREFIX/etc/apt/sources.list"
fi
apt update -y >/dev/null 2>&1 || true
apt install -y python openssh aria2 ffmpeg libc++ curl tar >/dev/null

# 3. 下载 OpenList (android-arm64)
echo "[3/7] 下载并初始化 OpenList 轻 NAS (:5244)..."
if [ ! -x "$BIN_DIR/openlist" ]; then
    OL_URL=$(curl -fsSL "https://api.github.com/repos/OpenListTeam/OpenList/releases/latest" \
        | python3 -c "import sys,json; d=json.load(sys.stdin); print(next(a['browser_download_url'] for a in d.get('assets',[]) if 'android-arm64.tar.gz' in a['name']))" 2>/dev/null || true)
    if [ -z "$OL_URL" ]; then
        echo "⚠️ 自动探测 OpenList 最新版本失败，请检查网络或代理后重试。"
        exit 1
    fi
    curl -fsSL "$OL_URL" -o "$SVC_DIR/openlist.tar.gz"
    tar -xzf "$SVC_DIR/openlist.tar.gz" -C "$BIN_DIR"
    chmod +x "$BIN_DIR/openlist"
    rm -f "$SVC_DIR/openlist.tar.gz"
fi

# 4. 下载服务端脚本
echo "[4/7] 拉取 my_au_nas 控制中枢脚本..."
for f in home-hub.py nas_ops.py pc-power-ctl.py nas-watchdog.sh; do
    curl -fsSL "$REPO_RAW/$f" -o "$SVC_DIR/$f"
    chmod 700 "$SVC_DIR/$f"
done

# 5. 生成随机凭据与交互配置
echo "[5/7] 生成高强度随机 Token 与网盘密码..."
HUB_TOKEN=$(python3 -c "import secrets; print(secrets.token_urlsafe(24))")
NAS_PASS=$(python3 -c "import secrets,string; a=string.ascii_letters+string.digits; print(''.join(secrets.choice(a) for _ in range(14)))")

PC_IP=""
PC_MAC=""
if [ -t 0 ]; then
    read -r -p "请输入要远程唤醒的电脑局域网 IP（留空回车跳过，可先纯当轻 NAS 用）: " PC_IP || true
    if [ -n "$PC_IP" ]; then
        read -r -p "请输入电脑网卡 MAC 地址（格式 AA:BB:CC:DD:EE:FF，留空跳过）: " PC_MAC || true
    fi
fi

cat > "$SVC_DIR/nas.env" <<EOF
HUB_API_TOKEN=$HUB_TOKEN
PC_LAN_IP=${PC_IP:-192.168.1.10}
PC_MAC=${PC_MAC}
PC_SSH_PORT=22
PC_SLEEP_USER=pc-sleep
UU_BUFFER_SEC=3
EOF
chmod 600 "$SVC_DIR/nas.env"

# 初始化 OpenList 管理员密码并挂载 /storage/emulated/0/NAS
pkill -f "openlist server" 2>/dev/null || true
sleep 1
OPENLIST_ADMIN_PASSWORD="$NAS_PASS" setsid "$BIN_DIR/openlist" server --data "$SVC_DIR/openlist-data" >> "$SVC_DIR/logs/openlist.log" 2>&1 </dev/null &
sleep 4

python3 - <<PYEOF
import json, urllib.request
base = "http://127.0.0.1:5244"
def post(path, data, tok=None):
    req = urllib.request.Request(base + path, data=json.dumps(data).encode(), headers={"Content-Type":"application/json", **({"Authorization": tok} if tok else {})})
    with urllib.request.urlopen(req, timeout=8) as r:
        return json.loads(r.read().decode())
try:
    tok = post("/api/auth/login", {"username": "admin", "password": "$NAS_PASS"})["data"]["token"]
    post("/api/admin/storage/create", {
        "mount_path": "/", "order": 0, "driver": "Local", "cache_expiration": 30,
        "addition": json.dumps({"root_folder_path": "$NAS_DIR", "thumbnail": False, "show_hidden": True})
    }, tok)
    print("OpenList 根目录挂载成功")
except Exception as e:
    print("OpenList 挂载提示:", e)
PYEOF

# 6. 配置免 Root 开机自启（Termux:Boot）与防休眠唤醒锁
echo "[6/7] 配置免 Root 保活与启动服务 (:5244 / :5245)..."
cat > "$HOME/.termux/boot/start-my-au-nas" <<'EOF'
#!/data/data/com.termux/files/usr/bin/sh
termux-wake-lock
SVC_DIR="$HOME/nas-service"
BIN_DIR="$HOME/.local/bin"
setsid "$BIN_DIR/openlist" server --data "$SVC_DIR/openlist-data" >> "$SVC_DIR/logs/openlist.log" 2>&1 </dev/null &
setsid "$PREFIX/bin/python" "$SVC_DIR/home-hub.py" >> "$SVC_DIR/logs/home-hub.log" 2>&1 </dev/null &
EOF
chmod +x "$HOME/.termux/boot/start-my-au-nas"

termux-wake-lock || true
pkill -f "home-hub.py" 2>/dev/null || true
sleep 1
setsid "$PREFIX/bin/python" "$SVC_DIR/home-hub.py" >> "$SVC_DIR/logs/home-hub.log" 2>&1 </dev/null &
sleep 2

# 7. 自动探测 IP 并输出可直接粘贴到 my_au_nas App 的配置 JSON
LAN_IP=$(ip -4 addr show wlan0 2>/dev/null | awk '/inet /{print $2}' | cut -d/ -f1 | head -n 1)
TS_IP=$(ip -4 addr show 2>/dev/null | awk '/inet 100\./{print $2}' | cut -d/ -f1 | head -n 1)

echo ""
echo "=================================================="
echo "🎉 my_au_nas 服务端免 Root 部署完成！"
echo "   - OpenList 网盘 : http://${LAN_IP:-<手机IP>}:5244 (账号 admin)"
echo "   - Home Hub 中枢 : http://${LAN_IP:-<手机IP>}:5245"
echo "   - 凭据已保存在   : ~/nas-service/nas.env"
echo ""
echo "👇 复制下面整段 JSON，打开手机 my_au_nas App -> 设置 -> 点击「粘贴导入」即可一秒连通："
echo "=================================================="
cat <<JSONEOF
{
  "terminalName": "My Home NAS",
  "pcName": "Windows 电脑",
  "lanHost": "${LAN_IP}",
  "tailscaleHost": "${TS_IP}",
  "hubPort": 5245,
  "hubToken": "${HUB_TOKEN}",
  "nasPort": 5244,
  "nasUsername": "admin",
  "nasPassword": "${NAS_PASS}",
  "autoLaunchPkg": "",
  "autoLaunchOnReady": true
}
JSONEOF
echo "=================================================="
echo "提示：建议在手机系统设置中将 Termux 电池策略设为「无限制」并锁定后台，即可 24x7 稳定运行。"
