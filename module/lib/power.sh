# Sourced only by ctl.sh. Values in the state directory are data, never shell code.
# OnePlus/realme: percentage, watts, enable. The fourth value is telemetry.
# Qualcomm: restriction in microamps, enable. No changes to other driver controls.

sample() {
    level= temp= uv= ua= status=Unknown
    field "$BAT/capacity"; uint "$value" 0 100 && level=$value
    field "$BAT/temp"; signed "$value" -500 1000 && temp=$value
    field "$BAT/voltage_now"; uint "$value" 1000000 20000000 && uv=$value
    field "$BAT/current_now"; signed "$value" -60000000 60000000 && ua=$value
    field "$BAT/status"
    case "$value" in
        Charging|Discharging|Full) status=$value ;;
        "Not charging") status=Not_charging ;;
    esac
    return 0
}

# Match the entire live 15 x 10 table against the independently checked P11/P12X
# samples. A model string, a readable sysfs node or the base overlay alone is
# insufficient. Never write other votes, wired_chg_curr or wired_thermal_remove.
mca_detect() {
    local product node= hash alias loc
    family=none mca_id= mca_levels= mca_reason=unsupported
    case "$device" in
        annibale|warsaw)
            product=$(getprop ro.product.model 2>/dev/null)
            case "$device/$product" in
                annibale/2510DRK44C|annibale/"REDMI K90"|annibale/"Redmi K90") family=k90 ;;
                warsaw/M332BF|warsaw/"REDMI K90 Ultra"|warsaw/"Redmi K90 Ultra"|warsaw/"REDMI K90 至尊版") family=k90ultra ;;
            esac ;;
    esac
    [ "$family" != none ] || return 0
    mca_reason=table
    alias=$SYS/devices/platform/soc/soc:mca_charger_thermal
    if [ ! -e "$MCA/wired_ctrl_limit" ] && [ -e "$alias/wired_ctrl_limit" ]; then MCA=$alias; fi
    # Some builds publish the active OF node only via the platform device.
    # Prefer the driver's own linked property. Never skip a conflicting table.
    for loc in "$MCA/of_node" "$alias/of_node" "$SYS/firmware/devicetree/base/soc/mca_charger_thermal" \
        "$SYS/firmware/devicetree/base/soc@0/mca_charger_thermal"; do
        [ -e "$loc/wired_thermal" ] || continue
        if [ -n "$node" ]; then
            [ "$(sha256sum "$loc/wired_thermal" 2>/dev/null | cut -d ' ' -f 1)" = "$hash" ] || return 0
        else
            node=$loc
            [ -r "$node/wired_thermal" ] && [ "$(stat -c %s "$node/wired_thermal" 2>/dev/null)" = 600 ] || return 0
            hash=$(sha256sum "$node/wired_thermal" 2>/dev/null) || return 0
            hash=${hash%% *}
        fi
    done
    [ -n "$node" ] || return 0
    case "$family/$hash" in
        k90/f9a85c432d3a5cc6b20748311fe17decb44744ddc23cf25db77e7baa6c84f68e)
            mca_id=11
            mca_levels='13500 11000 9000 8000 7000 6000 5000 4000 3500 3000 2500 2000 1500 1000 500' ;;
        k90ultra/d2e4e6853f67784e5025f32ce15a16a62cd1d0a1f5079952ad26ad03367935a5)
            mca_id=12
            mca_levels='15000 12000 9000 8000 7000 6000 5000 4000 3500 3000 2400 2000 1500 1200 1000' ;;
        *) return 0 ;;
    esac
    mca_reason=control
}

mca_fields() {
    local ma= lev= rows=
    if [ "$family" != none ]; then
        if field "$MCA/wired_chg_curr" && uint "$value" 0 30000000; then
            ma=$((value / 1000))
        fi
        if field "$MCA/wired_ctrl_limit" && uint "$value" 0 255; then lev=$value; fi
    fi
    if [ "$driver" = mca ]; then rows=$(printf '%s' "$mca_levels" | tr ' ' ','); fi
    printf '%s\n' "family=$family" "mca_ma=$ma" "mca_level=$lev" "mca_reason=$mca_reason" "mca_steps=$rows"
}

