#!/data/data/com.termux/files/usr/bin/bash
# =============================================================================
#  my_au_nas v2.8.0  ——  免 Root · 全品牌主流安卓 一键自动化部署脚本
#  ----------------------------------------------------------------------------
#  特性:
#    * 100% 免 Root：全部核心 NAS + 公网 TLS1.3 直连 + DDNS + 在线 Office + 影音
#    * 中国大陆免梯子 5 路镜像自动故障转移（gh-proxy / ghproxy / akams / homeboyc / 直连）
#    * 全品牌 ROM 识别（XIAOMI / OPPO / VIVO / HUAWEI / SAMSUNG / AOSP）
#    * CPU 架构自动识别（aarch64 / armv7 / x86_64）
#    * 高熵 Token/HMAC 生成 + nas.env chmod 600
#    * OpenList 强制绑定 127.0.0.1:5244，公网仅暴露 TLS 端口 29443
#    * 开机自启（Termux:Boot）+ 守护进程 + wake-lock
#  ----------------------------------------------------------------------------
#  用法:
#    bash auto-setup-android.sh                # 交互式
#    AUTO_YES=1 bash auto-setup-android.sh     # 无人值守
#  可选环境变量:
#    NAS_DIR SVC_DIR BIN_DIR DDNS_PROVIDER DDNS_HOSTNAME DDNS_TOKEN
#    PC_LAN_IP PC_MAC HUB_TLS_PORT
# =============================================================================

umask 077

APP_NAME="my_au_nas"
VERSION="2.8.0"

# ---------------------------------------------------------------------------
# 0. 基础变量
# ---------------------------------------------------------------------------
if [ -z "${HOME:-}" ]; then
    HOME="/data/data/com.termux/files/home"
    export HOME
fi

AUTO_YES="${AUTO_YES:-0}"

NAS_DIR="${NAS_DIR:-${HOME}/nas-service}"
SVC_DIR="${SVC_DIR:-${NAS_DIR}/service}"
BIN_DIR="${BIN_DIR:-${NAS_DIR}/bin}"
LOG_DIR="${NAS_DIR}/logs"
TLS_DIR="${NAS_DIR}/tls"
OP_HOME="${NAS_DIR}/openlist"
OP_DATA="${OP_HOME}/data"

HUB_PORT="${HUB_PORT:-5245}"
HUB_TLS_PORT="${HUB_TLS_PORT:-29443}"
OP_PORT="5244"

DDNS_PROVIDER="${DDNS_PROVIDER:-}"
DDNS_HOSTNAME="${DDNS_HOSTNAME:-}"
DDNS_TOKEN="${DDNS_TOKEN:-}"
PC_LAN_IP="${PC_LAN_IP:-}"
PC_MAC="${PC_MAC:-}"

PUBLIC_V6=""
HAS_ROOT=0
ARCH="aarch64"
DEV_FAMILY="AOSP"
BRAND_KEY=""

# GitHub Release 源（可在此集中修改）
GH_REPO_HUB="grammer-hub/grammer-hub-server"
GH_REPO_OPENLIST="OpenListTeam/OpenList"

# 5 路镜像（最后一行为直连兜底）
MIRROR_GHPROXY="https://gh-proxy.com/"
MIRROR_GHNET="https://ghproxy.net/"
MIRROR_AKAMS="https://github.akams.cn/"
MIRROR_HOMEBOYC="https://ghproxy.homeboyc.cn/"

# ---------------------------------------------------------------------------
# 1. 输出辅助
# ---------------------------------------------------------------------------
if [ -t 1 ] && [ -z "${NO_COLOR:-}" ]; then
    C_RESET=$'\033[0m'
    C_RED=$'\033[31m'
    C_GREEN=$'\033[32m'
    C_YELLOW=$'\033[33m'
    C_CYAN=$'\033[36m'
    C_BOLD=$'\033[1m'
    C_MAGENTA=$'\033[35m'
else
    C_RESET=""
    C_RED=""
    C_GREEN=""
    C_YELLOW=""
    C_CYAN=""
    C_BOLD=""
    C_MAGENTA=""
fi

say()  { printf '%s\n' "$*"; }
info() { printf '%s[*]%s %s\n' "$C_CYAN"   "$C_RESET" "$*"; }
ok()   { printf '%s[+]%s %s\n' "$C_GREEN"  "$C_RESET" "$*"; }
warn() { printf '%s[!]%s %s\n' "$C_YELLOW" "$C_RESET" "$*"; }
err()  { printf '%s[x]%s %s\n' "$C_RED"    "$C_RESET" "$*" >&2; }
hr()   { printf '%s\n' "------------------------------------------------------------"; }

# ---------------------------------------------------------------------------
# 2. 通用工具函数
# ---------------------------------------------------------------------------
gen_secret() {
    local s=""
    if command -v openssl >/dev/null 2>&1; then
        s="$(openssl rand -hex 32 2>/dev/null)"
    fi
    if [ -z "$s" ] && [ -r /dev/urandom ]; then
        s="$(head -c 32 /dev/urandom 2>/dev/null | od -An -tx1 2>/dev/null | tr -d ' \n')"
    fi
    if [ -z "$s" ]; then
        s="$(date +%s%N 2>/dev/null | sha256sum 2>/dev/null | awk '{print $1}')"
    fi
    if [ -z "$s" ]; then
        s="0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    fi
    # 截取为 64 位十六进制
    printf '%s' "$s" | tr -d '\n\r' | cut -c1-64
}

gen_alnum() {
    local n="${1:-16}" s=""
    if [ -r /dev/urandom ]; then
        s="$(LC_ALL=C tr -dc 'A-Za-z0-9' < /dev/urandom 2>/dev/null | head -c "$n" 2>/dev/null)"
    fi
    if [ -z "$s" ]; then
        s="Nas${RANDOM}${RANDOM}${RANDOM}"
        s="$(printf '%s' "$s" | cut -c1-"$n")"
    fi
    printf '%s' "$s"
}

