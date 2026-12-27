#!/data/data/com.termux/files/usr/bin/bash
# Termux 兼容模式：bash auto-setup-android.sh [--reset] [--show-secrets] [--v6-guard]
# 首装依赖共享存储授权。重跑分别保护 nas.env 与 openlist-data，绝不删除网盘数据库或文件。
# AUTO_YES=1 跳过交互；DDNS_PROVIDER、DDNS_HOSTNAME、DDNS_TOKEN、DDNS_ZONE_ID 可预置。
# 默认仅展示脱敏 JSON；仅本人在可信终端显式要求时输出配对凭据。
set +x
set -o pipefail
umask 077

GH_REPO_HUB="luojiayiainioooo/my_au_nas"
GH_REPO_OPENLIST="OpenListTeam/OpenList"
AUTO_YES="${AUTO_YES:-0}"
NAS_DIR="${NAS_DIR:-$HOME/nas-service}"
BIN_DIR="${BIN_DIR:-$HOME/.local/bin}"
NAS_STORAGE="/storage/emulated/0/NAS"
OP_DATA="$NAS_DIR/openlist-data"
HUB_BIN="$NAS_DIR/grammer-hub-server"
LOG_DIR="$NAS_DIR/logs"
TLS_DIR="$NAS_DIR/tls"
WATCHDOG="$NAS_DIR/nas-watchdog.sh"
HUB_PORT="${HUB_PORT:-5245}"
HUB_TLS_PORT="${HUB_TLS_PORT:-29443}"
DDNS_PROVIDER="${DDNS_PROVIDER:-}"
DDNS_HOSTNAME="${DDNS_HOSTNAME:-}"
DDNS_TOKEN="${DDNS_TOKEN:-}"
DDNS_ZONE_ID="${DDNS_ZONE_ID:-}"
PC_LAN_IP="${PC_LAN_IP:-}"
PC_MAC="${PC_MAC:-}"
RESET=0 SHOW_SECRETS=0 NO_ROOT=0 ENABLE_GUARD=0
NEW_ENV=0 NEW_DATA=0 OPENLIST_PASS="" STAGE=""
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
# 生成 64 位十六进制高熵密钥。Fail-Closed：无任何可靠熵源时直接退出，
# 严禁回退到固定常量或可预测值（如时间戳哈希）。
gen_secret() {
    local s
    # 管道的每一段都必须成功，短读或格式错误也视为失败。
    if ! s=$(openssl rand -hex 32 2>/dev/null) || [[ ! $s =~ ^[[:xdigit:]]{64}$ ]]; then
        s=$(od -An -N32 -tx1 -v /dev/urandom 2>/dev/null | tr -d ' \n') || return 1
    fi
    [[ $s =~ ^[[:xdigit:]]{64}$ ]] || return 1
    printf '%s' "$s"
}

die() { err "$*"; exit 1; }

parse_args() {
    for arg in "$@"; do
        case "$arg" in
            --reset) RESET=1 ;;
            --show-secrets) SHOW_SECRETS=1 ;;
            --no-root) NO_ROOT=1 ;;
            --v6-guard) ENABLE_GUARD=1 ;;
            --help) say "用法：bash auto-setup-android.sh [--reset] [--show-secrets] [--v6-guard | --no-root]"; exit 0 ;;
            *) die "未知参数，请使用 --help" ;;
        esac
    done
    (( ! NO_ROOT || ! ENABLE_GUARD )) || die "免 Root 与防火墙选项冲突"
    (( ! SHOW_SECRETS )) || [[ -t 1 ]] || die "明文配置仅可在交互终端显示"
}

ask_val() {
    local var=$1 label=$2 val=""
    [[ $AUTO_YES != 1 && -t 0 && -z ${!var} ]] || return 0
    printf '%s' "$label"
    if [[ $var == DDNS_TOKEN ]]; then
        IFS= read -rs val || return 1
        printf '\n'
    else
        IFS= read -r val || return 1
    fi
    printf -v "$var" '%s' "$val"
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
        *)                    ARCH="unknown" ;;
    esac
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
    detect_public_v6

    case "$DEV_FAMILY" in
        XIAOMI)  BRAND_DISP="小米 / 红米 / POCO  (HyperOS / MIUI)" ;;
        OPPO)    BRAND_DISP="OPPO / 一加 / realme  (ColorOS)" ;;
        VIVO)    BRAND_DISP="vivo / iQOO  (OriginOS)" ;;
        HUAWEI)  BRAND_DISP="华为 / 荣耀  (HarmonyOS / MagicOS)" ;;
        SAMSUNG) BRAND_DISP="三星  (One UI)" ;;
        *)       BRAND_DISP="原生 AOSP / Pixel / 摩托罗拉 / 联想" ;;
    esac

    info "设备：$BRAND_DISP / $ARCH"
    [[ $ARCH == aarch64 ]] || die "当前 CI 仅提供 aarch64 产物"
}

