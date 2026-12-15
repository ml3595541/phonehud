#!/system/bin/sh
# One-shot SoftAP controller. Uses only the bounded framework shell command
# exposed by the device; it never drives Settings UI or injects input events.
umask 077
SCRIPT_DIR="${0%/*}"
MODDIR="${SCRIPT_DIR%/*}"
CONF="$MODDIR/config/hotspot.conf"
case "$1" in
    cleanup|restore|schedule-cleanup|recover|retire) : ;;
    *)
        if [ ! -f "$CONF" ]; then
            echo "Missing configuration: $CONF" >&2
            exit 1
        fi
        . "$CONF" ;;
esac

ENABLED="${ENABLED:-true}"
AUTH="${AUTH:-wpa2}"
BAND="${BAND:-2}"
CHANNEL="${CHANNEL:-6}"
RESTART_AFTER_START="${RESTART_AFTER_START:-true}"
BOOT_DELAY="${BOOT_DELAY:-30}"
RETRY="${RETRY:-4}"
RETRY_INTERVAL="${RETRY_INTERVAL:-10}"
BOOT_TIMEOUT="${BOOT_TIMEOUT:-180}"
SERVICE_TIMEOUT="${SERVICE_TIMEOUT:-60}"
COMMAND_TIMEOUT="${COMMAND_TIMEOUT:-15}"
STATE_TIMEOUT="${STATE_TIMEOUT:-15}"
SHELL_FALLBACK="${SHELL_FALLBACK:-false}"
BACKEND="${BACKEND:-auto}"
USE_SYSTEM_CONFIG="${USE_SYSTEM_CONFIG:-true}"
TETHER_OFFLOAD_DISABLED="${TETHER_OFFLOAD_DISABLED:-}"
TETHER_OFFLOAD_POLICY="${TETHER_OFFLOAD_POLICY:-auto_ares_mt6893}"
LOG_ENABLED="${LOG_ENABLED:-true}"
LOG_FILE="${LOG_FILE:-/data/adb/hotspot_autostart.log}"
SOFTAP_CONFIG_FILE="${SOFTAP_CONFIG_FILE:-/data/misc/apexdata/com.android.wifi/WifiConfigStoreSoftAp.xml}"
STATE_DIR="${NVBASE:-/data/adb}/hotspot_autostart"
SERVICE_DIR="${NVBASE:-/data/adb}/service.d"
BOOT_ID="$(cat /proc/sys/kernel/random/boot_id 2>/dev/null)"
case "$BOOT_ID" in
    ''|*[!0-9a-fA-F-]*) BOOT_ID=unknown ;;
esac
# A boot-specific directory gives cancellation and locks reboot scope without
# depending on vendor SELinux policy allowing Magisk to create files in /dev.
RUNTIME_DIR="$STATE_DIR/runtime-$BOOT_ID"
LOCK_DIR="$RUNTIME_DIR/lock"
CANCEL_FILE="$RUNTIME_DIR/cancel"
HOLDING_LOCK=false
CANCEL_SNAPSHOT=""
IFACE_CANDIDATES="ap0 ap1 softap0 softap1 swlan0 wlan0 wlan1 wlan2"
AP_IFACE_CANDIDATES="ap0 ap1 softap0 softap1 swlan0"

log() {
    [ "$LOG_ENABLED" = true ] || return 0
    local size
    if [ -f "$LOG_FILE" ]; then
        size=$(wc -c < "$LOG_FILE" 2>/dev/null)
        case "$size" in ''|*[!0-9]*) size=0 ;; esac
        # Truncate rather than sharing a predictable temporary file.
        [ "$size" -le 65536 ] || : > "$LOG_FILE"
    fi
    printf '[%s] %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$*" >> "$LOG_FILE"
    chmod 0600 "$LOG_FILE" 2>/dev/null
}

info() {
    printf '%s\n' "$*"
    log "$*"
}

run_cmd() {
    # Missing timeout is a hard failure, never an unbounded fallback.
    timeout -s KILL "$COMMAND_TIMEOUT" "$@"
}

valid_uint() {
    case "$1" in ''|*[!0-9]*|0[0-9]*) return 1 ;; esac
    [ "${#1}" -le 4 ] && [ "$1" -ge "$2" ] && [ "$1" -le "$3" ]
}

