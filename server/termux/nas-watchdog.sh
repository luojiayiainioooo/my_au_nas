#!/data/data/com.termux/files/usr/bin/bash
# Termux 守护与安装器共用的运行约定。被安装器加载时只定义函数，不执行巡检。
# 服务根与可执行文件目录由启动者确定，不能被 nas.env 中的路径重定向。

valid_port() {
    [[ $1 =~ ^[1-9][0-9]{0,4}$ ]] && (( $1 <= 65535 ))
}

# nas.env 是数据，不是脚本。仅导入服务确实需要的键，拒绝重复、空密钥及控制字符。
# 兼容旧版缺少非敏感默认项的文件；不自动补写或执行其中的命令。
load_nas_env() {
    local file="$NAS_DIR/nas.env" key value line seen=' '
    [[ -f $file && ! -L $file && -r $file ]] || return 1
    chmod 600 "$file" || return 1
    HUB_API_TOKEN="" HUB_HMAC_SECRET=""
    DDNS_TOKEN="" DDNS_HOSTNAME="" DDNS_ZONE_ID="" DDNS_PROVIDER=skip
    HUB_PORT=5245 HUB_TLS_PORT=29443 OPENLIST_LOCAL_PORT=5244 OPENLIST_LOCAL_ONLY=1
    OPENLIST_ADDRESS=127.0.0.1 NAS_V6_GUARD=0 STRICT_HMAC=1
    while IFS= read -r line || [[ -n $line ]]; do
        case "$line" in ''|'#'*) continue ;; esac
        [[ $line == *=* && $line != *[[:cntrl:]]* ]] || return 1
        key=${line%%=*}
        value=${line#*=}
        case "$key" in
            HUB_API_TOKEN|HUB_HMAC_SECRET|HUB_PORT|HUB_TLS_PORT|STRICT_HMAC|NAS_V6_GUARD|\
            OPENLIST_LOCAL_ONLY|OPENLIST_LOCAL_PORT|OPENLIST_ADDRESS|\
            DDNS_PROVIDER|DDNS_HOSTNAME|DDNS_ZONE_ID|DDNS_TOKEN|\
            PC_LAN_IP|PC_MAC|PC_SSH_PORT|PC_SLEEP_USER|UU_BUFFER_SEC) ;;
            *) continue ;;
        esac
        [[ $seen != *" $key "* ]] || return 1
        seen+="$key "
        export "$key=$value"
    done < "$file"
    valid_port "$HUB_PORT" && valid_port "$HUB_TLS_PORT" || return 1
    [[ $HUB_PORT != "$HUB_TLS_PORT" && $HUB_PORT != 5244 && $HUB_TLS_PORT != 5244 &&
       $STRICT_HMAC == 1 && $NAS_V6_GUARD =~ ^[01]$ && $OPENLIST_LOCAL_ONLY == 1 &&
       $OPENLIST_LOCAL_PORT == 5244 && $OPENLIST_ADDRESS == 127.0.0.1 &&
       $HUB_API_TOKEN =~ ^[A-Za-z0-9._+/=-]{16,}$ && $HUB_HMAC_SECRET =~ ^[A-Za-z0-9._+/=-]{16,}$ &&
       $HUB_API_TOKEN != "$HUB_HMAC_SECRET" ]] || return 1
    if [[ $DDNS_PROVIDER == cloudflare ]]; then
        [[ -n $DDNS_ZONE_ID && -n $DDNS_TOKEN && -n $DDNS_HOSTNAME ]] || return 1
    fi
    export NAS_DIR HUB_PORT HUB_TLS_PORT STRICT_HMAC OPENLIST_LOCAL_ONLY OPENLIST_LOCAL_PORT OPENLIST_ADDRESS
    export SSL_CERT_FILE="$PREFIX/etc/tls/cert.pem" GOGC=30 GOMEMLIMIT=24MiB
    [[ -s $SSL_CERT_FILE ]]
}

