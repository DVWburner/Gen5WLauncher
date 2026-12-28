#!/system/bin/sh
# Standalone NEMESIS preuninstall: on true uninstall (not in-place update), restores Stock Home
# cleanly before pm uninstall removes com.gen5w.launcher.
umask 022
STAGE=${ROOT:-}/data/local/tmp/nemesis/stage/gen5w.launcher
caller=$(cat /proc/$PPID/cmdline 2>/dev/null)
case $caller in
    *uninstall*) ;;
    *)
        if grep -q '^id=gen5w\.launcher$' "$STAGE/NEMESIS.data" 2>/dev/null; then
            BK_DIR="${ROOT:-}/data/gen5w_launcher/upgrade_backup"
            APP_DATA="${ROOT:-}/data/data/com.gen5w.launcher"
            if [ -d "$APP_DATA/files" ] || [ -d "$APP_DATA/shared_prefs" ]; then
                rm -rf "$BK_DIR" 2>/dev/null || true
                mkdir -p "$BK_DIR" 2>/dev/null || true
                [ -d "$APP_DATA/files" ] && cp -r "$APP_DATA/files" "$BK_DIR/files" 2>/dev/null || true
                [ -d "$APP_DATA/shared_prefs" ] && cp -r "$APP_DATA/shared_prefs" "$BK_DIR/shared_prefs" 2>/dev/null || true
            fi
            echo "update: keeping preferred Home state and theme backup across upgrade"
            exit 0
        fi ;;
esac

if [ -z "${ROOT:-}" ]; then
    export GEN5W_DATA_DIR=/data/gen5w_launcher/run/home-switcher
    export CLASSPATH=/data/nemesis/apps/gen5w.launcher/svc/home-switcher.jar
    /system/bin/app_process /system/bin com.gen5w.launcher.svc.HomeSwitcher --restore-stock >/dev/null 2>&1 || true
fi
exit 0