validate_runtime() {
    valid_uint "$COMMAND_TIMEOUT" 1 60 &&
    valid_uint "$STATE_TIMEOUT" 1 60 &&
    valid_uint "$SERVICE_TIMEOUT" 1 180 &&
    valid_uint "$BOOT_TIMEOUT" 1 600
}

validate_config() {
    local length
    validate_runtime || { info "Invalid timeout configuration."; return 1; }
    valid_uint "$BOOT_DELAY" 0 180 &&
    valid_uint "$RETRY" 1 10 &&
    valid_uint "$RETRY_INTERVAL" 0 120 ||
        { info "Invalid delay or retry configuration."; return 1; }
    case "$AUTH" in open|wpa2|wpa3|wpa3_transition) ;; *) info "Invalid AUTH."; return 1 ;; esac
    case "$BAND" in 2|5|6|any) ;; *) info "Invalid BAND."; return 1 ;; esac
    case "$CHANNEL" in ''|any) ;; *[!0-9]*) info "Invalid CHANNEL."; return 1 ;; esac
    case "$RESTART_AFTER_START" in true|false) ;; *) info "Invalid RESTART_AFTER_START."; return 1 ;; esac
    for length in "$ENABLED" "$SHELL_FALLBACK" "$LOG_ENABLED" "$USE_SYSTEM_CONFIG"; do
        case "$length" in true|false) ;; *) info "Invalid boolean."; return 1 ;; esac
    done
    case "$BACKEND" in auto|cmd) ;; *) info "Invalid BACKEND."; return 1 ;; esac
    case "$TETHER_OFFLOAD_DISABLED" in ''|0|1) ;; *)
        info "TETHER_OFFLOAD_DISABLED must be empty, 0 or 1."; return 1 ;;
    esac
    case "$TETHER_OFFLOAD_POLICY" in none|auto_ares_mt6893) ;; *)
        info "TETHER_OFFLOAD_POLICY must be none or auto_ares_mt6893."; return 1 ;;
    esac
    length=$(printf '%s' "$SSID" | wc -c)
    [ "$length" -ge 1 ] && [ "$length" -le 32 ] ||
        { info "SSID must contain 1-32 UTF-8 bytes."; return 1; }
    case "$SSID$PASSWORD" in *'
'*) info "SSID/password cannot contain newlines."; return 1 ;; esac
    if printf '%s' "$SSID$PASSWORD" | LC_ALL=C grep -q '[[:cntrl:]]'; then
        info "SSID/password cannot contain control characters."
        return 1
    fi
    if [ "$AUTH" != open ]; then
        length=$(printf '%s' "$PASSWORD" | wc -c)
        [ "$length" -ge 8 ] && [ "$length" -le 63 ] ||
            { info "Password must contain 8-63 ASCII characters."; return 1; }
        if printf '%s' "$PASSWORD" | LC_ALL=C grep -q '[^ -~]'; then
            info "Password must contain printable ASCII characters."
            return 1
        fi
        [ "$PASSWORD" != __GENERATE_ON_INSTALL__ ] ||
            { info "Install through Magisk to generate a private password."; return 1; }
    fi
    return 0
}

cancelled() {
    [ -f "$CANCEL_FILE" ] || return 1
    [ "$(cat "$CANCEL_FILE")" != "$CANCEL_SNAPSHOT" ]
}

cancellable_sleep() {
    local remaining="$1"
    while [ "$remaining" -gt 0 ]; do
        cancelled && return 1
        sleep 1
        remaining=$((remaining - 1))
    done
    ! cancelled
}

prepare_dirs() {
    local old_runtime
    mkdir -p "$STATE_DIR" "$RUNTIME_DIR" || return 1
    chmod 0700 "$STATE_DIR" "$RUNTIME_DIR" || return 1
    # No process from an earlier kernel boot can still own these directories.
    for old_runtime in "$STATE_DIR"/runtime-*; do
        [ -d "$old_runtime" ] || continue
        [ "$old_runtime" = "$RUNTIME_DIR" ] || rm -rf "$old_runtime" || return 1
    done
}