# 先记录两个独立的存在性标记，再建目录。不能把安装器刚建立的空目录当成旧数据。
prepare_layout() {
    [[ -n $HOME ]] || die "缺少 Termux HOME"
    local path
    for path in "$NAS_DIR" "$BIN_DIR"; do
        [[ $path == "$HOME/"* && $path =~ ^[A-Za-z0-9._/-]+$ && $path != *'/..'* &&
           ! -L $path && $(realpath -m "$path") == "$path" ]] || die "服务目录必须是 HOME 下的独立实际路径"
    done
    for path in "$OP_DATA" "$NAS_DIR/nas.env" "$NAS_DIR/openlist-admin.pass" "$NAS_DIR/.install.lock" \
                "$LOG_DIR" "$TLS_DIR" "$WATCHDOG" "$HUB_BIN" "$BIN_DIR/openlist" "$OP_DATA/config.json"; do
        [[ ! -L $path ]] || die "拒绝通过符号链接安装"
    done
    mkdir -p "$NAS_DIR" "$BIN_DIR" "$LOG_DIR" "$TLS_DIR" "$HOME/.termux/boot" || die "目录创建失败"
    chmod 700 "$NAS_DIR" || die "服务目录权限设置失败"
    command -v flock >/dev/null || pkg install -y util-linux || die "缺少 flock"
    exec 8>> "$NAS_DIR/.install.lock" || die "无法打开安装锁"
    flock -n 8 || die "已有安装器运行中"
    STAGE=$(mktemp -d "$NAS_DIR/.setup.XXXXXXXX") || die "无法创建私有暂存目录"
    # 清理范围仅限本次 mktemp 的已知文件，不递归删除用户目录。
    trap 'rm -f -- "$STAGE"/{watchdog,hub,openlist,archive,env,config,pass,boot}; rmdir -- "$STAGE" 2>/dev/null || :' EXIT
    [[ -e $NAS_DIR/nas.env ]] || NEW_ENV=1
    [[ -e $OP_DATA ]] || NEW_DATA=1
    if (( RESET )); then
        # pgrep 自身异常时也不允许轮换凭据；仅退出码 1 表示未找到相关进程。
        local rc
        pgrep -f 'nas-watchdog[.]sh|grammer-hub-server|openlist server' >/dev/null
        rc=$?
        if (( rc != 1 )); then
            die "--reset 前请自行停止看门狗与服务，避免运行中的旧凭据和磁盘配置不一致"
        fi
        NEW_ENV=1 NEW_DATA=1
    fi
}

