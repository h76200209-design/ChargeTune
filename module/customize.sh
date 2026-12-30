#!/system/bin/sh
# Extraction and the default file contexts are handled by the root manager.
ui_print "- ChargeTune 1.5.0 · 实时功率与自定义档"
for script in ctl.sh action.sh service.sh uninstall.sh; do
    [ -f "$MODPATH/$script" ] || abort "缺少 $script，请重新选择模块压缩包"
    set_perm "$MODPATH/$script" 0 0 0755
done
for entry in lib/power.sh lib/thermal.sh lib/xiaomi.sh lib/companion.sh app/ChargeTune.apk app/ChargeTune.sha256 app/versionCode webroot/index.html webroot/app.js webroot/style.css; do
    [ -f "$MODPATH/$entry" ] || abort "缺少 $entry，请重新选择模块压缩包"
    set_perm "$MODPATH/$entry" 0 0 0644
done
generator=$(sha256sum "$MODPATH/lib/Eclipse") || abort "缺少小米定制温控组件"
[ "${generator%% *}" = d38020534be59e2c8ba641bf7911ed72209909db212532699b48e72319379aad ] || abort "小米定制温控组件校验失败"
set_perm "$MODPATH/lib/Eclipse" 0 0 0755
checksum=$(sha256sum "$MODPATH/app/ChargeTune.apk") || abort "无法校验内置应用"
[ "${checksum%% *}" = "$(cat "$MODPATH/app/ChargeTune.sha256")" ] || abort "内置 APK 校验失败，请重新获取模块"
echo pending > "$MODPATH/install-app.pending" || abort "无法记录应用安装请求"
ui_print "- 首次重启后为主用户自动安装或升级 ChargeTune 应用"
ui_print "- 已安装同版或新版会跳过。签名冲突会保留原应用"
ui_print "- 未显示应用时，点模块「操作」重试，或使用 WebUI"
ui_print "- 首次安装不启用温控，不修改充电驱动"
ui_print "- 安装时不刷分区，不替换厂商温控文件"
ui_print "- 手机可直接调功率或预约下次充电。定制温控仅限兼容的小米系设备"