# 不用 sed 猜测或修改用户已有配置。非回环、额外 HTTPS 监听和损坏的配置均拒绝启动。
validate_openlist() {
    local data="$NAS_DIR/openlist-data"
    [[ -d $data && ! -L $data && -f $data/config.json && ! -L $data/config.json ]] &&
        jq -e '.scheme | .address == "127.0.0.1" and .http_port == 5244 and
               ((.https_port // -1) == -1)' "$data/config.json" >/dev/null
}

# 仅显式启用 Root 规则的部署调用 su。交给 Root 的唯一变量必须先严格校验。
# 用 --noflush 事务只重建专用链，不清空 INPUT 或其它应用的规则。
# 回环、已建立连接和 IPv6 必需控制报文交还系统处理；新入站 TCP 仅放行 TLS。
apply_v6_guard() {
    [[ $NAS_V6_GUARD == 1 ]] || return 0
    valid_port "$HUB_TLS_PORT" || return 1
    timeout 20 su -c "
        set -e
        ip6tables-restore --noflush <<'RULES'
*filter
:NAS_V6_GUARD - [0:0]
-F NAS_V6_GUARD
-A NAS_V6_GUARD -i lo -j RETURN
-A NAS_V6_GUARD -m conntrack --ctstate ESTABLISHED,RELATED -j RETURN
-A NAS_V6_GUARD -p ipv6-icmp -j RETURN
-A NAS_V6_GUARD -p tcp --dport $HUB_TLS_PORT -j RETURN
-A NAS_V6_GUARD -j DROP
COMMIT
RULES
        ip6tables -C INPUT -j NAS_V6_GUARD 2>/dev/null || ip6tables -I INPUT 1 -j NAS_V6_GUARD
        ip6tables -C NAS_V6_GUARD -p tcp --dport $HUB_TLS_PORT -j RETURN
        ip6tables -S NAS_V6_GUARD | tail -n 1 | grep -qx -- '-A NAS_V6_GUARD -j DROP'
    "
}

# 保留同一文件的 inode，常驻服务已打开的日志描述符才能继续写入可见文件。
trim_log() {
    local f=$1 size tail_text
    [[ -f $f && ! -L $f ]] || return 0
    size=$(wc -c < "$f") || return 1
    if (( size > 2097152 )); then
        tail_text=$(tail -c 131072 "$f" | tail -n 300) || return 1
        printf '%s\n' "$tail_text" > "$f"
    fi
}

# 只有已经配置过的 SSH 服务才参与巡检，不为新用户额外开放端口。
ensure_sshd() {
    local cfg=$1 log=$2
    [[ -f $cfg && ! -L $cfg && -x $PREFIX/bin/sshd ]] || return 0
    if ! pgrep -f "sshd .*${cfg##*/}" >/dev/null 2>&1; then
        "$PREFIX/bin/sshd" -f "$cfg" -E "$log" -o LogLevel=INFO 9>&-
    fi
}

# 不向 OpenList 传递 Hub 密钥、DDNS 令牌或管理员口令。首次启动和自愈使用相同工作目录。
ensure_services() {
    validate_openlist || return 1
    if ! pgrep -f "^$BIN_DIR/openlist server --data $NAS_DIR/openlist-data( |$)" >/dev/null; then
        nohup env -i HOME="$HOME" PATH="$PATH" PREFIX="$PREFIX" TMPDIR="$TMPDIR" \
            GOGC=30 GOMEMLIMIT=24MiB SSL_CERT_FILE="$SSL_CERT_FILE" OPENLIST_LOCAL_ONLY=1 \
            "$BIN_DIR/openlist" server --data "$NAS_DIR/openlist-data" \
            </dev/null >> "$LOG_DIR/openlist.log" 2>&1 9>&- &
    fi
    if ! pgrep -f "^$NAS_DIR/grammer-hub-server( |$)" >/dev/null; then
        nohup "$NAS_DIR/grammer-hub-server" </dev/null >> "$LOG_DIR/home-hub.log" 2>&1 9>&- &
    fi
}

watchdog_main() {
    umask 077
    NAS_DIR="${MY_AU_NAS_DIR:-$HOME/nas-service}"
    BIN_DIR="${MY_AU_BIN_DIR:-$HOME/.local/bin}"
    LOG_DIR="$NAS_DIR/logs"
    [[ $NAS_DIR == "$HOME/"* && $BIN_DIR == "$HOME/"* && ! -L $NAS_DIR && ! -L $LOG_DIR ]] || return 1
    cd "$NAS_DIR" && mkdir -p "$LOG_DIR" || return 1
    # 锁由守护进程持有；所有常驻子进程关闭描述符 9，退出后不会遗留死锁。
    exec 9>> "$NAS_DIR/watchdog.lock" || return 1
    flock -n 9 || return 0
    printf '%s\n' "$$" > "$NAS_DIR/watchdog.pid" || return 1
    termux-wake-lock 2>/dev/null || :
    while :; do
        if ! load_nas_env || ! validate_openlist; then
            echo "配置校验失败，拒绝启动服务。" >&2
            return 1
        fi
        [[ ${1:-} != --no-root ]] || NAS_V6_GUARD=0
        if ! apply_v6_guard; then
            echo "IPv6 防火墙应用失败，暂停拉起服务；请核对现有监听。" >&2
        else
            ensure_sshd "$HOME/sshd_wol_config" "$HOME/sshd-wol.log"
            ensure_sshd "$NAS_DIR/sshd_nas_config" "$LOG_DIR/sshd-nas.log"
            if [[ -x $NAS_DIR/grammer-hub-server ]]; then
                ensure_services || return 1
            elif [[ -f $NAS_DIR/suite_manager.py ]]; then
                # 仅旧版无 Rust 网关时使用 Python 套件兜底。
                "$PREFIX/bin/python" "$NAS_DIR/suite_manager.py" ensure 9>&- || :
            fi
        fi
        trim_log "$HOME/sshd-wol.log"
        for name in sshd-nas openlist home-hub adguard mosquitto watchdog; do
            trim_log "$LOG_DIR/$name.log"
        done
        sleep 60 9>&-
    done
}

if [[ ${BASH_SOURCE[0]} == "$0" ]]; then
    watchdog_main "$@"
fi
