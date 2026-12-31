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

# Table rows are ten big-endian u32 currents. The fifth column is the
# wired fast-charge column. Read bytes, not the reported sysfs file size.
# Derive an identity only for our rollback record; no firmware allowlist.
mca_table() {
    local bytes n=0 last=30001 steps= key=1 ma
    bytes=$(od -An -tu1 -v -N 1281 "$1" 2>/dev/null) || return 1
    case "$bytes" in ''|*[!0-9[:space:]]*) return 2 ;; esac
    set -- $bytes
    [ "$#" -ge 40 ] && [ "$#" -le 1280 ] && [ $(( $# % 40 )) -eq 0 ] || return 2
    while [ "$#" -gt 0 ]; do
        shift 16
        [ "$1" = 0 ] && [ "$2" = 0 ] || return 2
        ma=$(( $3 * 256 + $4 ))
        [ "$ma" -ge 1 ] && [ "$ma" -le 30000 ] && [ "$ma" -le "$last" ] || return 2
        steps="${steps:+$steps }$ma"
        key=$key$((100000 + ma))
        last=$ma
        n=$((n+1))
        shift 24
    done
    [ -z "$mca_id" ] || [ "$mca_id" = "$key" ] || return 3
    mca_levels=$steps mca_count=$n mca_id=$key
    return 0
}

mca_detect() {
    local product alias loc file seen= rc
    family=none mca_id= mca_levels= mca_count=0 mca_reason=unsupported mca_table_source=none
    # Names are for presentation only. The same interface exists on other boards.
    case "$device" in
        annibale|warsaw)
            product=$(getprop ro.product.model 2>/dev/null)
            case "$device/$product" in
                annibale/2510DRK44C|annibale/"REDMI K90"|annibale/"Redmi K90") family=k90 ;;
                warsaw/M332BF|warsaw/"REDMI K90 Ultra"|warsaw/"Redmi K90 Ultra"|warsaw/"REDMI K90 至尊版") family=k90ultra ;;
            esac ;;
    esac
    for loc in "$ICHG" "$SYS"/devices/platform/soc/*mca_charge_interface*/ichg_limit "$SYS"/devices/platform/*/*mca_charge_interface*/ichg_limit; do
        if [ -e "$loc" ]; then ICHG=$loc; break; fi
    done
    alias=$SYS/devices/platform/soc/soc:mca_charger_thermal
    for loc in "$MCA" "$alias" "$SYS"/devices/platform/*/*mca_charger_thermal*; do
        [ -e "$loc/wired_ctrl_limit" ] && [ -e "$loc/wired_thermal_remove" ] || continue
        MCA=$loc
        break
    done
    [ -e "$MCA/wired_ctrl_limit" ] || return 0
    mca_reason=table
    for loc in "$MCA/of_node" "$alias/of_node" \
        "$SYS"/firmware/devicetree/base/*/mca_charger_thermal \
        "$SYS"/firmware/devicetree/base/*/mca_charger_thermal@* \
        "$PROC"/device-tree/*/mca_charger_thermal "$PROC"/device-tree/*/mca_charger_thermal@* \
        "$SYS"/firmware/devicetree/base/mca_charger_thermal; do
        file=$loc/wired_thermal
        [ -r "$file" ] || continue
        # The procfs device-tree link often points at precisely the same property.
        if [ -n "$seen" ] && [ "$file" -ef "$seen" ] 2>/dev/null; then continue; fi
        mca_table "$file"
        rc=$?
        case "$rc" in
            0) seen=$file ;;
            1) mca_reason=unreadable; continue ;;
            2) mca_id= mca_count=0 mca_reason=format; return 0 ;;
            *) mca_id= mca_count=0 mca_reason=ambiguous; return 0 ;;
        esac
        case "$loc" in
            */of_node) mca_table_source=driver ;;
            "$PROC"/*) mca_table_source=proc ;;
            *) mca_table_source=tree ;;
        esac
    done
    [ -n "$mca_id" ] || return 0
    if [ "${mca_levels%% *}" = "${mca_levels##* }" ]; then
        mca_id= mca_reason=flat
        return 0
    fi
    mca_reason=control
}

mca_fields() {
    local ma= lev= rows=
    if [ "$family" != none ] || [ "$driver" = mca ] || [ "$driver" = sic ] || [ "$mca_reason" != unsupported ]; then
        if field "$MCA/wired_chg_curr" && uint "$value" 0 30000000; then ma=$((value / 1000)); fi
        if field "$MCA/wired_ctrl_limit" && uint "$value" 0 255; then lev=$value; fi
    fi
    if [ "$driver" = mca ]; then rows=$(printf '%s' "$mca_levels" | tr ' ' ','); fi
    printf '%s\n' "family=$family" "mca_ma=$ma" "mca_level=$lev" "mca_reason=$mca_reason" \
        "mca_count=$mca_count" "sic_reason=$sic_reason" "vote_reason=$vote_reason" \
        "vote_single=$vote_one" "vote_multi=$vote_many" "vote_state=$vote_state" \
        "mca_steps=$rows" "mca_source=$mca_table_source" "instant=1"
}

# A separate current ceiling is available on some MCA builds without usable
# steps. Never change thermal_remove or the second owner's vote. The readable
# combined limit is the largest value we may request or restore.
sic_read() {
    case "$mca_reason" in table|unreadable|flat|control|none) ;; *) return 1 ;; esac
    sic_reason=missing
    [ -e "$MCA/wired_chg_curr" ] || return 1
    sic_reason=readonly
    writable "$MCA/wired_chg_curr" || return 1
    sic_reason=thermal
    field "$MCA/wired_thermal_remove" && [ "$value" = 0 ] || return 1
    sic_reason=level
    field "$MCA/wired_ctrl_limit" && uint "$value" 0 32 &&
        { [ "$mca_count" -eq 0 ] || [ "$value" -le "$mca_count" ]; } || return 1
    sic_reason=current
    field "$MCA/wired_chg_curr" && uint "$value" 500000 30000000 && [ $((value % 1000)) = 0 ] || return 1
    sic_reason=ready actual=$value,1
}

# MCA exposes the *winning* current, not all clients' requests. Only send a
# named quick-charge vote. Do not touch thermal_remove, other clients or IIN.
# A zero quick vote is a hard stop on these drivers. 30000 is the neutral vote.
vote_scan() {
    local mode a b c d rest found=0 name
    vote_reason=missing vote_one= vote_many= vote_owner1= vote_owner2= vote_state=idle
    [ -e "$ICHG" ] || return 1
    vote_reason=readonly
    writable "$ICHG" || return 1
    vote_reason=format
    while read -r mode a b c d rest || [ -n "$mode" ]; do
        [ "$mode" = quick ] || continue
        [ "$found" = 0 ] && [ -z "$rest" ] || return 1
        case "$a/$c" in single:eff_client:?*/multi:eff_client:?*) ;; *) return 1 ;; esac
        vote_owner1=${a#single:eff_client:}
        vote_owner2=${c#multi:eff_client:}
        for name in "$vote_owner1" "$vote_owner2"; do
            case "$name" in ''|*[!A-Za-z0-9_.:-]*) return 1 ;; esac
        done
        uint "$b" 0 30000 && uint "$d" 0 30000 || return 1
        vote_one=$b vote_many=$d found=1
    done < "$ICHG"
    [ "$found" = 1 ] || return 1
    vote_reason=ready
}

