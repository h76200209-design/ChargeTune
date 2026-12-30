# CPU policy ceilings are additional constraints. Never change a minimum,
# governor, trip point, a vendor thermal daemon or a charging stop condition.
profile() {
    case "$1" in
        off) set -- off 39 43 80 55 ;;
        cool) set -- cool 37 41 70 45 ;;
        pro) set -- pro 39 43 80 55 ;;
        extreme) set -- extreme 41 44 90 70 ;;
        custom)
            [ $# -eq 5 ] && uint "$2" 33 50 && uint "$3" 35 52 &&
                [ "$3" -ge $(( $2 + 2 )) ] && uint "$4" 50 95 &&
                uint "$5" 35 "$4" || return 1 ;;
        *) return 1 ;;
    esac
    mode=$1 warm=$2 hot=$3 warm_cpu=$4 hot_cpu=$5
}

load_profile() {
    local m a b c d extra
    profile off
    if [ -f "$DATA/profile" ]; then
        IFS=' ' read -r m a b c d extra < "$DATA/profile" &&
            [ -z "$extra" ] && profile "$m" "$a" "$b" "$c" "$d" || error=backup
    fi
    stage=normal therm_error=none
    field "$RUN/stage" && case "$value" in warm|hot|sensor) stage=$value ;; esac
    field "$RUN/report" && case "$value" in sensor|cpu|charge|conflict) therm_error=$value ;; esac
    return 0
}