ask_val() {
    local var="$1" label="$2" default="${3:-}" val=""
    if [ "${AUTO_YES:-0}" = "1" ] || [ ! -t 0 ]; then
        return 0
    fi
    printf '%s' "$label"
    IFS= read -r val || val=""
    [ -z "$val" ] && [ -n "$default" ] && val="$default"
    [ -z "$val" ] && return 0
    printf -v "$var" '%s' "$val"
    return 0
}

check_port() {
    local p="$1" hex=""
    hex="$(printf '%04X' "$p" 2>/dev/null)"
    [ -n "$hex" ] || return 1
    awk -v h=":${hex}" \
        '$4=="0A" && index($2,h){f=1} END{exit (f?0:1)}' \
        /proc/net/tcp /proc/net/tcp6 2>/dev/null
}

wait_port() {
    local p="$1" max="${2:-20}" i=0
    while [ "$i" -lt "$max" ]; do
        if check_port "$p"; then
            return 0
        fi
        i=$((i + 1))
        sleep 1
    done
    return 1
}

hex2ipv6() {
    local h="$1" out="" i=0
    if [ "${#h}" -ne 32 ]; then
        printf ''
        return 1
    fi
    while [ "$i" -lt 32 ]; do
        if [ -n "$out" ]; then
            out="${out}:"
        fi
        out="${out}${h:$i:4}"
        i=$((i + 4))
    done
    printf '%s' "$out"
}

build_fp_pretty() {
    local raw="$1" out="" i=0 n=${#1}
    while [ "$i" -lt "$n" ]; do
        if [ -n "$out" ]; then
            out="${out}:"
        fi
        out="${out}${raw:$i:2}"
        i=$((i + 2))
    done
    printf '%s' "$out"
}

# ---------------------------------------------------------------------------
# 3. 中国大陆免梯子高速下载器（5 路镜像自动故障转移）
# ---------------------------------------------------------------------------
cn_dl() {
    local url="$1" out="$2" part="" full=""
    part="${out}.part"
    for full in \
        "${MIRROR_GHPROXY}${url}" \
        "${MIRROR_GHNET}${url}" \
        "${MIRROR_AKAMS}${url}" \
        "${MIRROR_HOMEBOYC}${url}" \
        "${url}"
    do
        rm -f "$part" 2>/dev/null
        if curl -fL --connect-timeout 10 --retry 2 --retry-delay 1 \
               --max-time 900 --progress-bar -o "$part" "$full" 2>/dev/null; then
            if [ -s "$part" ]; then
                mv -f "$part" "$out" 2>/dev/null
                ok "下载完成: $(basename "$out")  [源: ${full}]"
                return 0
            fi
        fi
        warn "该镜像不可用，切换下一路: ${full}"
    done
    rm -f "$part" 2>/dev/null
    err "全部镜像均失败: ${url}"
    return 1
}

cn_fetch_text() {
    local url="$1" c="" body=""
    for c in \
        "${MIRROR_GHPROXY}${url}" \
        "${MIRROR_GHNET}${url}" \
        "${MIRROR_AKAMS}${url}" \
        "${MIRROR_HOMEBOYC}${url}" \
        "${url}"
    do
        body="$(curl -fsSL --connect-timeout 8 --max-time 60 "$c" 2>/dev/null)"
        if [ -n "$body" ]; then
            printf '%s' "$body"
            return 0
        fi
    done
    return 1
}

# ---------------------------------------------------------------------------
# 4. 设备属性读取 / 品牌 · 架构 · Root 识别
# ---------------------------------------------------------------------------
get_prop() {
    local want="$1" v="" line="" f=""
    if command -v getprop >/dev/null 2>&1; then
        v="$(getprop "$want" 2>/dev/null)"
        if [ -n "$v" ]; then
            printf '%s' "$v"
            return 0
        fi
    fi
    for f in /system/build.prop /vendor/build.prop /odm/etc/build.prop \
             /product/build.prop /system_ext/build.prop
    do
        [ -r "$f" ] || continue
        line="$(grep -m1 -F "${want}=" "$f" 2>/dev/null)"
        if [ -n "$line" ]; then
            printf '%s' "${line#*=}"
            return 0
        fi
    done
    printf ''
    return 1
}

detect_brand() {
    local raw="" k=""
    for k in ro.product.brand ro.product.manufacturer ro.product.model \
             ro.product.marketname ro.product.vendor.brand \
             ro.product.system.brand ro.build.product
    do
        raw="${raw} $(get_prop "$k")"
    done
    printf '%s' "$raw" | tr 'A-Z' 'a-z'
}

detect_arch() {
    local m=""
    m="$(uname -m 2>/dev/null)"
    case "$m" in
        aarch64*|arm64*)      ARCH="aarch64" ;;
        armv7*|armv8l*|arm*)  ARCH="armv7"   ;;
        x86_64*|amd64*)       ARCH="x86_64"  ;;
        *)                    ARCH="aarch64" ;;
    esac
}

detect_root() {
    local p=""
    HAS_ROOT=0
    if [ "$(id -u 2>/dev/null)" = "0" ]; then
        HAS_ROOT=1
    fi
    for p in /system/bin/su /system/xbin/su /sbin/su /su/bin/su \
             /debug_ramdisk/su /data/adb/magisk/busybox
    do
        if [ -e "$p" ]; then
            HAS_ROOT=1
        fi
    done
    if command -v magisk >/dev/null 2>&1; then
        HAS_ROOT=1
    fi
    if command -v su >/dev/null 2>&1; then
        HAS_ROOT=1
    fi
}

detect_public_v6() {
    PUBLIC_V6=""
    [ -r /proc/net/if_inet6 ] || return 0
    local hex="" idx="" plen="" scope="" flags="" dev="" ip=""
    while read -r hex idx plen scope flags dev; do
        [ -z "$hex" ] && continue
        case "$hex" in
            fe8*|fe9*|fea*|feb*|fc*|fd*|ff*|00*) continue ;;
        esac
        if [ "${dev:-}" = "lo" ]; then
            continue
        fi
        ip="$(hex2ipv6 "$hex")"
        if [ -n "$ip" ]; then
            PUBLIC_V6="$ip"
            break
        fi
    done < /proc/net/if_inet6
    return 0
}