# One-based wired_ctrl_limit. Zero belongs to the system and is only restored
# when it is the exact original snapshot. Use the fast-charge column for labels.
mca_row() {
    local item n=0
    row_ma=
    for item in $mca_levels; do
        n=$((n+1))
        if [ "$1" = "$n" ]; then row_ma=$item; return 0; fi
    done
    return 1
}
mca_select() {
    local item n=0
    for item in $mca_levels; do
        n=$((n+1))
        if [ "$item" -le "$1" ]; then selected_level=$n; return 0; fi
    done
    return 1
}
mca_read() {
    [ -n "$mca_id" ] && writable "$MCA/wired_ctrl_limit" &&
        field "$MCA/wired_thermal_remove" && [ "$value" = 0 ] &&
        field "$MCA/wired_chg_curr" && uint "$value" 0 30000000 &&
        field "$MCA/wired_ctrl_limit" && uint "$value" 0 15 || return 1
    actual=$value,$mca_id
    mca_reason=none
}

# No glob expansion or arithmetic on strings from sysfs until validated.
valid_control() {
    local IFS=,
    case "$2" in ''|*[!0-9,]*|*,|,*|*,,*) return 1;; esac
    local kind="$1" raw="$2"
    set -- $raw
    case "$kind" in
        oplus)
            [ $# -eq 3 ] && uint "$3" 0 1 && uint "$1" "$3" 100 && uint "$2" "$3" 65534 ;;
        qti)
            [ $# -eq 2 ] && uint "$2" 0 1 && uint "$1" "$2" 30000000 ;;
        mca)
            [ $# -eq 2 ] && [ -n "$mca_id" ] && [ "$2" = "$mca_id" ] && uint "$1" 0 15 ;;
        *) return 1 ;;
    esac
}

# Re-read both control values on every change. Do not infer the current from a target.
read_driver() {
    local kind="$1" v more
    case "$kind" in
        oplus)
            field "$SLOW" || return 1
            v=$value
            case "$v" in
                *,*,*,*) more=${v##*,}; signed "$more" -99999999 99999999 || return 1; v=${v%,*} ;;
            esac ;;
        qti)
            field "$CUR" || return 1
            v=$value
            field "$EN" || return 1
            v=$v,$value ;;
        mca) mca_read; return $? ;;
        *) return 1 ;;
    esac
    valid_control "$kind" "$v" || return 1
    actual=$v
}

# A syntactically valid but corrupted saved intent must not exceed the
# controller's input limits or relax an already-active QTI/MCA ceiling.
valid_saved_target() {
    local kind="$1" old="$2" goal="$3" v
    case "$kind" in
        qti)
            [ "${goal#*,}" = 1 ] && uint "${goal%,*}" 1000 3000000 &&
                { [ "${old#*,}" = 0 ] || [ "${goal%,*}" -le "${old%,*}" ]; } ;;
        mca)
            [ "${goal%,*}" -gt 0 ] && [ "${goal%,*}" -ge "${old%,*}" ] ;;
        oplus)
            v=${goal#*,}
            [ "${goal##*,}" = 1 ] && uint "${v%,*}" 1 120 ;;
        *) return 1 ;;
    esac
}

