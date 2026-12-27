#!/system/bin/sh
# Gen5W ICE / Turbo / N-Series Engine Telemetry Diagnostic Probe (NEMESIS type=execute)
# Strictly Android 4.4.2 KitKat mksh + toolbox compatible.
# 100% READ-ONLY on vehicle services, /system, and /data (uses /data/local/tmp only during run).

export PATH=/data/nemesis/bin:/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin
export LD_LIBRARY_PATH=/vendor/lib:/system/lib

USB_DIR=""
if [ -f "./NEMESIS.data" ] && [ -f "./ice-probe.jar" ] && [ -w "." ]; then
    USB_DIR="$(pwd)"
fi

if [ -z "$USB_DIR" ]; then
    for d in /storage/usb0 /storage/usb1 /storage/usb2 /mnt/media_rw/usb0 /mnt/media_rw/usb1 /mnt/media_rw/usb2 /mnt/usb_storage /storage/usbdisk; do
        if [ -d "$d" ] && [ -f "$d/ice-probe.jar" ] && [ -w "$d" ]; then
            USB_DIR="$d"
            break
        fi
    done
fi

if [ -z "$USB_DIR" ]; then
    for d in /storage/usb0 /storage/usb1 /storage/usb2 /mnt/media_rw/usb0 /mnt/media_rw/usb1 /mnt/media_rw/usb2 /mnt/usb_storage /storage/usbdisk; do
        if [ -d "$d" ] && [ -w "$d" ]; then
            if grep -q " $d " /proc/mounts 2>/dev/null; then
                USB_DIR="$d"
                break
            fi
        fi
    done
fi

if [ -z "$USB_DIR" ]; then
    echo "ERROR: No writable mounted USB drive found."
    exit 1
fi

STAMP="$(date +%Y%m%d-%H%M%S 2>/dev/null)"
if [ -z "$STAMP" ]; then
    STAMP="dump"
fi

OUT_DIR="$USB_DIR/gen5w-ice-probe-$STAMP"
mkdir -p "$OUT_DIR" 2>/dev/null
if [ ! -d "$OUT_DIR" ]; then
    for d in /mnt/media_rw/usb0 /mnt/media_rw/usb1 /mnt/media_rw/usb2 /storage/usb0 /storage/usb1 /storage/usb2; do
        if [ -d "$d" ] && [ -w "$d" ]; then
            mkdir -p "$d/gen5w-ice-probe-$STAMP" 2>/dev/null
            if [ -d "$d/gen5w-ice-probe-$STAMP" ]; then
                OUT_DIR="$d/gen5w-ice-probe-$STAMP"
                break
            fi
        fi
    done
fi

if [ -z "$OUT_DIR" ] || [ ! -d "$OUT_DIR" ]; then
    echo "ERROR: Could not create diagnostic folder on USB drive."
    exit 1
fi

echo "Starting Gen5W ICE / N-Series engine diagnostic (~12-15 seconds, read-only)..."
echo "Output folder: $OUT_DIR"

PKG_FILTER="nmode|high|perf|sport|gauge|cluster|engine|drive|vehicle|micom|hev|fuel|hscan|can|dipo|usm|turbo|boost|torque|car"

# 1. Safe Read-Only Device, Firmware, Service & Framework Listing
{
    echo "=== GEN5W ICE / N-SERIES DIAGNOSTIC PROBE (100% READ-ONLY) ==="
    echo "Date:            $(date 2>&1)"
    echo "Identity:        $(id 2>&1)"
    echo "Uptime:          $(uptime 2>&1)"
    echo "USB Dir:         $USB_DIR"
    echo "Out Dir:         $OUT_DIR"
    echo "Boot completed:  $(getprop sys.boot_completed)"
    echo "Product/Model:   $(getprop ro.build.product) | $(getprop ro.product.model) | $(getprop ro.build.display.id)"
    echo "Android Version: $(getprop ro.build.version.release) (SDK $(getprop ro.build.version.sdk))"
    echo "Region/Variant:  $(getprop ro.build.region) | $(getprop ro.hkmc.region) | $(getprop ro.product.locale.region)"
    echo "SW Version:      $(getprop ro.hkmc.sw.version) | $(getprop ro.build.version.incremental)"
    echo ""
    echo "=== SERVICE LIST ==="
    /system/bin/service list 2>&1
    echo ""
    echo "=== /system/framework LISTING ==="
    ls -la /system/framework 2>&1
    echo ""
    echo "=== /system/app MATCHING ICE/N/VEHICLE APKS ==="
    ls -la /system/app 2>&1 | grep -i -E "$PKG_FILTER"
    echo ""
    echo "=== /system/priv-app MATCHING ICE/N/VEHICLE APKS ==="
    ls -la /system/priv-app 2>&1 | grep -i -E "$PKG_FILTER"
    echo ""
    echo "=== INSTALLED PACKAGES MATCHING ICE/N/VEHICLE ==="
    /system/bin/pm list packages -f 2>&1 | grep -i -E "$PKG_FILTER"
    echo ""
    echo "=== ALL BUILD / VEHICLE PROPERTIES (getprop) ==="
    getprop 2>&1
    echo ""
    echo "=== RUNNING PROCESSES (ps) ==="
    ps 2>&1
} > "$OUT_DIR/01_system_info.txt" 2>&1

