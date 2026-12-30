#!/system/bin/sh
MODDIR=${0%/*}
# Only release controls owned by this module. Leave image and gauge backups alone.
if [ -f "$MODDIR/ctl.sh" ]; then
    sh "$MODDIR/ctl.sh" _uninstall
fi
