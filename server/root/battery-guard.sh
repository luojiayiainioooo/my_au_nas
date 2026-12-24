#!/system/bin/sh
# my_au_nas (Android 12-17 · Magisk/KernelSU) 可选 Root 硬件电池保护与无 UI 进程自愈守护
# 安全边界：仅操作 /data 分区与运行时节点，绝不挂载或修改任何系统只读分区

PRIV_DIR="/data/local/tmp/my_au_nas"
mkdir -p "$PRIV_DIR" 2>/dev/null && chown root:root "$PRIV_DIR" 2>/dev/null && chmod 755 "$PRIV_DIR" 2>/dev/null
LOG_FILE="${PRIV_DIR}/oppo-root-guard.log"
STATE_FILE="/data/local/tmp/oppo_battery_guard.json"
POLICY_FILE="${PRIV_DIR}/oppo_battery_policy.json"
PID_FILE="${PRIV_DIR}/oppo-root-guard.pid"
trap ':' USR1

POLICY_ENABLED=1
MAX_CAP=60
MIN_CAP=45
MAX_TEMP=410
INTERVAL=60

log() {
    echo "$(date '+%Y-%m-%d %H:%M:%S') $1" >> "$LOG_FILE"
    # 日志超过 512KB 自动截断防占空间
    if [ -f "$LOG_FILE" ]; then
        sz=$(wc -c < "$LOG_FILE" 2>/dev/null || echo 0)
        if [ "$sz" -gt 524288 ]; then
            tail -n 200 "$LOG_FILE" > "${LOG_FILE}.tmp" && mv "${LOG_FILE}.tmp" "$LOG_FILE"
        fi
    fi
}

# 防止重复启动多个守护实例（校验通过即抢占 PID，消除开机等待期并发双实例竞态）
if [ -f "$PID_FILE" ]; then
    old_pid=$(cat "$PID_FILE" 2>/dev/null)
    if [ -n "$old_pid" ] && kill -0 "$old_pid" 2>/dev/null; then
        exit 0
    fi
fi
echo $$ > "$PID_FILE"

# 等待系统开机完成
while [ "$(getprop sys.boot_completed)" != "1" ]; do
    sleep 3
done

# 仅使用 Android 标准运行时接口做保活与 WiFi 防休眠优化（不改任何系统分区）
apply_runtime_tuning() {
    /system/bin/device_config set_sync_disabled_for_tests persistent 2>/dev/null
    /system/bin/device_config put activity_manager max_phantom_processes 2147483647 2>/dev/null
    dumpsys deviceidle whitelist +com.termux >/dev/null 2>&1
    dumpsys deviceidle whitelist +com.termux.boot >/dev/null 2>&1
    dumpsys deviceidle whitelist +com.tailscale.ipn >/dev/null 2>&1
    dumpsys deviceidle whitelist +io.github.auconputer.app >/dev/null 2>&1
    dumpsys deviceidle whitelist +io.github.auconputer.hub >/dev/null 2>&1
    cmd appops set com.termux WAKE_LOCK allow >/dev/null 2>&1
    cmd appops set com.termux.boot WAKE_LOCK allow >/dev/null 2>&1
    cmd appops set io.github.auconputer.app WAKE_LOCK allow >/dev/null 2>&1
    cmd appops set io.github.auconputer.app SYSTEM_ALERT_WINDOW allow >/dev/null 2>&1
    cmd appops set io.github.auconputer.hub WAKE_LOCK allow >/dev/null 2>&1
    cmd appops set io.github.auconputer.hub SYSTEM_ALERT_WINDOW allow >/dev/null 2>&1
    settings put global wifi_sleep_policy 2 >/dev/null 2>&1
    log "Runtime keep-alive & WiFi tuning applied"
}

