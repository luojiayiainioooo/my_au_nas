#!/system/bin/sh
# my_au_nas (Android 12-17 · Magisk/KernelSU) 可选 Root 硬件电池保护与无 UI 进程自愈守护
# 安全边界：仅操作 /data 分区与运行时节点，绝不挂载或修改任何系统只读分区

PRIV_DIR="/data/local/tmp/my_au_nas"
umask 077
[ ! -L "$PRIV_DIR" ] && mkdir -p "$PRIV_DIR" && [ "$(stat -c '%u' "$PRIV_DIR")" = 0 ] &&
    chmod 755 "$PRIV_DIR" || exit 1
BATTERY_DIR="/sys/class/power_supply/battery"
LOG_FILE="${PRIV_DIR}/oppo-root-guard.log"
STATE_FILE="/data/local/tmp/oppo_battery_guard.json"
POLICY_FILE="${PRIV_DIR}/oppo_battery_policy.json"
PID_FILE="${PRIV_DIR}/oppo-root-guard.pid"


POLICY_ENABLED=1
MAX_CAP=60
MIN_CAP=45
MAX_TEMP=410
INTERVAL=60

# ---- 充电异常检测状态（真实生产故障：内核可能锁死在 CHARGING_STATUS_FAIL）----
# 现象：mmi_charging_enable=1 且电量低于 MAX_CAP，但 status 为 Not charging/Discharging 且持续掉电。
CHARGE_ANOMALY=""        # "" 正常 | charging_stalled | critical_drain
STALLED_MINUTES=0        # 已持续的异常分钟数（每轮约 1 分钟）
STALL_COUNT=0            # 连续异常轮数
STALL_START=0            # 首次异常样本的时间戳
STALL_SAMPLE=0           # 上一次计入连续轮数的时间戳
STALL_THRESHOLD=3        # 连续 3 个采样点判定异常
CRITICAL_CAP=25          # 低于等于该电量升级为 critical_drain
RESET_COOLDOWN=1800      # 软复位防抖：30 分钟最多 1 次
NOTIFY_COOLDOWN=1800     # 告警限频：30 分钟最多 1 次
LAST_RESET_TS=0
LAST_NOTIFY_TS=0
NAS_ENV_FILE="/data/data/com.termux/files/home/nas-service/nas.env"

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

# PID 由父进程从 $! 获取。Android sh 的后台子 Shell 中 $ 仍可能是父进程 PID。
if [ -f "$PID_FILE" ]; then
    old_pid=$(cat "$PID_FILE" 2>/dev/null)
    case "$old_pid" in
        ''|0*|*[!0-9]*) ;;
        *) kill -0 "$old_pid" 2>/dev/null && exit 0 ;;
    esac
fi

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

# 本地告警不跟随跳转、不经过代理，令牌从标准输入传递，不出现在 curl 的参数或日志中。
# 不以 Root 身份加载可被 Termux 用户替换的二进制或动态库。无安全执行途径时仅记录失败。
notify_anomaly() {
    [ -r "$NAS_ENV_FILE" ] && [ ! -L "$NAS_ENV_FILE" ] || return 1
    n_token=$(sed -n 's/^HUB_API_TOKEN=//p' "$NAS_ENV_FILE")
    n_port=$(sed -n 's/^HUB_PORT=//p' "$NAS_ENV_FILE")
    n_port=${n_port:-5245}
    case "$n_token" in ''|*[!a-zA-Z0-9._+/=-]*) return 1 ;; esac
    case "$n_port" in ''|0*|*[!0-9]*) return 1 ;; esac
    [ "${#n_token}" -ge 16 ] && [ "${#n_port}" -le 5 ] && [ "$n_port" -le 65535 ] || return 1
    n_body="{\"source\":\"battery-guard\",\"kind\":\"alert\",\"title\":\"充电异常\",\"summary\":\"${CHARGE_ANOMALY}：电量 ${CAP}%，状态 ${NEW_STATUS}，已停充约 ${STALLED_MINUTES} 分钟，请检查供电和温度。\",\"dedupe_key\":\"charge_anomaly\"}"
    n_url="http://127.0.0.1:$n_port/api/ai/notify"
    # curl 的配置只由固定字段和已校验的令牌构成，响应正文不落盘。
    if [ -x /system/bin/curl ]; then
        set -- /system/bin/curl -q
    else
        n_uid=$(stat -c '%u' /data/data/com.termux/files/usr 2>/dev/null)
        case "$n_uid" in ''|*[!0-9]*) return 1 ;; esac
        [ "$n_uid" -ge 10000 ] && command -v su >/dev/null 2>&1 || return 1
        set -- su "$n_uid" -c 'exec /data/data/com.termux/files/usr/bin/curl -q --config -'
    fi
    # JSON 只包含固定文本、数值以及两个已枚举的状态，用配置转义避免命令行展开。
    n_data=$(printf '%s' "$n_body" | sed 's/"/\\"/g') || return 1
    if [ "$1" = /system/bin/curl ]; then
        set -- "$@" --config -
    fi
    n_code=$("$@" 2>/dev/null <<EOF
silent
max-time = 8
noproxy = "*"
url = "$n_url"
header = "Content-Type: application/json"
header = "x-hub-token: $n_token"
data = "$n_data"
output = "/dev/null"
write-out = "%{http_code}"
EOF
    ) || return 1
    case "$n_code" in 2[0-9][0-9]) return 0 ;; *) return 1 ;; esac
}

