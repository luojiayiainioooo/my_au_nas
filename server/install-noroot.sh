#!/data/data/com.termux/files/usr/bin/bash
# my_au_nas 闲置安卓手机免 Root 一键全自动部署脚本（Termux · v2.4.0 纯静态 Rust 架构）
# 用法：curl -fsSL https://raw.githubusercontent.com/luojiayiainioooo/my_au_nas/main/server/install-noroot.sh | bash

set -e

REPO_SLUG="luojiayiainioooo/my_au_nas"
REPO_RAW="https://raw.githubusercontent.com/${REPO_SLUG}/main/server/termux"
NAS_DIR="/storage/emulated/0/NAS"
SVC_DIR="$HOME/nas-service"
BIN_DIR="$HOME/.local/bin"

echo "============================================================"
echo "  my_au_nas v2.4.0 免 Root 一键服务端部署 (纯 Rust · 零常驻 Python)"
echo "============================================================"

# 1. 申请存储权限并创建 NAS 目录
if [ ! -d "/storage/emulated/0" ] || [ ! -w "/storage/emulated/0" ]; then
    echo "[1/7] 正在申请存储权限，请在系统弹窗中点击「允许」..."
    termux-setup-storage || true
    sleep 3
fi
mkdir -p "$NAS_DIR/Inbox/Downloads" "$NAS_DIR/Inbox/Videos" "$NAS_DIR/Shared" "$NAS_DIR/Media" "$NAS_DIR/Backups/Photos"
touch "$NAS_DIR/.nomedia"
mkdir -p "$SVC_DIR/logs" "$SVC_DIR/openlist-data" "$SVC_DIR/suite/bin" "$BIN_DIR" "$HOME/.termux/boot"

# 2. 切换清华镜像源（如当前未切）并安装原生组件（零常驻 Python 后端）
echo "[2/7] 安装原生工具链 (openssh, aria2, ffmpeg, mosquitto, curl, jq, openssl)..."
if ! grep -q "mirrors.tuna.tsinghua.edu.cn" "$PREFIX/etc/apt/sources.list" 2>/dev/null; then
    printf "deb https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main stable main\n" > "$PREFIX/etc/apt/sources.list"
fi
apt update -y >/dev/null 2>&1 || true
apt install -y openssh aria2 ffmpeg mosquitto curl tar jq openssl-tool >/dev/null

# 3. 下载 OpenList (android-arm64)
echo "[3/7] 下载并初始化 OpenList 轻 NAS (:5244)..."
if [ ! -x "$BIN_DIR/openlist" ]; then
    OL_URL=$(curl -fsSL "https://api.github.com/repos/OpenListTeam/OpenList/releases/latest" \
        | jq -r '.assets[] | select(.name | contains("android-arm64.tar.gz")) | .browser_download_url' | head -n 1 || true)
    if [ -z "$OL_URL" ] || [ "$OL_URL" = "null" ]; then
        echo "⚠️ 自动探测 OpenList 最新版本失败，请检查网络后重试。"
        exit 1
    fi
    curl -fsSL "$OL_URL" -o "$SVC_DIR/openlist.tar.gz"
    tar -xzf "$SVC_DIR/openlist.tar.gz" -C "$BIN_DIR"
    chmod +x "$BIN_DIR/openlist"
    rm -f "$SVC_DIR/openlist.tar.gz"
fi

# 4. 下载纯静态 aarch64 Rust 控制中枢 (grammer-hub-server) 与看门狗脚本
echo "[4/7] 下载纯静态 Rust 控制中枢 (:5245) 与守护脚本..."
HUB_URL=$(curl -fsSL "https://api.github.com/repos/${REPO_SLUG}/releases/latest" \
    | jq -r '.assets[] | select(.name | contains("hub-server-aarch64")) | .browser_download_url' | head -n 1 || true)
if [ -n "$HUB_URL" ] && [ "$HUB_URL" != "null" ]; then
    curl -fsSL "$HUB_URL" -o "$SVC_DIR/grammer-hub-server"
    chmod +x "$SVC_DIR/grammer-hub-server"
else
    echo "⚠️ 未在最新 Release 中找到预编译 Rust 二进制，请在电脑交叉编译 server/hub-rs 后放入 $SVC_DIR/grammer-hub-server。"
