#!/system/bin/sh
MODDIR="${0%/*}"
# Finite boot worker; no daemon remains when startup succeeds or fails.
sh "$MODDIR/scripts/hotspot_ctl.sh" boot >/dev/null 2>&1 &
exit 0
