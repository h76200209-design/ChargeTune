#!/system/bin/sh
# ChargeTune v1. Fixed control vocabulary for APK, WebUI and desktop clients.
# No configuration file, terminal input or device property is executed.
umask 077
MOD=/data/adb/modules/chargetune
MODULES=/data/adb/modules
ECLIPSE_CONFIG=/data/vendor/thermal/config
VENDOR_ETC=/vendor/etc
ODM_ETC=/odm/etc
PROC=/proc
XGLOBAL=$PROC/1/root$ECLIPSE_CONFIG
DATA=/data/adb/chargetune/live
SYS=/sys
BOOT=/proc/sys/kernel/random/boot_id
CPU=$SYS/devices/system/cpu/cpufreq
BAT=$SYS/class/power_supply/battery
SLOW=$SYS/class/oplus_chg/battery/slow_chg_en
CUR=$SYS/class/qcom-battery/restrict_cur
EN=$SYS/class/qcom-battery/restrict_chg
MCA=$SYS/class/xm_power/charger/charger_thermal
ICHG=$SYS/class/xm_power/charger/charge_interface/ichg_limit
RUN=$DATA/run
XHOME=$DATA/xiaomi
error=none
export LC_ALL=C

fail() { printf 'ct=1\nok=0\nerror=%s\n' "$1"; exit 1; }
[ "$(id -u)" = 0 ] || fail denied
[ -r "$MOD/lib/power.sh" ] && [ -r "$MOD/lib/thermal.sh" ] && [ -r "$MOD/lib/xiaomi.sh" ] || fail io
. "$MOD/lib/power.sh"
. "$MOD/lib/thermal.sh"
. "$MOD/lib/xiaomi.sh"

