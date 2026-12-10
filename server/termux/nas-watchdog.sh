#!/data/data/com.termux/files/usr/bin/sh
# my_au_nas Termux 轻 NAS + 纯 Rust 中枢统一启动与自愈巡检守护
HOME_DIR="/data/data/com.termux/files/home"
BIN_DIR="/data/data/com.termux/files/usr/bin"
NAS_DIR="$HOME_DIR/nas-service"
LOG_DIR="$NAS_DIR/logs"
PID_FILE="$NAS_DIR/watchdog.pid"

mkdir -p "$LOG_DIR"

# 防重入
if [ -f "$PID_FILE" ]; then
    OLD_PID=$(cat "$PID_FILE" 2>/dev/null)
    if [ -n "$OLD_PID" ] && kill -0 "$OLD_PID" 2>/dev/null; then
        exit 0
    fi
fi
echo $$ > "$PID_FILE"

trim_log() {
    f="$1"
    if [ -f "$f" ]; then
        sz=$(wc -c < "$f" 2>/dev/null || echo 0)
        if [ "$sz" -gt 2097152 ]; then
            tail -n 300 "$f" > "${f}.tmp" && mv "${f}.tmp" "$f"
        fi
    fi
}

ensure_wol_sshd() {
    if ! pgrep -f "sshd_wol_config" >/dev/null 2>&1; then
        "$BIN_DIR/sshd" -f "$HOME_DIR/sshd_wol_config" -E "$HOME_DIR/sshd-wol.log" -o LogLevel=VERBOSE
    fi
}

ensure_nas_sshd() {
    if [ -f "$NAS_DIR/sshd_nas_config" ] && ! pgrep -f "sshd_nas_config" >/dev/null 2>&1; then
        "$BIN_DIR/sshd" -f "$NAS_DIR/sshd_nas_config" -E "$LOG_DIR/sshd-nas.log" -o LogLevel=INFO
    fi
}

ensure_ipv6_firewall() {
    if [ -f "$NAS_DIR/nas.env" ] && grep -q '^OPENLIST_LOCAL_ONLY=1' "$NAS_DIR/nas.env" 2>/dev/null; then
        TLS_PORT=$(grep -E '^HUB_TLS_PORT=' "$NAS_DIR/nas.env" 2>/dev/null | tail -n 1 | cut -d= -f2 | tr -dc '0-9')
        [ -z "$TLS_PORT" ] && TLS_PORT=29443
        su -c "
            ip6tables -N NAS_V6_GUARD 2>/dev/null || ip6tables -F NAS_V6_GUARD
            ip6tables -A NAS_V6_GUARD -i lo -j RETURN
            ip6tables -A NAS_V6_GUARD -m conntrack --ctstate ESTABLISHED,RELATED -j RETURN
            ip6tables -A NAS_V6_GUARD -p ipv6-icmp -j RETURN
            ip6tables -A NAS_V6_GUARD -s fe80::/10 -j RETURN
            ip6tables -A NAS_V6_GUARD -s fc00::/7 -j RETURN
            ip6tables -A NAS_V6_GUARD -p tcp --dport $TLS_PORT -j RETURN
            ip6tables -A NAS_V6_GUARD -j DROP
            ip6tables -C INPUT -j NAS_V6_GUARD 2>/dev/null || ip6tables -I INPUT 1 -j NAS_V6_GUARD
        " 2>/dev/null || true
    fi
}

ensure_openlist() {
    [ -f "$NAS_DIR/nas.env" ] && chmod 600 "$NAS_DIR/nas.env" 2>/dev/null || true
    if [ -f "$NAS_DIR/nas.env" ] && grep -q '^OPENLIST_LOCAL_ONLY=1' "$NAS_DIR/nas.env" 2>/dev/null; then
        OL_CFG="$NAS_DIR/openlist-data/config.json"
        if [ -f "$OL_CFG" ] && grep -q '"address":[[:space:]]*"0.0.0.0"' "$OL_CFG" 2>/dev/null; then
            sed -i 's/"address":[[:space:]]*"0.0.0.0"/"address": "127.0.0.1"/g' "$OL_CFG" 2>/dev/null || true
        fi
    fi
    OPENLIST_BIN="$HOME_DIR/.local/bin/openlist"
    if [ ! -x "$OPENLIST_BIN" ] && [ -x "$BIN_DIR/openlist" ]; then
        OPENLIST_BIN="$BIN_DIR/openlist"
    fi
    if [ -x "$OPENLIST_BIN" ] && ! pgrep -f "openlist server" >/dev/null 2>&1; then
        GOGC=30 GOMEMLIMIT=24MiB nohup "$OPENLIST_BIN" server --data "$NAS_DIR/openlist-data" >> "$LOG_DIR/openlist.log" 2>&1 &
    fi
}

ensure_home_hub() {
    RUST_HUB="$NAS_DIR/grammer-hub-server"
    if [ -x "$RUST_HUB" ]; then
        if ! pgrep -f "grammer-hub-server" >/dev/null 2>&1; then
            nohup "$RUST_HUB" >> "$LOG_DIR/home-hub.log" 2>&1 &
        fi
    elif [ -f "$NAS_DIR/home-hub.py" ] && ! pgrep -f "home-hub.py" >/dev/null 2>&1; then
        nohup "$BIN_DIR/python" "$NAS_DIR/home-hub.py" >> "$LOG_DIR/home-hub.log" 2>&1 &
    fi
}

ensure_suite_services() {
    # Rust 中枢内置 60s 异步套件自愈守护；仅在未启用 Rust 中枢时回退脚本检测
    if [ ! -x "$NAS_DIR/grammer-hub-server" ] && [ -f "$NAS_DIR/suite_manager.py" ]; then
        "$BIN_DIR/python" "$NAS_DIR/suite_manager.py" ensure >/dev/null 2>&1 || true
    fi
}

"$BIN_DIR/termux-wake-lock" 2>/dev/null

while true; do
    ensure_wol_sshd
    ensure_nas_sshd
    ensure_ipv6_firewall
    ensure_openlist
    ensure_home_hub
    ensure_suite_services

    trim_log "$HOME_DIR/sshd-wol.log"
    trim_log "$LOG_DIR/sshd-nas.log"
    trim_log "$LOG_DIR/openlist.log"
    trim_log "$LOG_DIR/home-hub.log"
    trim_log "$LOG_DIR/adguard.log"
    trim_log "$LOG_DIR/navidrome.log"
    trim_log "$LOG_DIR/memos.log"
    trim_log "$LOG_DIR/syncthing.log"
    trim_log "$LOG_DIR/mosquitto.log"
    sleep 60
done