# ---------------------------------------------------------------------------
# 5. 环境校验（模块 1）
# ---------------------------------------------------------------------------
banner() {
    printf '%s\n' "${C_CYAN}${C_BOLD}"
    printf '%s\n' "  ============================================================"
    printf '%s\n' "     ${APP_NAME} v${VERSION}   免 Root · 全品牌安卓一键部署"
    printf '%s\n' "     NAS + TLS1.3 公网直连 + DDNS + 在线 Office + 影音"
    printf '%s\n' "  ============================================================"
    printf '%s\n' "${C_RESET}"
}

check_env() {
    info "校验 Termux 环境 ..."
    if [ -n "${PREFIX:-}" ] && [ -d "${PREFIX:-/nonexistent}" ]; then
        ok "检测到 Termux 前缀: ${PREFIX}"
    else
        warn "未检测到 Termux PREFIX 环境，部分功能可能受限"
    fi

    if [ "$(uname -o 2>/dev/null)" = "Android" ]; then
        ok "运行平台: Android"
    else
        warn "运行平台非 Android，脚本仍将尽力继续"
    fi

    if [ "${AUTO_YES:-0}" = "1" ]; then
        ok "无人值守模式已开启 (AUTO_YES=1)"
    fi

    for d in "$NAS_DIR" "$SVC_DIR" "$BIN_DIR" "$LOG_DIR" "$TLS_DIR" \
             "$OP_HOME" "$OP_DATA" "${HOME}/.termux/boot"
    do
        mkdir -p "$d" 2>/dev/null
    done
    if [ -d "$NAS_DIR" ] && [ -d "$BIN_DIR" ]; then
        ok "目录结构就绪: ${NAS_DIR}"
    else
        err "目录创建失败: ${NAS_DIR}"
        exit 1
    fi
}

# ---------------------------------------------------------------------------
# 6. 设备画像打印（模块 3）
# ---------------------------------------------------------------------------
report_device() {
    BRAND_KEY="$(detect_brand)"
    case "$BRAND_KEY" in
        *xiaomi*|*redmi*|*poco*|*miui*|*hyperos*) DEV_FAMILY="XIAOMI"  ;;
        *oppo*|*oneplus*|*oplus*|*realme*|*coloros*) DEV_FAMILY="OPPO" ;;
        *vivo*|*iqoo*|*originos*)                 DEV_FAMILY="VIVO"    ;;
        *huawei*|*honor*|*harmony*|*magicos*|*emui*) DEV_FAMILY="HUAWEI" ;;
        *samsung*|*sm-*)                          DEV_FAMILY="SAMSUNG" ;;
        *)                                        DEV_FAMILY="AOSP"    ;;
    esac

    detect_arch
    detect_root
    detect_public_v6

    case "$DEV_FAMILY" in
        XIAOMI)  BRAND_DISP="小米 / 红米 / POCO  (HyperOS / MIUI)" ;;
        OPPO)    BRAND_DISP="OPPO / 一加 / realme  (ColorOS)" ;;
        VIVO)    BRAND_DISP="vivo / iQOO  (OriginOS)" ;;
        HUAWEI)  BRAND_DISP="华为 / 荣耀  (HarmonyOS / MagicOS)" ;;
        SAMSUNG) BRAND_DISP="三星  (One UI)" ;;
        *)       BRAND_DISP="原生 AOSP / Pixel / 摩托罗拉 / 联想" ;;
    esac

    hr
    say "  品牌家族 : ${C_BOLD}${DEV_FAMILY}${C_RESET}   (${BRAND_DISP})"
    say "  CPU 架构 : ${C_BOLD}${ARCH}${C_RESET}"
    if [ "$HAS_ROOT" = "1" ]; then
        say "  Root 状态: ${C_BOLD}已 Root${C_RESET}  (将自动套用 NAS_V6_GUARD 白名单)"
    else
        say "  Root 状态: ${C_BOLD}未 Root${C_RESET}"
    fi
    say "  公网 IPv6: ${PUBLIC_V6:-未检测到（DDNS 可跳过）}"
    hr
    say "${C_GREEN}  ★ 100% 免 Root 可完整运行全部核心功能：${C_RESET}"
    say "     NAS 存储 / 公网 TLS 1.3 直连 / DDNS 动态域名 / 在线 Office / 影音播放"
    say "     ${C_CYAN}光猫或路由器只需放行一个 TCP 端口：${HUB_TLS_PORT}${C_RESET}"
    hr
}

# ---------------------------------------------------------------------------
# 7. Termux 清华 TUNA 源切换 + 必要软件包安装（模块 4）
# ---------------------------------------------------------------------------
switch_tuna() {
    info "切换 Termux 软件源 → 清华 TUNA ..."
    if [ -z "${PREFIX:-}" ] || [ ! -d "${PREFIX:-/nonexistent}" ]; then
        warn "无 PREFIX，跳过源切换"
        return 0
    fi

    local cfg="${PREFIX}/etc/termux"
    local aptdir="${PREFIX}/etc/apt"

    if [ -d "$cfg" ]; then
        printf 'mirrors.tuna.tsinghua.edu.cn\n' > "${cfg}/chosen_mirrors" 2>/dev/null \
            && ok "chosen_mirrors 已指向 TUNA" \
            || warn "写入 chosen_mirrors 失败"
    fi

    if [ -d "$aptdir" ]; then
        if [ -f "${aptdir}/sources.list" ]; then
            cp -f "${aptdir}/sources.list" "${aptdir}/sources.list.bak" 2>/dev/null
        fi
        printf 'deb https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main stable main\n' \
            > "${aptdir}/sources.list" 2>/dev/null \
            && ok "sources.list 已指向 TUNA" \
            || warn "写入 sources.list 失败"
    fi
    return 0
}