# Test for canonical decimal numbers before using any arithmetic expression.
uint() {
    case "$1" in ''|*[!0-9]*|0?*|??????????*) return 1 ;; esac
    [ "$1" -ge "$2" ] && [ "$1" -le "$3" ]
}
signed() {
    case "$1" in -*) uint "${1#-}" 1 999999999 || return 1 ;;
        *) uint "$1" 0 999999999 || return 1 ;;
    esac
    [ "$1" -ge "$2" ] && [ "$1" -le "$3" ]
}
field() {
    value=
    [ -r "$1" ] || return 1
    IFS= read -r value < "$1" || [ -n "$value" ]
}
writable() {
    [ -r "$1" ] && [ -w "$1" ] || return 1
    case "$(stat -c %a "$1" 2>/dev/null)" in *[2367]??) return 0 ;; esac
    return 1
}
write_node() {
    [ -e "$1" ] && [ -w "$1" ] || return 1
    printf '%s\n' "$2" > "$1" 2>/dev/null
}
atomic_line() {
    printf '%s\n' "$2" > "$1.tmp.$$" && mv -f "$1.tmp.$$" "$1"
}
store_line() { atomic_line "$RUN/$1" "$2"; }
disabled() { [ -e "$MOD/disable" ] || [ -e "$MOD/remove" ]; }
lock() {
    local tries=0 owner
    while ! mkdir "$DATA/lock" 2>/dev/null; do
        tries=$((tries+1))
        [ "$tries" -lt 40 ] || fail busy
        if [ "$tries" = 15 ]; then
            field "$DATA/lock/pid"; owner=$value
            if ! uint "$owner" 1 99999999 || ! kill -0 "$owner" 2>/dev/null; then
                rm -f "$DATA/lock/pid"
                rmdir "$DATA/lock" 2>/dev/null
            fi
        fi
        sleep 0.05
    done
    trap 'rm -f "$DATA/lock/pid"; rmdir "$DATA/lock" 2>/dev/null' EXIT
    trap 'exit 1' HUP INT TERM
    printf '%s\n' "$$" > "$DATA/lock/pid" || fail io
}
init_data() {
    [ ! -L "$DATA" ] && [ ! -L "$RUN" ] && mkdir -p "$RUN" || fail io
    lock
    field "$BOOT" || fail io
    local bootid="$value"
    case "$bootid" in ''|*[!a-zA-Z0-9-]*) fail io ;; esac
    field "$RUN/boot"
    if [ "$bootid" != "$value" ]; then
        # Never restore a stale policy or an old manual target after reboot.
        rm -f "$RUN"/cpu.* "$RUN/stage" "$RUN/report" "$RUN/power" \
            "$RUN/failure" "$RUN/pause" "$RUN/worker" "$RUN/watt_hint" || fail io
        store_line boot "$bootid" || fail io
    fi
}
worker_alive() {
    field "$RUN/worker" && uint "$value" 1 99999999 && kill -0 "$value" 2>/dev/null
}
start_worker() {
    [ "$mode" != off ] || [ "$queue" = pending ] || [ "$xi_live" != none ] || return 0
    worker_alive && return 0
    # Drop the lock in the parent as usual. Each pass obtains its own lock.
    nohup sh "$MOD/ctl.sh" _watch </dev/null >/dev/null 2>&1 &
    store_line worker "$!" || { error=io; return 1; }
}
watch() {
    # Duplicate launches (e.g. boot racing a UI change) yield to the recorded owner.
    sleep 1
    while [ -r "$MOD/ctl.sh" ]; do
        field "$RUN/worker" && [ "$value" = "$$" ] || break
        if disabled; then
            sh "$MOD/ctl.sh" _shutdown
            break
        fi
        # An overlay alone needs only a cheap disable check, no temperature or CPU polling.
        if [ ! -s "$XHOME/active" ] || [ -f "$DATA/next_charge" ] ||
            { field "$DATA/profile" && [ "${value%% *}" != off ]; }; then
            sh "$MOD/ctl.sh" _tick
            [ "$?" != 3 ] || break
        fi
        sleep 6
    done
}
respond() {
    local worker=0 ok=1 paused=0
    [ "$error" = none ] || ok=0
    if [ "$mode" != off ] && eclipse_active; then paused=1; fi
    worker_alive && worker=1
    printf '%s\n' ct=1 "ok=$ok" "error=$error" "device=$device" "level=$level" \
        "temp=$temp" "uv=$uv" "ua=$ua" "status=$status"
    power_fields
    mca_fields
    printf '%s\n' "queue=$queue" "queue_kind=$queue_kind" "queue_amount=$queue_amount" \
        "queue_pct=$queue_pct" "queue_error=$queue_error" "queue_driver=$queue_driver"
    printf '%s\n' "thermal=$mode" "warm=$warm" "hot=$hot" "warm_cpu=$warm_cpu" \
        "hot_cpu=$hot_cpu" "stage=$stage" "cpus=$cpus" "caps=$caps" "worker=$worker" \
        "therm_error=$therm_error" "eclipse=$eclipse" "paused=$paused"
    printf '%s\n' "xiaomi=$xiaomi" "xiaomi_error=$xi_error" "xiaomi_lock=$xi_lock" "xiaomi_slot=$xi_live"
    [ "$ok" = 1 ]
}
main() {
    case "$1" in
        _watch) watch; return 0 ;;
        _uninstall|_shutdown) ;;
        *) disabled && fail disabled ;;
    esac
    init_data
    device=$(getprop ro.product.device 2>/dev/null)
    case "$device" in ''|*[!a-zA-Z0-9_.-]*) device=unknown ;; esac
    mca_detect
    detect_eclipse
    read_queue
    load_profile
    # Damaged preferences must not prevent releasing known, owned controls.
    case "$1" in
        thermal|_shutdown|_uninstall|cancel) ;;
        *) [ "$error" = none ] || fail "$error" ;;
    esac
    case "$1" in
        _boot)
            xi_boot
            detect_eclipse
            start_worker
            return $? ;;
        _tick)
            if [ "$mode" = off ] && [ "$queue" != pending ]; then
                [ "$xi_live" = none ] || return 0
                rm -f "$RUN/worker"; return 3
            fi
            sample
            load_power
            choose_stage
            deliver_queue
            if [ "$mode" != off ]; then apply_stage
            elif [ "$queue" != pending ] && [ "$xi_live" = none ]; then rm -f "$RUN/worker"; fi
            return 0 ;;
        _shutdown|_uninstall)
            xi_shutdown "$1"
            sample
            load_power
            profile off
            stage=normal base=-
            rm -f "$RUN/worker" "$RUN/pause" "$RUN/failure" "$RUN/watt_hint"
            clear_queue
            if [ "$1" = _uninstall ]; then rm -f "$DATA/profile"; fi
            apply_stage
            return 0 ;;
    esac
    sample
    load_power
    # Check the charging state and the selected driver under the controller lock.
    # A release gesture must never become a delayed or different-driver write.
    if [ "$1" = now ]; then
        [ "$status" = Charging ] && [ "$2" = "$driver" ] || fail changed
        case "$3" in watts|current) shift 2 ;; *) fail invalid ;; esac
    fi
    case "$1" in
        status) [ $# -eq 1 ] || error=invalid ;;
        xiaomi)
            shift
            xiaomi_command "$@"
            detect_eclipse
            if [ "$mode" != off ]; then
                sample
                load_power
                choose_stage
                apply_stage
                load_power
            fi
            start_worker ;;
        queue)
            shift
            queue_power "$@"
            load_power ;;
        cancel)
            if [ $# -eq 1 ]; then error=none; clear_queue; else error=invalid; fi ;;
        thermal)
            shift
            error=none
            thermal_command "$@"
            load_profile
            start_worker
            load_power ;;
        watts|current|restore|forget)
            choose_stage
            if power_command "$@"; then clear_queue; fi
            load_power
            if [ "$error" = none ] && [ "$mode" != off ]; then
                apply_stage
                start_worker
                load_power
            fi ;;
        *) error=invalid ;;
    esac
    cpu_list scan
    respond
}
main "$@"