# Eclipse owns the Xiaomi vendor configuration. Read its marker as data only.
detect_external() {
    local dir id marker conf
    eclipse=none
    for dir in "$MODULES/Eclipse" "$MODULES/eclipse"; do
        [ -f "$dir/module.prop" ] && [ -f "$dir/thermal.sh" ] &&
            [ ! -e "$dir/disable" ] && [ ! -e "$dir/remove" ] || continue
        id=$(grep '^id=' "$dir/module.prop" 2>/dev/null | tr -d '\r' | tr 'A-Z' 'a-z')
        [ "$id" = id=eclipse ] || continue
        eclipse=unknown
        marker=$ECLIPSE_CONFIG/files.ini
        if [ -e "$marker" ]; then
            [ -f "$marker" ] && [ -r "$marker" ] || return 0
            marker=$(tr -d '\r' < "$marker" | tr 'A-Z' 'a-z' | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')
        else
            marker=
        fi
        case "$marker" in
            official|cool|pro|extreme|danger) eclipse=$marker ;;
            '')
                for conf in "$ECLIPSE_CONFIG"/*.conf; do [ ! -f "$conf" ] || return 0; done
                eclipse=official ;;
        esac
        return 0
    done
}
eclipse_active() {
    [ "$eclipse" != none ] && [ "$eclipse" != official ]
}

choose_stage() {
    # Normal releases only our own thermal caps. Manual limits and the saved
    # profile remain intact while Eclipse is active, even across reboots.
    if [ "$mode" = off ] || eclipse_active; then stage=normal
    elif [ -z "$temp" ]; then stage=sensor
    elif [ "$temp" -ge $((hot*10)) ]; then stage=hot
    elif { [ "$stage" = hot ] || [ "$stage" = sensor ]; } &&
         [ "$temp" -gt $(( (hot-2)*10 )) ]; then stage=hot
    elif [ "$temp" -ge $((warm*10)) ]; then stage=warm
    elif [ "$stage" != normal ] && [ "$temp" -gt $(( (warm-2)*10 )) ]; then stage=warm
    else stage=normal
    fi
}

cpu_probe() {
    local root=$1
    writable "$root/scaling_max_freq" || return 1
    field "$root/cpuinfo_max_freq" && uint "$value" 10000 20000000 || return 1
    peak=$value
    field "$root/scaling_min_freq" && uint "$value" 1 "$peak" || return 1
    floor=$value
    field "$root/scaling_max_freq" && uint "$value" "$floor" "$peak" || return 1
    ceiling=$value
}

# Resolve to an actual OPP when the kernel exports the table. The floor is read-only.
cpu_goal() {
    local aim=$((peak * $1 / 100)) best=0 f
    goal=$original_cpu
    [ "$aim" -lt "$goal" ] || return 0
    if field "$root/scaling_available_frequencies" && [ -n "$value" ]; then
        case "$value" in *[!0-9[:space:]]*) return 1 ;; esac
        for f in $value; do
            uint "$f" "$floor" "$aim" && [ "$f" -gt "$best" ] && best=$f
        done
        goal=$best
    else
        goal=$aim
    fi
    [ "$goal" -ge "$floor" ] || goal=$floor
    [ "$goal" -le "$original_cpu" ] || goal=$original_cpu
    return 0
}

cpu_apply() {
    local file="$RUN/cpu.$idx" attr="$root/scaling_max_freq"
    local original_cpu="$ceiling" last="$ceiling" goal requested result extra
    if [ -f "$file" ]; then
        IFS=' ' read -r original_cpu last requested result extra < "$file" &&
            [ -z "$extra" ] && uint "$original_cpu" 1 "$peak" &&
            uint "$last" 1 "$original_cpu" || return 1
        case "$result" in
            '') [ -z "$requested" ] || return 1 ;;
            rounded|rejected) uint "$requested" 1 "$original_cpu" || return 1 ;;
            *) return 1 ;;
        esac
        if [ "$ceiling" != "$last" ]; then
            # HAL or another controller took over. Do not chase their limit.
            [ "$stage" = normal ] && rm -f "$file"
            return 1
        fi
    fi
    case "$stage" in
        normal) goal=$original_cpu ;;
        warm) cpu_goal "$warm_cpu" || return 1 ;;
        hot|sensor) cpu_goal "$hot_cpu" || return 1 ;;
    esac
    [ "$goal" -ge "$floor" ] || return 1
    if [ "$requested" = "$goal" ] && [ "$stage" != normal ]; then
        [ "$result" != rounded ] || return 0
        [ "$result" != rejected ] || [ "$explicit_profile" = 1 ] || return 1
    fi
    if [ "$goal" != "$ceiling" ]; then
        field "$attr" && [ "$value" = "$ceiling" ] || return 1
        store_line "cpu.$idx" "$original_cpu $goal" || return 1
        if ! write_node "$attr" "$goal"; then
            store_line "cpu.$idx" "$original_cpu $last $goal rejected"
            return 1
        fi
        field "$attr" && uint "$value" "$floor" "$peak" || return 1
        if [ "$value" != "$goal" ]; then
            # A policy without an exported OPP table may round a kHz request down.
            if [ "$value" -lt "$goal" ] && [ "$stage" != normal ] &&
                [ ! -r "$root/scaling_available_frequencies" ]; then
                store_line "cpu.$idx" "$original_cpu $value $goal rounded" || return 1
            else
                [ "$value" != "$last" ] || store_line "cpu.$idx" "$original_cpu $last $goal rejected"
                return 1
            fi
        fi
        ceiling=$value
    fi
    if [ "$ceiling" = "$original_cpu" ] && [ -f "$file" ]; then rm -f "$file"; fi
    return 0
}

cpu_list() {
    local root idx floor peak ceiling
    cpus=0 caps= cpu_failed=0
    for root in "$CPU"/policy[0-9]*; do
        [ -d "$root" ] || continue
        idx=${root##*policy}
        uint "$idx" 0 255 || continue
        if ! cpu_probe "$root"; then
            if [ -f "$RUN/cpu.$idx" ]; then cpu_failed=1; fi
            continue
        fi
        if [ "$1" = apply ]; then
            cpu_apply || cpu_failed=1
        fi
        [ -z "$caps" ] || caps="$caps,"
        caps="$caps$idx:$ceiling"
        cpus=$((cpus + 1))
    done
    if [ "$1" = apply ]; then
        for file in "$RUN"/cpu.*; do
            [ -f "$file" ] || continue
            [ -d "$CPU/policy${file##*.}" ] || cpu_failed=1
        done
    fi
}

thermal_command() {
    local explicit_profile=1
    case "$1" in
        off|cool|pro|extreme) [ $# -eq 1 ] || { error=invalid; return 1; } ;;
        custom) [ $# -eq 5 ] || { error=invalid; return 1; } ;;
        *) error=invalid; return 1 ;;
    esac
    if [ "$1" != off ]; then
        if eclipse_active; then error=eclipse; return 1; fi
        [ -n "$temp" ] || { error=sensor; return 1; }
        cpu_list scan
        [ "$cpus" -gt 0 ] || [ "$driver" != none ] || { error=unsupported; return 1; }
    fi
    profile "$@" || { error=range; return 1; }
    atomic_line "$DATA/profile" "$mode $warm $hot $warm_cpu $hot_cpu" || { error=backup; return 1; }
    rm -f "$RUN/pause" "$RUN/failure"
    choose_stage
    apply_stage
}

apply_stage() {
    local prev
    therm_error=none
    cpu_list apply
    if [ "$cpu_failed" = 1 ]; then therm_error=cpu; fi
    if [ "$conflict" = 1 ]; then
        therm_error=conflict
    elif [ -f "$RUN/pause" ] || [ -f "$RUN/failure" ]; then
        therm_error=charge
    elif ! reconcile_power "$base"; then
        # A rejected write is reported and held until a new explicit request.
        store_line failure 1
        therm_error=charge
    fi
    if [ "$stage" = sensor ]; then therm_error=sensor; fi
    field "$RUN/stage"; prev=$value
    [ "$prev" = "$stage" ] || store_line stage "$stage" || error=backup
    field "$RUN/report"; prev=$value
    [ "$prev" = "$therm_error" ] || store_line report "$therm_error" || error=backup
    return 0
}
