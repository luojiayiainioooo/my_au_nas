#!/data/data/com.termux/files/usr/bin/bash
# ==============================================================================
# my_au_nas 全品牌主流安卓通用一键自动配置脚本 (Termux · Root / 免 Root 自适应)
# 适配系统：
#   - 小米 / 红米 (MIUI / HyperOS)
#   - OPPO / 一加 / 真我 (ColorOS / OxygenOS)
#   - vivo / iQOO (OriginOS / FuntouchOS)
#   - 华为 / 荣耀 (HarmonyOS / EMUI / MagicOS)
#   - 三星 (One UI)
#   - 原生 Android / Pixel / 摩托罗拉 / 联想等 (Android 9 ~ 17)
# 特性：
#   - 中国大陆零科学上网多镜像高速下载 (清华 TUNA + 4 路 GitHub 镜像自动故障转移)
#   - 自动识别 CPU 架构 (arm64 / armv7)、自动识别 Root 与免 Root
#   - 自动配置 OpenList (:5244，低内存限流) + 纯静态 Rust 中枢 (:5245) + SFTP (:8023)
#   - 自动识别 Android 12+ 幽灵进程限制并按手机品牌输出精确保活指南
#   - 支持无人值守环境变量: AUTO_YES=1 PC_LAN_IP=... PC_MAC=... NAS_DIR=...
#
# 一键运行 (中国大陆推荐镜像)：
#   curl -fsSL https://gh-proxy.com/https://raw.githubusercontent.com/luojiayiainioooo/my_au_nas/main/server/auto-setup-android.sh | bash
# ==============================================================================

set -euo pipefail

REPO_SLUG="luojiayiainioooo/my_au_nas"
RAW_BASE="https://raw.githubusercontent.com/${REPO_SLUG}/main"
NAS_DIR="${NAS_DIR:-/storage/emulated/0/NAS}"
SVC_DIR="${SVC_DIR:-$HOME/nas-service}"
BIN_DIR="${BIN_DIR:-$HOME/.local/bin}"
AUTO_YES="${AUTO_YES:-0}"

# 颜色输出（兼容不支持 ANSI 的终端）
if [ -t 1 ]; then
    C_CYAN='\033[1;36m'; C_GREEN='\033[1;32m'; C_YELLOW='\033[1;33m'; C_RED='\033[1;31m'; C_RESET='\033[0m'
else
    C_CYAN=''; C_GREEN=''; C_YELLOW=''; C_RED=''; C_RESET=''
fi

log_info() { printf "${C_CYAN}[INFO]${C_RESET} %s\n" "$*"; }
log_ok()   { printf "${C_GREEN}[ OK ]${C_RESET} %s\n" "$*"; }
log_warn() { printf "${C_YELLOW}[WARN]${C_RESET} %s\n" "$*"; }
log_err()  { printf "${C_RED}[ERR ]${C_RESET} %s\n" "$*"; }

# ------------------------------------------------------------------------------
# 0. 环境校验与多镜像高速下载器 (国内网络免代理)
# ------------------------------------------------------------------------------
if [ -z "${PREFIX:-}" ] || [ ! -d "/data/data/com.termux" ]; then
    log_err "请在 Android 手机的 Termux (推荐 F-Droid 版) 中运行本脚本！"
    exit 1
fi

CN_PROXIES=(
    "https://gh-proxy.com/"
    "https://ghproxy.net/"
    "https://github.akams.cn/"
    "https://ghproxy.homeboyc.cn/"
    ""
)

cn_dl() {
    local raw_url="$1"
    local dst="$2"
    local p full_url
    for p in "${CN_PROXIES[@]}"; do
        full_url="${p}${raw_url}"
        if curl -fL --connect-timeout 8 --max-time 180 --retry 1 -o "$dst" "$full_url" 2>/dev/null; then
            if [ -s "$dst" ]; then
                return 0
            fi
        fi
        rm -f "$dst" 2>/dev/null || true
    done
    return 1
}

cn_fetch_text() {
    local raw_url="$1"
    local p full_url out
    for p in "${CN_PROXIES[@]}"; do
        full_url="${p}${raw_url}"
        out=$(curl -fsSL --connect-timeout 8 --max-time 25 "$full_url" 2>/dev/null || true)
        if [ -n "$out" ]; then
            printf '%s' "$out"
            return 0
        fi
    done
    return 1
}