# 开机 20 秒后及周期兜底：拉起 Termux NAS 守护与 Hub 独立无 UI :ble 蓝牙桥进程，重启零干预
ensure_nas_and_ble() {
    TERMUX_HOME="/data/data/com.termux/files/home"
    WATCHDOG="$TERMUX_HOME/nas-service/nas-watchdog.sh"
    PROPS="$TERMUX_HOME/.termux/termux.properties"

    if [ -f "$WATCHDOG" ] && ! ps -ef 2>/dev/null | grep -v grep | grep -q "nas-watchdog.sh"; then
        if [ -f "$PROPS" ] && ! grep -q "^allow-external-apps=true" "$PROPS" 2>/dev/null; then
            echo "allow-external-apps=true" >> "$PROPS"
            TERMUX_UID=$(stat -c '%u' "$TERMUX_HOME" 2>/dev/null)
            [ -n "$TERMUX_UID" ] && chown "${TERMUX_UID}:${TERMUX_UID}" "$PROPS" 2>/dev/null
        fi
        am start-foreground-service \
            -n com.termux/.app.RunCommandService \
            -a com.termux.RUN_COMMAND \
            --es com.termux.RUN_COMMAND_PATH "$WATCHDOG" \
            --ez com.termux.RUN_COMMAND_BACKGROUND true >/dev/null 2>&1
        log "BOOT_RESCUE: triggered Termux RunCommandService for nas-watchdog.sh"
    fi

    # 独立无 UI :ble 蓝牙桥接进程自愈（不唤起主界面，仅占 ~15-25 MB 内存）
    if pm path io.github.auconputer.hub >/dev/null 2>&1 && ! ps -ef 2>/dev/null | grep -v grep | grep -q "io.github.auconputer.hub:ble"; then
        am start-foreground-service \
            -n io.github.auconputer.hub/io.github.auconputer.app.service.BleBridgeService >/dev/null 2>&1
        log "BOOT_RESCUE: started io.github.auconputer.hub:ble headless service"
    fi
}

reload_battery_policy() {
    POLICY_ENABLED=1
    MIN_CAP=45
    MAX_CAP=60
    MAX_TEMP=410
    if [ -f "$POLICY_FILE" ]; then
        if grep -q '"enabled"[[:space:]]*:[[:space:]]*false' "$POLICY_FILE" 2>/dev/null; then
            POLICY_ENABLED=0
        fi
        v_min=$(sed -n 's/.*"min_cap"[[:space:]]*:[[:space:]]*\([0-9][0-9]*\).*/\1/p' "$POLICY_FILE" 2>/dev/null | head -n 1)
        v_max=$(sed -n 's/.*"max_cap"[[:space:]]*:[[:space:]]*\([0-9][0-9]*\).*/\1/p' "$POLICY_FILE" 2>/dev/null | head -n 1)
        v_tmp=$(sed -n 's/.*"max_temp_c"[[:space:]]*:[[:space:]]*\([0-9][0-9.]*\).*/\1/p' "$POLICY_FILE" 2>/dev/null | head -n 1)
        [ -n "$v_min" ] && [ "$v_min" -ge 20 ] && [ "$v_min" -le 85 ] 2>/dev/null && MIN_CAP="$v_min"
        [ -n "$v_max" ] && [ "$v_max" -ge 30 ] && [ "$v_max" -le 100 ] 2>/dev/null && MAX_CAP="$v_max"
        if [ "$((MIN_CAP + 5))" -gt "$MAX_CAP" ] 2>/dev/null; then
            MAX_CAP=$((MIN_CAP + 5))
            [ "$MAX_CAP" -gt 100 ] && MAX_CAP=100
        fi
        if [ -n "$v_tmp" ]; then
            t_int="${v_tmp%%.*}"
            t_frac="0"
            case "$v_tmp" in
                *.*) t_frac="${v_tmp#*.}"; t_frac="${t_frac%"${t_frac#?}"}" ;;
            esac
            [ -z "$t_int" ] && t_int=41
            [ -z "$t_frac" ] && t_frac=0
            t10=$((t_int * 10 + t_frac))
            [ -n "$t10" ] && [ "$t10" -ge 350 ] && [ "$t10" -le 480 ] 2>/dev/null && MAX_TEMP="$t10"
        fi
    fi
}

detect_charge_node() {
    for p in \
        "/sys/devices/virtual/oplus_chg/battery/mmi_charging_enable" \
        "/sys/class/power_supply/battery/mmi_charging_enable" \
        "/sys/class/power_supply/battery/charging_enabled"
    do
        if [ -w "$p" ] || [ -f "$p" ]; then
            echo "$p"
            return 0
        fi
    done
    echo ""
    return 1
}

