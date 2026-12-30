#!/system/bin/sh
MODDIR=${0%/*}
[ ! -e "$MODDIR/disable" ] && [ ! -e "$MODDIR/remove" ] || { echo '请先启用 ChargeTune 模块。'; exit 1; }
if [ "$(am get-current-user 2>/dev/null)" != 0 ]; then
    echo '请切换到手机主用户后再打开 ChargeTune。'
    exit 1
fi
sh "$MODDIR/lib/companion.sh" manual || exit 1
# Open the same navigation-only destination as the launcher and QS tile.
am start --user 0 -n com.chargetune.tuner/.MainActivity \
    -a com.chargetune.tuner.POWER -f 0x34000000 || {
    echo '请从桌面打开 ChargeTune，或在系统应用设置中检查是否已停用。'
    exit 1
}