install_pkgs() {
    info "检查并安装必要软件包 ..."
    if ! command -v pkg >/dev/null 2>&1; then
        warn "未找到 pkg 包管理器，跳过安装"
        return 0
    fi

    DEBIAN_FRONTEND=noninteractive pkg update -y >/dev/null 2>&1

    local pair="" pkgname="" binname=""
    for pair in curl:curl \
                openssh:ssh \
                openssl-tool:openssl \
                termux-tools:termux-wake-lock \
                coreutils:sha256sum \
                procps:ps \
                findutils:find
    do
        pkgname="${pair%%:*}"
        binname="${pair#*:}"
        if command -v "$binname" >/dev/null 2>&1; then
            continue
        fi
        info "安装软件包: ${pkgname}"
        if DEBIAN_FRONTEND=noninteractive pkg install -y "$pkgname" >/dev/null 2>&1; then
            ok "${pkgname} 安装完成"
        else
            warn "${pkgname} 安装失败（可忽略）"
        fi
    done
    return 0
}

setup_storage() {
    info "检查存储权限 ..."
    if [ -d "${HOME}/storage" ]; then
        ok "存储权限已授予"
        return 0
    fi
    if command -v termux-setup-storage >/dev/null 2>&1; then
        info "正在申请存储权限，请在弹窗中点【允许】..."
        termux-setup-storage >/dev/null 2>&1
        sleep 1
        if [ -d "${HOME}/storage" ]; then
            ok "存储权限已授予"
        else
            warn "存储权限未授予（不影响核心 NAS 功能）"
        fi
    else
        warn "termux-setup-storage 不可用，跳过"
    fi
    return 0
}

# ---------------------------------------------------------------------------
# 8. 下载 grammer-hub-server 与 openlist（模块 5）
# ---------------------------------------------------------------------------
HUB_ASSET=""
OP_ASSET=""

resolve_assets() {
    case "$ARCH" in
        aarch64) HUB_ASSET="grammer-hub-server-android-arm64"  ; OP_ASSET="openlist-android-arm64"  ;;
        armv7)   HUB_ASSET="grammer-hub-server-android-armv7"  ; OP_ASSET="openlist-android-arm"    ;;
        x86_64)  HUB_ASSET="grammer-hub-server-android-x86_64" ; OP_ASSET="openlist-android-x86_64" ;;
        *)       HUB_ASSET="grammer-hub-server-android-arm64"  ; OP_ASSET="openlist-android-arm64"  ;;
    esac
    ok "资产匹配: ${HUB_ASSET} / ${OP_ASSET}"
}

download_hub() {
    info "下载 grammer-hub-server (v${VERSION}) ..."
    local url_tag="" url_latest=""
    url_tag="https://github.com/${GH_REPO_HUB}/releases/download/v${VERSION}/${HUB_ASSET}"
    url_latest="https://github.com/${GH_REPO_HUB}/releases/latest/download/${HUB_ASSET}"

    if cn_dl "$url_tag" "${BIN_DIR}/grammer-hub-server"; then
        return 0
    fi
    warn "v${VERSION} 归档不可用，回退最新 Release ..."
    if cn_dl "$url_latest" "${BIN_DIR}/grammer-hub-server"; then
        return 0
    fi
    err "grammer-hub-server 下载失败"
    return 1
}

download_openlist() {
    info "下载 openlist (Android-${ARCH}) ..."
    local url_tag="" url_latest=""
    url_tag="https://github.com/${GH_REPO_OPENLIST}/releases/download/v4.0.0/${OP_ASSET}"
    url_latest="https://github.com/${GH_REPO_OPENLIST}/releases/latest/download/${OP_ASSET}"

    if cn_dl "$url_tag" "${BIN_DIR}/openlist"; then
        return 0
    fi
    warn "指定版本归档不可用，回退最新 Release ..."
    if cn_dl "$url_latest" "${BIN_DIR}/openlist"; then
        return 0
    fi
    err "openlist 下载失败"
    return 1
}

install_binaries() {
    if [ -s "${BIN_DIR}/grammer-hub-server" ]; then
        ok "grammer-hub-server 已存在，跳过下载"
    else
        download_hub || warn "hub 下载失败，稍后可手动重试"
    fi

    if [ -s "${BIN_DIR}/openlist" ]; then
        ok "openlist 已存在，跳过下载"
    else
        download_openlist || warn "openlist 下载失败，稍后可手动重试"
    fi

    [ -s "${BIN_DIR}/grammer-hub-server" ] && chmod 700 "${BIN_DIR}/grammer-hub-server" 2>/dev/null
    [ -s "${BIN_DIR}/openlist" ]           && chmod 700 "${BIN_DIR}/openlist" 2>/dev/null
    return 0
}

init_openlist() {
    info "初始化 OpenList（强制本机回环绑定） ..."

    local jwt="" op_user="admin" op_pass=""
    jwt="$(gen_secret)"
    op_pass="$(gen_alnum 16)"
    OPENLIST_USER="$op_user"
    OPENLIST_PASS="$op_pass"

    mkdir -p "$OP_DATA" 2>/dev/null

    cat > "${OP_DATA}/config.json" <<CFGEOF
{
  "force": false,
  "site_url": "",
  "cdn": "",
  "jwt_secret": "${jwt}",
  "token_expires_in": 48,
  "database": {
    "type": "sqlite3",
    "host": "",
    "port": 0,
    "user": "",
    "password": "",
    "name": "",
    "db_file": "data/data.db",
    "table_prefix": "x_",
    "ssl_mode": "disable"
  },
  "scheme": {
    "address": "127.0.0.1",
    "http_port": ${OP_PORT},
    "https_port": -1,
    "force_https": false,
    "cert_file": "",
    "key_file": "",
    "unix_file": "",
    "unix_file_perm": "",
    "enable_h2c": false
  }
}
CFGEOF

    if grep -q '"address": "127.0.0.1"' "${OP_DATA}/config.json" 2>/dev/null; then
        ok "OpenList address 已锁定 127.0.0.1（拒绝公网直连 ${OP_PORT}）"
    else
        warn "OpenList address 校验未通过，请检查 ${OP_DATA}/config.json"
    fi

    if [ -x "${BIN_DIR}/openlist" ]; then
        if ( cd "$OP_HOME" && "${BIN_DIR}/openlist" admin set "$op_pass" ) >/dev/null 2>&1; then
            ok "OpenList 管理员密码已初始化"
        elif ( cd "$OP_HOME" && "${BIN_DIR}/openlist" admin set "$op_user" "$op_pass" ) >/dev/null 2>&1; then
            ok "OpenList 管理员密码已初始化 (user+pass)"
        else
            warn "OpenList 管理员密码初始化失败（可稍后手动 openlist admin set）"
        fi
    fi
    return 0
}