# Check BOTH paths. A stricter system winner masks our request. Never describe
# that as our own confirmed vote. A former (stale) ChargeTune value must fail.
vote_winner() {
    if [ "$1" = ctune ]; then
        [ "$2" = "$3" ] || return 1
    elif [ "$3" != 30000 ]; then
        [ "$2" -le "$3" ] || return 1
        vote_state=masked
    fi
}
vote_matches() {
    local goal
    if [ "$1" = 0,0 ]; then goal=30000; vote_state=idle
    else goal=$(( ${1%,*} / 1000 )); vote_state=active; fi
    vote_winner "$vote_owner1" "$vote_one" "$goal" &&
        vote_winner "$vote_owner2" "$vote_many" "$goal" || { vote_state=changed; return 1; }
}
vote_submit() {
    local goal
    if [ "$1" = 0,0 ]; then goal=30000
    else
        valid_control vote "$1" || return 1
        goal=$(( ${1%,*} / 1000 ))
    fi
    write_node "$ICHG" "ctune quick $goal#$goal"
}
vote_verify() {
    local i=0
    while [ "$i" -lt 4 ]; do
        vote_scan && vote_matches "$1" && return 0
        i=$((i+1)); [ "$i" -ge 4 ] || sleep 0.12
    done
    return 1
}
vote_apply() {
    local old="$1" keep="$2" oldbase="$3"
    vote_scan || { error=readback; return 1; }
    # Other clients can come and go without our client having changed.
    # Recover a lost request on explicit resubmission, never fight an owner.
    if [ "$target" = "$old" ] && vote_matches "$old"; then
        save_power "$keep" "$target" "$base" || { error=backup; return 1; }
        return 0
    fi
    save_power 1 "$target" "$base" || { error=backup; return 1; }
    if vote_submit "$target" && vote_verify "$target"; then
        [ "$keep" = 1 ] || save_power 0 || { error=backup; return 1; }
        return 0
    fi
    # Restore only our named client. If the node disappeared, retain evidence
    # so that a later explicit restore can still release that same client.
    error=readback
    if vote_submit "$old" && vote_verify "$old"; then
        save_power "$saved" "$old" "$oldbase" || error=backup
    else
        error=restore
        save_power 1 "$old" "$oldbase" || error=backup
    fi
    return 1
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
        if [ "$item" -le "$1" ] && [ "$n" -ge "${original%,*}" ]; then selected_level=$n; return 0; fi
    done
    return 1
}
mca_read() {
    [ -n "$mca_id" ] && writable "$MCA/wired_ctrl_limit" &&
        field "$MCA/wired_thermal_remove" && [ "$value" = 0 ] &&
        field "$MCA/wired_ctrl_limit" && uint "$value" 0 "$mca_count" || return 1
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
            [ $# -eq 2 ] && [ -n "$mca_id" ] && [ "$2" = "$mca_id" ] && uint "$1" 0 "$mca_count" ;;
        vote)
            [ "$raw" = 0,0 ] || { [ $# -eq 2 ] && [ "$2" = 1 ] && uint "$1" 500000 20000000 && [ $(( $1 % 1000 )) = 0 ]; } ;;
        sic)
            [ $# -eq 2 ] && [ "$2" = 1 ] && uint "$1" 500000 30000000 && [ $(( $1 % 1000 )) = 0 ] ;;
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
        sic) sic_read; return $? ;;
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
        vote) [ "$old" = 0,0 ] && [ "${goal#*,}" = 1 ] ;;
        sic) [ "${goal%,*}" -le "${old%,*}" ] ;;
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
    # Keep using the same driver until its owned snapshot is released.
    local prior= ignored=
    if [ -f "$RUN/power" ]; then IFS=' ' read -r prior ignored < "$RUN/power"; fi
    sic_reason=unchecked
    vote_scan || :
    if [ "$prior" = vote ] && [ "$vote_reason" = ready ]; then
        driver=vote actual=0,0
    elif [ "$prior" = sic ] && read_driver sic; then
        driver=sic
    elif [ "$prior" = qti ] && writable "$CUR" && writable "$EN" && read_driver qti; then
        driver=qti
    elif [ "$prior" = mca ] && read_driver mca; then
        driver=mca
    elif writable "$SLOW" && read_driver oplus; then
        driver=oplus
    elif read_driver mca; then
        driver=mca
    elif [ "$vote_reason" = ready ]; then
        driver=vote actual=0,0
    elif writable "$CUR" && writable "$EN" && read_driver qti; then
        driver=qti
    elif read_driver sic; then
        driver=sic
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
            if [ "$driver" = vote ]; then
                [ "$o" = 0,0 ] && [ "$b" != 0,0 ] || conflict=1
                actual=$e
            fi
            original=$o expected=$e base=$b
            [ "$actual" = "$expected" ] || conflict=1
        else
            conflict=1
        fi
    fi
    max_ma=0 max_w=0 min_ma=1 min_w=1 ceiling_w=
    if [ "$driver" = vote ]; then
        max_ma=20000 min_ma=500
        vote_matches "$actual" || vote_state=changed
        if [ "$saved" = 0 ] && [ "$vote_state" = changed ]; then
            # Own non-neutral winner but no local record (e.g. interrupted install).
            # Offer release of this client; never guess another user's original value.
            saved=1
        fi
    elif [ "$driver" = qti ]; then
        max_ma=3000
        if [ "${original#*,}" = 1 ] && [ "${original%,*}" -lt 3000000 ]; then
            max_ma=$(( ${original%,*} / 1000 ))
        fi
    elif [ "$driver" = sic ]; then
        max_ma=$(( ${original%,*} / 1000 ))
        min_ma=500
    elif [ "$driver" = mca ]; then
        # A more restrictive system setting is the maximum available to users.
        mca_row "${original%,*}" || mca_row 1
        max_ma=$row_ma
        min_ma=${mca_levels##* }
    fi
    if [ "$driver" = mca ] || [ "$driver" = sic ] || [ "$driver" = vote ]; then
        if [ -n "$uv" ]; then
            min_w=$(( (min_ma * (uv / 1000) + (min_ma * (uv % 1000) + 999) / 1000 + 999999) / 1000000 ))
        fi
    fi
    if [ "$driver" = qti ] || [ "$driver" = mca ] || [ "$driver" = sic ] || [ "$driver" = vote ]; then
        # Android mksh can use signed 32-bit arithmetic. Split microvolts
        # into millivolts and a remainder before multiplying by milliamps.
        [ -z "$uv" ] || max_w=$(( (max_ma * (uv / 1000) + max_ma * (uv % 1000) / 1000) / 1000000 ))
        # An MCA watt request is an upper bound, separate from the original
        # current ceiling. Preserve that ceiling even on the direct SIC path.
        ceiling_w=$max_w
        if [ -n "$uv" ] && { [ "$driver" = mca ] || [ "$driver" = sic ] || [ "$driver" = vote ]; }; then
            max_w=70
        fi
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
    elif [ "$driver" = vote ]; then
        enabled=${actual#*,}
        m=$vote_one
        [ "$vote_many" -ge "$m" ] || m=$vote_many
        [ "$m" != 30000 ] || m=
        [ "$base" = - ] || bm=$(( ${base%,*} / 1000 ))
    elif [ "$driver" = qti ] || [ "$driver" = sic ]; then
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
        "max_ma=$max_ma" "max_w=$max_w" "ceiling_w=$ceiling_w" "manual=$manual" "base_ma=$bm" "base_w=$bw" "base_pct=$bp" \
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
        qti|sic|vote)
            ma=${target%,*}
            if [ "${target#*,}" = 0 ] || [ "$ma" -gt "$mlim" ]; then target=$mlim,1; fi ;;
        mca)
            if [ "$stage" = warm ] && mca_select 1500; then ma=$selected_level; else ma=$mca_count; fi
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
    elif [ "$driver" = sic ]; then
        sic_read && [ "$actual" = "$prev" ] || return 1
        write_node "$MCA/wired_chg_curr" "${next%,*}" || return 1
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
    if [ "$driver" = vote ]; then
        vote_apply "$before" "$keep" "$oldbase"
        return $?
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
                    [ "$milliamps" -le "$max_ma" ] || milliamps=$max_ma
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
            mca/watts|sic/watts|vote/watts) uint "$amount" 1 70 && [ "$pct" = - ] || return 0 ;;
            qti/watts) uint "$amount" 1 120 && [ "$pct" = - ] || return 0 ;;
            qti/current|mca/current|sic/current|vote/current) uint "$amount" 1 30000 && [ "$pct" = - ] || return 0 ;;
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
