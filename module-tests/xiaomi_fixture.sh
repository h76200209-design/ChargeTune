# Portable, unprivileged simulation. No vendor services, real mounts or su.
xi_supported_kernel() { [ ! -e ./old-kernel ]; }
xi_perms() { :; }
xi_generate() {
    [ "$(xi_hash "$MOD/lib/Eclipse")" = "$XI_HASH" ] || return 1
    sh "$MOD/lib/Eclipse" "$xi_src" "$XHOME/generated"
}
xi_same() {
    case "$1" in
        "$XHOME/A/conf") [ "$(cat ./mounted 2>/dev/null)" = A ] ;;
        "$XHOME/B/conf") [ "$(cat ./mounted 2>/dev/null)" = B ] ;;
        *) [ ! -f ./private-view ] ;;
    esac
}
xi_daemon() { [ ! -e ./no-daemon ] && echo 1234; }
xi_reload() {
    echo restart >> ./daemon-calls
    if [ -f ./restart-fail ]; then rm -f ./restart-fail; return 1; fi
    return 0
}
restorecon() { [ ! -f ./label-fail ]; }
mount() {
    [ "$1" = -o ] && [ "$4" = "$ECLIPSE_CONFIG" ] || return 1
    if [ -f ./mount-fail ]; then rm -f ./mount-fail; return 1; fi
    case "$2" in
        bind)
            [ ! -f ./mounted ] || return 1
            case "$3" in
                "$XHOME/A/conf") echo A > ./mounted ;;
                "$XHOME/B/conf") echo B > ./mounted ;;
                *) return 1 ;;
            esac ;;
        remount,bind,ro)
            [ -f ./mounted ] && [ ! -e ./lock-fail ] || return 1
            echo "1 2 3 4 $ECLIPSE_CONFIG ro,nodev" > ./mock-proc/self/mountinfo ;;
        *) return 1 ;;
    esac
}
umount() {
    [ "$1" = "$ECLIPSE_CONFIG" ] && [ -f ./mounted ] && [ ! -f ./detach-fail ] || return 1
    : > ./mock-proc/self/mountinfo
    rm -f ./mounted
}
# Tripwire for unintended real system operations.
chown() { return 1; }
setprop() { return 1; }