# ---------------------------------------------------------------------------
# 9. 生成 nas.env（模块 6）
# ---------------------------------------------------------------------------
configure_ddns() {
    if [ -z "$DDNS_PROVIDER" ]; then
        if [ "${AUTO_YES:-0}" = "1" ] || [ ! -t 0 ]; then
            DDNS_PROVIDER="skip"
            warn "无人值守：DDNS 默认跳过（可用 DDNS_PROVIDER 环境变量指定）"
        else
            hr
            say "可选配置：公网 IPv6 DDNS 动态域名"
            if [ -n "$PUBLIC_V6" ]; then
                ok "已检测到公网 IPv6: ${PUBLIC_V6}"
            else
                warn "未检测到公网 IPv6，可稍后手动配置"
            fi
            printf '请选择 DDNS 服务商:  [1] dynv6   [2] cloudflare   [3] 跳过  \n> '
            local sel=""
            IFS= read -r sel || sel="3"
            case "$sel" in
                1|dynv6|DYNV6)          DDNS_PROVIDER="dynv6" ;;
                2|cloudflare|CF|cf)     DDNS_PROVIDER="cloudflare" ;;
                *)                      DDNS_PROVIDER="skip" ;;
            esac
        fi
    fi

    case "$DDNS_PROVIDER" in
        dynv6)
            ask_val DDNS_HOSTNAME "  dynv6 域名（如 xxx.dynv6.net）: " ""
            ask_val DDNS_TOKEN    "  dynv6 HTTP Token: " ""
            ;;
        cloudflare)
            ask_val DDNS_HOSTNAME "  Cloudflare 域名（如 nas.example.com）: " ""
            ask_val DDNS_TOKEN    "  Cloudflare API Token: " ""
            ;;
        skip|SKIP|"")
            DDNS_PROVIDER="skip"
            ;;
        *)
            warn "未识别的 DDNS 服务商：${DDNS_PROVIDER}，按跳过处理"
            DDNS_PROVIDER="skip"
            ;;
    esac

    if [ "$DDNS_PROVIDER" != "skip" ] && [ -z "$DDNS_HOSTNAME" ]; then
        warn "DDNS 域名未填写，本次按跳过处理"
        DDNS_PROVIDER="skip"
    fi
    return 0
}

configure_wol() {
    if [ "${AUTO_YES:-0}" = "1" ] || [ ! -t 0 ]; then
        return 0
    fi
    hr
    say "可选配置：局域网 PC 唤醒（WOL）"
    ask_val PC_LAN_IP "  PC 局域网 IP（留空跳过）: " ""
    ask_val PC_MAC    "  PC MAC 地址（留空跳过）: " ""
    return 0
}

write_env() {
    info "生成高安全运行时配置 ${NAS_DIR}/nas.env ..."
    local token="" hmac=""
    token="$(gen_secret)"
    hmac="$(gen_secret)"

    # 二次兜底：确保非空且互不相同
    if [ -z "$token" ]; then
        token="$(gen_secret)"
    fi
    if [ -z "$hmac" ] || [ "$hmac" = "$token" ]; then
        hmac="$(gen_secret)"
        [ "$hmac" = "$token" ] && hmac="$(printf '%s' "${token}hmac" | sha256sum | awk '{print $1}')"
    fi

    HUB_API_TOKEN="$token"
    HUB_HMAC_SECRET="$hmac"

    cat > "${NAS_DIR}/nas.env" <<ENVEOF
# ============================================================
#  ${APP_NAME} v${VERSION}  运行时环境配置
#  本文件含高熵密钥，已 chmod 600，禁止外传或提交到任何仓库
#  生成时间: $(date '+%Y-%m-%d %H:%M:%S')
# ============================================================
NAS_DIR=${NAS_DIR}
HUB_PORT=${HUB_PORT}
HUB_TLS_PORT=${HUB_TLS_PORT}
STRICT_HMAC=1
OPENLIST_LOCAL_ONLY=1
OPENLIST_LOCAL_PORT=${OP_PORT}
OPENLIST_ADDRESS=127.0.0.1
HUB_API_TOKEN=${token}
HUB_HMAC_SECRET=${hmac}
NAS_V6_GUARD=1
DDNS_PROVIDER=${DDNS_PROVIDER}
DDNS_HOSTNAME=${DDNS_HOSTNAME}
DDNS_TOKEN=${DDNS_TOKEN}
PC_LAN_IP=${PC_LAN_IP}
PC_MAC=${PC_MAC}
PUBLIC_IPV6=${PUBLIC_V6}
ENVEOF

    chmod 600 "${NAS_DIR}/nas.env" 2>/dev/null
    chmod 700 "$NAS_DIR" 2>/dev/null

    local mode=""
    mode="$(ls -l "${NAS_DIR}/nas.env" 2>/dev/null | awk '{print $1}')"
    if [ -n "$mode" ]; then
        ok "nas.env 权限: ${mode}"
    else
        ok "nas.env 已生成"
    fi
    return 0
}

