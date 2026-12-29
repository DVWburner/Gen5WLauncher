#!/system/bin/sh
# Standalone NEMESIS 1.3 preinstall: migrates existing state and themes from legacy v0.4.x
# HMG-API installs, retires hmgapi.gen5w-launcher so two HomeSwitchers never collide, and
# logs any other installed HKMC_GPM mods for LivePatch engine=dex chaining visibility.
umask 022

OLD_STATE="${ROOT:-}/data/hmgapi/run/gen5w-launcher/home-switcher/switcher-state.properties"
NEW_DIR="${ROOT:-}/data/gen5w_launcher/run/home-switcher"
NEW_STATE="$NEW_DIR/switcher-state.properties"
mkdir -p "$NEW_DIR" 2>/dev/null || true
if [ -f "$OLD_STATE" ] && [ ! -f "$NEW_STATE" ]; then
    cp "$OLD_STATE" "$NEW_STATE" 2>/dev/null || true
fi

OLD_MOD="${ROOT:-}/data/hmgapi/mods/gen5w-launcher"
if [ -d "$OLD_MOD" ]; then
    BK_DIR="${ROOT:-}/data/gen5w_launcher/upgrade_backup"
    APP_DATA="${ROOT:-}/data/data/com.gen5w.launcher"
    if [ -d "$APP_DATA/files" ] || [ -d "$APP_DATA/shared_prefs" ]; then
        rm -rf "$BK_DIR" 2>/dev/null || true
        mkdir -p "$BK_DIR" 2>/dev/null || true
        [ -d "$APP_DATA/files" ] && cp -r "$APP_DATA/files" "$BK_DIR/files" 2>/dev/null || true
        [ -d "$APP_DATA/shared_prefs" ] && cp -r "$APP_DATA/shared_prefs" "$BK_DIR/shared_prefs" 2>/dev/null || true
    fi

    H="${ROOT:-}/system/bin/hmgapid"
    if [ -z "${ROOT:-}" ] && [ -x "$H" ]; then
        "$H" ping >/dev/null 2>&1 || "$H" daemon >/dev/null 2>&1 || true
        "$H" engine remove gen5w-launcher --from-nemesis >/dev/null 2>&1 || true
        "$H" engine apply >/dev/null 2>&1 || true
    fi
    rm -rf "$OLD_MOD" 2>/dev/null || true
fi

if [ -z "${ROOT:-}" ] && [ -d /data/nemesis/apps/hmgapi.gen5w-launcher ] && [ -x /system/xbin/nemesis ]; then
    HMGAPI_NEMESIS_SYNC=1 /system/xbin/nemesis uninstall --force hmgapi.gen5w-launcher >/dev/null 2>&1 || true
fi

APPS_DIR="${ROOT:-}/data/nemesis/apps"
OTHER_GPM=""
if [ -d "$APPS_DIR" ]; then
    for meta in "$APPS_DIR"/*/NEMESIS.data; do
        [ -f "$meta" ] || continue
        pkg_dir=${meta%/NEMESIS.data}
        pkg_id=${pkg_dir##*/}
        case "$pkg_id" in
            gen5w.launcher|""|"*") continue ;;
        esac
        patches_gpm=0
        while IFS= read -r line; do
            case "$line" in
                *HKMC_GPM*|*com.google.android.projection.sink*)
                    patches_gpm=1
                    break
                    ;;
            esac
        done < "$meta"
        if [ "$patches_gpm" = "1" ]; then
            if [ -z "$OTHER_GPM" ]; then
                OTHER_GPM="$pkg_id"
            else
                OTHER_GPM="$OTHER_GPM, $pkg_id"
            fi
        fi
    done
fi

if [ -n "$OTHER_GPM" ]; then
    echo "gen5w.launcher: detected other HKMC_GPM mod(s): $OTHER_GPM"
    echo "gen5w.launcher: NEMESIS LivePatch (engine=dex) chains non-overlapping patches automatically and aborts safely if exact method conflicts exist."
fi
exit 0