load_power() {
    driver=none actual=- original=- expected=- base=- saved=0 conflict=0
    if writable "$SLOW" && read_driver oplus; then
        driver=oplus
    elif writable "$CUR" && writable "$EN" && read_driver qti; then
        driver=qti
    elif read_driver mca; then
        driver=mca
    fi
    original=$actual
    expected=$actual
    if [ -f "$RUN/power" ]; then
        local p o e b extra
        IFS=' ' read -r p o e b extra < "$RUN/power" || p=invalid
        saved=1
        if [ "$p" = "$driver" ] && [ -z "$extra" ] &&
            valid_control "$p" "$o" && valid_control "$p" "$e" &&
            { [ "$e" = "$o" ] || valid_saved_target "$p" "$o" "$e"; } &&
            { [ "$b" = - ] || { valid_control "$p" "$b" && valid_saved_target "$p" "$o" "$b"; }; }; then
            original=$o expected=$e base=$b
            [ "$actual" = "$expected" ] || conflict=1
        else
            conflict=1
        fi
    fi
    max_ma=0 max_w=0 min_ma=1 min_w=1
    if [ "$driver" = qti ]; then
        max_ma=3000
        if [ "${original#*,}" = 1 ] && [ "${original%,*}" -lt 3000000 ]; then
            max_ma=$(( ${original%,*} / 1000 ))
        fi
    elif [ "$driver" = mca ]; then
        # A more restrictive system setting is the maximum available to users.
        mca_row "${original%,*}" || mca_row 1
        max_ma=$row_ma
        min_ma=${mca_levels##* }
        if [ -n "$uv" ]; then
            min_w=$(( (min_ma * (uv / 1000) + (min_ma * (uv % 1000) + 999) / 1000 + 999999) / 1000000 ))
        fi
    fi
    if [ "$driver" = qti ] || [ "$driver" = mca ]; then
        # Android mksh can use signed 32-bit arithmetic. Split microvolts
        # into millivolts and a remainder before multiplying by milliamps.
        [ -z "$uv" ] || max_w=$(( (max_ma * (uv / 1000) + max_ma * (uv % 1000) / 1000) / 1000000 ))
        [ "$max_w" -le 120 ] || max_w=120
        [ "$max_w" -ge "$min_w" ] || max_w=0
    elif [ "$driver" = oplus ]; then
        max_w=120
    fi
    return 0
}

power_fields() {
    local w= m= p= enabled=0 bm= bw= bp= manual=0 rest
    if [ "$driver" = oplus ]; then
        p=${actual%%,*}; rest=${actual#*,}; w=${rest%,*}; enabled=${rest#*,}
        if [ "$base" != - ]; then
            bp=${base%%,*}; rest=${base#*,}; bw=${rest%,*}
        fi
    elif [ "$driver" = qti ]; then
        m=$(( ${actual%,*} / 1000 )); enabled=${actual#*,}
        [ "$base" = - ] || bm=$(( ${base%,*} / 1000 ))
    elif [ "$driver" = mca ]; then
        if mca_row "${actual%,*}"; then m=$row_ma; enabled=1; fi
        if [ "$base" != - ] && mca_row "${base%,*}"; then bm=$row_ma; fi
    fi
    if [ "$base" != - ]; then
        manual=1
        # This optional display hint never enters driver arithmetic. It keeps
        # the requested wattage distinct from the rounded current/level.
        if [ -n "$bm" ] && [ -f "$RUN/watt_hint" ]; then
            local kd kb kw extra
            if IFS=' ' read -r kd kb kw extra < "$RUN/watt_hint" &&
                [ "$kd" = "$driver" ] && [ "$kb" = "$base" ] && [ -z "$extra" ] &&
                uint "$kw" 1 120; then bw=$kw; fi
        fi
    fi
    printf '%s\n' "driver=$driver" "enabled=$enabled" "watts=$w" "percent=$p" "ma=$m" \
        "max_ma=$max_ma" "max_w=$max_w" "manual=$manual" "base_ma=$bm" "base_w=$bw" "base_pct=$bp" \
        "saved=$saved" "conflict=$conflict" "min_ma=$min_ma" "min_w=$min_w"
}

# Thermal overrides are derived separately from the user's desired setting.
# Removing an override reuses the manual target, never promotes it to the backup.
make_target() {
    local rest pct watts ma wlim mlim
    target=$base
    [ "$target" != - ] || target=$original
    limited=0
    case "$stage" in
        warm) wlim=15 mlim=1500000 ;;
        hot|sensor) wlim=8 mlim=750000 ;;
        *) return 0 ;;
    esac
    case "$driver" in
        qti)
            ma=${target%,*}
            if [ "${target#*,}" = 0 ] || [ "$ma" -gt "$mlim" ]; then target=$mlim,1; fi ;;
        mca)
            # Both boards have 1500 mA at row 13. Row 15 is the lowest row.
            if [ "$stage" = warm ]; then ma=13; else ma=15; fi
            if [ "${target%,*}" -lt "$ma" ]; then target=$ma,$mca_id; fi ;;
        oplus)
            rest=${target#*,}
            pct=${target%%,*}
            watts=${rest%,*}
            if [ "${rest#*,}" = 0 ]; then pct=100; watts=$wlim; fi
            [ "$watts" -le "$wlim" ] || watts=$wlim
            target=$pct,$watts,1 ;;
    esac
    [ "$target" = "$original" ] || limited=1
    return 0
}

# A dormant OPlus setting of 0,0,0 cannot be sent to the driver's store function.
# Restore "disabled" with the last valid parameters in that case.
restorable() {
    restored=$1
    if [ "$driver" = oplus ] && [ "${1##*,}" = 0 ]; then
        case "$1" in 0,*|*,0,0) restored=${2%,*},0 ;; esac
    fi
}