# ---------------------------------------------------------------------------
# 10. 部署守护进程与开机自启（模块 7）
# ---------------------------------------------------------------------------
deploy_watchdog() {
    info "部署 nas-watchdog.sh 守护进程 ..."
    local tmp="${NAS_DIR}/.watchdog.tmp"

    cat > "$tmp" <<'WDEOF'
#!/data/data/com.termux/files/usr/bin/bash
# ============================================================
#  my_au_nas v2.8.0  服务守护进程 (watchdog)
#  每 60 秒检查 openlist(5244) 与 hub(5245)，异常自动拉起
# ============================================================
NAS_DIR="${MY_AU_NAS_DIR:-@NAS_DIR@}"
BIN_DIR="${NAS_DIR}/bin"
LOG_DIR="${NAS_DIR}/logs"
mkdir -p "$LOG_DIR" 2>/dev/null

if [ -r "${NAS_DIR}/nas.env" ]; then
    set -a
    . "${NAS_DIR}/nas.env"
    set +a
fi

check_port() {
    local p="$1" hex=""
    hex="$(printf '%04X' "$p" 2>/dev/null)"
    [ -n "$hex" ] || return 1
    awk -v h=":${hex}" '$4=="0A" && index($2,h){f=1} END{exit (f?0:1)}' \
        /proc/net/tcp /proc/net/tcp6 2>/dev/null
}

start_openlist() {
    [ -x "${BIN_DIR}/openlist" ] || return 0
    ( cd "${NAS_DIR}/openlist" && \
      nohup "${BIN_DIR}/openlist" server >> "${LOG_DIR}/openlist.log" 2>&1 & )
}

start_hub() {
    [ -x "${BIN_DIR}/grammer-hub-server" ] || return 0
    ( cd "${NAS_DIR}" && \
      nohup "${BIN_DIR}/grammer-hub-server" >> "${LOG_DIR}/hub.log" 2>&1 & )
}

while :; do
    if ! check_port 5244; then
        start_openlist
    fi
    if ! check_port 5245; then
        start_hub
    fi
    sleep 60
done
WDEOF

    sed "s|@NAS_DIR@|${NAS_DIR}|g" "$tmp" > "${NAS_DIR}/nas-watchdog.sh" 2>/dev/null
    rm -f "$tmp" 2>/dev/null
    chmod 700 "${NAS_DIR}/nas-watchdog.sh" 2>/dev/null

    if [ -s "${NAS_DIR}/nas-watchdog.sh" ]; then
        ok "守护进程已就绪: ${NAS_DIR}/nas-watchdog.sh"
    else
        warn "守护进程写入异常"
    fi
    return 0
}

deploy_boot() {
    info "部署开机自启 ~/.termux/boot/start-nas.sh ..."
    mkdir -p "${HOME}/.termux/boot" 2>/dev/null
    local tmp="${NAS_DIR}/.boot.tmp"

    cat > "$tmp" <<'SPEOF'
#!/data/data/com.termux/files/usr/bin/bash
# ============================================================
#  my_au_nas v2.8.0  开机自启入口 (需安装 Termux:Boot)
# ============================================================
termux-wake-lock 2>/dev/null || true

NAS_DIR="${MY_AU_NAS_DIR:-@NAS_DIR@}"
export MY_AU_NAS_DIR="$NAS_DIR"
mkdir -p "${NAS_DIR}/logs" 2>/dev/null

if ps -A 2>/dev/null | grep -v grep | grep -q "nas-watchdog.sh"; then
    exit 0
fi

nohup "${NAS_DIR}/nas-watchdog.sh" >> "${NAS_DIR}/logs/watchdog.log" 2>&1 &
SPEOF

    sed "s|@NAS_DIR@|${NAS_DIR}|g" "$tmp" > "${HOME}/.termux/boot/start-nas.sh" 2>/dev/null
    rm -f "$tmp" 2>/dev/null
    chmod 700 "${HOME}/.termux/boot/start-nas.sh" 2>/dev/null

    if [ -s "${HOME}/.termux/boot/start-nas.sh" ]; then
        ok "开机自启已就绪: ~/.termux/boot/start-nas.sh"
    else
        warn "开机自启写入异常"
    fi

    if command -v termux-wake-lock >/dev/null 2>&1; then
        termux-wake-lock >/dev/null 2>&1 && ok "已获取 termux-wake-lock 防止休眠"
    else
        warn "termux-wake-lock 不可用（请安装 termux-tools）"
    fi
    return 0
}

apply_v6_guard() {
    # NAS_V6_GUARD：仅放行公网 TLS 端口，其余维持系统默认策略
    if [ "$HAS_ROOT" != "1" ]; then
        return 0
    fi
    info "已 Root：套用 NAS_V6_GUARD ip6tables 白名单 ..."

    local runner="su -c"
    if command -v timeout >/dev/null 2>&1; then
        runner="timeout 20 su -c"
    fi

    if $runner "ip6tables -C INPUT -p tcp --dport ${HUB_TLS_PORT} -j ACCEPT" >/dev/null 2>&1; then
        ok "NAS_V6_GUARD 规则已存在"
        return 0
    fi

    if $runner "ip6tables -A INPUT -p tcp --dport ${HUB_TLS_PORT} -j ACCEPT" >/dev/null 2>&1; then
        ok "NAS_V6_GUARD 已放行 TCP ${HUB_TLS_PORT} (IPv6)"
    else
        warn "ip6tables 规则写入失败（可能未授权 Root），已跳过"
    fi
    return 0
}

no_root_notice() {
    if [ "$HAS_ROOT" = "1" ]; then
        return 0
    fi
    hr
    say "${C_YELLOW}  [!] 当前为免 Root 模式，请知悉以下安全边界：${C_RESET}"
    say "      · OpenList 已强制绑定 ${C_BOLD}127.0.0.1:${OP_PORT}${C_RESET}，公网无法直连 5244"
    say "      · 光猫 / 路由器 仅需放行 ${C_BOLD}TCP ${HUB_TLS_PORT}${C_RESET} 一个端口即可安全直连"
    say "      · 未 Root 无法使用 ip6tables，请通过路由器防火墙做 IPv6 端口白名单"
    say "      · 全部核心功能（NAS / TLS1.3 / DDNS / Office / 影音）不受影响"
    hr
}