# 在关、开两次写入前均重新读取温度和电量。读取失败、触及阈值或策略变更时绝不强制开充。
# 只操作厂商提供的普通充电开关，不操作温控、快充、电流或内核保护节点。
safe_to_reset() {
    r_temp=$(cat "$BATTERY_DIR/temp" 2>/dev/null) || return 1
    r_cap=$(cat "$BATTERY_DIR/capacity" 2>/dev/null) || return 1
    case "$r_temp" in ''|*[!0-9]*) return 1 ;; esac
    case "$r_cap" in ''|*[!0-9]*) return 1 ;; esac
    [ "$POLICY_ENABLED" = 1 ] && [ "$r_temp" -gt 0 ] && [ "$r_temp" -lt "$MAX_TEMP" ] &&
        [ "$r_cap" -lt "$MAX_CAP" ] && [ -w "$CHG_NODE" ]
}

soft_reset() {
    safe_to_reset && [ "$(cat "$CHG_NODE" 2>/dev/null)" = 1 ] || return 1
    echo 0 > "$CHG_NODE" || return 1
    sleep 2
    reload_battery_policy
    safe_to_reset && [ "$(cat "$CHG_NODE" 2>/dev/null)" = 0 ] || return 1
    echo 1 > "$CHG_NODE" && [ "$(cat "$CHG_NODE" 2>/dev/null)" = 1 ]
}

clear_stall() {
    STALL_COUNT=0
    STALL_START=0
    STALL_SAMPLE=0
    CHARGE_ANOMALY=""
    STALLED_MINUTES=0
}

# 按周期计数，按实际流逝时间计算分钟。USR1 可以刷新策略，但不能凭空累加异常轮数。
# 不依赖电流符号或电量单调下降；系统电量估计偶尔回升也不能掩盖持续停充。
detect_charge_anomaly() {
    d_now=$1
    if [ "$POLICY_ENABLED" != 1 ] || [ "$CUR_VAL" != 1 ] || [ "$NEW_VAL" != 1 ] ||
       [ "$CAP" -ge "$MAX_CAP" ] || [ "$TEMP" -ge "$MAX_TEMP" ] || [ "$TEMP" -le 0 ] ||
       { [ "$NEW_STATUS" != "Not charging" ] && [ "$NEW_STATUS" != "Discharging" ]; }; then
        clear_stall
        return 0
    fi
    if [ "$STALL_COUNT" -eq 0 ] || [ "$d_now" -lt "$STALL_SAMPLE" ]; then
        clear_stall
        STALL_START=$d_now
    elif [ $((d_now - STALL_SAMPLE)) -lt "$INTERVAL" ]; then
        return 0
    fi
    STALL_SAMPLE=$d_now
    STALL_COUNT=$((STALL_COUNT + 1))
    [ "$STALL_COUNT" -ge "$STALL_THRESHOLD" ] || return 0
    STALLED_MINUTES=$(((d_now - STALL_START) / 60))
    CHARGE_ANOMALY="charging_stalled"
    [ "$CAP" -gt "$CRITICAL_CAP" ] || CHARGE_ANOMALY="critical_drain"

    # 尝试前记账，失败也限频。停充和危急掉电共用同一冷却窗口，恢复后不清空冷却。
    if [ "$LAST_RESET_TS" -eq 0 ] || [ $((d_now - LAST_RESET_TS)) -ge "$RESET_COOLDOWN" ]; then
        LAST_RESET_TS=$d_now
        if soft_reset; then
            log "CHARGE_STALL_RESET: $CHARGE_ANOMALY cap=$CAP% stalled=${STALLED_MINUTES}min"
        else
            log "CHARGE_STALL_RESET: skipped or failed; recheck temperature and policy"
        fi
    fi
    if [ "$LAST_NOTIFY_TS" -eq 0 ] || [ $((d_now - LAST_NOTIFY_TS)) -ge "$NOTIFY_COOLDOWN" ]; then
        LAST_NOTIFY_TS=$d_now
        if notify_anomaly; then
            log "CHARGE_ANOMALY_NOTIFY: HTTP 2xx $CHARGE_ANOMALY"
        else
            log "CHARGE_ANOMALY_NOTIFY: failed $CHARGE_ANOMALY"
        fi
    fi
}

