#!/data/data/com.termux/files/usr/bin/sh
# OPPO Termux 轻 NAS + 家庭终端统一启动与自愈巡检守护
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

ensure_openlist() {
    OPENLIST_BIN="$HOME_DIR/.local/bin/openlist"
    if [ ! -x "$OPENLIST_BIN" ] && [ -x "$BIN_DIR/openlist" ]; then
        OPENLIST_BIN="$BIN_DIR/openlist"
    fi
    if [ -x "$OPENLIST_BIN" ] && ! pgrep -f "openlist server" >/dev/null 2>&1; then
        nohup "$OPENLIST_BIN" server --data "$NAS_DIR/openlist-data" >> "$LOG_DIR/openlist.log" 2>&1 &
    fi
}

ensure_home_hub() {
    if [ -f "$NAS_DIR/home-hub.py" ] && ! pgrep -f "home-hub.py" >/dev/null 2>&1; then
        nohup "$BIN_DIR/python" "$NAS_DIR/home-hub.py" >> "$LOG_DIR/home-hub.log" 2>&1 &
    fi
}

"$BIN_DIR/termux-wake-lock" 2>/dev/null

while true; do
    ensure_wol_sshd
    ensure_nas_sshd
    ensure_openlist
    ensure_home_hub

    trim_log "$HOME_DIR/sshd-wol.log"
    trim_log "$LOG_DIR/sshd-nas.log"
    trim_log "$LOG_DIR/openlist.log"
    trim_log "$LOG_DIR/home-hub.log"
    sleep 60
done
