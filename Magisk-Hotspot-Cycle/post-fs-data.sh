#!/system/bin/sh
# This blocking stage must not wait for Android framework services.
MODDIR="${0%/*}"
CONF="$MODDIR/config/hotspot.conf"
[ -f "$CONF" ] || exit 0
. "$CONF"
[ "${ENABLED:-true}" = true ] || exit 0
[ "${SET_NOPROVISIONING:-false}" = true ] || exit 0
if command -v resetprop >/dev/null 2>&1; then
    resetprop -n net.tethering.noprovisioning true 2>/dev/null
fi
exit 0
