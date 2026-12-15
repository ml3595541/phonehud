#!/system/bin/sh
# Installed in service.d ONLY during uninstall. It never starts a hotspot.
umask 077
BASE="${NVBASE:-/data/adb}"
STATE="$BASE/hotspot_autostart"
WORKER="$STATE/uninstall_ctl.sh"
HOOK="$BASE/service.d/hotspot_autostart_restore.sh"
[ -f "$WORKER" ] || exit 1
command -v timeout >/dev/null 2>&1 || exit 1
GENERATION="$(cat "$STATE/cleanup.generation" 2>/dev/null)"
[ -n "$GENERATION" ] || exit 0

BOOT_POLLS=0
while [ "$(getprop sys.boot_completed)" != 1 ]; do
    [ "$BOOT_POLLS" -lt 90 ] || exit 1
    sleep 2
    BOOT_POLLS=$((BOOT_POLLS + 1))
done

ATTEMPT=1
while [ "$ATTEMPT" -le 3 ]; do
    timeout -s KILL 90 sh "$WORKER" recover "$GENERATION"
    RESULT=$?
    # The controller restores and removes owned files while holding the lock.
    # Code 3 means a reinstall/new uninstall has superseded this worker.
    case "$RESULT" in 0|3) exit 0 ;; esac
    [ "$ATTEMPT" -ge 3 ] || sleep 10
    ATTEMPT=$((ATTEMPT + 1))
done
echo "Hotspot setting recovery failed; journal and hook retained for the next boot."
exit 1
