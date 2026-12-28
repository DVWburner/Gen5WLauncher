package com.gen5w.diag;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.IBinder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

import dalvik.system.DexFile;
import dalvik.system.PathClassLoader;

/**
 * Read-only Dalvik reflection probe to inspect how Gen5W stock Launcher_WP3 and com.mnsoft.navi
 * coordinate live map widgets / surfaces / Binder services.
 */
public final class MapProbe {
    private static final String[] BINDER_KEYWORDS = {
            "navi", "map", "gps", "loc", "home", "launcher", "widget",
            "screen", "split", "display", "hkmc", "car", "micom", "surface", "profile"
    };

    private static final String[] CLASS_KEYWORDS = {
            "map", "navi", "widget", "surface", "rightscreen", "split", "homeview", "mini", "profile"
    };

    public static void main(String[] args) {
        if (args == null || args.length == 0) {
            System.err.println("Usage: MapProbe <outDir>");
            return;
        }
        File outDir = new File(args[0]);
        outDir.mkdirs();

        PrintWriter pw = null;
        try {
            pw = new PrintWriter(new OutputStreamWriter(
                    new FileOutputStream(new File(outDir, "04_dalvik_map_probe.txt")), "UTF-8"));
            pw.println("=== GEN5W DALVIK MAP & WIDGET PROBE (READ-ONLY) ===");
            pw.println();

            probeBinderServices(pw);
            probeUserProfileService(pw);
            probeFrameworkJars(pw);
            probeTargetPackages(pw);

            pw.flush();
            System.out.println("MapProbe finished successfully.");
        } catch (Throwable t) {
            System.err.println("MapProbe error: " + t);
            t.printStackTrace(System.err);
            if (pw != null) {
                pw.println("ERROR: " + t);
                t.printStackTrace(pw);
            }
        } finally {
            if (pw != null) {
                try {
                    pw.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void probeBinderServices(PrintWriter pw) {
        pw.println("=== 1. RELEVANT BINDER SERVICES ===");
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method listServices = sm.getMethod("listServices");
            Method getService = sm.getMethod("getService", String.class);
            String[] names = (String[]) listServices.invoke(null);
            if (names == null) {
                pw.println("(ServiceManager.listServices returned null)");
                return;
            }
            Arrays.sort(names);
            for (String name : names) {
                if (name == null) continue;
                String lower = name.toLowerCase(Locale.US);
                if (!matchesAny(lower, BINDER_KEYWORDS)) continue;
                String desc = "(null)";
                try {
                    IBinder b = (IBinder) getService.invoke(null, name);
                    if (b != null) {
                        desc = b.getInterfaceDescriptor();
                    }
                } catch (Throwable t) {
                    desc = "ERR: " + t.getMessage();
                }
                pw.println("  " + name + " -> " + desc);

                // Try reflecting interface methods if descriptor class is on bootclasspath
                if (desc != null && desc.contains(".") && !desc.startsWith("ERR:") && !"(null)".equals(desc)) {
                    try {
                        Class<?> iface = Class.forName(desc);
                        Method[] ms = iface.getDeclaredMethods();
                        if (ms.length > 0 && ms.length <= 60) {
                            for (Method m : ms) {
                                pw.println("      " + formatMethod(m));
                            }
                        } else if (ms.length > 60) {
                            pw.println("      (" + ms.length + " methods; showing map/navi/gps/widget matches)");
                            for (Method m : ms) {
                                if (matchesAny(m.getName().toLowerCase(Locale.US), CLASS_KEYWORDS)
                                        || m.getName().toLowerCase(Locale.US).contains("gps")
                                        || m.getName().toLowerCase(Locale.US).contains("road")) {
                                    pw.println("      " + formatMethod(m));
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable t) {
            pw.println("Binder probe failed: " + t);
        }
        pw.println();
    }

    private static void probeUserProfileService(PrintWriter pw) {
        pw.println("=== 1B. DRIVER PROFILE SERVICE (com.hkmc.userprofile) ===");
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            IBinder binder = (IBinder) sm.getMethod("getService", String.class).invoke(null, "com.hkmc.userprofile");
            if (binder == null) {
                pw.println("  com.hkmc.userprofile -> NOT REGISTERED");
                pw.println();
                return;
            }
            String desc = binder.getInterfaceDescriptor();
            pw.println("  binder alive=" + binder.isBinderAlive() + " desc=" + desc);

            if (desc != null && desc.contains(".")) {
                try {
                    Class<?> stub = Class.forName(desc + "$Stub");
                    Object proxy = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
                    Class<?> iface = Class.forName(desc);
                    pw.println("  --- Interface methods on " + desc + " ---");
                    Method[] methods = iface.getDeclaredMethods();
                    for (Method m : methods) {
                        pw.println("    " + formatMethod(m));
                    }
                    pw.println("  --- Live zero-arg getter values ---");
                    for (Method m : methods) {
                        String mn = m.getName();
                        if (m.getParameterTypes().length == 0
                                && (mn.startsWith("get") || mn.startsWith("is"))) {
                            try {
                                Object val = m.invoke(proxy);
                                pw.println("    " + mn + "() = " + String.valueOf(val));
                            } catch (Throwable invErr) {
                                Throwable cause = invErr.getCause() != null ? invErr.getCause() : invErr;
                                pw.println("    " + mn + "() -> ERR: " + cause.getClass().getSimpleName() + ": " + cause.getMessage());
                            }
                        }
                    }
                    pw.println("  --- Stub TRANSACTION_* constants ---");
                    java.lang.reflect.Field[] fields = stub.getDeclaredFields();
                    for (java.lang.reflect.Field f : fields) {
                        if (f.getName().startsWith("TRANSACTION_")) {
                            try {
                                f.setAccessible(true);
                                pw.println("    " + f.getName() + " = " + f.get(null));
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                } catch (Throwable t) {
                    pw.println("  Reflection on " + desc + " failed: " + t);
                }
            }
        } catch (Throwable t) {
            pw.println("  probeUserProfileService failed: " + t);
        }
        pw.println();
    }

    private static void probeFrameworkJars(PrintWriter pw) {
        pw.println("=== 2. /system/framework MAP/NAVI/RIGHTSCREEN CLASSES ===");
        File fwDir = new File("/system/framework");
        File[] files = fwDir.listFiles();
        if (files == null) {
            pw.println("(/system/framework not listable)");
            pw.println();
            return;
        }
        Arrays.sort(files);
        for (File f : files) {
            String n = f.getName().toLowerCase(Locale.US);
            if (!n.endsWith(".jar") && !n.endsWith(".odex")) continue;
            if (n.equals("core.jar") || n.equals("bouncycastle.jar") || n.equals("apache-xml.jar")
                    || n.equals("ext.jar") || n.equals("okhttp.jar") || n.equals("conscrypt.jar")) {
                continue;
            }
            if (!n.endsWith(".jar")) continue;
            scanDexClasses(pw, f.getAbsolutePath(), "framework/" + f.getName(), 80, false);
        }
        pw.println();
    }

    private static void probeTargetPackages(PrintWriter pw) {
        pw.println("=== 3. TARGET OEM APK MAP/NAVI/WIDGET CLASSES ===");
        String[] pkgs = new String[] {
                "com.android.launcher3",
                "com.mnsoft.navi",
                "com.hkmc.system.app.rightscreen",
                "com.hkmc.system.app.homesetting",
                "com.hkmc.system.app.userprofile"
        };
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            IBinder binder = (IBinder) sm.getMethod("getService", String.class).invoke(null, "package");
            Object ipm = Class.forName("android.content.pm.IPackageManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, binder);
            Method getPkgInfo = Class.forName("android.content.pm.IPackageManager")
                    .getMethod("getPackageInfo", String.class, int.class, int.class);

            for (String pkg : pkgs) {
                try {
                    PackageInfo pi = (PackageInfo) getPkgInfo.invoke(ipm, pkg, 0, 0);
                    if (pi == null || pi.applicationInfo == null) {
                        pw.println("Package " + pkg + ": NOT INSTALLED");
                        continue;
                    }
                    ApplicationInfo ai = pi.applicationInfo;
                    pw.println("Package " + pkg + " v" + pi.versionName + " (" + pi.versionCode + ") apk=" + ai.sourceDir);
                    boolean reflectMethods = "com.android.launcher3".equals(pkg) || "com.mnsoft.navi".equals(pkg);
                    scanDexClasses(pw, ai.sourceDir, pkg, 250, reflectMethods);
                } catch (Throwable t) {
                    pw.println("Package " + pkg + " error: " + t);
                }
            }
        } catch (Throwable t) {
            pw.println("PackageManager probe failed: " + t);
        }
        pw.println();
    }

    private static void scanDexClasses(PrintWriter pw, String apkOrJarPath, String label, int maxClasses, boolean reflectMethods) {
        DexFile dex = null;
        try {
            String safeName = label.replace('/', '_').replace('.', '_');
            String optPath = "/data/local/tmp/map_probe_" + safeName + ".odex";
            File optFile = new File(optPath);
            if (optFile.exists()) optFile.delete();
            dex = DexFile.loadDex(apkOrJarPath, optPath, 0);
            if (dex == null) {
                pw.println("  [" + label + "] DexFile.loadDex returned null (may be odex-only)");
                return;
            }
            List<String> matched = new ArrayList<String>();
            Enumeration<String> en = dex.entries();
            while (en.hasMoreElements()) {
                String clsName = en.nextElement();
                if (clsName == null) continue;
                String lower = clsName.toLowerCase(Locale.US);
                if (lower.startsWith("android.support.") || lower.startsWith("com.google.gson.")) continue;
                if (matchesAny(lower, CLASS_KEYWORDS)) {
                    matched.add(clsName);
                }
            }
            Collections.sort(matched);
            pw.println("  [" + label + "] matched " + matched.size() + " class(es) (showing up to " + maxClasses + "):");

            PathClassLoader loader = null;
            if (reflectMethods) {
                try {
                    loader = new PathClassLoader(apkOrJarPath, ClassLoader.getSystemClassLoader());
                } catch (Throwable ignored) {
                }
            }

            int shown = 0;
            int reflectedCount = 0;
            for (String clsName : matched) {
                if (shown >= maxClasses) break;
                pw.println("    " + clsName);
                shown++;

                if (loader != null && reflectedCount < 35 && isHighValueMapClass(clsName)) {
                    reflectedCount++;
                    try {
                        Class<?> c = loader.loadClass(clsName);
                        for (Method m : c.getDeclaredMethods()) {
                            String mn = m.getName().toLowerCase(Locale.US);
                            if (mn.contains("map") || mn.contains("navi") || mn.contains("surface")
                                    || mn.contains("widget") || mn.contains("intent") || mn.contains("bind")
                                    || mn.contains("start") || mn.contains("show") || mn.contains("hide")
                                    || mn.contains("view") || mn.contains("right") || mn.contains("split")) {
                                pw.println("        " + formatMethod(m));
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable t) {
            pw.println("  [" + label + "] dex scan note: " + t);
        } finally {
            if (dex != null) {
                try {
                    dex.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static boolean isHighValueMapClass(String clsName) {
        String lower = clsName.toLowerCase(Locale.US);
        if (lower.contains("$")) return false;
        return lower.contains("mapwidget")
                || lower.contains("naviwidget")
                || lower.contains("naviview")
                || lower.contains("mapview")
                || lower.contains("mapsurface")
                || lower.contains("navisurface")
                || lower.contains("homewidget")
                || lower.contains("rightscreen")
                || lower.contains("splitscreen")
                || lower.contains("minimap");
    }

    private static boolean matchesAny(String text, String[] keywords) {
        for (String k : keywords) {
            if (text.contains(k)) return true;
        }
        return false;
    }

    private static String formatMethod(Method m) {
        StringBuilder sb = new StringBuilder();
        sb.append(m.getReturnType().getSimpleName()).append(' ').append(m.getName()).append('(');
        Class<?>[] pts = m.getParameterTypes();
        for (int i = 0; i < pts.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(pts[i].getSimpleName());
        }
        sb.append(')');
        return sb.toString();
    }
}