write_driver() {
    local prev="$1" next="$2"
    if [ "$driver" = oplus ]; then
        write_node "$SLOW" "$next" || return 1
    elif [ "$driver" = mca ]; then
        mca_read && [ "$actual" = "$prev" ] || return 1
        write_node "$MCA/wired_ctrl_limit" "${next%,*}" || return 1
    else
        if [ "${next#*,}" = 0 ] && [ "${prev#*,}" = 1 ]; then write_node "$EN" 0 || return 1; fi
        if [ "${next%,*}" != "${prev%,*}" ]; then write_node "$CUR" "${next%,*}" || return 1; fi
        if [ "${next#*,}" = 1 ] && [ "${prev#*,}" = 0 ]; then write_node "$EN" 1 || return 1; fi
    fi
    return 0
}

verify_driver() {
    local attempt=0
    while [ "$attempt" -lt 5 ]; do
        if read_driver "$driver" && [ "$actual" = "$1" ]; then return 0; fi
        attempt=$((attempt+1))
        [ "$attempt" -ge 5 ] || sleep 0.15
    done
    return 1
}

save_power() {
    if [ "$1" = 0 ]; then rm -f "$RUN/power"
    else store_line power "$driver $original $2 $3"; fi
}

reconcile_power() {
    local oldbase="$1" before="$actual" keep=1
    if [ "$conflict" = 1 ]; then error=conflict; return 1; fi
    if [ "$driver" = none ]; then
        [ "$base" = - ] && return 0
        error=unsupported; return 1
    fi
    make_target
    if [ "$base" = - ] && [ "$limited" = 0 ]; then
        [ "$saved" = 1 ] || return 0
        keep=0
        restorable "$original" "$expected"; target=$restored
    fi
    if [ "$target" = "$before" ]; then
        if [ "$oldbase" != "$base" ] || [ "$keep" = 0 ]; then
            save_power "$keep" "$target" "$base" || { error=backup; return 1; }
        fi
        return 0
    fi
    # Record intent before the first write, including both halves of a QTI mutation.
    read_driver "$driver" && [ "$actual" = "$before" ] || { error=conflict; return 1; }
    save_power 1 "$target" "$base" || { error=backup; return 1; }
    if write_driver "$before" "$target" && verify_driver "$target"; then
        if [ "$keep" = 0 ]; then save_power 0 || { error=backup; return 1; }; fi
        return 0
    fi
    error=readback
    if ! read_driver "$driver"; then error=restore; return 1; fi
    if [ "$actual" != "$before" ]; then
        # Restore only a combination produced by our own two-step write.
        if [ "$actual" = "$target" ] || { [ "$driver" = qti ] &&
            { [ "$actual" = "${before%,*},0" ] || [ "$actual" = "${target%,*},0" ]; }; }; then
            restorable "$before" "$target"
            write_driver "$actual" "$restored" && verify_driver "$restored" || { error=restore; return 1; }
        else
            error=conflict; return 1
        fi
    fi
    save_power "$saved" "$expected" "$oldbase" || error=backup
    return 1
}

plan_power() {
    local milliamps budget
    case "$1" in
        forget)
            [ $# -eq 1 ] && [ "$conflict" = 1 ] || { error=invalid; return 1; }
            # An active thermal profile must not immediately reacquire a relinquished node.
            if [ "$mode" != off ]; then store_line pause 1 || { error=backup; return 1; }; fi
            save_power 0 || { error=backup; return 1; }
            return 0 ;;
        restore)
            [ $# -eq 1 ] || { error=invalid; return 1; }
            [ "$saved" = 1 ] || { error=backup; return 1; }
            base=- ;;
        watts|current)
            if [ "$driver" = none ]; then error=unsupported; return 1; fi
            if [ "$driver" = oplus ]; then
                [ "$1" = watts ] && [ $# -eq 3 ] || { error=invalid; return 1; }
                uint "$2" 1 120 && uint "$3" 1 100 || { error=range; return 1; }
                base=$3,$2,1
            else
                [ $# -eq 2 ] || { error=invalid; return 1; }
                if [ "$1" = watts ]; then
                    [ -n "$uv" ] || { error=voltage; return 1; }
                    uint "$2" "$min_w" "$max_w" || { error=range; return 1; }
                    budget=$(( $2 * 1000000 ))
                    milliamps=$((budget / (uv / 1000)))
                    while [ $((milliamps * (uv / 1000) + (milliamps * (uv % 1000) + 999) / 1000)) -gt "$budget" ]; do
                        milliamps=$((milliamps - 1))
                    done
                else
                    uint "$2" "$min_ma" "$max_ma" || { error=range; return 1; }
                    milliamps=$2
                fi
                if [ "$driver" = mca ]; then
                    mca_select "$milliamps" || { error=range; return 1; }
                    base=$selected_level,$mca_id
                else
                    base=$((milliamps * 1000)),1
                fi
            fi ;;
        *) error=invalid; return 1 ;;
    esac
    return 0
}

