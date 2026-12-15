#!/system/bin/sh
umask 077
MODDIR="${0%/*}"
BASE="${NVBASE:-/data/adb}"
STATE="$BASE/hotspot_autostart"

# Publish the standalone recovery task under the same lock as install/start.
sh "$MODDIR/scripts/hotspot_ctl.sh" schedule-cleanup || exit 1
GENERATION="$(cat "$STATE/cleanup.generation")"
if sh "$STATE/uninstall_ctl.sh" recover "$GENERATION"; then
    rmdir "$STATE" 2>/dev/null
else
    echo "Cleanup deferred. A finite recovery task will retry after boot."
    echo "Recovery data: $STATE"
fi
exit 0