acquire_lock() {
    local waited=0 limit=0
    case "$1" in
        stop|prepare-offload|cleanup|schedule-cleanup|recover|retire)
            limit=$((COMMAND_TIMEOUT * 2 + 10)) ;;
    esac
    while ! mkdir "$LOCK_DIR" 2>/dev/null; do
        if [ "$waited" -ge "$limit" ]; then
            info "Another operation holds the lock. Retry later; reboot clears a stale lock."
            return 2
        fi
        sleep 1
        waited=$((waited + 1))
    done
    HOLDING_LOCK=true
    printf '%s\n' "$$" > "$LOCK_DIR/pid"
    trap 'release_lock' EXIT
    trap 'exit 130' INT
    trap 'exit 143' TERM
    return 0
}

release_lock() {
    [ "$HOLDING_LOCK" = true ] || return 0
    rm -f "$LOCK_DIR/pid"
    rmdir "$LOCK_DIR" 2>/dev/null
    HOLDING_LOCK=false
}

hotspot_iface() {
    # Diagnostics only: these interfaces do NOT establish SoftAP state.
    local iface oper
    for iface in $IFACE_CANDIDATES; do
        oper=$(net_operstate "$iface") || continue
        printf '%s=%s\n' "$iface" "$oper"
    done
}

softap_iface_is_up() {
    local iface oper
    for iface in $AP_IFACE_CANDIDATES; do
        oper=$(net_operstate "$iface") || continue
        [ "$oper" = up ] && return 0
    done
    return 1
}

net_operstate() {
    # On some Android kernels the sysfs link is readable but test -e reports
    # false. Read the target directly instead of relying on link metadata.
    cat "/sys/class/net/$1/operstate" 2>/dev/null
}

parse_ap_state() {
    # Accept current-state fields only, never event-history substrings.
    awk '
        /^[[:space:]]*mSoftApState[[:space:]:=]+(10|11|12|13|14)[[:space:]]*$/ {
            v=$0; sub(/^[[:space:]]*mSoftApState[[:space:]:=]+/, "", v);
            v+=0;
            if (v==13) on=1;
            else if (v==10 || v==12) busy=1;
            else off=1;
        }
        /^[[:space:]]*(Soft AP|SoftAp|Wi-Fi AP) state:[[:space:]]*(enabled|disabled)[[:space:]]*$/ {
            if ($0 ~ /: *enabled/) on=1; else off=1;
        }
        END {
            if (on) print "enabled";
            else if (busy) print "transitioning";
            else if (off) print "disabled";
            else print "unknown";
        }'
}

hotspot_state() {
    local parsed hostapd
    hostapd=$(getprop init.svc.hostapd 2>/dev/null)
    if [ "$hostapd" = running ] && softap_iface_is_up; then
        echo enabled
        return 0
    fi
    if [ "$hostapd" = stopped ] && ! softap_iface_is_up; then
        echo disabled
        return 0
    fi
    # Stream the large framework dump into the parser. Storing it in a shell
    # variable and passing it to printf exceeds Android's argv limit on MIUI.
    parsed=$(run_cmd dumpsys wifi 2>/dev/null | parse_ap_state)
    if [ "$parsed" != unknown ]; then
        printf '%s\n' "$parsed"
        return 0
    fi
    parsed=$(run_cmd /system/bin/cmd wifi status 2>/dev/null | parse_ap_state)
    if [ "$parsed" = unknown ]; then
        echo unknown
    else
        printf '%s\n' "$parsed"
    fi
}

direct_supported() {
    local help rc
    help=$(run_cmd /system/bin/cmd wifi help 2>/dev/null)
    rc=$?
    # MIUI 13 prints valid Wi-Fi help but exits 255. Treat the advertised
    # capability as authoritative, except when timeout killed the command.
    case "$rc" in 124|137) return 1 ;; esac
    printf '%s\n' "$help" | grep -q 'start-softap'
}

xml_unescape() {
    sed -e 's/&amp;/\&/g' -e 's/&lt;/</g' -e 's/&gt;/>/g' \
        -e 's/&quot;/"/g' -e "s/&apos;/'/g"
}

xml_string_value() {
    local name="$1"
    sed -n "s/.*<string name=\"$name\">\(.*\)<\\/string>.*/\1/p" \
        "$SOFTAP_CONFIG_FILE" 2>/dev/null | head -n 1 | xml_unescape
}

xml_attribute_value() {
    local name="$1"
    sed -n "s/.*<int name=\"$name\" value=\"\([0-9][0-9]*\)\".*/\1/p" \
        "$SOFTAP_CONFIG_FILE" 2>/dev/null | head -n 1
}

