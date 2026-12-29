#!/system/bin/sh
# Standalone NEMESIS 1.3 postuninstall: clears transient Android Auto Home Map runtime properties
# so a future reinstall or upgrade starts with a clean session state.
umask 022

if [ -z "${ROOT:-}" ]; then
    setprop sys.gen5w.aamap.short 0 >/dev/null 2>&1 || true
    setprop sys.gen5w.aamap.plain 0 >/dev/null 2>&1 || true
    setprop sys.gen5w.aamap.refit "" >/dev/null 2>&1 || true
fi
exit 0