install_pkgs() {
    # 使用用户已配置的 Termux 软件源，重复部署不重写源配置。
    local pair missing=()
    for pair in curl:curl tar:tar jq:jq openssl-tool:openssl procps:pgrep \
                coreutils:timeout termux-tools:termux-wake-lock openssh:sshd; do
        command -v "${pair#*:}" >/dev/null || missing+=("${pair%%:*}")
    done
    [[ -s $PREFIX/etc/tls/cert.pem ]] || missing+=(ca-certificates)
    if (( NO_ROOT )); then
        for pair in aria2:aria2c ffmpeg:ffmpeg mosquitto:mosquitto; do
            command -v "${pair#*:}" >/dev/null || missing+=("${pair%%:*}")
        done
    fi
    if (( ${#missing[@]} )); then
        pkg install -y "${missing[@]}" || die "依赖安装失败"
    fi
    [[ -s $PREFIX/etc/tls/cert.pem ]] || die "系统 CA 文件不可用"
}

setup_storage() {
    if [[ ! -w /storage/emulated/0 && ! -w $NAS_STORAGE ]]; then
        termux-setup-storage || die "无法请求存储授权"
        local i
        for ((i=0; i<30; i++)); do
            [[ -w /storage/emulated/0 || -w $NAS_STORAGE ]] && break
            sleep 1
        done
    fi
    mkdir -p "$NAS_STORAGE"/{Inbox/Downloads,Inbox/Videos,Shared,Media,Backups/Photos} &&
        touch "$NAS_STORAGE/.nomedia" || die "共享存储不可写，请先授权"
}

# 仅走已知仓库的 HTTPS 下载地址；不执行镜像返回的任意 URL 或将错误页当作二进制。
fetch() {
    curl -q --proto '=https' --proto-redir '=https' -fsSL --retry 2 \
        --connect-timeout 10 --max-time 600 "$@"
}

deploy_watchdog() {
    local src=""
    if [[ -n ${BASH_SOURCE[0]:-} ]]; then
        src="$(dirname -- "${BASH_SOURCE[0]}")/termux/nas-watchdog.sh"
    fi
    if [[ -n $src && -f $src && ! -L $src ]]; then
        cp -- "$src" "$STAGE/watchdog" || return 1
    else
        fetch "https://raw.githubusercontent.com/$GH_REPO_HUB/main/server/termux/nas-watchdog.sh" \
            -o "$STAGE/watchdog" || return 1
    fi
    bash -n "$STAGE/watchdog" && grep -q '^apply_v6_guard()' "$STAGE/watchdog" &&
        chmod 700 "$STAGE/watchdog" && mv -fT "$STAGE/watchdog" "$WATCHDOG" || return 1
    # 仅加载配套的函数定义。严禁把用户填写的 nas.env 当作 shell 脚本执行。
    source "$WATCHDOG"
}

install_binaries() {
    local release TAG asset member
    if [[ ! -s $HUB_BIN ]]; then
        release=$(fetch "https://api.github.com/repos/$GH_REPO_HUB/releases/latest") || return 1
        TAG=$(jq -er '.tag_name | select(type == "string")' <<< "$release") || return 1
        [[ $TAG =~ ^[a-zA-Z0-9][a-zA-Z0-9._-]*$ ]] || return 1
        asset="my_au_nas-hub-server-aarch64-${TAG}"
        jq -e --arg name "$asset" '[.assets[] | select(.name == $name)] | length == 1' \
            <<< "$release" >/dev/null || return 1
        fetch "https://github.com/$GH_REPO_HUB/releases/download/$TAG/$asset" -o "$STAGE/hub" &&
            [[ $(head -c 4 "$STAGE/hub") == $'\177ELF' ]] &&
            chmod 700 "$STAGE/hub" && mv -fT "$STAGE/hub" "$HUB_BIN" || return 1
    fi
    if [[ ! -s $BIN_DIR/openlist ]]; then
        fetch "https://github.com/$GH_REPO_OPENLIST/releases/latest/download/openlist-android-arm64.tar.gz" \
            -o "$STAGE/archive" || return 1
        # 只允许唯一的 openlist 条目。解压到标准输出，不让压缩包决定写入路径或创建链接。
        member=$(tar -tzf "$STAGE/archive" | grep -Ex '(\./)?openlist') || return 1
        [[ $member == openlist || $member == ./openlist ]] || return 1
        (ulimit -f 262144 && tar -xOzf "$STAGE/archive" -- "$member" > "$STAGE/openlist") &&
            [[ $(head -c 4 "$STAGE/openlist") == $'\177ELF' ]] &&
            chmod 700 "$STAGE/openlist" && mv -fT "$STAGE/openlist" "$BIN_DIR/openlist" || return 1
    fi
    [[ -f $HUB_BIN && -f $BIN_DIR/openlist ]] && chmod 700 "$HUB_BIN" "$BIN_DIR/openlist"
}

configure_ddns() {
    if [[ -z $DDNS_PROVIDER && $AUTO_YES != 1 && -t 0 ]]; then
        ask_val DDNS_PROVIDER "DDNS：1 dynv6 / 2 cloudflare / 回车跳过：" || return 1
    fi
    case "$DDNS_PROVIDER" in
        1|dynv6) DDNS_PROVIDER=dynv6 ;;
        2|cloudflare) DDNS_PROVIDER=cloudflare ;;
        ''|3|skip) DDNS_PROVIDER=skip DDNS_HOSTNAME="" DDNS_TOKEN="" DDNS_ZONE_ID=""; return 0 ;;
        *) return 1 ;;
    esac
    ask_val DDNS_HOSTNAME "域名：" && ask_val DDNS_TOKEN "DDNS Token（不回显）：" || return 1
    [[ $DDNS_HOSTNAME =~ ^[a-zA-Z0-9.-]+$ && $DDNS_TOKEN =~ ^[a-zA-Z0-9._+/=-]+$ ]] || return 1
    if [[ $DDNS_PROVIDER == cloudflare ]]; then
        ask_val DDNS_ZONE_ID "Cloudflare Zone ID：" && [[ $DDNS_ZONE_ID =~ ^[[:xdigit:]]{32}$ ]] || return 1
    else
        DDNS_ZONE_ID=""
    fi
}