load_saved_softap_config() {
    local saved_ssid saved_password saved_security saved_band
    [ "$USE_SYSTEM_CONFIG" = true ] || return 0
    [ -r "$SOFTAP_CONFIG_FILE" ] || return 1
    saved_ssid=$(xml_string_value SSID)
    saved_security=$(xml_attribute_value SecurityType)
    [ -n "$saved_ssid" ] || return 1
    case "$saved_security" in
        0) AUTH=open ;;
        1) AUTH=wpa2 ;;
        2) AUTH=wpa3_transition ;;
        3) AUTH=wpa3 ;;
        *) return 1 ;;
    esac
    case "$(xml_attribute_value Band)" in
        1) BAND=2 ;;
        2) BAND=5 ;;
        4) BAND=6 ;;
        3) BAND=any ;;
    esac
    if [ "$AUTH" = open ]; then
        PASSWORD=''
    else
        saved_password=$(xml_string_value Passphrase)
        [ -n "$saved_password" ] || return 1
        PASSWORD="$saved_password"
    fi
    SSID="$saved_ssid"
    log "Using the saved system SoftAP configuration."
}

is_hotspot_on() {
    [ "$(hotspot_state)" = enabled ]
}

wait_boot_completed() {
    local elapsed=0
    while [ "$(getprop sys.boot_completed)" != 1 ]; do
        [ "$elapsed" -lt "$BOOT_TIMEOUT" ] ||
            { info "Boot completion timed out."; return 1; }
        cancellable_sleep 1 || return 1
        elapsed=$((elapsed + 1))
    done
    ! cancelled
}

preflight() {
    local tries=0 help rc
    # A Binder command can consume COMMAND_TIMEOUT seconds in addition to sleep.
    while [ "$tries" -lt "$SERVICE_TIMEOUT" ]; do
        cancelled && return 1
        help=$(run_cmd /system/bin/cmd wifi help 2>/dev/null)
        rc=$?
        case "$rc" in 124|137) help='' ;; esac
        if [ -n "$help" ]; then
            if printf '%s\n' "$help" | grep -q 'start-softap'; then
                return 0
            fi
            # Some MIUI builds expose the Wi-Fi shell service before they
            # expose start-softap. Keep polling until SERVICE_TIMEOUT rather
            # than treating that transient help text as a permanent limit.
        fi
        # Budget each command at its worst-case duration.
        tries=$((tries + COMMAND_TIMEOUT + 1))
        [ "$tries" -lt "$SERVICE_TIMEOUT" ] || break
        cancellable_sleep 1 || return 1
    done
    info "Wi-Fi service unavailable, or start-softap unsupported."
    return 1
}

clock_seconds() {
    local uptime rest
    if [ -r /proc/uptime ]; then
        read -r uptime rest < /proc/uptime
        printf '%s\n' "${uptime%%.*}"
    else
        date +%s
    fi
}

wait_for_state() {
    local target="$1" deadline state
    deadline=$(($(clock_seconds) + STATE_TIMEOUT))
    while [ "$(clock_seconds)" -lt "$deadline" ]; do
        [ "$target" != enabled ] || { cancelled && return 1; }
        state=$(hotspot_state)
        [ "$state" != "$target" ] || return 0
        if [ "$target" = enabled ]; then
            cancellable_sleep 1 || return 1
        else
            sleep 1
        fi
    done
    return 1
}

shell_quote() {
    printf "'"
    printf '%s' "$1" | sed "s/'/'\\\\''/g"
    printf "'"
}

run_start_once() {
    local mode="${1:-direct}" command arg rc
    cancelled && return 1
    if [ "$mode" = direct ] || [ "$mode" = shell ]; then
        load_saved_softap_config ||
            log "Saved system SoftAP configuration unavailable; using module configuration."
    fi
    set -- "$SSID" "$AUTH"
    [ "$AUTH" = open ] || set -- "$@" "$PASSWORD"
    [ "$BAND" = any ] || set -- "$@" -b "$BAND"
    case "$CHANNEL" in
        ''|any) ;;
        *[!0-9]*) log "Invalid CHANNEL; omitting -c." ;;
        *) set -- "$@" -c "$CHANNEL" ;;
    esac
    if [ "$mode" = shell ]; then
        command="exec /system/bin/cmd wifi start-softap"
        for arg in "$@"; do command="$command $(shell_quote "$arg")"; done
        run_cmd su 2000 -c "$command" >/dev/null 2>&1
    else
        run_cmd /system/bin/cmd wifi start-softap "$@" >/dev/null 2>&1
    fi
    rc=$?
    # Framework error output can echo credentials; log only operation + rc.
    log "start-softap backend=$mode rc=$rc"
    return "$rc"
}