# ------------------------------------------------------------------------------
# 1. 自动识别手机品牌 / ROM / Android 版本 / CPU 架构 / Root 状态
# ------------------------------------------------------------------------------
BRAND=$(getprop ro.product.brand 2>/dev/null | tr '[:upper:]' '[:lower:]' || echo "android")
MANUFACTURER=$(getprop ro.product.manufacturer 2>/dev/null | tr '[:upper:]' '[:lower:]' || echo "$BRAND")
MODEL=$(getprop ro.product.model 2>/dev/null || echo "Unknown")
ANDROID_VER=$(getprop ro.build.version.release 2>/dev/null || echo "12")
SDK_INT=$(getprop ro.build.version.sdk 2>/dev/null || echo "31")
ARCH_RAW=$(uname -m 2>/dev/null || echo "aarch64")

case "$ARCH_RAW" in
    aarch64|arm64*)
        OL_ARCH="android-arm64"
        HUB_ARCH="aarch64"
        ;;
    armv7*|armv8l|arm*)
        OL_ARCH="android-arm-7"
        HUB_ARCH="armv7"
        ;;
    x86_64)
        OL_ARCH="linux-amd64"
        HUB_ARCH="x86_64"
        ;;
    *)
        log_err "暂不支持的 CPU 架构: $ARCH_RAW"
        exit 1
        ;;
esac

ROM_FAMILY="AOSP"
if [ -n "$(getprop ro.miui.ui.version.name 2>/dev/null || true)" ] || echo "$BRAND $MANUFACTURER" | grep -Eq "xiaomi|redmi|poco"; then
    ROM_FAMILY="XIAOMI"
elif [ -n "$(getprop ro.build.version.oplusrom 2>/dev/null || true)" ] || echo "$BRAND $MANUFACTURER" | grep -Eq "oppo|oneplus|realme"; then
    ROM_FAMILY="OPLUS"
elif [ -n "$(getprop ro.vivo.os.version 2>/dev/null || true)" ] || echo "$BRAND $MANUFACTURER" | grep -Eq "vivo|iqoo"; then
    ROM_FAMILY="VIVO"
elif [ -n "$(getprop ro.build.version.magic 2>/dev/null || true)" ] || echo "$BRAND $MANUFACTURER" | grep -Eq "honor"; then
    ROM_FAMILY="HONOR"
elif [ -n "$(getprop ro.build.version.emui 2>/dev/null || true)" ] || echo "$BRAND $MANUFACTURER" | grep -Eq "huawei"; then
    ROM_FAMILY="HUAWEI"
elif echo "$BRAND $MANUFACTURER" | grep -Eq "samsung"; then
    ROM_FAMILY="SAMSUNG"
fi

HAS_ROOT=0
if command -v su >/dev/null 2>&1 && su -c "id -u" 2>/dev/null | grep -qx "0"; then
    HAS_ROOT=1
fi

echo "============================================================"
echo "  my_au_nas 全品牌主流安卓一键自动配置服务端"
echo "------------------------------------------------------------"
echo "  设备型号 : ${BRAND} ${MODEL} (ROM: ${ROM_FAMILY})"
echo "  系统版本 : Android ${ANDROID_VER} (API ${SDK_INT}) | 架构: ${ARCH_RAW}"
echo "  权限模式 : $([ "$HAS_ROOT" -eq 1 ] && echo 'Root 增强模式（支持停充保护与底层保活）' || echo '免 Root 标准模式')"
echo "============================================================"

# ------------------------------------------------------------------------------
# 2. 存储权限申请与目录初始化
# ------------------------------------------------------------------------------
log_info "[1/8] 检查并初始化 NAS 存储目录 (${NAS_DIR})..."
if [ ! -d "/storage/emulated/0" ] || [ ! -w "/storage/emulated/0" ]; then
    log_warn "正在申请存储权限，请在手机弹窗中点击「允许」..."
    termux-setup-storage || true
    sleep 4
fi
if [ ! -w "/storage/emulated/0" ]; then
    log_warn "仍无法写入 /storage/emulated/0，自动降级使用 Termux 私有目录: $HOME/NAS"
    NAS_DIR="$HOME/NAS"
