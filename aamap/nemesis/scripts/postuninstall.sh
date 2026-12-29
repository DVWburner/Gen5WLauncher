#!/system/bin/sh
# Optional companion LivePatch postuninstall for gen5w.aamap.
# Resets transient runtime system properties so a future reinstall starts cleanly.
umask 022

if [ -z "${ROOT:-}" ]; then
    setprop sys.gen5w.aamap.short 0 >/dev/null 2>&1 || true
    setprop sys.gen5w.aamap.plain 0 >/dev/null 2>&1 || true
    setprop sys.gen5w.aamap.refit "" >/dev/null 2>&1 || true
fi
exit 0