vendor_offload_service_present() {
    [ -e /vendor/bin/hw/tetheroffloadservice ] ||
        [ -x /vendor/bin/hw/tetheroffloadservice ]
}

resolve_offload_target() {
    local device vendor_device platform
    case "$TETHER_OFFLOAD_DISABLED" in
        0|1) printf '%s\n' "$TETHER_OFFLOAD_DISABLED"; return 0 ;;
    esac
    [ "$TETHER_OFFLOAD_POLICY" = auto_ares_mt6893 ] || return 0
    device=$(getprop ro.product.device 2>/dev/null)
    vendor_device=$(getprop ro.product.vendor.device 2>/dev/null)
    platform=$(getprop ro.board.platform 2>/dev/null)
    if { [ "$device" = ares ] || [ "$vendor_device" = ares ]; } &&
            [ "$platform" = mt6893 ] && vendor_offload_service_present; then
        printf '%s\n' 1
    fi
}

apply_offload() {
    local target old applied
    target=$(resolve_offload_target) || return 1
    [ -n "$target" ] || { restore_offload; return $?; }
    old=$(run_cmd settings get global tether_offload_disabled 2>/dev/null) || return 1
    case "$old" in null|0|1) ;; *) info "Cannot read original offload setting."; return 1 ;; esac
    if [ -f "$STATE_DIR/offload.original" ]; then
        applied=$(cat "$STATE_DIR/offload.applied" 2>/dev/null)
        if [ "$old" != "$applied" ]; then
            # Rebase before a new explicit write, preserving the external change.
            printf '%s\n' "$old" > "$STATE_DIR/offload.original.tmp" &&
                mv "$STATE_DIR/offload.original.tmp" "$STATE_DIR/offload.original" || return 1
        fi
    fi
    if [ ! -f "$STATE_DIR/offload.original" ]; then
        printf '%s\n' "$old" > "$STATE_DIR/offload.original.tmp" &&
            mv "$STATE_DIR/offload.original.tmp" "$STATE_DIR/offload.original" || return 1
    fi
    printf '%s\n' "$target" > "$STATE_DIR/offload.applied.tmp" &&
        mv "$STATE_DIR/offload.applied.tmp" "$STATE_DIR/offload.applied" || return 1
    run_cmd settings put global tether_offload_disabled "$target" >/dev/null 2>&1 ||
        { info "Failed to apply offload setting; recovery journal retained."; return 1; }
    log "Applied tether_offload_disabled=$target policy=$TETHER_OFFLOAD_POLICY"
}

restore_offload() {
    local original applied current
    [ -f "$STATE_DIR/offload.original" ] || return 0
    original=$(cat "$STATE_DIR/offload.original")
    applied=$(cat "$STATE_DIR/offload.applied" 2>/dev/null)
    case "$original:$applied" in null:0|null:1|0:0|0:1|1:0|1:1) ;; *)
        info "Incomplete offload journal; retained for manual recovery."
        return 1 ;;
    esac
    current=$(run_cmd settings get global tether_offload_disabled 2>/dev/null) || return 1
    case "$current" in null|0|1) ;; *) return 1 ;; esac
    if [ "$current" = "$applied" ]; then
        if [ "$original" = null ]; then
            run_cmd settings delete global tether_offload_disabled >/dev/null 2>&1 || return 1
        else
            run_cmd settings put global tether_offload_disabled "$original" >/dev/null 2>&1 || return 1
        fi
        log "Restored original offload setting."
    else
        info "Offload changed outside this module; leaving the current value untouched."
    fi
    rm -f "$STATE_DIR/offload.original" "$STATE_DIR/offload.applied"
}

