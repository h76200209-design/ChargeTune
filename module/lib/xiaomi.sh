# Optional Xiaomi-only provider. The original vendor directory is never a
# destination of cp/rm/chattr. Two private slots allow a verified rollback.
XI_HASH=d38020534be59e2c8ba641bf7911ed72209909db212532699b48e72319379aad

xi_same() {
    local a b
    a=$(stat -L -c '%d:%i' "$1" 2>/dev/null) && b=$(stat -L -c '%d:%i' "$2" 2>/dev/null) &&
        [ -n "$a" ] && [ "$a" = "$b" ]
}

xi_hash() {
    local h
    h=$(sha256sum "$1" 2>/dev/null) || return 1
    printf '%s' "${h%% *}"
}

xi_slot() {
    local name
    xi_live=none
    for name in A B; do
        if [ -d "$XHOME/$name/conf" ] && xi_same "$XHOME/$name/conf" "$XGLOBAL"; then
            xi_live=$name
            break
        fi
    done
}

xi_meta() {
    local extra
    case "$1" in A|B) ;; *) return 1 ;; esac
    [ ! -L "$XHOME/$1" ] && [ ! -L "$XHOME/$1/conf" ] &&
        [ -f "$XHOME/$1/info" ] && [ ! -L "$XHOME/$1/info" ] &&
        IFS=' ' read -r xi_kind xi_ro xi_stamp extra < "$XHOME/$1/info" && [ -z "$extra" ] || return 1
    case "$xi_kind" in cool|pro|extreme|danger) ;; *) return 1 ;; esac
    case "$xi_ro" in 0|1) ;; *) return 1 ;; esac
    [ "${#xi_stamp}" = 64 ]
}

