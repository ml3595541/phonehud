#!/system/bin/sh
MODDIR="${0%/*}"
CTL="$MODDIR/scripts/hotspot_ctl.sh"
echo "Hotspot AutoStart - toggle"
sh "$CTL" toggle
RESULT=$?
echo ""
sh "$CTL" status
exit "$RESULT"