do_start() {
    local attempt=1 state rc
    cancelled && { info "Start cancelled."; return 1; }
    if [ "${1:-manual}" = boot ] && [ "$ENABLED" = false ]; then return 0; fi
    validate_config || return 1
    if [ "${1:-manual}" = boot ]; then
        [ "$ENABLED" = true ] || return 0
        wait_boot_completed || return 1
        cancellable_sleep "$BOOT_DELAY" || return 1
    fi
    state=$(hotspot_state)
    cancelled && return 1
    # An already-running AP is idempotent even if this ROM's capability probe
    # is temporarily unavailable. For a disabled/unknown AP, keep preflight
    # ahead of any optional setting change.
    if [ "$state" != enabled ]; then
        preflight || return 1
        cancelled && return 1
    fi
    apply_offload || return 1
    cancelled && return 1
    if [ "$state" = enabled ]; then
        if [ "${1:-manual}" = boot ] && [ "${FORCE_AP_CYCLE:-true}" = true ]; then
            info "SoftAP already enabled; cycling once to force SSID broadcast."
            if do_stop; then
                cancellable_sleep "${AP_CYCLE_WAIT:-3}" || return 1
                state=$(hotspot_state)
            else
                info "Cycle stop failed; will still attempt start."
            fi
        else
            info "SoftAP already enabled; existing credentials left unchanged."
            return 0
        fi
    fi
    while [ "$attempt" -le "$RETRY" ]; do
        cancelled && { info "Start cancelled."; return 1; }
        info "Starting SoftAP: attempt $attempt/$RETRY."
        run_start_once direct
        rc=$?
        if [ "$rc" -eq 0 ]; then
            if wait_for_state enabled; then
                if [ "${1:-manual}" = boot ] && [ "$RESTART_AFTER_START" = true ]; then
                    info "Restarting SoftAP once to force SSID broadcast."
                    do_stop || true
                    cancellable_sleep "${AP_CYCLE_WAIT:-3}" || return 1
                    run_start_once direct || info "Restart start command failed."
                    if wait_for_state enabled; then
                        info "SoftAP enabled after restart. SSID should be broadcasting."
                        return 0
                    fi
                    info "SoftAP restart did not reach enabled state."
                    return 1
                fi
                info "SoftAP enabled. Client internet access is NOT verified."
                return 0
            fi
            # The framework accepted the request. Retrying here could reopen an
            # AP that the user closed from Settings during state confirmation.
            info "Start was accepted, but enabled state was not confirmed; not retrying."
            return 1
        fi
        log "Direct start-softap failed; refusing to infer success from state."
        cancelled && return 1
        if [ "$SHELL_FALLBACK" = true ]; then
            run_start_once shell
            rc=$?
            if [ "$rc" -eq 0 ]; then
                if wait_for_state enabled; then
                    info "SoftAP enabled via shell. Client internet access is NOT verified."
                    return 0
                fi
                info "Shell start was accepted, but enabled state was not confirmed; not retrying."
                return 1
            fi
            log "Shell start-softap failed; refusing to infer success from state."
        fi
        [ "$attempt" -ge "$RETRY" ] || cancellable_sleep "$RETRY_INTERVAL" || return 1
        attempt=$((attempt + 1))
    done
    info "Could not confirm SoftAP enabled after $RETRY attempts. Run diag."
    return 1
}

do_stop() {
    local rc
    # Never launch Settings or inject taps from a background worker. The
    # direct command is bounded and is the only safe automated stop path.
    run_cmd /system/bin/cmd wifi stop-softap >/dev/null 2>&1
    rc=$?
    log "stop-softap rc=$rc"
    if [ "$rc" -ne 0 ]; then
        info "Stop command failed (rc=$rc)."
        return "$rc"
    fi
    if wait_for_state disabled; then
        info "SoftAP disabled."
        return 0
    fi
    info "Stop requested, but disabled state could not be confirmed."
    return 1
}

do_status() {
    printf 'SoftAP state: %s\n' "$(hotspot_state)"
    printf 'Auto-start: %s\n' "$ENABLED"
    if [ -d "$LOCK_DIR" ]; then echo "Operation: busy"; else echo "Operation: idle"; fi
    if [ -f "$CANCEL_FILE" ]; then echo "Boot autostart: cancelled for this boot"; fi
    echo "Internet sharing: not verified (test from a connected client)."
}