(
    echo $$ > "$PID_FILE"
    apply_runtime_tuning

    # 开机后延迟 20 秒触发一次 Root 兜底自启（给 Termux:Boot 优先机会，未起则直接接管）
    (
        sleep 20
        ensure_nas_and_ble
    ) </dev/null >/dev/null 2>&1 &

    CHG_NODE=$(detect_charge_node)
    if [ -z "$CHG_NODE" ]; then
        log "WARN: No writable charge control node found"
        exit 1
    fi
    log "Battery guard started on node=$CHG_NODE range=${MIN_CAP}%-${MAX_CAP}% max_temp=${MAX_TEMP}"

    while true; do
        reload_battery_policy
        CAP=$(cat /sys/class/power_supply/battery/capacity 2>/dev/null || echo 50)
        TEMP=$(cat /sys/class/power_supply/battery/temp 2>/dev/null || echo 300)
        STATUS=$(cat /sys/class/power_supply/battery/status 2>/dev/null || echo Unknown)
        CURR=$(cat /sys/class/power_supply/battery/current_now 2>/dev/null || echo 0)
        CUR_VAL=$(cat "$CHG_NODE" 2>/dev/null || echo 1)

        ACTION="hold"
        REASON="in_safe_band"

        if [ "$POLICY_ENABLED" = "0" ]; then
            if [ "$CUR_VAL" != "1" ]; then
                echo 1 > "$CHG_NODE" 2>/dev/null
                log "POLICY_DISABLED: restored charging_enable=1"
            fi
            ACTION="disabled"
            REASON="user_disabled"
        elif [ "$TEMP" -ge "$MAX_TEMP" ] 2>/dev/null; then
            if [ "$CUR_VAL" != "0" ]; then
                echo 0 > "$CHG_NODE" 2>/dev/null
                log "TEMP_PROTECT: temp=${TEMP} >= ${MAX_TEMP}, stop charging"
            fi
            ACTION="paused_overheat"
            REASON="overheat_protection"
        elif [ "$CAP" -ge "$MAX_CAP" ] 2>/dev/null; then
            if [ "$CUR_VAL" != "0" ]; then
                echo 0 > "$CHG_NODE" 2>/dev/null
                log "STOP_CHARGE: cap=${CAP}% >= ${MAX_CAP}%, stop charging"
            fi
            ACTION="paused_limit"
            REASON="above_max_limit"
        elif [ "$CAP" -le "$MIN_CAP" ] 2>/dev/null; then
            if [ "$CUR_VAL" != "1" ]; then
                echo 1 > "$CHG_NODE" 2>/dev/null
                log "RESUME_CHARGE: cap=${CAP}% <= ${MIN_CAP}%, resume charging"
            fi
            ACTION="charging"
            REASON="below_min_limit"
        else
            if [ "$CUR_VAL" = "0" ]; then
                ACTION="paused_limit"
                REASON="coasting_in_band"
            else
                ACTION="charging"
                REASON="charging_in_band"
            fi
        fi

        NEW_VAL=$(cat "$CHG_NODE" 2>/dev/null || echo 1)
        NEW_STATUS=$(cat /sys/class/power_supply/battery/status 2>/dev/null || echo "$STATUS")
        NOW_TS=$(date +%s)
        POL_BOOL="true"
        [ "$POLICY_ENABLED" = "0" ] && POL_BOOL="false"
        MAX_TEMP_C="$((MAX_TEMP / 10)).$((MAX_TEMP % 10))"
        LIVE_TEMP_C="$((TEMP / 10)).$((TEMP % 10))"

        # 防止 /data/local/tmp 符号链接劫持，拒绝写入 symlink 目标
        [ -L "$STATE_FILE" ] && rm -f "$STATE_FILE"
        rm -f "${STATE_FILE}.tmp"
        cat > "${STATE_FILE}.tmp" <<EOF
{"capacity":${CAP},"temp_c":${LIVE_TEMP_C},"status":"${NEW_STATUS}","current_now":${CURR},"charging_enabled":${NEW_VAL},"policy_enabled":${POL_BOOL},"guard_action":"${ACTION}","reason":"${REASON}","min_cap":${MIN_CAP},"max_cap":${MAX_CAP},"max_temp_c":${MAX_TEMP_C},"updated_at":${NOW_TS}}
EOF
        chmod 644 "${STATE_FILE}.tmp"
        mv "${STATE_FILE}.tmp" "$STATE_FILE"

        # 每轮顺带轻量巡检，若 NAS 守护或 :ble 蓝牙桥意外退出自动拉起
        ensure_nas_and_ble

        sleep "$INTERVAL" &
        SLEEP_PID=$!
        wait "$SLEEP_PID"
        kill "$SLEEP_PID" 2>/dev/null || true
    done
) </dev/null >/dev/null 2>&1 &