fi

mkdir -p "$NAS_DIR/Inbox/Downloads" "$NAS_DIR/Inbox/Videos" "$NAS_DIR/Shared" "$NAS_DIR/Media" "$NAS_DIR/Backups/Photos"
touch "$NAS_DIR/.nomedia"
mkdir -p "$SVC_DIR/logs" "$SVC_DIR/openlist-data" "$SVC_DIR/suite/bin" "$BIN_DIR" "$HOME/.termux/boot"
log_ok "目录准备完成: $NAS_DIR"

# ------------------------------------------------------------------------------
# 3. 切换国内高速 APT 镜像并安装必备原生工具链
# ------------------------------------------------------------------------------
log_info "[2/8] 配置清华 TUNA 高速软件源并安装原生依赖..."
if ! grep -q "mirrors.tuna.tsinghua.edu.cn" "$PREFIX/etc/apt/sources.list" 2>/dev/null; then
    printf "deb https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main stable main\n" > "$PREFIX/etc/apt/sources.list"
fi
export DEBIAN_FRONTEND=noninteractive
apt-get update -y >/dev/null 2>&1 || true
apt-get install -y -o Dpkg::Options::="--force-confold" \
    openssh aria2 ffmpeg mosquitto curl tar jq openssl-tool termux-api >/dev/null 2>&1 || \
    apt-get install -y -o Dpkg::Options::="--force-confold" openssh curl tar jq openssl-tool >/dev/null
log_ok "基础依赖安装完成"

# ------------------------------------------------------------------------------
# 4. 下载并安装 OpenList (:5244)
# ------------------------------------------------------------------------------
log_info "[3/8] 安装 OpenList 轻 NAS (${OL_ARCH})..."
if [ ! -x "$BIN_DIR/openlist" ]; then
    OL_API=$(curl -fsSL --connect-timeout 8 --max-time 20 "https://api.github.com/repos/OpenListTeam/OpenList/releases/latest" 2>/dev/null || true)
    OL_URL=$(printf '%s' "$OL_API" | jq -r ".assets[] | select(.name | contains(\"${OL_ARCH}.tar.gz\")) | .browser_download_url" 2>/dev/null | head -n 1 || true)
    if [ -z "$OL_URL" ] || [ "$OL_URL" = "null" ]; then
        log_warn "GitHub API 访问受限，自动使用已知稳定版本镜像回退..."
        OL_URL="https://github.com/OpenListTeam/OpenList/releases/download/v4.1.0/openlist-${OL_ARCH}.tar.gz"
    fi
    if ! cn_dl "$OL_URL" "$SVC_DIR/openlist.tar.gz"; then
        log_err "OpenList 下载失败，请检查网络连接后重试。"
        exit 1
    fi
    tar -xzf "$SVC_DIR/openlist.tar.gz" -C "$BIN_DIR"
    chmod +x "$BIN_DIR/openlist"
    rm -f "$SVC_DIR/openlist.tar.gz"
fi
log_ok "OpenList 已就绪: $($BIN_DIR/openlist version 2>/dev/null | head -n 1 || echo 'OK')"

# ------------------------------------------------------------------------------
# 5. 下载纯静态 Rust 控制中枢 (grammer-hub-server) 与守护脚本
# ------------------------------------------------------------------------------
log_info "[4/8] 安装 Rust 控制中枢 (:5245) 与守护脚本..."
if [ "$HUB_ARCH" = "aarch64" ]; then
    HUB_API=$(curl -fsSL --connect-timeout 8 --max-time 20 "https://api.github.com/repos/${REPO_SLUG}/releases/latest" 2>/dev/null || true)
    HUB_URL=$(printf '%s' "$HUB_API" | jq -r '.assets[] | select(.name | contains("hub-server-aarch64")) | .browser_download_url' 2>/dev/null | head -n 1 || true)
    if [ -z "$HUB_URL" ] || [ "$HUB_URL" = "null" ]; then
        HUB_URL="https://github.com/${REPO_SLUG}/releases/latest/download/grammer-hub-server-aarch64"
    fi
    if cn_dl "$HUB_URL" "$SVC_DIR/grammer-hub-server.tmp"; then
        mv "$SVC_DIR/grammer-hub-server.tmp" "$SVC_DIR/grammer-hub-server"
        chmod 755 "$SVC_DIR/grammer-hub-server"
        log_ok "Rust 控制中枢下载完成"
    else
        log_warn "未自动拉取到预编译 Rust 二进制（可稍后手动放入 $SVC_DIR/grammer-hub-server）"
    fi