power_command() {
    local previous=$base
    plan_power "$@" || return 1
    if [ "$1" = forget ]; then rm -f "$RUN/watt_hint"; return 0; fi
    if reconcile_power "$previous"; then
        if [ "$1" = watts ] && [ "$driver" != oplus ]; then
            store_line watt_hint "$driver $base $2" || rm -f "$RUN/watt_hint"
        else
            rm -f "$RUN/watt_hint"
        fi
        rm -f "$RUN/pause" "$RUN/failure"
        return 0
    fi
    return 1
}

# An explicit request while unplugged is one-shot. Store the user's units so a
# watt target can be converted using the actual voltage at plug-in, not now.
queue_identity() {
    local h
    h=$(printf '%s\n' "$device" "$(getprop ro.product.model 2>/dev/null)" \
        "$(getprop ro.build.fingerprint 2>/dev/null)" | sha256sum) || return 1
    identity=${h%% *}
    [ "${#identity}" = 64 ]
}

read_queue() {
    local d p kind amount pct extra key identity
    queue=idle queue_kind=none queue_amount= queue_pct= queue_error=none queue_driver=none
    if [ -f "$DATA/next_charge" ]; then
        queue=failed queue_error=invalid
        IFS=' ' read -r d p kind amount pct key extra < "$DATA/next_charge" || return 0
        [ "$d" = "$device" ] && [ -z "$extra" ] && queue_identity && [ "$identity" = "$key" ] || return 0
        case "$p/$kind" in
            qti/watts|mca/watts) uint "$amount" 1 120 && [ "$pct" = - ] || return 0 ;;
            qti/current|mca/current) uint "$amount" 1 15000 && [ "$pct" = - ] || return 0 ;;
            oplus/watts) uint "$amount" 1 120 && uint "$pct" 1 100 || return 0 ;;
            *) return 0 ;;
        esac
        queue=pending queue_error=none queue_kind=$kind queue_amount=$amount queue_driver=$p
        if [ "$pct" != - ]; then queue_pct=$pct; fi
    elif field "$DATA/queue_error"; then
        queue=failed
        case "$value" in
            conflict|unsupported|range|voltage|readback|restore|backup|interrupted) queue_error=$value ;;
            *) queue_error=invalid ;;
        esac
    fi
    return 0
}

clear_queue() {
    rm -f "$DATA/next_charge" "$DATA/queue_error" || { error=backup; return 1; }
    read_queue
}

queue_power() {
    local prev=$base
    case "$1" in current|watts) ;; *) error=invalid; return 1 ;; esac
    [ "$conflict" = 0 ] || { error=conflict; return 1; }
    plan_power "$@" || return 1
    base=$prev
    queue_identity || { error=backup; return 1; }
    atomic_line "$DATA/next_charge" "$device $driver $1 $2 ${3:--} $identity" || { error=backup; return 1; }
    rm -f "$DATA/queue_error"
    read_queue
    if ! start_worker; then
        clear_queue
        return 1
    fi
}

deliver_queue() {
    [ "$queue" = pending ] && [ "$status" = Charging ] || return 0
    # Consume before writing so a crash or reboot cannot replay the command.
    atomic_line "$DATA/queue_error" interrupted && rm -f "$DATA/next_charge" || return 1
    if [ "$queue_driver" != "$driver" ]; then error=unsupported
    elif [ "$conflict" = 1 ]; then error=conflict
    elif [ "$queue_driver" = oplus ]; then power_command watts "$queue_amount" "$queue_pct"
    else power_command "$queue_kind" "$queue_amount"
    fi
    if [ "$error" = none ]; then
        rm -f "$DATA/queue_error"
    else
        atomic_line "$DATA/queue_error" "$error"
        error=none
    fi
    read_queue
    load_power
}
