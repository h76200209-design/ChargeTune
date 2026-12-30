#!/system/bin/sh
MODDIR=${0%/*}
profile=/data/adb/chargetune/live/profile
queued=${profile%/*}/next_charge
xiaomi=${profile%/*}/xiaomi/active
[ -s "$profile" ] || [ -f "$queued" ] || [ -s "$xiaomi" ] || [ -f "$MODDIR/install-app.pending" ] || exit 0
tries=0
while [ "$(getprop sys.boot_completed)" != 1 ]; do
    [ "$tries" -lt 120 ] || exit 0
    tries=$((tries+1))
    sleep 2
done
[ ! -e "$MODDIR/disable" ] && [ ! -e "$MODDIR/remove" ] || exit 0
# Restore temperature control independently of package manager availability.
if [ -s "$profile" ] || [ -f "$queued" ] || [ -s "$xiaomi" ]; then
    sh "$MODDIR/ctl.sh" _boot
fi
if [ -f "$MODDIR/install-app.pending" ]; then
    sh "$MODDIR/lib/companion.sh" auto
fi
