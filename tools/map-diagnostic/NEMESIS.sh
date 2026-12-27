#!/system/bin/sh
# Gen5W Live Map & OEM Navigation Widget Probe (NEMESIS type=execute)
# Strictly Android 4.4.2 KitKat mksh + toolbox compatible.
# Completely read-only on /system and /data (uses /data/local/tmp only during run).

export PATH=/data/nemesis/bin:/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin
export LD_LIBRARY_PATH=/vendor/lib:/system/lib

USB_DIR=""
if [ -f "./NEMESIS.data" ] && [ -f "./map-probe.jar" ] && [ -w "." ]; then
    USB_DIR="$(pwd)"
fi

if [ -z "$USB_DIR" ]; then
    for d in /storage/usb0 /storage/usb1 /storage/usb2 /mnt/media_rw/usb0 /mnt/media_rw/usb1 /mnt/media_rw/usb2 /mnt/usb_storage /storage/usbdisk; do
        if [ -d "$d" ] && [ -f "$d/map-probe.jar" ] && [ -w "$d" ]; then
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

OUT_DIR="$USB_DIR/gen5w-map-probe-$STAMP"
mkdir -p "$OUT_DIR" 2>/dev/null
if [ ! -d "$OUT_DIR" ]; then
    for d in /mnt/media_rw/usb0 /mnt/media_rw/usb1 /mnt/media_rw/usb2 /storage/usb0 /storage/usb1 /storage/usb2; do
        if [ -d "$d" ] && [ -w "$d" ]; then
            mkdir -p "$d/gen5w-map-probe-$STAMP" 2>/dev/null
            if [ -d "$d/gen5w-map-probe-$STAMP" ]; then
                OUT_DIR="$d/gen5w-map-probe-$STAMP"
                break
            fi
        fi
    done
fi

if [ -z "$OUT_DIR" ] || [ ! -d "$OUT_DIR" ]; then
    echo "ERROR: Could not create map probe folder on USB drive."
    exit 1
fi

echo "Starting Gen5W Live Map probe (~10 seconds)..."
echo "Output folder: $OUT_DIR"

# 1. Packages, Navigation Manifests & AppWidgets
{
    echo "=== GEN5W LIVE MAP PROBE (READ-ONLY) ==="
    echo "Date:          $(date 2>&1)"
    echo "Identity:      $(id 2>&1)"
    echo "Product/Model: $(getprop ro.build.product) | $(getprop ro.product.model) | $(getprop ro.build.display.id)"
    echo ""
    echo "=== RELEVANT INSTALLED PACKAGES ==="
    /system/bin/pm list packages -f 2>&1 | grep -i -E "navi|map|launcher|home|widget|right|split|gps|loc|profile"
    echo ""
    echo "=== DUMPSYS APPWIDGET ==="
    /system/bin/dumpsys appwidget 2>&1
    echo ""
    echo "=== DUMPSYS PACKAGE com.mnsoft.navi ==="
    /system/bin/dumpsys package com.mnsoft.navi 2>&1
    echo ""
    echo "=== DUMPSYS PACKAGE com.android.launcher3 ==="
    /system/bin/dumpsys package com.android.launcher3 2>&1
    echo ""
    echo "=== DUMPSYS PACKAGE com.hkmc.system.app.userprofile ==="
    /system/bin/dumpsys package com.hkmc.system.app.userprofile 2>&1
} > "$OUT_DIR/01_packages_and_widgets.txt" 2>&1

# 2. SurfaceFlinger, Windows, Active Services & Binder List
{
    echo "=== SERVICE LIST ==="
    /system/bin/service list 2>&1
    echo ""
    echo "=== DUMPSYS SURFACEFLINGER ==="
    /system/bin/dumpsys SurfaceFlinger 2>&1
    echo ""
    echo "=== DUMPSYS WINDOW WINDOWS ==="
    /system/bin/dumpsys window windows 2>&1
    echo ""
    echo "=== DUMPSYS ACTIVITY SERVICES (navi/map/launcher/home/widget/right/split/profile) ==="
    /system/bin/dumpsys activity services 2>&1 | grep -i -E "ServiceRecord|intent=|app=|packageName=|mnsoft|navi|map|launcher|rightscreen|widget|split|profile"
    echo ""
    echo "=== DUMPSYS ACTIVITY BROADCASTS (sticky/receivers for navi/map/widget/profile) ==="
    /system/bin/dumpsys activity broadcasts 2>&1 | grep -i -E "mnsoft|navi|map|widget|rightscreen|homescreen|split|userprofile|profile"
} > "$OUT_DIR/02_surfaces_windows_services.txt" 2>&1

# 3. Location / GPS, Profile Settings & Recent Logcat
{
    echo "=== DUMPSYS LOCATION ==="
    /system/bin/dumpsys location 2>&1
    echo ""
    echo "=== PROFILE SETTINGS (if any) ==="
    /system/bin/settings list system 2>&1 | grep -i -E "profile|driver|user"
    /system/bin/settings list global 2>&1 | grep -i -E "profile|driver|user"
    echo ""
    echo "=== RECENT LOGCAT (navi/map/widget/rightscreen/userprofile) ==="
    /system/bin/logcat -d -v time 2>&1 | grep -i -E "mnsoft|navi|mapwidget|homewidget|rightscreen|splitscreen|launcher3|userprofile"
} > "$OUT_DIR/03_location_and_logcat.txt" 2>&1

# 4. Dalvik Reflection Probe (Binder interfaces, Launcher3/Navi map classes, Providers)
JAR_SRC="$USB_DIR/map-probe.jar"
if [ ! -f "$JAR_SRC" ] && [ -f "./map-probe.jar" ]; then
    JAR_SRC="./map-probe.jar"
fi

TMP_JAR="/data/local/tmp/gen5w_map_probe.jar"
mkdir -p /data/local/tmp 2>/dev/null
rm -f "$TMP_JAR" 2>/dev/null

{
    echo "=== MAP-PROBE DALVIK RUN LOG ==="
    echo "JAR_SRC=$JAR_SRC"
    if [ -f "$JAR_SRC" ]; then
        cp "$JAR_SRC" "$TMP_JAR" 2>&1
        chmod 644 "$TMP_JAR" 2>&1
        export CLASSPATH="$TMP_JAR"
        /system/bin/app_process /system/bin com.gen5w.diag.MapProbe "$OUT_DIR" 2>&1
        RC=$?
        echo "MapProbe exit code: $RC"
    else
        echo "ERROR: map-probe.jar not found on USB root ($JAR_SRC)"
    fi
} > "$OUT_DIR/00_probe_run_log.txt" 2>&1

rm -f "$TMP_JAR" 2>/dev/null
rm -f /data/local/tmp/map_probe_*.odex 2>/dev/null
sync

echo "Done! Saved map probe files to: $OUT_DIR"
exit 0