valid_sample() {
    case "$CAP" in ''|*[!0-9]*) return 1 ;; esac
    case "${TEMP#-}" in ''|*[!0-9]*) return 1 ;; esac
    case "$CUR_VAL" in 0|1) ;; *) return 1 ;; esac
    [ "$CAP" -le 100 ] && [ "$TEMP" -ge -1000 ] && [ "$TEMP" -le 1500 ]
}

detect_charge_node() {
    for p in \
        "/sys/devices/virtual/oplus_chg/battery/mmi_charging_enable" \
        "/sys/class/power_supply/battery/mmi_charging_enable" \
        "/sys/class/power_supply/battery/charging_enabled"
    do
        if [ -w "$p" ] && [ -r "$p" ]; then
            echo "$p"
            return 0
        fi
    done
    echo ""
    return 1
}

(
    # trap 必须在真正执行循环的子进程安装；USR1 中断 wait 后立即重新读取策略。
    trap ':' USR1
    while [ "$(getprop sys.boot_completed)" != "1" ]; do
        sleep 3
    done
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
        CAP=$(cat "$BATTERY_DIR/capacity" 2>/dev/null)
        TEMP=$(cat "$BATTERY_DIR/temp" 2>/dev/null)
        CURR=$(cat "$BATTERY_DIR/current_now" 2>/dev/null)
        CUR_VAL=$(cat "$CHG_NODE" 2>/dev/null)
        # 缺测绝不能伪造“正常温度/允许充电”。暂停本轮控制并打断连续异常计数。
        if ! valid_sample; then
            clear_stall
            log "BATTERY_SAMPLE_INVALID: charge control skipped"
            sleep "$INTERVAL"
            continue
        fi
        case "${CURR#-}" in ''|*[!0-9]*) CURR=0 ;; esac

        ACTION="hold"
        REASON="in_safe_band"

        if [ "$POLICY_ENABLED" = "0" ]; then
            if [ "$CUR_VAL" != "1" ] && [ "$TEMP" -lt "$MAX_TEMP" ] && [ "$TEMP" -gt 0 ]; then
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
        elif [ "$TEMP" -le 0 ]; then
            ACTION="hold"
            REASON="low_temperature"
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

        NEW_VAL=$(cat "$CHG_NODE" 2>/dev/null)
        NEW_STATUS=$(cat "$BATTERY_DIR/status" 2>/dev/null)
        case "$NEW_STATUS" in
            Charging|Discharging|"Not charging"|Full|Unknown) ;;
            *) NEW_STATUS=Unknown ;;
        esac
        NOW_TS=$(date +%s)
        detect_charge_anomaly "$NOW_TS"
        NEW_VAL=$(cat "$CHG_NODE" 2>/dev/null)
        case "$NEW_VAL" in 0|1) ;; *) NEW_VAL=null ;; esac
        POL_BOOL="true"
        [ "$POLICY_ENABLED" = "0" ] && POL_BOOL="false"
        MAX_TEMP_C="$((MAX_TEMP / 10)).$((MAX_TEMP % 10))"
        # 不依赖 Android ROM 是否提供 awk，同时正确处理零下不足一度的负号。
        abs_temp=${TEMP#-}
        LIVE_TEMP_C="$((abs_temp / 10)).$((abs_temp % 10))"
        [ "$TEMP" -ge 0 ] || LIVE_TEMP_C="-$LIVE_TEMP_C"

        # 同目录随机临时文件 + 原子替换，不跟随可预测的 .tmp 符号链接。
        state_tmp=$(mktemp "$STATE_FILE.XXXXXXXX") || exit 1
        cat > "$state_tmp" <<EOF || exit 1
{"capacity":${CAP},"temp_c":${LIVE_TEMP_C},"status":"${NEW_STATUS}","current_now":${CURR},"charging_enabled":${NEW_VAL},"policy_enabled":${POL_BOOL},"guard_action":"${ACTION}","reason":"${REASON}","min_cap":${MIN_CAP},"max_cap":${MAX_CAP},"max_temp_c":${MAX_TEMP_C},"charge_anomaly":"${CHARGE_ANOMALY}","stalled_minutes":${STALLED_MINUTES},"updated_at":${NOW_TS}}
EOF
        chmod 644 "$state_tmp" && mv -fT "$state_tmp" "$STATE_FILE" || exit 1

        # 每轮顺带轻量巡检，若 NAS 守护或 :ble 蓝牙桥意外退出自动拉起
        ensure_nas_and_ble

        sleep "$INTERVAL" &
        SLEEP_PID=$!
        wait "$SLEEP_PID"
        kill "$SLEEP_PID" 2>/dev/null || true
    done
) </dev/null >/dev/null 2>&1 &
guard_pid=$!
# PID 文件只在循环子进程创建后发布，整份替换，避免读取到空 PID 或启动器的 PID。
if ! (printf '%s\n' "$guard_pid" > "$PID_FILE.tmp" && chmod 644 "$PID_FILE.tmp" &&
      mv -f "$PID_FILE.tmp" "$PID_FILE"); then
    kill "$guard_pid" 2>/dev/null
    exit 1
fi