else
    log_warn "当前为非 arm64 架构 (${ARCH_RAW})，请自行交叉编译 server/hub-rs 后放入 $SVC_DIR/grammer-hub-server"
fi

if ! cn_dl "${RAW_BASE}/server/termux/nas-watchdog.sh" "$SVC_DIR/nas-watchdog.sh"; then
    log_err "守护脚本 nas-watchdog.sh 下载失败"
    exit 1
fi
sed -i 's/GOGC=40 GOMEMLIMIT=40MiB/GOGC=30 GOMEMLIMIT=24MiB/g' "$SVC_DIR/nas-watchdog.sh" 2>/dev/null || true
chmod 700 "$SVC_DIR/nas-watchdog.sh"

# ------------------------------------------------------------------------------
# 6. 生成或复用高强度随机 Token / 密码与 nas.env（零隐私硬编码）
# ------------------------------------------------------------------------------
log_info "[5/8] 配置控制令牌 (HUB_API_TOKEN) 与远程开机参数..."
if [ -f "$SVC_DIR/nas.env" ] && grep -q "^HUB_API_TOKEN=" "$SVC_DIR/nas.env"; then
    HUB_TOKEN=$(grep "^HUB_API_TOKEN=" "$SVC_DIR/nas.env" | head -n 1 | cut -d= -f2-)
    log_ok "检测到已有 nas.env，保留原有 HUB_API_TOKEN"
else
    HUB_TOKEN=$(openssl rand -base64 24 | tr -dc 'A-Za-z0-9' | head -c 28)
    PC_IP="${PC_LAN_IP:-}"
    PC_MAC_VAL="${PC_MAC:-}"
    if [ "$AUTO_YES" != "1" ] && [ -t 0 ] && [ -z "$PC_IP" ]; then
        read -r -p "请输入要远程唤醒的电脑局域网 IP（纯当轻 NAS 可直接回车跳过）: " PC_IP || true
        if [ -n "$PC_IP" ]; then
            read -r -p "请输入电脑网卡 MAC 地址（格式 AA:BB:CC:DD:EE:FF，可回车跳过）: " PC_MAC_VAL || true
        fi
    fi
    cat > "$SVC_DIR/nas.env" <<EOF
HUB_API_TOKEN=${HUB_TOKEN}
NAS_ROOT_DIR=${NAS_DIR}
PC_LAN_IP=${PC_IP:-192.168.1.10}
PC_MAC=${PC_MAC_VAL}
PC_SSH_PORT=22
PC_SLEEP_USER=pc-sleep
UU_BUFFER_SEC=3
EOF
    chmod 600 "$SVC_DIR/nas.env"
    log_ok "已生成安全配置 $SVC_DIR/nas.env (chmod 600)"
fi

# ------------------------------------------------------------------------------
# 7. 初始化 OpenList（注入低内存上限）并挂载本地 NAS 目录
# ------------------------------------------------------------------------------
log_info "[6/8] 初始化 OpenList 并自动挂载根目录 (${NAS_DIR})..."
NAS_PASS="${NAS_PASS:-$(openssl rand -base64 24 | tr -dc 'A-Za-z0-9' | head -c 14)}"
OL_ALREADY_INIT=0
[ -f "$SVC_DIR/openlist-data/data.db" ] && OL_ALREADY_INIT=1

pkill -f "openlist server" 2>/dev/null || true
sleep 1
if [ "$OL_ALREADY_INIT" -eq 0 ]; then
    GOGC=30 GOMEMLIMIT=24MiB OPENLIST_ADMIN_PASSWORD="$NAS_PASS" setsid "$BIN_DIR/openlist" server --data "$SVC_DIR/openlist-data" >> "$SVC_DIR/logs/openlist.log" 2>&1 </dev/null &
else
    GOGC=30 GOMEMLIMIT=24MiB setsid "$BIN_DIR/openlist" server --data "$SVC_DIR/openlist-data" >> "$SVC_DIR/logs/openlist.log" 2>&1 </dev/null &