write_env() {
    # 已有配置不拼接、不重写，尤其不能因某个必填字段缺失而静默换密钥。
    if (( ! NEW_ENV )); then
        info "保留已有 nas.env"
        return 0
    fi
    valid_port "$HUB_PORT" && valid_port "$HUB_TLS_PORT" &&
        [[ $HUB_PORT != "$HUB_TLS_PORT" && $HUB_PORT != 5244 && $HUB_TLS_PORT != 5244 ]] || return 1
    configure_ddns || return 1
    ask_val PC_LAN_IP "可选：电脑局域网 IPv4 地址：" || return 1
    if [[ -n $PC_LAN_IP ]]; then
        [[ $PC_LAN_IP =~ ^([0-9]{1,3}\.){3}[0-9]{1,3}$ ]] || return 1
        ask_val PC_MAC "可选：电脑 MAC 地址：" || return 1
    fi
    [[ -z $PC_MAC || $PC_MAC =~ ^([[:xdigit:]]{2}:){5}[[:xdigit:]]{2}$ ]] || return 1
    local token hmac
    token=$(gen_secret) && hmac=$(gen_secret) && [[ -n $token && -n $hmac && $token != "$hmac" ]] || return 1
    cat > "$STAGE/env" <<ENVEOF || return 1
# 本机私有配置，禁止外传。使用 KEY=VALUE，每行一个值，不执行命令。
NAS_DIR=$NAS_DIR
HUB_PORT=$HUB_PORT
HUB_TLS_PORT=$HUB_TLS_PORT
HUB_API_TOKEN=$token
HUB_HMAC_SECRET=$hmac
STRICT_HMAC=1
OPENLIST_LOCAL_ONLY=1
OPENLIST_LOCAL_PORT=5244
OPENLIST_ADDRESS=127.0.0.1
NAS_V6_GUARD=$ENABLE_GUARD
DDNS_PROVIDER=$DDNS_PROVIDER
DDNS_HOSTNAME=$DDNS_HOSTNAME
DDNS_TOKEN=$DDNS_TOKEN
DDNS_ZONE_ID=$DDNS_ZONE_ID
SSL_CERT_FILE=$PREFIX/etc/tls/cert.pem
GOGC=30
GOMEMLIMIT=24MiB
PC_LAN_IP=$PC_LAN_IP
PC_MAC=$PC_MAC
PC_SSH_PORT=22
PC_SLEEP_USER=pc-sleep
UU_BUFFER_SEC=3
ENVEOF
    chmod 600 "$STAGE/env" && mv -fT "$STAGE/env" "$NAS_DIR/nas.env"
}

init_openlist() {
    local jwt pass_file="$NAS_DIR/openlist-admin.pass"
    if (( ! NEW_DATA )); then
        info "保留 OpenList 数据、账号与挂载；不猜测旧密码"
        validate_openlist || return 1
        if [[ -f $pass_file ]]; then
            chmod 600 "$pass_file" && IFS= read -r OPENLIST_PASS < "$pass_file" || return 1
        fi
        return 0
    fi
    jwt=$(gen_secret) && OPENLIST_PASS=$(gen_secret) || return 1
    [[ -n $jwt && -n $OPENLIST_PASS && $jwt != "$OPENLIST_PASS" &&
       $jwt != "$HUB_API_TOKEN" && $jwt != "$HUB_HMAC_SECRET" &&
       $OPENLIST_PASS != "$HUB_API_TOKEN" && $OPENLIST_PASS != "$HUB_HMAC_SECRET" ]] || return 1
    mkdir -p "$OP_DATA" && chmod 700 "$OP_DATA" || return 1
    # 显式重置时只更新鉴权及回环监听字段，保留原数据库路径、驱动和其它用户选项。
    if [[ -f $OP_DATA/config.json ]]; then
        printf '%s' "$jwt" | jq --rawfile jwt /dev/stdin \
            '.jwt_secret=$jwt | .scheme.address="127.0.0.1" | .scheme.http_port=5244 |
             .scheme.https_port=-1 | .scheme.force_https=false' "$OP_DATA/config.json" > "$STAGE/config" || return 1
    else
        cat > "$STAGE/config" <<CFGEOF || return 1
{
  "jwt_secret": "$jwt",
  "token_expires_in": 48,
  "database": {"type":"sqlite3","db_file":"$OP_DATA/data.db","table_prefix":"x_"},
  "scheme": {"address":"127.0.0.1","http_port":5244,"https_port":-1,"force_https":false}
}
CFGEOF
    fi
    chmod 600 "$STAGE/config" && mv -fT "$STAGE/config" "$OP_DATA/config.json" &&
        validate_openlist || return 1
    # 管理员密码不塞进 nas.env，避免无关子进程继承。CLI 输出可能包含密码，不写入日志。
    printf '%s\n' "$OPENLIST_PASS" > "$STAGE/pass" && chmod 600 "$STAGE/pass" || return 1
    (cd "$NAS_DIR" && "$BIN_DIR/openlist" admin set "$OPENLIST_PASS" --data "$OP_DATA") \
        >/dev/null 2>&1 || return 1
    mv -fT "$STAGE/pass" "$pass_file" || return 1
    # 挂载失败后下次只重试未完成的 API 操作，不重设密码、不重复创建根挂载。
    : > "$NAS_DIR/.mount-pending"
}

