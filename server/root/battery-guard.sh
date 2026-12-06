#!/system/bin/sh
# OPPO Find N (ColorOS / Android 14 · Magisk/KernelSU) 家庭终端硬件与保活守护
# 安全边界：仅操作 /data 分区与运行时虚拟内存节点，绝不挂载或修改任何系统只读分区

LOG_FILE="/data/local/tmp/oppo-root-guard.log"
STATE_FILE="/data/local/tmp/oppo_battery_guard.json"
POLICY_FILE="/data/local/tmp/oppo_battery_policy.json"
PID_FILE="/data/local/tmp/oppo-root-guard.pid"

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

# 防止重复启动多个守护实例
if [ -f "$PID_FILE" ]; then
    old_pid=$(cat "$PID_FILE" 2>/dev/null)
    if [ -n "$old_pid" ] && kill -0 "$old_pid" 2>/dev/null; then
        exit 0
    fi
fi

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

# 开机 20 秒后及周期兜底：通过 Termux 原生 RunCommandService 拉起满血存储权限的 NAS 守护与流萤唤醒，重启零干预
ensure_nas_and_firefly() {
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

    if pm path io.github.auconputer.hub >/dev/null 2>&1; then
        if ! dumpsys activity services io.github.auconputer.hub 2>/dev/null | grep -q "FireflyWakeService"; then
            am start-foreground-service -n io.github.auconputer.hub/io.github.auconputer.app.service.FireflyWakeService -a io.github.auconputer.action.WAKE_START >/dev/null 2>&1
            log "BOOT_RESCUE: started hub FireflyWakeService"
        fi
    elif pm path io.github.auconputer.app >/dev/null 2>&1; then
        if ! dumpsys activity services io.github.auconputer.app 2>/dev/null | grep -q "FireflyWakeService"; then
            am start-foreground-service -n io.github.auconputer.app/.service.FireflyWakeService -a io.github.auconputer.action.WAKE_START >/dev/null 2>&1
            log "BOOT_RESCUE: started legacy FireflyWakeService"
        fi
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
        if [ -n "$v_tmp" ]; then
            t10=$(awk "BEGIN{printf \"%d\", ${v_tmp}*10}" 2>/dev/null)
            [ -n "$t10" ] && [ "$t10" -ge 350 ] && [ "$t10" -le 450 ] 2>/dev/null && MAX_TEMP="$t10"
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
        ensure_nas_and_firefly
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
        MAX_TEMP_C=$(awk "BEGIN{printf \"%.1f\", ${MAX_TEMP}/10}")

        cat > "${STATE_FILE}.tmp" <<EOF
{"capacity":${CAP},"temp_c":$(awk "BEGIN{printf \"%.1f\", ${TEMP}/10}"),"status":"${NEW_STATUS}","current_now":${CURR},"charging_enabled":${NEW_VAL},"policy_enabled":${POL_BOOL},"guard_action":"${ACTION}","reason":"${REASON}","min_cap":${MIN_CAP},"max_cap":${MAX_CAP},"max_temp_c":${MAX_TEMP_C},"updated_at":${NOW_TS}}
EOF
        chmod 644 "${STATE_FILE}.tmp"
        mv "${STATE_FILE}.tmp" "$STATE_FILE"

        # 每轮顺带轻量巡检，若 NAS 守护或流萤唤醒意外退出自动拉起
        ensure_nas_and_firefly

        sleep "$INTERVAL"
    done
) </dev/null >/dev/null 2>&1 &