fi
sleep 4

if [ "$OL_ALREADY_INIT" -eq 0 ]; then
    OL_TOKEN=$(curl -fsSL -X POST "http://127.0.0.1:5244/api/auth/login" \
        -H "Content-Type: application/json" \
        -d "{\"username\":\"admin\",\"password\":\"${NAS_PASS}\"}" | jq -r '.data.token // empty' 2>/dev/null || true)
    if [ -n "$OL_TOKEN" ]; then
        curl -fsSL -X POST "http://127.0.0.1:5244/api/admin/storage/create" \
            -H "Content-Type: application/json" \
            -H "Authorization: ${OL_TOKEN}" \
            -d "{\"mount_path\":\"/\",\"order\":0,\"driver\":\"Local\",\"cache_expiration\":30,\"addition\":\"{\\\"root_folder_path\\\":\\\"${NAS_DIR}\\\",\\\"thumbnail\\\":false,\\\"show_hidden\\\":true}\"}" >/dev/null 2>&1 || true
        log_ok "OpenList 本地目录挂载成功"
    fi
else
    NAS_PASS="(沿用你之前设置的 OpenList 密码)"
    log_ok "检测到已有 OpenList 数据库，已保留原账号密码与挂载项"
fi

# ------------------------------------------------------------------------------
# 8. 配置 SFTP SSH (:8023)、Termux:Boot 开机自启、Root 增强与防杀进程
# ------------------------------------------------------------------------------
log_info "[7/8] 配置独立 SFTP (:8023)、开机自启与防休眠保活..."
if [ ! -f "$PREFIX/etc/ssh/ssh_host_ed25519_key" ]; then
    ssh-keygen -A >/dev/null 2>&1 || true
fi
if [ ! -f "$SVC_DIR/sshd_nas_config" ]; then
    cat > "$SVC_DIR/sshd_nas_config" <<EOF
Port 8023
ListenAddress 0.0.0.0
HostKey ${PREFIX}/etc/ssh/ssh_host_ed25519_key
PubkeyAuthentication yes
PasswordAuthentication yes
Subsystem sftp internal-sftp
EOF
fi

cat > "$HOME/.termux/boot/start-my-au-nas" <<'EOF'
#!/data/data/com.termux/files/usr/bin/sh
termux-wake-lock 2>/dev/null || true
nohup "$HOME/nas-service/nas-watchdog.sh" </dev/null >/dev/null 2>&1 &
EOF
chmod +x "$HOME/.termux/boot/start-my-au-nas"

if [ "$HAS_ROOT" -eq 1 ]; then
    log_info "Root 增强：解除 Android 12+ 幽灵进程限制并加入电池优化白名单..."
    if [ "$SDK_INT" -ge 31 ] 2>/dev/null; then
        su -c "device_config set_sync_disabled_for_tests persistent; device_config put activity_manager max_phantom_processes 2147483647" 2>/dev/null || true
    fi
    su -c "dumpsys deviceidle whitelist +com.termux; dumpsys deviceidle whitelist +com.termux.boot; dumpsys deviceidle whitelist +io.github.auconputer.hub; dumpsys deviceidle whitelist +com.tailscale.ipn" 2>/dev/null || true
    if cn_dl "${RAW_BASE}/server/root/battery-guard.sh" "$SVC_DIR/battery-guard.sh"; then
        chmod 700 "$SVC_DIR/battery-guard.sh"
        log_ok "已同步 Root 电池健康停充保护脚本 ($SVC_DIR/battery-guard.sh)"
    fi
fi

termux-wake-lock 2>/dev/null || true
nohup "$SVC_DIR/nas-watchdog.sh" </dev/null >/dev/null 2>&1 &
sleep 3

