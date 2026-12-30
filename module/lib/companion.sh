#!/system/bin/sh
# A package-manager install is attempted only after a new module install,
# or when the user explicitly presses the module's action button.
umask 077
mod=${0%/*}/..
app=$mod/app
apk=$app/ChargeTune.apk
pkg=com.chargetune.tuner
pending=$mod/install-app.pending
lock=$mod/install-app.lock
case "$1" in auto|manual) ;; *) exit 2 ;; esac
[ ! -e "$mod/disable" ] && [ ! -e "$mod/remove" ] || exit 1
[ "$1" != auto ] || [ -f "$pending" ] || exit 0

# A manual retry may coincide with the first boot.
n=0
while ! mkdir "$lock" 2>/dev/null; do
    n=$((n+1))
    if [ "$n" = 3 ]; then
        owner=$(cat "$lock/pid" 2>/dev/null)
        case "$owner" in ''|*[!0-9]*) owner= ;; esac
        if [ -z "$owner" ] || ! kill -0 "$owner" 2>/dev/null; then
            rm -f "$lock/pid"
            rmdir "$lock" 2>/dev/null
        fi
    fi
    [ "$n" -lt 15 ] || { echo '应用安装正在进行，请稍后重试。'; exit 1; }
    sleep 1
done
trap 'rm -f "$lock/pid"; rmdir "$lock" 2>/dev/null' EXIT
trap 'exit 1' HUP INT TERM
echo "$$" > "$lock/pid" || exit 1
[ "$1" != auto ] || [ -f "$pending" ] || exit 0

finish() {
    printf '%s\n' "$2" > "$mod/install-app.status"
    rm -f "$pending"
    printf '%s\n' "$3"
    exit "$1"
}
invalid() { finish 1 invalid '应用文件校验失败，请重新获取完整模块。'; }

wanted=$(cat "$app/versionCode") || invalid
case "$wanted" in ''|0*|*[!0-9]*|??????????*) invalid ;; esac
checksum=$(sha256sum "$apk") || invalid
[ "${checksum%% *}" = "$(cat "$app/ChargeTune.sha256")" ] || invalid
bytes=$(stat -c %s "$apk") || invalid
case "$bytes" in ''|0*|*[!0-9]*|??????????*) invalid ;; esac
sdk=$(getprop ro.build.version.sdk)
case "$sdk" in ''|*[!0-9]*) invalid ;; esac
[ "$sdk" -ge 33 ] || finish 1 sdk '应用需要 Android 13 或更高版本，可继续使用模块 WebUI。'

# Only accept the exact package. A package filter also returns partial matches.
query() {
    version=
    rows=$(pm list packages --show-versioncode --user 0 "$pkg" 2>/dev/null) || return 1
    while IFS= read -r row; do
        case "$row" in
            "package:$pkg versionCode:"*)
                version=${row#* versionCode:}
                version=${version%% *}
                case "$version" in ''|*[!0-9]*) return 1 ;; esac
                return 0 ;;
            "package:$pkg"|"package:$pkg "*) return 1 ;;
            package:*|'') ;;
            *) return 1 ;;
        esac
    done <<ROWS
$rows
ROWS
    # If the ROM omits versionCode, never silently replace a visible app.
    if pm path --user 0 "$pkg" 2>/dev/null | grep -q '^package:'; then return 1; fi
    return 0
}
current() {
    [ -n "$version" ] || return 1
    [ "${#version}" -gt 9 ] || [ "$version" -ge "$wanted" ]
}

n=0
until query; do
    n=$((n+1))
    [ "$n" -lt 6 ] || finish 1 unavailable '系统包管理器暂不可用，请稍后点模块「操作」重试。'
    sleep 2
done
if current; then
    finish 0 current '已安装同版或新版 ChargeTune，保留现有版本。'
fi
[ ! -e "$mod/disable" ] && [ ! -e "$mod/remove" ] || exit 1
# Feed a pipe to Package Manager so it need not open anything under /data/adb.
# Keep Android signature and version checks. Never uninstall or grant privileges.
# With -S and no path, pm consumes stdin. Android 17 rejects a trailing "-".
out=$(cat "$apk" | pm install -r --user 0 -S "$bytes" 2>&1)
result=$?
if [ "$result" = 0 ] && query && current; then
    finish 0 installed 'ChargeTune 已安装，可在桌面打开。'
fi
case "$out" in
    *INSTALL_FAILED_UPDATE_INCOMPATIBLE*|*INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES*)
        finish 1 signature '签名冲突，已保留原应用和数据。请使用与原应用同签名的版本。' ;;
    *INSTALL_FAILED_VERSION_DOWNGRADE*)
        finish 1 newer '系统拒绝降级，已保留现有版本。' ;;
    *INSTALL_FAILED_NO_MATCHING_ABIS*)
        finish 1 abi '内置应用需要 ARM64 支持，可继续使用模块 WebUI。' ;;
    *INSTALL_FAILED_INSUFFICIENT_STORAGE*)
        finish 1 storage '存储空间不足，清理后请点模块「操作」重试。' ;;
    *) finish 1 failed '安装未能确认，请检查系统安装提示，或手动安装模块中 app/ChargeTune.apk。' ;;
esac
