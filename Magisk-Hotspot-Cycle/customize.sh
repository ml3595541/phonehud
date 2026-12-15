#!/system/bin/sh
ui_print "****************************************"
ui_print " Hotspot AutoStart 1.3.0"
ui_print "****************************************"

SDK="$(getprop ro.build.version.sdk)"
case "$SDK" in
    ''|*[!0-9]*) abort "! Cannot determine Android API level." ;;
esac
[ "$SDK" -ge 30 ] || abort "! Android 11 / API 30 or later is required."
command -v timeout >/dev/null 2>&1 || abort "! timeout is required."
timeout -s KILL 1 true >/dev/null 2>&1 || abort "! timeout must support -s KILL."

CONF="$MODPATH/config/hotspot.conf"
OLD_CONF="${NVBASE:-/data/adb}/modules/hotspot_autostart/config/hotspot.conf"
if [ "$CONF" != "$OLD_CONF" ] && [ -f "$OLD_CONF" ]; then
    cp -f "$OLD_CONF" "$CONF" || abort "! Cannot preserve existing configuration."
    ui_print "- Existing configuration and password preserved."
fi

# 开机强制循环热点 + 5 秒延时（旧配置也迁移）
if ! grep -q '^FORCE_AP_CYCLE=' "$CONF" 2>/dev/null; then
    printf '\n# 开机时热点已开启则先关再开一次\nFORCE_AP_CYCLE=true\nAP_CYCLE_WAIT=3\n' >> "$CONF"
fi
if ! grep -q '^RESTART_AFTER_START=' "$CONF" 2>/dev/null; then
    printf '\n# 启动成功后再关开一次，强制广播 SSID\nRESTART_AFTER_START=true\n' >> "$CONF"
fi
if ! grep -q '^CHANNEL=' "$CONF" 2>/dev/null; then
    printf "\n# 固定 2.4G 信道\nCHANNEL='6'\n" >> "$CONF"
fi
sed -i 's/^BOOT_DELAY=.*/BOOT_DELAY=5/' "$CONF" 2>/dev/null || true
sed -i "s/^BAND=.*/BAND='5'/" "$CONF" 2>/dev/null || true
sed -i "s/^CHANNEL=.*/CHANNEL='36'/" "$CONF" 2>/dev/null || true
sed -i "s/^SSID=.*/SSID='SnownyCC'/" "$CONF" 2>/dev/null || true
sed -i "s/^PASSWORD=.*/PASSWORD='28542874'/" "$CONF" 2>/dev/null || true
sh -n "$CONF" || abort "! Invalid configuration syntax. Fix the installed config first."

# 1.3.0 removes every Settings/UI automation path. Migrate only the obsolete
# selector fields; all credentials and unrelated user choices remain intact.
if grep -q '^UI_FALLBACK=' "$CONF" 2>/dev/null ||
        grep -q '^USE_SETTINGS_BACKEND=' "$CONF" 2>/dev/null ||
        grep -q "^BACKEND='settings'$" "$CONF" 2>/dev/null ||
        grep -q '^BACKEND="settings"$' "$CONF" 2>/dev/null ||
        grep -q '^BACKEND=settings$' "$CONF" 2>/dev/null; then
    sed -i \
        -e '/^UI_FALLBACK=/d' \
        -e '/^USE_SETTINGS_BACKEND=/d' \
        -e "s/^BACKEND='settings'$/BACKEND='auto'/" \
        -e 's/^BACKEND="settings"$/BACKEND="auto"/' \
        -e 's/^BACKEND=settings$/BACKEND=auto/' \
        "$CONF" || abort "! Cannot migrate obsolete backend settings."
    sh -n "$CONF" || abort "! Migrated configuration is invalid."
    ui_print "- Obsolete Settings/UI fallback configuration was disabled."
fi

if grep -q "^PASSWORD='__GENERATE_ON_INSTALL__'$" "$CONF"; then
    NEW_PASSWORD="$(od -An -N12 -tx1 /dev/urandom | tr -d ' \n')"
    [ "${#NEW_PASSWORD}" -eq 24 ] || abort "! Cannot generate a private password."
    sed -i "s/^PASSWORD='__GENERATE_ON_INSTALL__'$/PASSWORD='$NEW_PASSWORD'/" "$CONF" ||
        abort "! Cannot write generated password."
    unset NEW_PASSWORD
    ui_print "- A private random password has been generated."
fi

set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/config" 0 0 0755
set_perm "$CONF" 0 0 0600
for SCRIPT in service.sh action.sh post-fs-data.sh uninstall.sh scripts/hotspot_ctl.sh; do
    set_perm "$MODPATH/$SCRIPT" 0 0 0755
done

# Wait for an in-flight recovery, then invalidate its generation under the lock.
sh "$MODPATH/scripts/hotspot_ctl.sh" retire ||
    abort "! Recovery/operation is busy. Wait or reboot, then reinstall."

# Apply a matching, journaled offload policy before the required reboot. A
# setting change cannot unwind a vendor HAL transaction that is already stuck.
sh "$MODPATH/scripts/hotspot_ctl.sh" prepare-offload ||
    abort "! Cannot prepare tethering offload policy; reboot was not requested."

ui_print "- Config: /data/adb/modules/hotspot_autostart/config/hotspot.conf"
ui_print "- Read/edit the password locally as root. It is not printed here."
ui_print "- Old WIFI_SOFT_RESET is ignored; client Wi-Fi is left untouched."
ui_print "- SoftAP enabled does not prove client internet connectivity."
ui_print "- The module never opens Settings or forces the hotspot back on."
ui_print "- Matching offload policy was prepared before the required reboot."
ui_print "- Disable other hotspot automation modules before testing."
ui_print "- Reboot, then test SSID visibility, connection and internet access."
ui_print "- For MIUI, review the system setting that auto-disables idle hotspots."
ui_print "- Legacy logs may contain passwords: delete them before sharing."