do_diag() {
    local rc nat_count nat_dump ap_iface ap_iface_candidate
    echo "Hotspot AutoStart diagnostics (credentials omitted)"
    printf 'Android: %s; API: %s\n' "$(getprop ro.build.version.release)" "$(getprop ro.build.version.sdk)"
    printf 'MIUI: %s\n' "$(getprop ro.miui.ui.version.name)"
    do_status
    printf 'Configuration: BACKEND=%s AUTH=%s BAND=%s RETRY=%s\n' "$BACKEND" "$AUTH" "$BAND" "$RETRY"
    echo "Interface observations (not proof of AP state):"
    hotspot_iface
    printf 'hostapd service: %s\n' "$(getprop init.svc.hostapd 2>/dev/null)"
    printf 'dnsmasq service: %s\n' "$(getprop init.svc.dnsmasq 2>/dev/null)"
    if [ -r /proc/sys/net/ipv4/ip_forward ]; then
        printf 'IPv4 forwarding: %s\n' "$(cat /proc/sys/net/ipv4/ip_forward 2>/dev/null)"
    else
        echo "IPv4 forwarding: unavailable"
    fi
    ap_iface=""
    for ap_iface_candidate in $AP_IFACE_CANDIDATES; do
        if net_operstate "$ap_iface_candidate" >/dev/null 2>&1; then
            ap_iface="$ap_iface_candidate"
            break
        fi
    done
    if [ -n "$ap_iface" ] && command -v ip >/dev/null 2>&1; then
        echo "SoftAP IPv4 (observed):"
        run_cmd ip -4 addr show dev "$ap_iface" 2>/dev/null |
            sed -n 's/^[[:space:]]*inet \([^[:space:]]*\).*/  \1/p'
    else
        echo "SoftAP IPv4: unavailable"
    fi
    if command -v ip >/dev/null 2>&1; then
        echo "IPv4 egress route (kernel lookup only):"
        run_cmd ip route get 1.1.1.1 2>/dev/null | sed -n '1p'
    else
        echo "IPv4 egress route: unavailable"
    fi
    if run_cmd dumpsys tethering >/dev/null 2>&1; then
        echo "Tethering service: responsive"
    else
        rc=$?
        case "$rc" in
            124|137) echo "Tethering service: timed out" ;;
            *) echo "Tethering service: command failed (rc=$rc)" ;;
        esac
    fi
    if command -v iptables >/dev/null 2>&1; then
        # Capture the bounded command's status before filtering its output.
        # A pipeline would otherwise turn a timeout/failure into a misleading
        # zero-rule result because grep can still exit successfully.
        nat_dump=$(run_cmd iptables -t nat -L POSTROUTING -n 2>/dev/null)
        rc=$?
        if [ "$rc" -ne 0 ]; then
            case "$rc" in
                124|137) echo "Legacy NAT MASQUERADE rules: timed out" ;;
                *) echo "Legacy NAT MASQUERADE rules: unavailable (rc=$rc)" ;;
            esac
        else
            nat_count=$(printf '%s\n' "$nat_dump" | grep -c 'MASQUERADE' 2>/dev/null)
            case "$nat_count" in
                ''|*[!0-9]*) echo "Legacy NAT MASQUERADE rules: unavailable" ;;
                *) echo "Legacy NAT MASQUERADE rules: $nat_count" ;;
            esac
        fi
    else
        echo "Legacy NAT MASQUERADE rules: iptables unavailable"
    fi
    if [ -f "$STATE_DIR/offload.original" ]; then echo "Offload recovery journal: present"; fi
    echo "Raw dumpsys/config/logs intentionally omitted to avoid exposing credentials."
    echo "SoftAP state does not prove DHCP, NAT, or client internet access."
}

retire_recovery() {
    # Called under the operation lock. A waiting old worker rechecks its token.
    rm -f "$STATE_DIR/cleanup.generation" "$STATE_DIR/uninstall_ctl.sh" \
        "$SERVICE_DIR/hotspot_autostart_restore.sh"
}

