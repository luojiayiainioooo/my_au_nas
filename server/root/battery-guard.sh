#!/system/bin/sh
# OPPO Find N (ColorOS / Android 14 · Magisk/KernelSU) 家庭终端硬件与保活守护
# 安全边界：仅操作 /data 分区与运行时虚拟内存节点，绝不挂载或修改任何系统只读分区

LOG_FILE="/data/local/tmp/oppo-root-guard.log"
STATE_FILE="/data/local/tmp/oppo_battery_guard.json"
PID_FILE="/data/local/tmp/oppo-root-guard.pid"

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
    cmd appops set com.termux WAKE_LOCK allow >/dev/null 2>&1
    cmd appops set com.termux.boot WAKE_LOCK allow >/dev/null 2>&1
    settings put global wifi_sleep_policy 2 >/dev/null 2>&1
    log "Runtime keep-alive & WiFi tuning applied"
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

    CHG_NODE=$(detect_charge_node)
    if [ -z "$CHG_NODE" ]; then
        log "WARN: No writable charge control node found"
        exit 1
    fi
    log "Battery guard started on node=$CHG_NODE range=${MIN_CAP}%-${MAX_CAP}% max_temp=${MAX_TEMP}"

    while true; do
        CAP=$(cat /sys/class/power_supply/battery/capacity 2>/dev/null || echo 50)
        TEMP=$(cat /sys/class/power_supply/battery/temp 2>/dev/null || echo 300)
        STATUS=$(cat /sys/class/power_supply/battery/status 2>/dev/null || echo Unknown)
        CURR=$(cat /sys/class/power_supply/battery/current_now 2>/dev/null || echo 0)
        CUR_VAL=$(cat "$CHG_NODE" 2>/dev/null || echo 1)

        ACTION="hold"
        REASON="in_safe_band"

        if [ "$TEMP" -ge "$MAX_TEMP" ] 2>/dev/null; then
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

        cat > "${STATE_FILE}.tmp" <<EOF
{"capacity":${CAP},"temp_c":$(awk "BEGIN{printf \"%.1f\", ${TEMP}/10}"),"status":"${NEW_STATUS}","current_now":${CURR},"charging_enabled":${NEW_VAL},"guard_action":"${ACTION}","reason":"${REASON}","min_cap":${MIN_CAP},"max_cap":${MAX_CAP},"max_temp_c":41.0,"updated_at":${NOW_TS}}
EOF
        chmod 644 "${STATE_FILE}.tmp"
        mv "${STATE_FILE}.tmp" "$STATE_FILE"

        sleep "$INTERVAL"
    done
) </dev/null >/dev/null 2>&1 &