# ---------------------------------------------------------------------------
# 11. 启动服务 + 3 秒自检 + 证书指纹（模块 8）
# ---------------------------------------------------------------------------
start_services() {
    info "启动 OpenList 与 grammer-hub-server ..."

    if [ -x "${BIN_DIR}/openlist" ] && ! check_port "$OP_PORT"; then
        ( cd "$OP_HOME" && nohup "${BIN_DIR}/openlist" server >> "${LOG_DIR}/openlist.log" 2>&1 & )
        ok "OpenList 启动指令已下发 (127.0.0.1:${OP_PORT})"
    else
        warn "OpenList 已在运行或二进制缺失"
    fi

    if [ -x "${BIN_DIR}/grammer-hub-server" ] && ! check_port "$HUB_PORT"; then
        ( cd "$NAS_DIR" && nohup "${BIN_DIR}/grammer-hub-server" >> "${LOG_DIR}/hub.log" 2>&1 & )
        ok "grammer-hub-server 启动指令已下发 (0.0.0.0:${HUB_PORT})"
    else
        warn "hub 已在运行或二进制缺失"
    fi

    info "等待 3 秒进行自检 ..."
    sleep 3
    return 0
}

self_check() {
    hr
    info "端口自检 ..."
    local all_ok=1

    if wait_port "$OP_PORT" 15; then
        ok "${OP_PORT}  (OpenList) 监听正常"
    else
        err "${OP_PORT}  (OpenList) 未监听，请查看 ${LOG_DIR}/openlist.log"
        all_ok=0
    fi

    if wait_port "$HUB_PORT" 15; then
        ok "${HUB_PORT}  (HUB HTTP) 监听正常"
    else
        err "${HUB_PORT}  (HUB HTTP) 未监听，请查看 ${LOG_DIR}/hub.log"
        all_ok=0
    fi

    if wait_port "$HUB_TLS_PORT" 20; then
        ok "${HUB_TLS_PORT} (HUB HTTPS/TLS1.3) 监听正常"
    else
        err "${HUB_TLS_PORT} (HUB HTTPS) 未监听，请查看 ${LOG_DIR}/hub.log"
        all_ok=0
    fi

    [ "$all_ok" = "1" ] && ok "全部端口自检通过" || warn "部分端口异常，请按上方日志排查"
    hr
    return 0
}

compute_fingerprint() {
    CERT_FILE="${TLS_DIR}/server.crt"
    CERT_FP=""
    CERT_FP_PRETTY=""

    local i=0
    while [ "$i" -lt 20 ]; do
        [ -f "$CERT_FILE" ] && break
        i=$((i + 1))
        sleep 1
    done

    if [ ! -f "$CERT_FILE" ]; then
        warn "未找到证书 ${CERT_FILE}，跳过指纹计算"
        return 0
    fi

    if ! command -v openssl >/dev/null 2>&1; then
        warn "openssl 不可用，无法计算证书指纹"
        return 0
    fi

    CERT_FP="$(openssl x509 -in "$CERT_FILE" -outform DER 2>/dev/null \
        | sha256sum 2>/dev/null | awk '{print $1}')"

    if [ -z "$CERT_FP" ]; then
        warn "证书解析失败，请确认 ${CERT_FILE} 为有效 PEM"
        return 0
    fi

    CERT_FP_PRETTY="$(build_fp_pretty "$CERT_FP" | tr 'a-f' 'A-F')"
    return 0
}

detect_lan_ip() {
    LAN_IP=""
    LAN_IP="$(get_prop dhcp.wlan0.ipaddress)"
    if [ -z "$LAN_IP" ]; then
        LAN_IP="$(get_prop dhcp.eth0.ipaddress)"
    fi
    if [ -z "$LAN_IP" ]; then
        LAN_IP="$(ip -4 addr show 2>/dev/null | awk '/inet /{print $2}' | cut -d/ -f1 | grep -v 127.0.0.1 | head -n1)"
    fi
    if [ -z "$LAN_IP" ]; then
        LAN_IP="127.0.0.1"
    fi
    return 0
}

print_summary() {
    detect_lan_ip

    local connect_domain="未配置（可稍后在 nas.env 中补填 DDNS_HOSTNAME）"
    if [ -n "${DDNS_HOSTNAME:-}" ] && [ "${DDNS_PROVIDER:-skip}" != "skip" ]; then
        connect_domain="https://${DDNS_HOSTNAME}:${HUB_TLS_PORT}"
    elif [ -n "${PUBLIC_V6:-}" ]; then
        connect_domain="https://[${PUBLIC_V6}]:${HUB_TLS_PORT}"
    fi

    say ""
    printf '%s\n' "${C_GREEN}${C_BOLD}"
    say "  ============================================================"
    say "     ${APP_NAME} v${VERSION}  部署完成  (免 Root · 全功能)"
    say "  ============================================================"
    printf '%s\n' "${C_RESET}"

    say "  设备品牌   : ${DEV_FAMILY}  (${BRAND_DISP})"
    say "  CPU 架构   : ${ARCH}"
    if [ "$HAS_ROOT" = "1" ]; then
        say "  Root 状态  : 已 Root"
    else
        say "  Root 状态  : 未 Root —— 全部核心功能可用"
    fi
    hr

    say "  局域网 HUB  : http://${LAN_IP}:${HUB_PORT}"
    say "  OpenList    : http://127.0.0.1:${OP_PORT}   (仅本机，公网不可直连)"
    say "  公网直连    : ${connect_domain}"
    say "  放行端口    : TCP ${HUB_TLS_PORT}   (TLS 1.3，光猫/路由仅需放行此一个端口)"
    hr

    if [ -n "${CERT_FP:-}" ]; then
        say "  ${C_BOLD}证书 SHA-256 指纹 (64 位):${C_RESET}"
        say "  ${C_MAGENTA}${CERT_FP}${C_RESET}"
        say "  分段显示:"
        say "  ${C_CYAN}${CERT_FP_PRETTY}${C_RESET}"
        say "  证书路径: ${TLS_DIR}/server.crt"
    else
        say "  证书指纹   : 未获取（服务首次签发自签证书后可重跑本脚本）"
    fi
    hr

    say "  ${C_BOLD}HUB_API_TOKEN${C_RESET}   : ${HUB_API_TOKEN:-（读取失败）}"
    say "  ${C_BOLD}HUB_HMAC_SECRET${C_RESET} : ${HUB_HMAC_SECRET:-（读取失败）}"
    say "  ${C_BOLD}OpenList 账号${C_RESET}     : ${OPENLIST_USER:-admin} / ${OPENLIST_PASS:-（见控制台输出）}"
    hr

    say "  配置文件   : ${NAS_DIR}/nas.env   (chmod 600)"
    say "  守护进程   : ${NAS_DIR}/nas-watchdog.sh"
    say "  开机自启   : ~/.termux/boot/start-nas.sh   (需安装 Termux:Boot App)"
    say "  运行日志   : ${LOG_DIR}/hub.log 与 ${LOG_DIR}/openlist.log"
    say ""
}

