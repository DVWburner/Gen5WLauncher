#!/system/bin/sh
# Gen5W Sensor & Telemetry Diagnostic USB Script (NEMESIS type=execute)
# Strictly Android 4.4.2 KitKat mksh + toolbox compatible.
# Completely read-only on /system and /data (uses /data/local/tmp only during run).

export PATH=/data/nemesis/bin:/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin
export LD_LIBRARY_PATH=/vendor/lib:/system/lib

USB_DIR=""
if [ -f "./NEMESIS.data" ] && [ -f "./sensor-diag.jar" ] && [ -w "." ]; then
    USB_DIR="$(pwd)"
fi

if [ -z "$USB_DIR" ]; then
    for d in /storage/usb0 /storage/usb1 /storage/usb2 /mnt/media_rw/usb0 /mnt/media_rw/usb1 /mnt/media_rw/usb2 /mnt/usb_storage /storage/usbdisk; do
        if [ -d "$d" ] && [ -f "$d/sensor-diag.jar" ] && [ -w "$d" ]; then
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

OUT_DIR="$USB_DIR/gen5w-sensor-diag-$STAMP"
mkdir -p "$OUT_DIR" 2>/dev/null
if [ ! -d "$OUT_DIR" ]; then
    for d in /mnt/media_rw/usb0 /mnt/media_rw/usb1 /mnt/media_rw/usb2 /storage/usb0 /storage/usb1 /storage/usb2; do
        if [ -d "$d" ] && [ -w "$d" ]; then
            mkdir -p "$d/gen5w-sensor-diag-$STAMP" 2>/dev/null
            if [ -d "$d/gen5w-sensor-diag-$STAMP" ]; then
                OUT_DIR="$d/gen5w-sensor-diag-$STAMP"
                break
            fi
        fi
    done
fi

if [ -z "$OUT_DIR" ] || [ ! -d "$OUT_DIR" ]; then
    echo "ERROR: Could not create diagnostic folder on USB drive."
    exit 1
fi

echo "Starting Gen5W sensor diagnostic (~12 seconds)..."
echo "Output folder: $OUT_DIR"

# 1. Vehicle, Firmware, Launcher Version, NEMESIS & HMG-API State
{
    echo "=== GEN5W SENSOR DIAGNOSTIC (READ-ONLY) ==="
    echo "Date:            $(date 2>&1)"
    echo "Identity:        $(id 2>&1)"
    echo "Uptime:          $(uptime 2>&1)"
    echo "USB Dir:         $USB_DIR"
    echo "Out Dir:         $OUT_DIR"
    echo "Boot completed:  $(getprop sys.boot_completed)"
    echo "Product/Model:   $(getprop ro.build.product) | $(getprop ro.product.model) | $(getprop ro.build.display.id)"
    echo ""
    echo "=== VEHICLE & BUILD PROPERTIES ==="
    getprop 2>&1
    echo ""
    echo "=== DUMPSYS PACKAGE com.gen5w.launcher ==="
    /system/bin/dumpsys package com.gen5w.launcher 2>&1
    echo ""
    echo "=== HOMESWITCHER STATE FILE ==="
    if [ -f /data/gen5w_launcher/run/home-switcher/state.json ]; then
        cat /data/gen5w_launcher/run/home-switcher/state.json 2>&1
    else
        echo "(not found at /data/gen5w_launcher/run/home-switcher/state.json)"
    fi
    echo ""
    echo "=== NEMESIS STATUS ==="
    if [ -x /system/xbin/nemesis ]; then
        /system/xbin/nemesis version 2>&1
        /system/xbin/nemesis pkg-list 2>&1
        /system/xbin/nemesis service list 2>&1
    else
        echo "/system/xbin/nemesis not found"
    fi
    echo ""
    echo "=== HMG-API STATUS (IF PRESENT) ==="
    if [ -x /system/bin/hmgapid ]; then
        /system/bin/hmgapid version 2>&1
        /system/bin/hmgapid mods 2>&1
        if [ -f /data/hmgapi/state/vehicle.txt ]; then
            echo "--- /data/hmgapi/state/vehicle.txt ---"
            cat /data/hmgapi/state/vehicle.txt 2>&1
        fi
    else
        echo "/system/bin/hmgapid not installed"
    fi
    echo ""
    echo "=== /system/framework JARS ==="
    ls -la /system/framework 2>&1
    echo ""
    echo "=== RUNNING PROCESSES (ps) ==="
    ps 2>&1
} > "$OUT_DIR/01_system_and_launcher.txt" 2>&1

# 2. Run Dalvik Binder + CAN + Cluster Sensor Probe
JAR_SRC="$USB_DIR/sensor-diag.jar"
if [ ! -f "$JAR_SRC" ] && [ -f "./sensor-diag.jar" ]; then
    JAR_SRC="./sensor-diag.jar"
fi

TMP_JAR="/data/local/tmp/gen5w_sensor_diag.jar"
mkdir -p /data/local/tmp 2>/dev/null
rm -f "$TMP_JAR" 2>/dev/null

{
    echo "=== SENSOR-DIAG DALVIK RUN LOG ==="
    echo "JAR_SRC=$JAR_SRC"
    if [ -f "$JAR_SRC" ]; then
        cp "$JAR_SRC" "$TMP_JAR" 2>&1
        chmod 644 "$TMP_JAR" 2>&1
        export CLASSPATH="$TMP_JAR"
        /system/bin/app_process /system/bin com.gen5w.diag.SensorDiag "$OUT_DIR" 2>&1
        RC=$?
        echo "SensorDiag exit code: $RC"
    else
        echo "ERROR: sensor-diag.jar not found on USB root ($JAR_SRC)"
    fi
} > "$OUT_DIR/00_diag_run_log.txt" 2>&1

rm -f "$TMP_JAR" 2>/dev/null
rm -f /data/local/tmp/diag_*.odex 2>/dev/null
sync

echo "Done! Saved diagnostic files to: $OUT_DIR"
exit 0