# 2. Run Dalvik Read-Only ICE / N-Mode / HSCAN Java Probe with Outer Hard Timeout
JAR_SRC="$USB_DIR/ice-probe.jar"
if [ ! -f "$JAR_SRC" ] && [ -f "./ice-probe.jar" ]; then
    JAR_SRC="./ice-probe.jar"
fi

TMP_JAR="/data/local/tmp/gen5w_ice_probe.jar"
DALVIK_CACHE_ENTRY="/data/dalvik-cache/data@local@tmp@gen5w_ice_probe.jar@classes.dex"
mkdir -p /data/local/tmp 2>/dev/null
rm -f "$TMP_JAR" "$DALVIK_CACHE_ENTRY" 2>/dev/null

PROBE_RC=0
TIMED_OUT=0
{
    echo "=== ICE-PROBE DALVIK RUN LOG ==="
    echo "Start: $(date 2>&1)"
    echo "JAR_SRC=$JAR_SRC"
    if [ -f "$JAR_SRC" ]; then
        cp "$JAR_SRC" "$TMP_JAR" 2>&1
        chmod 644 "$TMP_JAR" 2>&1
        export CLASSPATH="$TMP_JAR"
        /system/bin/app_process /system/bin com.gen5w.diag.IceProbeMain "$OUT_DIR" &
        PROBE_PID=$!
        ELAPSED=0
        MAX_WAIT=24
        while [ "$ELAPSED" -lt "$MAX_WAIT" ]; do
            if ! kill -0 "$PROBE_PID" 2>/dev/null; then
                break
            fi
            sleep 1
            ELAPSED=$((ELAPSED + 1))
        done
        if kill -0 "$PROBE_PID" 2>/dev/null; then
            echo "WARNING: IceProbeMain exceeded ${MAX_WAIT}s hard watchdog; terminating PID $PROBE_PID"
            TIMED_OUT=1
            kill "$PROBE_PID" 2>/dev/null
            sleep 1
            kill -9 "$PROBE_PID" 2>/dev/null
        fi
        wait "$PROBE_PID" 2>/dev/null
        PROBE_RC=$?
        echo "IceProbeMain exit code: $PROBE_RC (elapsed=${ELAPSED}s, timed_out=$TIMED_OUT)"
    else
        echo "ERROR: ice-probe.jar not found on USB root ($JAR_SRC)"
        PROBE_RC=127
    fi
    echo "End: $(date 2>&1)"
} > "$OUT_DIR/00_probe_run_log.txt" 2>&1

rm -f "$TMP_JAR" "$DALVIK_CACHE_ENTRY" 2>/dev/null

# 3. Report process status. A returned process is not proof of remote cleanup.
if [ "$TIMED_OUT" -eq 0 ] && [ "$PROBE_RC" -eq 0 ] && [ -f "$OUT_DIR/SUMMARY.txt" ]; then
    RUN_STATUS="PROCESS_RETURNED"
    EXIT_STATUS=0
else
    RUN_STATUS="REVIEW_REQUIRED"
    EXIT_STATUS=1
fi
{
    echo "GEN5W ICE / N-SERIES ENGINE DIAGNOSTIC STATUS"
    echo "Result:       $RUN_STATUS"
    echo "Timed out:    $TIMED_OUT"
    echo "Remote detach: not verified"
    echo "==============================================="
    echo "Finished:  $(date 2>&1)"
    echo "Folder:    $OUT_DIR"
    echo "Exit Code: $PROBE_RC"
    echo ""
    echo "Generated Files:"
    ls -la "$OUT_DIR" 2>&1
    echo ""
    if [ -f "$OUT_DIR/SUMMARY.txt" ]; then
        echo "=== QUICK SUMMARY (full details in SUMMARY.txt) ==="
        cat "$OUT_DIR/SUMMARY.txt" 2>&1
    else
        echo "NOTE: SUMMARY.txt was not generated; please check 00_probe_run_log.txt."
    fi
} > "$OUT_DIR/RUN_STATUS.txt" 2>&1

sync
sync

echo "Diagnostic status: $RUN_STATUS. Logs: $OUT_DIR"
exit "$EXIT_STATUS"