# ---------------------------------------------------------------------------
# 12. 品牌专属免 Root 防杀后台指引 + Android 12+ 幽灵进程解除
# ---------------------------------------------------------------------------
print_brand_guide() {
    hr
    say "${C_BOLD}【${DEV_FAMILY} 专属免 Root 防杀后台设置】${C_RESET}"

    case "$DEV_FAMILY" in
        XIAOMI)
            say "  1) 设置 > 应用设置 > 应用管理 > Termux > 省电策略 = 无限制"
            say "  2) 同页 > 自启动 = 允许（若有"关联启动"也一并允许）"
            say "  3) 安全中心 > 电池与性能 > 应用智能省电 > Termux = 无限制"
            say "  4) 最近任务卡片下拉锁定 Termux，避免一键清理误杀"
            ;;
        OPPO)
            say "  1) 设置 > 电池 > 应用耗电管理 > Termux = 允许后台运行"
            say "  2) 设置 > 应用管理 > Termux > 自启动 = 允许"
            say "  3) 最近任务卡片锁定 Termux（下拉显示小锁图标）"
            say "  4) 若安装"应用速冻"，请将 Termux 加入白名单"
            ;;
        VIVO)
            say "  1) 设置 > 电池 > 后台耗电管理 > Termux = 允许后台高耗电"
            say "  2) i管家 > 应用管理 > 自启动管理 > Termux = 允许"
            say "  3) 设置 > 应用管理 > Termux > 权限 > 后台弹出界面可选开启"
            say "  4) 最近任务卡片下滑加锁 Termux"
            ;;
        HUAWEI)
            say "  1) 设置 > 应用 > 应用启动管理 > Termux = 手动管理（三项全部开启）"
            say "  2) 设置 > 电池 > 更多电池设置 > 休眠保持网络连接 = 始终"
            say "  3) 手机管家 > 应用启动管理 > 关闭 Termux 的"自动管理""
            say "  4) 最近任务卡片右上角图钉固定 Termux"
            ;;
        SAMSUNG)
            say "  1) 设置 > 电池与设备保养 > 电池 > 后台使用限制"
            say "      > 从"休眠应用"与"深度休眠应用"中排除 Termux"
            say "  2) 设置 > 应用 > Termux > 电池 = 无限制"
            say "  3) 关闭"自适应电池"对 Termux 的影响（加入白名单）"
            ;;
        *)
            say "  1) 设置 > 应用 > Termux > 电池 > 无限制 / 不优化"
            say "  2) 设置 > 电池 > 电池优化 > 所有应用 > Termux = 不优化"
            say "  3) 最近任务卡片锁定 Termux"
            say "  4) 若为 Pixel / 原生系统，请关闭"自适应电池"对该应用的休眠"
            ;;
    esac

    hr
    say "${C_BOLD}【Android 12+ 幽灵进程 (Phantom Process) 解除命令】${C_RESET}"
    say "  Android 12 起系统会限制父进程的子进程数量，Termux 多服务易被误杀。"
    say "  在电脑上用 ADB 连接手机后执行（只需一次，重启不会丢）："
    say ""
    say "  ${C_CYAN}adb shell settings put global settings_enable_monitor_phantom_procs false${C_RESET}"
    say "  ${C_CYAN}adb shell device_config put activity_manager max_phantom_processes 2147483647${C_RESET}"
    say ""
    say "  验证是否生效："
    say "  ${C_CYAN}adb shell device_config get activity_manager max_phantom_processes${C_RESET}"
    say "  ${C_CYAN}adb shell settings get global settings_enable_monitor_phantom_procs${C_RESET}"
    say ""
    say "  ${C_GREEN}提示：以上命令仅关闭系统对 Termux 子进程的误杀机制，不影响免 Root 可行性与系统安全。${C_RESET}"
    hr
}

# ---------------------------------------------------------------------------
# 13. 主流程
# ---------------------------------------------------------------------------
main() {
    banner
    check_env
    report_device
    switch_tuna
    install_pkgs
    setup_storage
    resolve_assets
    install_binaries
    init_openlist
    configure_ddns
    configure_wol
    write_env
    deploy_watchdog
    deploy_boot
    apply_v6_guard
    no_root_notice
    start_services
    self_check
    compute_fingerprint
    print_summary
    print_brand_guide

    say ""
    say "${C_GREEN}完成。如需重跑本脚本，直接执行： bash auto-setup-android.sh${C_RESET}"
    say "${C_YELLOW}若需查看实时日志： tail -f ${LOG_DIR}/hub.log${C_RESET}"
    say ""
    return 0
}

main "$@"
exit 0
