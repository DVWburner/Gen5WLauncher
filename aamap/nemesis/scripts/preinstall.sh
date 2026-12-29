#!/system/bin/sh
# Optional companion LivePatch preinstall for gen5w.aamap (Android Auto Home Map).
# Checks installed NEMESIS packages for other mods patching HKMC_GPM so coexistence
# is logged clearly before LivePatch engine=dex chains or detects method conflicts.
umask 022

APPS_DIR="${ROOT:-}/data/nemesis/apps"
OTHER_GPM=""

if [ -d "$APPS_DIR" ]; then
    for meta in "$APPS_DIR"/*/NEMESIS.data; do
        [ -f "$meta" ] || continue
        pkg_dir=${meta%/NEMESIS.data}
        pkg_id=${pkg_dir##*/}
        case "$pkg_id" in
            gen5w.aamap|""|"*") continue ;;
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
    echo "gen5w.aamap: detected other HKMC_GPM mod(s): $OTHER_GPM"
    echo "gen5w.aamap: NEMESIS LivePatch (engine=dex) chains non-overlapping patches automatically and aborts safely if exact method conflicts exist."
fi
exit 0