fi
curl -fsSL "$REPO_RAW/nas-watchdog.sh" -o "$SVC_DIR/nas-watchdog.sh"
chmod 700 "$SVC_DIR/nas-watchdog.sh"

# 5. 生成高强度随机 Token 与网盘密码
echo "[5/7] 生成高强度随机 Token 与网盘密码..."
HUB_TOKEN=$(openssl rand -base64 24 | tr -dc 'A-Za-z0-9' | head -c 28)
HUB_HMAC=$(openssl rand -base64 32 | tr -dc 'A-Za-z0-9' | head -c 36)
NAS_PASS=$(openssl rand -base64 24 | tr -dc 'A-Za-z0-9' | head -c 14)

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
HUB_HMAC_SECRET=$HUB_HMAC
PC_LAN_IP=${PC_IP:-192.168.1.10}
PC_MAC=${PC_MAC}
PC_SSH_PORT=22
PC_SLEEP_USER=pc-sleep
UU_BUFFER_SEC=3
EOF
chmod 600 "$SVC_DIR/nas.env"

# 初始化 OpenList 管理员密码（注入 Go 内存上限 GOGC=40 GOMEMLIMIT=40MiB）并挂载 /storage/emulated/0/NAS
pkill -f "openlist server" 2>/dev/null || true
sleep 1
GOGC=40 GOMEMLIMIT=40MiB OPENLIST_ADMIN_PASSWORD="$NAS_PASS" setsid "$BIN_DIR/openlist" server --data "$SVC_DIR/openlist-data" >> "$SVC_DIR/logs/openlist.log" 2>&1 </dev/null &
sleep 4

OL_TOKEN=$(curl -fsSL -X POST "http://127.0.0.1:5244/api/auth/login" \
    -H "Content-Type: application/json" \
    -d "{\"username\":\"admin\",\"password\":\"${NAS_PASS}\"}" | jq -r '.data.token // empty' || true)
if [ -n "$OL_TOKEN" ]; then
    curl -fsSL -X POST "http://127.0.0.1:5244/api/admin/storage/create" \
        -H "Content-Type: application/json" \
        -H "Authorization: ${OL_TOKEN}" \
        -d "{\"mount_path\":\"/\",\"order\":0,\"driver\":\"Local\",\"cache_expiration\":30,\"addition\":\"{\\\"root_folder_path\\\":\\\"${NAS_DIR}\\\",\\\"thumbnail\\\":false,\\\"show_hidden\\\":true}\"}" >/dev/null || true
    echo "OpenList 根目录挂载成功"
fi

# 6. 配置免 Root 开机自启（Termux:Boot）与防休眠唤醒锁
echo "[6/7] 配置免 Root 保活并拉起守护进程 (:5244 / :5245)..."
cat > "$HOME/.termux/boot/start-my-au-nas" <<'EOF'
#!/data/data/com.termux/files/usr/bin/sh
termux-wake-lock
nohup "$HOME/nas-service/nas-watchdog.sh" </dev/null >/dev/null 2>&1 &
EOF
chmod +x "$HOME/.termux/boot/start-my-au-nas"

termux-wake-lock || true
nohup "$SVC_DIR/nas-watchdog.sh" </dev/null >/dev/null 2>&1 &
sleep 2

# 7. 自动探测 IP 并输出可直接粘贴到 my_au_nas App 的配置 JSON
LAN_IP=$(ip -4 addr show wlan0 2>/dev/null | awk '/inet /{print $2}' | cut -d/ -f1 | head -n 1)
TS_IP=$(ip -4 addr show 2>/dev/null | awk '/inet 100\./{print $2}' | cut -d/ -f1 | head -n 1)

echo ""
echo "============================================================"
echo "🎉 my_au_nas v2.4.0 服务端部署完成（零常驻 Python）！"
echo "   - OpenList 网盘 : http://${LAN_IP:-<手机IP>}:5244 (账号 admin)"
echo "   - Rust 控制中枢 : http://${LAN_IP:-<手机IP>}:5245"
echo "   - 凭据保存在     : ~/nas-service/nas.env"
echo ""
echo "👇 复制下面整段 JSON，打开 my_au_nas App -> 设置 -> 点击「粘贴导入」即可秒连："
echo "============================================================"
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
echo "============================================================"
echo "提示：如需全屋 DNS 去广告（AdGuard Home :53，需 Root）或视频离线下载（yt-dlp），请参考仓库 README。"