xi_supported_kernel() {
    local release major minor
    release=$(uname -r)
    major=${release%%.*}
    minor=${release#*.}
    minor=${minor%%.*}
    uint "$major" 5 99 && { [ "$major" -gt 5 ] || uint "$minor" 10 999; }
}

xi_source() {
    xi_src=
    for xi_src in "$VENDOR_ETC" "$ODM_ETC"; do
        [ -f "$xi_src/thermal-normal.conf" ] && [ -r "$xi_src/thermal-normal.conf" ] && return 0
    done
    xi_src=
    return 1
}

xi_id() {
    local fp stock key
    fp=$(getprop ro.build.fingerprint 2>/dev/null)
    [ "$device" != unknown ] && [ -n "$fp" ] && xi_source || return 1
    stock=$(xi_hash "$xi_src/thermal-normal.conf") || return 1
    key=$(printf '%s\n' "$device" "$fp" "$stock" | sha256sum) || return 1
    xi_fw=${key%% *}
}

xi_clear_target() {
    local name
    [ -d "$ECLIPSE_CONFIG" ] && [ ! -L "$ECLIPSE_CONFIG" ] || return 1
    for name in "$ECLIPSE_CONFIG"/*.conf; do
        [ ! -e "$name" ] && [ ! -L "$name" ] || return 1
    done
    if [ -e "$ECLIPSE_CONFIG/files.ini" ] || [ -L "$ECLIPSE_CONFIG/files.ini" ]; then
        [ -f "$ECLIPSE_CONFIG/files.ini" ] && [ ! -L "$ECLIPSE_CONFIG/files.ini" ] &&
            [ "$(cat "$ECLIPSE_CONFIG/files.ini")" = official ] || return 1
    fi
    # Never stack a ChargeTune mount over a different module.
    [ -r "$PROC/self/mountinfo" ] || return 1
    grep -Fq " $ECLIPSE_CONFIG " "$PROC/self/mountinfo" 2>/dev/null
    [ "$?" = 1 ]
}

detect_eclipse() {
    local brands
    xiaomi=none xi_error=none xi_lock=0 xi_live=none xi_ext=0 eclipse=none
    brands=$(printf '%s %s' "$(getprop ro.product.brand 2>/dev/null)" \
        "$(getprop ro.product.manufacturer 2>/dev/null)" | tr 'A-Z' 'a-z')
    case " $brands " in
        *" oppo "*|*" oplus "*|*" oneplus "*|*" realme "*) return 0 ;;
        *" xiaomi "*|*" redmi "*|*" poco "*) ;;
        *) return 0 ;;
    esac
    detect_external
    if [ "$eclipse" != none ]; then xi_ext=1 xiaomi=external; fi
    [ ! -L "$XHOME" ] || { xi_error=storage; return 0; }
    xi_slot
    if [ "$xi_live" != none ]; then
        xiaomi=builtin eclipse=unknown
        if xi_meta "$xi_live"; then eclipse=$xi_kind xi_lock=$xi_ro
        else xi_error=modified; fi
        if [ "$xi_ext" = 1 ]; then xi_error=external; fi
        return 0
    fi
    [ "$xi_ext" = 0 ] || return 0
    if ! xi_supported_kernel; then xi_error=kernel
    elif ! xi_source; then xi_error=source
    elif [ ! -x "$MOD/lib/Eclipse" ]; then xi_error=engine
    elif [ ! -d "$ECLIPSE_CONFIG" ] || [ -L "$ECLIPSE_CONFIG" ]; then xi_error=storage
    elif ! xi_clear_target; then xi_error=occupied
    else
        xiaomi=builtin eclipse=official
        if field "$XHOME/notice"; then
            case "$value" in changed|modified|restart|stock_restart|mount|manual|external|interrupted) xi_error=$value ;; esac
        elif [ -s "$XHOME/active" ]; then xi_error=interrupted; fi
    fi
    return 0
}

# Validate all names, types and sizes before operating on any output.
xi_name() {
    case "$1" in *[!A-Za-z0-9_.-]*|*..*) return 1 ;; thermal*.conf) return 0 ;; *) return 1 ;; esac
}
xi_files() {
    local f n sz meta count=0 total=0
    [ -d "$1" ] && [ ! -L "$1" ] && [ -f "$1/thermal-normal.conf" ] || return 1
    for f in "$1"/* "$1"/.[!.]* "$1"/..?*; do
        [ ! -L "$f" ] || return 1
        [ -e "$f" ] || continue
        n=${f##*/}
        # The stock preset generator emits a per-folder files.ini. Treat it as
        # metadata only and do not copy it into the mounted directory.
        if [ "$n" = files.ini ] && [ -n "$2" ]; then
            [ -f "$f" ] && [ "$(stat -c %s "$f")" -le 16 ] && [ "$(cat "$f")" = "$2" ] || return 1
            continue
        fi
        xi_name "$n" && [ -f "$f" ] && meta=$(stat -c '%h %s' "$f") || return 1
        sz=${meta#* }
        [ "${meta%% *}" = 1 ] && uint "$sz" 1 2097152 || return 1
        count=$((count+1)) total=$((total+sz))
        [ "$count" -le 256 ] && [ "$total" -le 16777216 ] || return 1
    done
    [ "$count" -gt 0 ]
}

xi_manifest() { (cd "$1/conf" && sha256sum ./*.conf); }
xi_verify() {
    xi_files "$1/conf" && [ -s "$1/checksums" ] && xi_manifest "$1" | cmp -s - "$1/checksums"
}

xi_generate() {
    [ -x "$MOD/lib/Eclipse" ] && [ ! -L "$MOD/lib/Eclipse" ] &&
        [ "$(xi_hash "$MOD/lib/Eclipse")" = "$XI_HASH" ] || return 1
    timeout 15 "$MOD/lib/Eclipse" "$xi_src" "$XHOME/generated" </dev/null >/dev/null 2>&1
}
xi_perms() {
    chown 0:1000 "$1" "$1"/*.conf && chmod 0750 "$1" && chmod 0640 "$1"/*.conf
}

# The caller is already root. A private or inaccessible mount namespace must
# fail closed. Never report success from a mount visible only to the caller.
xi_visible() {
    xi_same "$ECLIPSE_CONFIG" "$XGLOBAL"
}
xi_attach() {
    local dir="$XHOME/$1/conf"
    xi_clear_target && xi_visible && xi_verify "$XHOME/$1" || return 1
    mount -o bind "$dir" "$ECLIPSE_CONFIG" || return 1
    if xi_same "$dir" "$ECLIPSE_CONFIG" && xi_visible &&
        restorecon "$ECLIPSE_CONFIG" "$ECLIPSE_CONFIG"/*.conf >/dev/null 2>&1; then
        if [ "$2" = 0 ]; then return 0; fi
        if mount -o remount,bind,ro "$dir" "$ECLIPSE_CONFIG" &&
            grep -Fq " $ECLIPSE_CONFIG ro," "$PROC/self/mountinfo"; then return 0; fi
    fi
    if xi_same "$dir" "$ECLIPSE_CONFIG"; then umount "$ECLIPSE_CONFIG"; fi
    return 1
}
xi_detach() {
    case "$1" in A|B) ;; *) return 1 ;; esac
    xi_visible && xi_same "$XHOME/$1/conf" "$ECLIPSE_CONFIG" &&
        umount "$ECLIPSE_CONFIG" && xi_visible && ! xi_same "$XHOME/$1/conf" "$ECLIPSE_CONFIG"
}
xi_daemon() {
    local pid
    pid=$(pidof mi_thermald 2>/dev/null)
    uint "$pid" 1 99999999 && printf '%s' "$pid"
}
xi_reload() {
    local old now i=0
    old=$(xi_daemon)
    setprop ctl.restart mi_thermald >/dev/null 2>&1 || return 1
    while [ "$i" -lt 20 ]; do
        sleep 0.25
        i=$((i+1))
        now=$(xi_daemon)
        [ -n "$now" ] && [ "$now" != "$old" ] || continue
        xi_same "$ECLIPSE_CONFIG" "$PROC/$now/root$ECLIPSE_CONFIG" || continue
        sleep 0.5
        [ "$(xi_daemon)" = "$now" ] && return 0
    done
    return 1
}

# Commit the boot preference only after the new daemon sees the selected slot.
xi_switch() {
    local prev=$xi_live was_locked=$xi_lock next=$1 locked=$2 attached=0
    [ "$prev" != "$next" ] || return 0
    xi_visible || { error=xi_mount; return 1; }
    # An explicit restore must never resurrect a previous preset, even if the
    # daemon cannot restart. Disarm automatic activation before unmounting.
    if [ "$next" = none ]; then
        rm -f "$XHOME/active" || { error=backup; return 1; }
        xi_detach "$prev" || { error=xi_mount; return 1; }
        xi_live=none
        if ! xi_reload; then
            atomic_line "$XHOME/notice" stock_restart
            error=xi_stock_restart
            return 1
        fi
        rm -f "$XHOME/notice"
        return 0
    fi
    if [ "$prev" != none ]; then
        xi_detach "$prev" || { error=xi_mount; return 1; }
    fi
    if xi_attach "$next" "$locked"; then
        attached=1
        if xi_reload; then
            if atomic_line "$XHOME/active" "$next"; then
                rm -f "$XHOME/notice"
                xi_live=$next
                return 0
            fi
            error=backup
        else error=xi_restart; fi
    else error=xi_mount; fi
    # If activation fails, restore the previous verified mount, or the
    # unmodified stock directory. Never detach a foreign mount on failure.
    if [ "$attached" = 1 ]; then
        xi_detach "$next" || { error=restore; return 1; }
    fi
    if [ "$prev" != none ]; then
        xi_attach "$prev" "$was_locked" || error=restore
    fi
    xi_reload || error=restore
    return 1
}

xi_prepare() {
    local next=A target kind="$2" locked=0 path expected src
    [ "$xi_live" != A ] || next=B
    target="$XHOME/$next"
    [ ! -L "$target" ] && [ ! -L "$XHOME/generated" ] || { error=backup; return 1; }
    # These are fixed private scratch paths. Never remove the live slot.
    if [ -d "$target/conf" ] && xi_same "$target/conf" "$ECLIPSE_CONFIG"; then error=xi_mount; return 1; fi
    rm -rf "$target" "$XHOME/generated" || { error=backup; return 1; }
    mkdir -p "$target/conf" || { error=backup; return 1; }
    if [ "$1" = mode ]; then
        mkdir "$XHOME/generated" && xi_generate || { error=xi_engine; return 1; }
        src="$XHOME/generated/$kind"
        xi_files "$src" "$kind" || { error=xi_engine; return 1; }
        locked=$xi_lock
    else
        src="$XHOME/$xi_live/conf"
        kind=$eclipse locked=$xi_lock
        if [ "$1" = lock ]; then locked=$2; fi
    fi
    cp "$src"/*.conf "$target/conf/" && rm -rf "$XHOME/generated" || { error=backup; return 1; }
    if [ "$1" = edit ]; then
        path="$target/conf/$2" expected=$3
        [ -f "$path" ] && [ "$(xi_hash "$path")" = "$expected" ] || { error=xi_modified; return 1; }
        head -c 2097153 > "$path" &&
            [ "$(xi_hash "$path")" = "$4" ] || { error=xi_modified; return 1; }
    fi
    xi_files "$target/conf" && xi_perms "$target/conf" &&
        xi_manifest "$target" > "$target/checksums" &&
        atomic_line "$target/info" "$kind $locked $xi_fw" || { error=backup; return 1; }
    if [ "$xi_live" != none ]; then
        xi_verify "$XHOME/$xi_live" || { error=xi_modified; return 1; }
    fi
    xi_switch "$next" "$locked"
}

xiaomi_command() {
    case "$1/$2" in
        mode/official|mode/cool|mode/pro|mode/extreme|mode/danger|lock/0|lock/1)
            [ $# -eq 2 ] || { error=invalid; return 1; } ;;
        edit/*)
            [ $# -eq 4 ] && xi_name "$2" && [ "${#3}" = 64 ] && [ "${#4}" = 64 ] ||
                { error=invalid; return 1; }
            case "$3$4" in *[!a-f0-9]*) error=invalid; return 1 ;; esac ;;
        *) error=invalid; return 1 ;;
    esac
    [ "$xiaomi" = builtin ] || { error=xi_unsupported; return 1; }
    mkdir -p "$XHOME" || { error=backup; return 1; }
    if [ "$1/$2" = mode/official ]; then
        if [ "$xi_live" = none ]; then rm -f "$XHOME/active" "$XHOME/notice"
        else xi_switch none 0; fi
        return $?
    fi
    [ "$xi_ext" = 0 ] && xi_visible && xi_id || { error=xi_unsupported; return 1; }
    xi_daemon >/dev/null || { error=xi_restart; return 1; }
    if [ "$xi_live" != none ]; then
        xi_meta "$xi_live" && [ "$xi_stamp" = "$xi_fw" ] && xi_verify "$XHOME/$xi_live" ||
            { error=xi_modified; return 1; }
    elif [ "$1" != mode ]; then error=invalid; return 1
    fi
    xi_prepare "$@"
}

# A changed firmware, a failed activation, or an explicitly high-risk mode
# requires a fresh user decision. Never try the same failed switch every boot.
xi_boot() {
    local slot why=changed
    [ "$xi_live" = none ] && [ -s "$XHOME/active" ] && [ ! -L "$XHOME" ] || return 0
    field "$XHOME/active"; slot=$value
    if [ "$xi_ext" = 1 ]; then why=external
    elif [ "$xiaomi" = builtin ] && xi_meta "$slot" && xi_id && [ "$xi_stamp" = "$xi_fw" ]; then
        if [ "$xi_kind" = danger ]; then why=manual
        elif ! xi_verify "$XHOME/$slot"; then why=modified
        elif ! xi_daemon >/dev/null; then why=restart
        else
            atomic_line "$XHOME/notice" interrupted && rm -f "$XHOME/active" || return 1
            if xi_switch "$slot" "$xi_ro"; then return 0; fi
            case "$error" in xi_mount) why=mount ;; *) why=restart ;; esac
            error=none
        fi
    fi
    atomic_line "$XHOME/notice" "$why" && rm -f "$XHOME/active"
}

xi_shutdown() {
    local name
    [ ! -L "$XHOME" ] && [ -d "$XHOME" ] || return 0
    rm -f "$XHOME/active" || return 1
    # Installation state and device properties can change between activation
    # and cleanup. Resolve ownership again even when the brand no longer matches.
    xi_slot
    if [ "$xi_live" != none ]; then
        xi_detach "$xi_live" || return 1
        xi_reload || error=xi_restart
    fi
    rm -f "$XHOME/notice"
    if [ "$1" = _uninstall ]; then
        xi_visible || return 1
        for name in A B; do
            [ ! -L "$XHOME/$name" ] && [ ! -L "$XHOME/$name/conf" ] || return 1
            if xi_same "$XHOME/$name/conf" "$ECLIPSE_CONFIG"; then return 1; fi
        done
        rm -rf "$XHOME/A" "$XHOME/B" "$XHOME/generated"
        rmdir "$XHOME" 2>/dev/null || :
    fi
}