# 回环请求禁用代理和 curl 用户配置，不跟随重定向。登录口令及授权头均从标准输入读取。
local_request() {
    curl -q --noproxy '*' -fsS --max-time 8 -H 'Content-Type: application/json' "$@"
}

mount_storage() {
    local base="http://127.0.0.1:5244/api" token list body
    [[ -f $NAS_DIR/.mount-pending ]] || return 0
    [[ -n $OPENLIST_PASS ]] || return 1
    token=$(printf '%s' "$OPENLIST_PASS" | jq -Rs '{username:"admin",password:.}' |
        local_request --data-binary @- "$base/auth/login" |
        jq -er 'select(.code == 200) | .data.token | select(type == "string" and length > 0)') || return 1
    [[ $token =~ ^[a-zA-Z0-9._+/=-]+$ ]] || return 1
    list=$(printf 'Authorization: %s\n' "$token" | local_request -H @- "$base/admin/storage/list" |
        jq -e 'select(.code == 200) | .data.content | select(type == "array")') || return 1
    if ! jq -e 'any(.[]; .mount_path == "/")' <<< "$list" >/dev/null; then
        body=$(jq -nc --arg path "$NAS_STORAGE" \
            '{mount_path:"/",driver:"Local",order:0,cache_expiration:30,
              addition:({root_folder_path:$path,thumbnail:false,show_hidden:true}|tojson)}') || return 1
        printf 'Authorization: %s\n' "$token" | local_request -H @- -d "$body" "$base/admin/storage/create" |
            jq -e '.code == 200' >/dev/null || return 1
    else
        info "保留已有根挂载"
    fi
    rm -f -- "$NAS_DIR/.mount-pending"
}

deploy_boot() {
    local boot="$HOME/.termux/boot/start-nas.sh"
    [[ ! -L $boot ]] || return 1
    # 启动文件只含路径和模式，不含凭据；免 Root 入口即使读取旧配置也不请求 su。
    {
        printf '%s\n' '#!/data/data/com.termux/files/usr/bin/bash'
        printf 'export MY_AU_NAS_DIR=%q MY_AU_BIN_DIR=%q\n' "$NAS_DIR" "$BIN_DIR"
        printf 'nohup %q %s </dev/null >>%q 2>&1 &\n' "$WATCHDOG" "$WD_MODE" "$LOG_DIR/watchdog.log"
    } > "$STAGE/boot" && chmod 700 "$STAGE/boot" && mv -fT "$STAGE/boot" "$boot"
}

# Android 可能禁止读取 /proc/net/tcp。实际连接三个回环端口，鉴权端点返回 401/404 也表示 HTTP 已应答。
# -k 只用于无凭据的本机 TLS 握手探针，不作为客户端的证书信任依据。
self_check() {
    local url i
    validate_openlist || return 1
    for url in "http://127.0.0.1:5244/" "http://127.0.0.1:$HUB_PORT/" "https://127.0.0.1:$HUB_TLS_PORT/"; do
        for ((i=0; i<15; i++)); do
            if curl -q --noproxy '*' -ks --connect-timeout 1 --max-time 2 \
                --output /dev/null "$url"; then
                break
            fi
            sleep 1
        done
        if (( i == 15 )); then
            err "监听自检失败：$url"
            return 1
        fi
    done
    ok "OpenList、Hub HTTP、Hub HTTPS 均已应答"
}