# ------------------------------------------------------------------------------
# 9. 全端口健康自检 + 精准 ROM 保活指南 + 客户端接入摘要
# ------------------------------------------------------------------------------
log_info "[8/8] 执行全端口健康自检..."
OL_CODE=$(curl -s -o /dev/null -w "%{http_code}" --max-time 4 http://127.0.0.1:5244/api/public/settings || echo "000")
HUB_CODE=$(curl -s -o /dev/null -w "%{http_code}" --max-time 4 -H "X-Hub-Token: ${HUB_TOKEN}" http://127.0.0.1:5245/api/status || echo "000")

LAN_IP=$(ip -4 addr show wlan0 2>/dev/null | awk '/inet /{print $2}' | cut -d/ -f1 | head -n 1 || true)
[ -z "$LAN_IP" ] && LAN_IP=$(ip -4 route get 1.1.1.1 2>/dev/null | awk '{for(i=1;i<=NF;i++) if($i=="src") print $(i+1)}' | head -n 1 || true)
TS_IP=$(ip -4 addr show 2>/dev/null | awk '/inet 100\./{print $2}' | cut -d/ -f1 | head -n 1 || true)

echo ""
echo "============================================================"
echo "  部署完成！服务自检状态："
echo "  - OpenList 网盘 (:5244) : HTTP ${OL_CODE} $([ "$OL_CODE" = "200" ] && echo '✅ 正常' || echo '⚠️ 请检查 openlist.log')"
echo "  - Rust 中枢     (:5245) : HTTP ${HUB_CODE} $([ "$HUB_CODE" = "200" ] && echo '✅ 正常' || echo '⚠️ 请检查 home-hub.log')"
echo "------------------------------------------------------------"
echo "  客户端 App (my_au_nas) 填入参数："
echo "  - 局域网 IP   : ${LAN_IP:-请在手机 Wi-Fi 详情查看}"
echo "  - Tailscale IP: ${TS_IP:-安装 Tailscale 登录后查看 100.x.x.x}"
echo "  - 中枢端口    : 5245"
echo "  - 网盘端口    : 5244"
echo "  - 控制令牌    : ${HUB_TOKEN}"
echo "  - 网盘账号    : admin"
echo "  - 网盘密码    : ${NAS_PASS}"
echo "  - NAS 路径    : ${NAS_DIR}"
echo "============================================================"
echo ""
echo "【${ROM_FAMILY} 手机防杀后台必做设置】"
case "$ROM_FAMILY" in
    XIAOMI)
        echo "  1. 设置 -> 应用设置 -> 应用管理 -> Termux / Tailscale -> 省电策略选「无限制」+ 开启「自启动」"
        echo "  2. 多任务界面长按 Termux 卡片点击「锁头」锁定后台"
        ;;
    OPLUS)
        echo "  1. 设置 -> 应用 -> 应用管理 -> Termux / Tailscale -> 耗电管理 -> 开启「允许完全后台行为」与「允许自启动」"
        echo "  2. 多任务界面点击 Termux 右上角三点 ->「锁定」"
        ;;
    VIVO)
        echo "  1. 设置 -> 电池 -> 后台耗电管理 -> Termux / Tailscale 选「允许后台高耗电」"
        echo "  2. i 管家 -> 应用管理 -> 权限管理 -> 自启动 -> 勾选 Termux 与 Termux:Boot"
        ;;
    HUAWEI|HONOR)
        echo "  1. 设置 -> 应用和服务 -> 应用启动管理 -> 关闭 Termux / Tailscale 的「自动管理」"
        echo "  2. 手动全开「允许自启动」「允许关联启动」「允许后台活动」"
        ;;
    SAMSUNG)
        echo "  1. 设置 -> 应用程序 -> Termux / Tailscale -> 电池 -> 选「不受限制」"
        echo "  2. 设置 -> 电池和设备维护 -> 电池 -> 后台使用限制 -> 加入「从不休眠的应用」"
        ;;
    *)
        echo "  1. 设置 -> 应用 -> Termux / Tailscale -> 电池 -> 设为「无限制 (Unrestricted)」"
        echo "  2. 安装 Termux:Boot 并打开一次，确保重启手机后自动拉起服务"
        ;;
esac

if [ "$HAS_ROOT" -eq 0 ] && [ "$SDK_INT" -ge 31 ] 2>/dev/null; then
    echo ""
    echo "【Android 12+ 免 Root 必看：防止系统 10 分钟后误杀子进程】"
    echo "  若遇到后台莫名闪退，电脑连 USB 执行以下一条 ADB 命令即可永久解除限制："
    echo "  adb shell \"/system/bin/device_config set_sync_disabled_for_tests persistent; /system/bin/device_config put activity_manager max_phantom_processes 2147483647\""
fi
echo ""