schedule_cleanup() {
    local generation
    mkdir -p "$SERVICE_DIR" || return 1
    generation="$(clock_seconds)-$$"
    cp "$MODDIR/scripts/hotspot_ctl.sh" "$STATE_DIR/uninstall_ctl.sh.tmp" &&
        chmod 0700 "$STATE_DIR/uninstall_ctl.sh.tmp" &&
        mv "$STATE_DIR/uninstall_ctl.sh.tmp" "$STATE_DIR/uninstall_ctl.sh" || return 1
    printf '%s\n' "$generation" > "$STATE_DIR/cleanup.generation" || return 1
    cp "$MODDIR/scripts/restore_after_uninstall.sh" "$SERVICE_DIR/hotspot_autostart_restore.sh.tmp" &&
        chmod 0700 "$SERVICE_DIR/hotspot_autostart_restore.sh.tmp" &&
        mv "$SERVICE_DIR/hotspot_autostart_restore.sh.tmp" "$SERVICE_DIR/hotspot_autostart_restore.sh"
}

recover_generation() {
    [ -n "$1" ] && [ "$(cat "$STATE_DIR/cleanup.generation" 2>/dev/null)" = "$1" ] ||
        return 3
    restore_offload || return 1
    retire_recovery || return 1
    rm -f "${NVBASE:-/data/adb}/hotspot_autostart.log" "${NVBASE:-/data/adb}/hotspot_autostart.log.tmp"
}

handle_mutation() {
    local action="$1" state rc initial_cancel current_cancel
    # Compare tokens instead of deleting a flag: a concurrent stop must not be lost.
    initial_cancel=$(cat "$CANCEL_FILE" 2>/dev/null)
    CANCEL_SNAPSHOT="$initial_cancel"
    validate_runtime || { echo "Invalid timeout configuration." >&2; return 1; }
    command -v timeout >/dev/null 2>&1 ||
        { echo "timeout is required." >&2; return 1; }
    prepare_dirs || return 1
    # A stop request written before the boot worker acquired the lock is a
    # user cancellation for this boot. Do not snapshot and start anyway.
    if [ "$action" = boot ] && [ -f "$CANCEL_FILE" ]; then
        info "Boot start cancelled before lock acquisition."
        return 1
    fi
    # During an in-flight start, a toggle means cancel/stop rather than a second start.
    if [ "$action" = toggle ] && [ -d "$LOCK_DIR" ]; then action=stop; fi
    case "$action" in
        stop|cleanup|schedule-cleanup|retire) printf '%s\n' "$$" > "$CANCEL_FILE" || return 1 ;;
    esac
    acquire_lock "$action" || return $?
    current_cancel=$(cat "$CANCEL_FILE" 2>/dev/null)
    if [ "$action" != stop ] && [ "$action" != restore ] &&
        [ "$action" != cleanup ] && [ "$action" != schedule-cleanup ] &&
        [ "$action" != retire ] && [ "$current_cancel" != "$initial_cancel" ]; then
        info "Operation cancelled by a concurrent stop request."
        release_lock
        return 1
    fi
    case "$action" in
        start|restart)
            printf '%s-%s\n' "$(clock_seconds)" "$$" > "$CANCEL_FILE" || { release_lock; return 1; }
            CANCEL_SNAPSHOT=$(cat "$CANCEL_FILE") ;;
        toggle)
            CANCEL_SNAPSHOT="$current_cancel" ;;
    esac
    case "$action" in
        start) do_start manual ;;
        boot) do_start boot ;;
        stop) do_stop ;;
        restart)
            if do_stop; then
                do_start manual
            else
                false
            fi ;;
        toggle)
            state=$(hotspot_state)
            case "$state" in
                enabled) printf '%s\n' "$$" > "$CANCEL_FILE"; do_stop ;;
                disabled) do_start manual ;;
                *) info "State is unknown/busy. Use an explicit start or stop."; false ;;
            esac ;;
        restore) restore_offload ;;
        prepare-offload) validate_config && apply_offload ;;
        cleanup) restore_offload ;;
        schedule-cleanup) schedule_cleanup ;;
        retire) retire_recovery ;;
        recover) recover_generation "${2:-}" ;;
    esac
    rc=$?
    release_lock
    return "$rc"
}

case "$1" in
    start|boot|stop|restart|toggle|restore|prepare-offload|cleanup|schedule-cleanup|recover|retire)
        handle_mutation "$1" "${2:-}" ;;
    status|diag)
        validate_runtime && command -v timeout >/dev/null 2>&1 || exit 1
        if [ "$1" = status ]; then do_status; else do_diag; fi ;;
    *) echo "Usage: $0 {start|stop|restart|toggle|status|diag|restore|prepare-offload}"; exit 1 ;;
esac
exit $?