print_summary() {
    local lan host fp="" token='***' hmac='***' pass='***'
    lan=$(get_prop dhcp.wlan0.ipaddress) || lan=""
    if [[ -z $lan ]]; then
        lan=$(ip -4 addr show wlan0 2>/dev/null | awk '/inet / && !ip {split($2,a,"/"); ip=a[1]} END{print ip}') || lan=""
    fi
    host=$DDNS_HOSTNAME
    [[ $DDNS_PROVIDER != skip ]] || host=""
    if [[ -f $TLS_DIR/server.crt ]]; then
        fp=$(openssl x509 -in "$TLS_DIR/server.crt" -noout -sha256 -fingerprint 2>/dev/null) || fp=""
        fp=${fp#*=}
    fi
    if (( SHOW_SECRETS )); then
        [[ -t 1 ]] || return 1
        token=$HUB_API_TOKEN hmac=$HUB_HMAC_SECRET pass=$OPENLIST_PASS
        warn "以下配置含明文凭据，不要截图、录屏或转发"
        [[ -n $pass ]] || warn "旧密码未托管，请在客户端手动填写，不要重置现有账号"
    else
        info "以下客户端 JSON 已脱敏，不能直接导入。本人在可信终端使用 --show-secrets 查看。"
    fi
    [[ -n $fp ]] || warn "未读到证书指纹，请通过可信渠道核对后再配对"
    # 用标准输入而非进程参数传递敏感值；所有字符串由 jq 处理转义。
    printf '%s\n' "$token" "$hmac" "$pass" | jq -Rn --arg lan "$lan" --arg host "$host" \
        --argjson http "$HUB_PORT" --argjson tls "$HUB_TLS_PORT" --arg cert "$fp" \
        '[inputs] as $s | {terminalName:"My Home NAS",pcName:"Windows 电脑",lanHost:$lan,
         publicHost:$host,hubPort:$http,hubTlsPort:$tls,hubToken:$s[0],hubHmacSecret:$s[1],
         nasPort:5244,nasUsername:"admin",nasPassword:$s[2],certSha256:$cert}' || return 1
    say "本机 OpenList：127.0.0.1:5244；Hub HTTP：$HUB_PORT；公网仅按需放行 TCP $HUB_TLS_PORT"
    say "私有配置：$NAS_DIR/nas.env；日志：$LOG_DIR/openlist.log、$LOG_DIR/home-hub.log"
}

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
}

main() {
    parse_args "$@"
    report_device
    [[ $PREFIX == /data/data/com.termux/files/usr && -d $PREFIX ]] || die "请在 Termux 中运行"
    install_pkgs
    prepare_layout
    deploy_watchdog || die "无法部署统一看门狗"
    if (( ! NEW_DATA )); then
        validate_openlist || die "已有 OpenList 配置不满足回环限制或不完整，已保留原文件，请先核查"
    fi
    setup_storage
    install_binaries || die "下载、解压或二进制校验失败"
    write_env || die "凭据生成或配置校验失败，拒绝继续"
    load_nas_env || die "nas.env 校验失败，拒绝使用空凭据或弱化安全设置"
    WD_MODE=""
    if (( NO_ROOT )); then
        NAS_V6_GUARD=0
        WD_MODE=--no-root
    elif (( ENABLE_GUARD )) && [[ $NAS_V6_GUARD != 1 ]]; then
        die "保留现有配置，请核对 nas.env 中的 NAS_V6_GUARD 开关"
    fi
    init_openlist || die "OpenList 初始化或回环检查失败"
    apply_v6_guard || die "NAS_V6_GUARD 应用失败，未启动服务"
    # 已运行的实例由文件锁保护；不使用 pkill，不强行重启旧服务。
    MY_AU_NAS_DIR="$NAS_DIR" MY_AU_BIN_DIR="$BIN_DIR" nohup "$WATCHDOG" $WD_MODE \
        </dev/null >> "$LOG_DIR/watchdog.log" 2>&1 8>&- &
    self_check || die "自检未通过，详见 $LOG_DIR"
    mount_storage || die "OpenList 登录或挂载失败，修复后重跑，无须重置"
    deploy_boot || die "Termux:Boot 启动项写入失败"
    print_summary || die "客户端 JSON 生成失败"
    print_brand_guide
    ok "Termux 部署完成；开机自启需要 Termux:Boot。"
}

main "$@"
