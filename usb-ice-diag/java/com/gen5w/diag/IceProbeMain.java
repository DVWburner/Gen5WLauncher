package com.gen5w.diag;

import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.RemoteException;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import dalvik.system.DexFile;
import dalvik.system.PathClassLoader;

/**
 * Gen5W ICE / Turbo / N-Series engine diagnostic probe.
 * Targets Android 4.4.2 KitKat (API 19), Java 8 bytecode, zero external dependencies.
 *
 * Usage on Gen5W head unit:
 *   CLASSPATH=/data/local/tmp/gen5w_ice_probe.jar /system/bin/app_process /system/bin com.gen5w.diag.IceProbeMain <outDir>
 *
 * Host JVM verification:
 *   java -cp classes;android.jar com.gen5w.diag.IceProbeMain --selftest
 */
public final class IceProbeMain {

    // Overall internal execution budgets (hard safety bounds)
    private static final long TOTAL_BUDGET_MS = 14500L;
    private static final long FRAMEWORK_SCAN_BUDGET_MS = 3200L;
    private static final long GETTER_PROBE_BUDGET_MS = 2500L;
    private static final long CALLBACK_CAPTURE_MS = 7000L;
    private static final int MAX_EVENTS_PER_LISTENER = 150;
    private static final int MAX_TOTAL_CALLBACK_EVENTS = 1200;
    private static final int MAX_REFLECTED_FRAMEWORK_CLASSES = 180;

    private static final Set<String> ALLOWED_READ_FIRST_TOKENS = new HashSet<String>(Arrays.asList(
            "get", "is", "has", "read", "query", "fetch", "current"
    ));

    private static final Set<String> FORBIDDEN_ACTION_TOKENS = new HashSet<String>(Arrays.asList(
            "set", "send", "req", "request", "write", "start", "stop", "toggle",
            "reset", "clear", "enable", "disable", "control", "cmd", "command",
            "put", "post", "update", "change", "delete", "remove", "add",
            "register", "unregister", "reboot", "shutdown", "factory", "format",
            "flash", "kill", "exec", "confirm", "save", "copy", "erase", "wipe",
            "modify", "trigger", "invoke", "dispatch", "notify", "create", "destroy",
            "init", "open", "close", "lock", "unlock", "calibrate", "inject", "sleep",
            "pause", "resume", "abort", "cancel", "finish", "end", "begin"
    ));

    private static final String[] SERVICE_KEYWORDS = {
            "nmode", "highperf", "high_perf", "perf", "sport", "engine", "powertrain",
            "power", "thermal", "fuel", "cluster", "hscan", "can", "micom", "drive",
            "gear", "trans", "boost", "turbo", "torque", "oil", "coolant", "gforce",
            "vehicle", "bcm", "system", "hev", "datc", "tmu", "usm", "pgs", "dipo",
            "hkmc", "mobis", "car", "split", "gauge", "option", "regulation"
    };

    private static final String[] PROBE_SERVICE_EXCLUDES = {
            "audiosetup", "radio", "sxm", "dab", "videosetup", "bluelight", "theme",
            "usagelogging", "systemerrorlogger", "lockscreen", "inputpolicy",
            "displaysetting", "blackscreen", "vr", "userprofile", "time", "misc",
            "factory", "engineering", "engineeringmode", "telematics.sports",
            "osd", "splitscreen", "carlife"
    };

    private static final String[] FRAMEWORK_CLASS_KEYWORDS = {
            "nmode", "highperf", "performance", "sport", "engine", "powertrain",
            "fuel", "cluster", "hscan", "micom", "drivemode", "drive_mode", "gear",
            "trans", "boost", "turbo", "torque", "oil", "coolant", "gforce",
            "vehicle", "canfd", "dipo", "usm", "gauge", "rpm", "tach", "exhaust",
            "laptime", "laptimer", "throttle", "hcan"
    };

    private static final String[] CAN_SPECIFIC_KEYWORDS = {
            ".can.", "canmanager", "canservice", "canbus", "canmsg", "caninfo",
            "candata", "candb", "canframe", "cansignal"
    };

    private static final String[] SKIP_FRAMEWORK_JARS = {
            "core.jar", "core-libart.jar", "bouncycastle.jar", "apache-xml.jar",
            "ext.jar", "okhttp.jar", "conscrypt.jar", "core-junit.jar",
            "android.test.runner.jar", "javax.obex.jar", "voip-common.jar",
            "mms-common.jar", "telephony-common.jar", "webviewchromium.jar"
    };

    private static final String[] USM_ICE_KEYWORDS = {
            "nmode", "ndrive", "sport", "rpm", "fuel", "torque", "turbo", "boost",
            "oil", "coolant", "gear", "drive", "cluster", "unit", "temp", "speed",
            "engine", "eco", "power", "tire", "tpms", "brake", "steer", "tow", "hud"
    };

    private static final String[] HSCAN_VERIFIED_BYTE0_GETTERS = {
            "getCarSpeed",
            "getOdometer",
            "getStartOdometer",
            "getCurrentFuelEconomy",
            "get10sFuelEconomy",
            "ableDriveDistance",
            "getValetMaxSpeed",
            "getValetRunDistance"
    };

    private static final String[] HSCAN_VERIFIED_NOARG_GETTERS = {
            "IsCarMoving",
            "realTimeAbleDriveDistance",
            "realTimeFuel",
            "navi_getSasAngleVal",
            "navi_getSasSpdVal",
            "remainBatteryPercentage",
            "ableDistanceCaseAirConOff",
            "driveLineEleConsum",
            "airConEleConsum",
            "electricConsum",
            "heaterEleConsum"
    };

    private static final String[] LISTENER_FORBIDDEN_NAME_PARTS = {
            "responder", "test", "key", "systemoff", "shutdown", "logging",
            "bigdata", "datasync", "popup", "vcrm", "diag", "acn", "rss",
            "unusual", "logconf", "brightness", "screensaver", "osd", "modechange",
            "activitystate", "mediaapp", "rearview", "tpeg", "fuelstation", "weather",
            "traffic", "stock", "movie", "epg", "sports", "wsalert"
    };

    // Runtime state
    private static Method sGetService;
    private static Method sListServices;
    private static ClassLoader sOemLoader;
    private static long sStartMs;

    private static final class ServiceRecord {
        final String name;
        final IBinder binder;
        final boolean alive;
        final String descriptor;

        ServiceRecord(String name, IBinder binder, boolean alive, String descriptor) {
            this.name = name;
            this.binder = binder;
            this.alive = alive;
            this.descriptor = descriptor == null ? "" : descriptor;
        }
    }

    private static final class ListenerPair {
        final String serviceName;
        final IBinder serviceBinder;
        final String serviceDescriptor;
        final String regMethodName;
        final int regTxCode;
        final int regStyle; // 1=(Listener), 2=(Listener, IBinder), 3=(Listener, String)
        final String unregMethodName;
        final int unregTxCode;
        final int unregStyle; // 1=(Listener), 2=(Listener, IBinder), 3=(Listener, String)
        final String listenerDescriptor;
        final Class<?> listenerInterface;

        ListenerPair(String serviceName, IBinder serviceBinder, String serviceDescriptor,
                     String regMethodName, int regTxCode, int regStyle,
                     String unregMethodName, int unregTxCode, int unregStyle,
                     String listenerDescriptor, Class<?> listenerInterface) {
            this.serviceName = serviceName;
            this.serviceBinder = serviceBinder;
            this.serviceDescriptor = serviceDescriptor;
            this.regMethodName = regMethodName;
            this.regTxCode = regTxCode;
            this.regStyle = regStyle;
            this.unregMethodName = unregMethodName;
            this.unregTxCode = unregTxCode;
            this.unregStyle = unregStyle;
            this.listenerDescriptor = listenerDescriptor;
            this.listenerInterface = listenerInterface;
        }
    }

    private static final class CallbackEvent {
        final long elapsedMs;
        final String serviceName;
        final String listenerDescriptor;
        final int txCode;
        final String methodName;
        final String decodedArgs;
        final byte[] primaryBytes;

        CallbackEvent(long elapsedMs, String serviceName, String listenerDescriptor,
                      int txCode, String methodName, String decodedArgs, byte[] primaryBytes) {
            this.elapsedMs = elapsedMs;
            this.serviceName = serviceName;
            this.listenerDescriptor = listenerDescriptor;
            this.txCode = txCode;
            this.methodName = methodName;
            this.decodedArgs = decodedArgs;
            this.primaryBytes = primaryBytes;
        }
    }

    private static final class RegisteredListener {
        final ListenerPair pair;
        final Binder listenerBinder;
        final Binder tokenBinder;
        final String tag;
        final AtomicInteger eventCount = new AtomicInteger(0);
        boolean registrationAcknowledged = false;
        boolean unregisteredOk = false;
        String unregisterNote = "";

        RegisteredListener(ListenerPair pair, Binder listenerBinder, Binder tokenBinder, String tag) {
            this.pair = pair;
            this.listenerBinder = listenerBinder;
            this.tokenBinder = tokenBinder;
            this.tag = tag;
        }
    }

    private static final class SummaryData {
        final List<String> matchedServices = new ArrayList<String>();
        final List<String> keyFrameworkClasses = new ArrayList<String>();
        final Map<String, String> liveReadings = new LinkedHashMap<String, String>();
        final List<String> callbackSummaries = new ArrayList<String>();
        final List<String> listenerCleanupAudit = new ArrayList<String>();
        final List<String> hscanChangingIds = new ArrayList<String>();
        int totalGettersInvoked = 0;
        int totalGettersSucceeded = 0;
        int listenerAttempts = 0;
        boolean callbackPhaseFailed = false;
        boolean cleanupUnconfirmed = false;
        int totalListenersRegistered = 0;
        int totalListenersUnregistered = 0;
        int totalCallbackEvents = 0;
        int hscanUniqueIds = 0;
    }

    public static void main(String[] args) {
        if (args != null && args.length >= 1 && "--selftest".equals(args[0])) {
            runSelfTest();
            return;
        }
        if (args == null || args.length < 1 || args[0].trim().isEmpty()) {
            System.err.println("Usage: IceProbeMain <output_dir> | --selftest");
            System.exit(2);
            return;
        }

        sStartMs = nowMs();
        File outDir = new File(args[0]);
        if (!outDir.exists()) {
            outDir.mkdirs();
        }
        System.out.println("[IceProbeMain] Starting ICE/N-Series diagnostic probe -> " + outDir.getAbsolutePath());

        SummaryData summary = new SummaryData();
        initServiceManager();
        initOemClassLoader();

        List<ServiceRecord> matchedServices = phase1DiscoverServices(new File(outDir, "services.txt"), summary);
        phase2DiscoverFrameworkClasses(new File(outDir, "framework_classes.txt"), summary);
        phase3ProbeReadOnlyGetters(new File(outDir, "getters.txt"), matchedServices, summary);
        phase4CaptureLiveCallbacks(new File(outDir, "callbacks.txt"), matchedServices, summary);
        if (!summary.callbackPhaseFailed && !summary.cleanupUnconfirmed) {
            phase5ProbeHscan(new File(outDir, "hscan.txt"), summary);
        }
        phase6WriteSummary(new File(outDir, "SUMMARY.txt"), summary);

        long totalElapsed = nowMs() - sStartMs;
        System.out.println("[IceProbeMain] Run ended in " + totalElapsed + "ms (unregister acknowledgments: "
                + summary.totalListenersUnregistered + "/" + summary.listenerAttempts + " attempts; remote detach not verified).");
        if (summary.callbackPhaseFailed || summary.cleanupUnconfirmed) {
            System.exit(3);
        }
    }

    // =========================================================================
    // Timing & Initialization Helpers
    // =========================================================================

    static long nowMs() {
        return System.nanoTime() / 1000000L;
    }

    static boolean isExpired(long startMs, long budgetMs) {
        return (nowMs() - startMs) >= budgetMs;
    }

    private static long remainingTotalMs() {
        long rem = TOTAL_BUDGET_MS - (nowMs() - sStartMs);
        return rem > 0L ? rem : 0L;
    }

    private static void initServiceManager() {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            sGetService = sm.getMethod("getService", String.class);
            sListServices = sm.getMethod("listServices");
        } catch (Throwable t) {
            System.err.println("[IceProbeMain] ServiceManager init warning: " + t);
        }
    }

    private static IBinder getServiceBinder(String name) {
        if (sGetService == null || name == null) return null;
        try {
            Object obj = sGetService.invoke(null, name);
            return (obj instanceof IBinder) ? (IBinder) obj : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void initOemClassLoader() {
        ClassLoader cl = IceProbeMain.class.getClassLoader();
        Set<String> bootSet = collectBootClassPathSet();
        Set<String> jarPaths = collectFrameworkJarPaths();
        if (!jarPaths.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            int added = 0;
            for (String p : jarPaths) {
                File f = new File(p);
                String low = f.getName().toLowerCase(Locale.US);
                if (isSkippedCoreJar(low)) continue;
                // Strictly gate non-BOOTCLASSPATH JARs so Dalvik never runs dexopt into /data/dalvik-cache/
                if (!isPreOptimizedJarReadOnly(f, bootSet)) continue;
                if (sb.length() > 0) sb.append(':');
                sb.append(p);
                added++;
            }
            if (sb.length() > 0) {
                try {
                    cl = new PathClassLoader(sb.toString(), cl);
                    System.out.println("[IceProbeMain] PathClassLoader configured with " + added + " pre-optimized framework jar(s).");
                } catch (Throwable t) {
                    System.err.println("[IceProbeMain] PathClassLoader warning: " + t);
                }
            }
        }
        sOemLoader = cl;
    }

    private static Set<String> collectBootClassPathSet() {
        Set<String> set = new HashSet<String>();
        String bcp = System.getenv("BOOTCLASSPATH");
        if (bcp != null && bcp.length() > 0) {
            for (String part : bcp.split(":")) {
                if (part != null && part.endsWith(".jar")) {
                    File f = new File(part);
                    set.add(f.getAbsolutePath());
                }
            }
        }
        return set;
    }

    static String dalvikCachePathForJar(String absJarPath) {
        if (absJarPath == null || absJarPath.isEmpty()) return "";
        String norm = absJarPath.replace('\\', '/');
        if (norm.startsWith("/")) norm = norm.substring(1);
        return "/data/dalvik-cache/" + norm.replace('/', '@') + "@classes.dex";
    }

    static boolean isPreOptimizedJarReadOnly(File jarFile, Set<String> bootClassPathSet) {
        if (jarFile == null) return false;
        String abs = jarFile.getAbsolutePath();
        if (bootClassPathSet != null && bootClassPathSet.contains(abs)) {
            return true;
        }
        if (abs.toLowerCase(Locale.US).endsWith(".jar")) {
            File odex = new File(abs.substring(0, abs.length() - 4) + ".odex");
            if (odex.isFile()) return true;
        }
        File cacheEntry = new File(dalvikCachePathForJar(abs));
        return cacheEntry.isFile();
    }

    private static Set<String> collectFrameworkJarPaths() {
        Set<String> paths = new TreeSet<String>();
        String bcp = System.getenv("BOOTCLASSPATH");
        if (bcp != null && bcp.length() > 0) {
            String[] parts = bcp.split(":");
            for (String part : parts) {
                if (part != null && part.endsWith(".jar")) {
                    File f = new File(part);
                    if (f.isFile()) {
                        paths.add(f.getAbsolutePath());
                    }
                }
            }
        }
        File fwDir = new File("/system/framework");
        File[] files = fwDir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".jar")) {
                    paths.add(f.getAbsolutePath());
                }
            }
        }
        return paths;
    }

    private static boolean isSkippedCoreJar(String lowerFileName) {
        for (String skip : SKIP_FRAMEWORK_JARS) {
            if (skip.equals(lowerFileName)) return true;
        }
        return false;
    }

    private static Class<?> loadClassSafe(String name) {
        if (name == null || name.isEmpty()) return null;
        try {
            return Class.forName(name, false, sOemLoader);
        } catch (Throwable ignored) {
            try {
                return Class.forName(name, false, IceProbeMain.class.getClassLoader());
            } catch (Throwable ignored2) {
                return null;
            }
        }
    }

    private static PrintWriter openWriter(File f) throws Exception {
        return new PrintWriter(new OutputStreamWriter(new FileOutputStream(f), "UTF-8"), true);
    }

    // =========================================================================
    // Phase 1: Service Discovery (services.txt)
    // =========================================================================

    private static List<ServiceRecord> phase1DiscoverServices(File outFile, SummaryData summary) {
        List<ServiceRecord> matched = new ArrayList<ServiceRecord>();
        PrintWriter pw = null;
        try {
            pw = openWriter(outFile);
            pw.println("=== PHASE 1: OEM / ICE / VEHICLE BINDER SERVICE DISCOVERY ===");
            pw.println("TimestampMs: " + System.currentTimeMillis());
            pw.println();

            if (sListServices == null) {
                pw.println("ERROR: android.os.ServiceManager.listServices() unavailable.");
                return matched;
            }
            String[] all = (String[]) sListServices.invoke(null);
            if (all == null) {
                pw.println("ServiceManager.listServices() returned null.");
                return matched;
            }
            Arrays.sort(all);
            pw.println("Total registered Binder services: " + all.length);
            pw.println();

            List<String> otherServices = new ArrayList<String>();
            pw.println("--- MATCHED VEHICLE / ICE / N-MODE / OEM SERVICES ---");
            for (String svc : all) {
                if (svc == null) continue;
                String low = svc.toLowerCase(Locale.US);
                if (matchesAny(low, SERVICE_KEYWORDS)) {
                    IBinder b = getServiceBinder(svc);
                    boolean alive = false;
                    String desc = "";
                    if (b != null) {
                        try { alive = b.isBinderAlive(); } catch (Throwable ignored) {}
                        try {
                            String d = b.getInterfaceDescriptor();
                            if (d != null) desc = d;
                        } catch (Throwable t) {
                            desc = "(descriptor error: " + t.getClass().getSimpleName() + ")";
                        }
                    }
                    ServiceRecord rec = new ServiceRecord(svc, b, alive, desc);
                    matched.add(rec);
                    String line = String.format(Locale.US, "  %-42s alive=%-5s desc=%s", svc, String.valueOf(alive), desc);
                    pw.println(line);
                    summary.matchedServices.add(svc + " -> " + desc);
                } else {
                    otherServices.add(svc);
                }
            }

            pw.println();
            pw.println("Matched services count: " + matched.size());
            pw.println();
            pw.println("--- OTHER REGISTERED SERVICES (reference only, " + otherServices.size() + ") ---");
            for (String s : otherServices) {
                pw.println("  " + s);
            }
            System.out.println("[IceProbeMain] Phase 1 complete: " + matched.size() + "/" + all.length + " services matched.");
        } catch (Throwable t) {
            if (pw != null) t.printStackTrace(pw);
            System.err.println("[IceProbeMain] Phase 1 error: " + t);
        } finally {
            if (pw != null) pw.close();
        }
        return matched;
    }

    // =========================================================================
    // Phase 2: Framework Class & Manager Discovery (framework_classes.txt)
    // =========================================================================

    private static void phase2DiscoverFrameworkClasses(File outFile, SummaryData summary) {
        long phaseStart = nowMs();
        PrintWriter pw = null;
        try {
            pw = openWriter(outFile);
            pw.println("=== PHASE 2: FRAMEWORK CLASS, MANAGER, LISTENER & CONSTANT DISCOVERY ===");
            pw.println("BOOTCLASSPATH=" + String.valueOf(System.getenv("BOOTCLASSPATH")));
            pw.println();

            Set<String> jarPaths = collectFrameworkJarPaths();
            pw.println("Candidate JARs (" + jarPaths.size() + "):");
            for (String p : jarPaths) {
                pw.println("  " + p);
            }
            pw.println();

            Set<String> bootSet = collectBootClassPathSet();
            Map<String, String> classToJar = new TreeMap<String, String>();
            for (String jarPath : jarPaths) {
                if (isExpired(phaseStart, FRAMEWORK_SCAN_BUDGET_MS)) {
                    pw.println("[NOTE] Framework scan time budget reached; proceeding to reflection.");
                    break;
                }
                File f = new File(jarPath);
                String fn = f.getName();
                String lowFn = fn.toLowerCase(Locale.US);
                if (isSkippedCoreJar(lowFn)) continue;

                Set<String> discovered = scanJarClasses(f, bootSet, pw);
                for (String cn : discovered) {
                    if (isInterestingFrameworkClass(cn)) {
                        if (!classToJar.containsKey(cn)) {
                            classToJar.put(cn, fn);
                        }
                    }
                }
            }

            pw.println("=== MATCHED FRAMEWORK CLASSES (" + classToJar.size() + " total) ===");
            for (Map.Entry<String, String> e : classToJar.entrySet()) {
                pw.println("  [" + e.getValue() + "] " + e.getKey());
            }
            pw.println();

            pw.println("=== REFLECTED MANAGER / SERVICE / LISTENER / FLAG / STATUS SIGNATURES ===");
            int reflected = 0;
            for (Map.Entry<String, String> e : classToJar.entrySet()) {
                if (reflected >= MAX_REFLECTED_FRAMEWORK_CLASSES) {
                    pw.println("[NOTE] Reached reflection cap (" + MAX_REFLECTED_FRAMEWORK_CLASSES + "); remaining class names listed above.");
                    break;
                }
                if (isExpired(phaseStart, FRAMEWORK_SCAN_BUDGET_MS + 1000L)) {
                    pw.println("[NOTE] Reflection time budget reached.");
                    break;
                }
                String cn = e.getKey();
                if (!shouldReflectFrameworkClass(cn)) continue;

                Class<?> cls = loadClassSafe(cn);
                if (cls == null) continue;
                reflected++;

                if (isHighPriorityIceClass(cn)) {
                    summary.keyFrameworkClasses.add(cn + " (" + e.getValue() + ")");
                }

                dumpClassDetails(pw, cls, e.getValue());
            }
            System.out.println("[IceProbeMain] Phase 2 complete: matched " + classToJar.size()
                    + " classes, reflected " + reflected + ".");
        } catch (Throwable t) {
            if (pw != null) t.printStackTrace(pw);
            System.err.println("[IceProbeMain] Phase 2 error: " + t);
        } finally {
            if (pw != null) pw.close();
        }
    }

    private static Set<String> scanJarClasses(File jarFile, Set<String> bootSet, PrintWriter pw) {
        Set<String> names = new LinkedHashSet<String>();
        // 1. Scan ZipFile entries (.class) cleanly without creating any files on disk
        ZipFile zf = null;
        try {
            zf = new ZipFile(jarFile);
            Enumeration<? extends ZipEntry> entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry ze = entries.nextElement();
                String en = ze.getName();
                if (en != null && en.endsWith(".class")) {
                    String cn = en.substring(0, en.length() - 6).replace('/', '.');
                    names.add(cn);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (zf != null) {
                try { zf.close(); } catch (Throwable ignored) {}
            }
        }

        // 2. On Android KitKat /system/framework, JARs are usually odexed (sibling .odex).
        //    Only invoke new DexFile(path) if pre-optimized (sibling .odex, in BOOTCLASSPATH,
        //    or already in /data/dalvik-cache) so Dalvik NEVER triggers dexopt into /data/dalvik-cache.
        if (names.isEmpty()) {
            if (!isPreOptimizedJarReadOnly(jarFile, bootSet)) {
                pw.println("  [Skip un-odexed non-BOOTCLASSPATH jar (zero-footprint policy): " + jarFile.getName() + "]");
                return names;
            }
            DexFile df = null;
            try {
                df = new DexFile(jarFile.getAbsolutePath());
                Enumeration<String> en = df.entries();
                while (en != null && en.hasMoreElements()) {
                    String cn = en.nextElement();
                    if (cn != null) names.add(cn);
                }
            } catch (Throwable t) {
                pw.println("  [Scan note " + jarFile.getName() + ": " + t.getClass().getSimpleName() + ": " + t.getMessage() + "]");
            } finally {
                if (df != null) {
                    try { df.close(); } catch (Throwable ignored) {}
                }
            }
        }
        return names;
    }

    static boolean isInterestingFrameworkClass(String className) {
        if (className == null || className.isEmpty()) return false;
        String low = className.toLowerCase(Locale.US);
        if (low.startsWith("android.support.") || low.startsWith("com.google.")
                || low.startsWith("org.apache.") || low.startsWith("java.")
                || low.startsWith("javax.") || low.startsWith("com.android.org.")
                || low.startsWith("dalvik.") || low.startsWith("libcore.")
                || low.startsWith("sun.")) {
            return false;
        }
        // Skip anonymous/synthetic inner classes ($1, $2, $Stub$Proxy)
        int dollar = className.lastIndexOf('$');
        if (dollar >= 0 && dollar + 1 < className.length()) {
            char c = className.charAt(dollar + 1);
            if (c >= '0' && c <= '9') return false;
        }
        if (low.endsWith("$stub$proxy")) return false;

        if (matchesAny(low, FRAMEWORK_CLASS_KEYWORDS)) return true;
        if (matchesAny(low, CAN_SPECIFIC_KEYWORDS)) return true;
        return false;
    }

    private static boolean shouldReflectFrameworkClass(String cn) {
        String low = cn.toLowerCase(Locale.US);
        // Prioritize OEM packages (hkmc/mobis/hyundai/kia/genesis/car/vehicle/auto)
        boolean isOemPkg = low.contains("hkmc") || low.contains("mobis") || low.contains("hyundai")
                || low.contains("kia") || low.contains("genesis") || low.contains(".car.")
                || low.contains(".vehicle.") || low.contains(".auto.") || low.contains(".micom.")
                || low.contains("nmode") || low.contains("highperf");
        if (!isOemPkg) return false;
        return low.contains("nmode") || low.contains("highperf") || low.contains("perf")
                || low.contains("sport") || low.contains("engine") || low.contains("fuel")
                || low.contains("drivemode") || low.contains("drive_mode") || low.contains("gear")
                || low.contains("turbo") || low.contains("boost") || low.contains("torque")
                || low.contains("oil") || low.contains("coolant") || low.contains("gforce")
                || low.contains("hscan") || low.contains("cluster") || low.contains("vehicle")
                || low.contains("manager") || low.contains("service") || low.contains("listener")
                || low.contains("callback") || low.contains("flag") || low.contains("constant")
                || low.contains("status") || low.contains("dipo");
    }

    private static boolean isHighPriorityIceClass(String cn) {
        String low = cn.toLowerCase(Locale.US);
        return !cn.contains("$") && (low.contains("nmode") || low.contains("highperf")
                || low.contains("performance") || low.contains("drivemode")
                || low.contains("engine") || low.contains("turbo") || low.contains("boost")
                || low.contains("torque") || low.contains("oil") || low.contains("coolant")
                || low.contains("gforce") || low.contains("hscan") || low.contains("fuel")
                || low.contains("sport") || low.contains("gauge") || low.contains("dipo"));
    }

    private static void dumpClassDetails(PrintWriter pw, Class<?> cls, String sourceJar) {
        try {
            pw.println("-----------------------------------------------------------------");
            pw.println("CLASS: " + cls.getName() + " [" + sourceJar + "]");
            StringBuilder meta = new StringBuilder("  modifiers=");
            meta.append(Modifier.toString(cls.getModifiers()));
            if (cls.getSuperclass() != null && cls.getSuperclass() != Object.class) {
                meta.append(" extends ").append(cls.getSuperclass().getName());
            }
            Class<?>[] ifaces = cls.getInterfaces();
            if (ifaces.length > 0) {
                meta.append(" implements ");
                for (int i = 0; i < ifaces.length; i++) {
                    if (i > 0) meta.append(", ");
                    meta.append(ifaces[i].getName());
                }
            }
            pw.println(meta.toString());

            // Declared static final primitive/String constants on safe constant/flag/stub/manager classes
            String simple = cls.getSimpleName().toLowerCase(Locale.US);
            boolean safeConstClass = simple.contains("flag") || simple.contains("const")
                    || simple.contains("key") || simple.contains("type") || simple.contains("mode")
                    || simple.contains("unit") || simple.contains("stub") || simple.contains("status")
                    || simple.contains("info") || simple.contains("protocol") || simple.contains("manager")
                    || cls.isInterface() || cls.isEnum();
            if (safeConstClass) {
                Field[] fields = cls.getDeclaredFields();
                Arrays.sort(fields, new Comparator<Field>() {
                    @Override
                    public int compare(Field a, Field b) {
                        return a.getName().compareTo(b.getName());
                    }
                });
                int constCount = 0;
                for (Field f : fields) {
                    int mod = f.getModifiers();
                    if (!Modifier.isStatic(mod) || !Modifier.isFinal(mod)) continue;
                    Class<?> ft = f.getType();
                    if (!(ft.isPrimitive() || ft == String.class)) continue;
                    if (constCount >= 120) {
                        pw.println("    ... (more constants truncated)");
                        break;
                    }
                    try {
                        f.setAccessible(true);
                        Object v = f.get(null);
                        if (ft == int.class && v instanceof Integer) {
                            int iv = ((Integer) v).intValue();
                            pw.println(String.format(Locale.US, "    const int %s = %d (0x%X)", f.getName(), iv, iv));
                        } else {
                            pw.println("    const " + ft.getSimpleName() + " " + f.getName() + " = " + v);
                        }
                        constCount++;
                    } catch (Throwable ignored) {
                    }
                }
            }

            // Declared methods
            Method[] methods = cls.getDeclaredMethods();
            Arrays.sort(methods, new Comparator<Method>() {
                @Override
                public int compare(Method a, Method b) {
                    return a.getName().compareTo(b.getName());
                }
            });
            int shown = 0;
            for (Method m : methods) {
                if (m.isSynthetic() || m.isBridge()) continue;
                if (shown >= 120) {
                    pw.println("    ... (" + (methods.length - shown) + " more methods)");
                    break;
                }
                pw.println("    " + formatMethodSig(m));
                shown++;
            }

            // Mention inner classes (Flags, Keys, Types, Listeners)
            Class<?>[] declared = cls.getDeclaredClasses();
            if (declared.length > 0) {
                StringBuilder inner = new StringBuilder("  innerClasses: ");
                for (int i = 0; i < declared.length; i++) {
                    if (i > 0) inner.append(", ");
                    inner.append(declared[i].getSimpleName());
                }
                pw.println(inner.toString());
            }
        } catch (Throwable t) {
            pw.println("  [reflect error: " + t + "]");
        }
    }

    // =========================================================================
    // Phase 3: Safe Read-Only Method Probing (getters.txt)
    // =========================================================================

    private static void phase3ProbeReadOnlyGetters(File outFile, List<ServiceRecord> matchedServices, SummaryData summary) {
        long phaseStart = nowMs();
        PrintWriter pw = null;
        try {
            pw = openWriter(outFile);
            pw.println("=== PHASE 3: STRICT READ-ONLY OEM SERVICE GETTER PROBE ===");
            pw.println("Policy: ONLY non-void methods starting with [get|is|has|read|query|fetch|current]");
            pw.println("        and containing ZERO mutator/command/control/set/req/reset/start/stop tokens.");
            pw.println();

            for (ServiceRecord rec : matchedServices) {
                if (isExpired(phaseStart, GETTER_PROBE_BUDGET_MS)) {
                    pw.println("[NOTE] Getter probe budget reached; moving to live callback capture.");
                    break;
                }
                if (!shouldProbeServiceGetters(rec.name)) continue;

                pw.println("=================================================================");
                pw.println("SERVICE: " + rec.name + " | DESC: " + rec.descriptor + " | ALIVE: " + rec.alive);
                if (rec.binder == null || !rec.alive || rec.descriptor.isEmpty() || rec.descriptor.startsWith("(")) {
                    pw.println("  (skipping: binder unavailable or missing interface descriptor)");
                    pw.println();
                    continue;
                }

                Class<?> ifaceCls = loadClassSafe(rec.descriptor);
                if (ifaceCls == null) {
                    pw.println("  Interface class not found in ClassLoader: " + rec.descriptor);
                    pw.println();
                    continue;
                }

                if ("tm_hscan_service".equals(rec.name)) {
                    pw.println("  (full ITM_HSCANService getters + raw CAN-FD samples are probed in hscan.txt)");
                    pw.println();
                    continue;
                }

                dumpStubTransactions(pw, rec.descriptor + "$Stub");

                Method[] allMethods = ifaceCls.getDeclaredMethods();
                Arrays.sort(allMethods, new Comparator<Method>() {
                    @Override
                    public int compare(Method a, Method b) {
                        return a.getName().compareTo(b.getName());
                    }
                });
                pw.println("  --- Interface Method Count: " + allMethods.length + " ---");
                boolean isUsm = rec.descriptor.endsWith(".IUSMService");
                if (!isUsm) {
                    for (Method m : allMethods) {
                        pw.println("    sig: " + formatMethodSig(m));
                    }
                } else {
                    pw.println("    (IUSMService has " + allMethods.length + " methods; showing & probing ICE/N/engine/cluster/unit matches)");
                }

                Object proxy = asInterfaceProxy(ifaceCls, rec.binder);
                if (proxy == null) {
                    pw.println("  $Stub.asInterface returned null.");
                    pw.println();
                    continue;
                }

                pw.println("  --- Safe Read-Only 0-Arg Getter Results ---");
                for (Method m : allMethods) {
                    if (isExpired(phaseStart, GETTER_PROBE_BUDGET_MS + 500L)) {
                        pw.println("    [budget reached]");
                        break;
                    }
                    if (m.getParameterTypes().length != 0) continue;
                    if (!isSafeReadOnlyMethod(m)) continue;

                    String mn = m.getName();
                    if (isUsm && !matchesAny(mn.toLowerCase(Locale.US), USM_ICE_KEYWORDS)) {
                        continue;
                    }
                    if ("getOneTimeServiceData".equals(mn)) {
                        pw.println("    " + mn + "() -> [deferred to hscan.txt multi-sample capture]");
                        continue;
                    }

                    summary.totalGettersInvoked++;
                    try {
                        Object val = m.invoke(proxy);
                        summary.totalGettersSucceeded++;
                        String formatted = formatValue(val);
                        pw.println("    " + mn + "() : " + m.getReturnType().getSimpleName() + " = " + formatted);
                        recordInterestingGetter(rec.name, mn, formatted, summary);
                    } catch (Throwable t) {
                        Throwable cause = t.getCause() != null ? t.getCause() : t;
                        pw.println("    " + mn + "() -> THREW " + cause.getClass().getSimpleName() + ": " + cause.getMessage());
                    }
                }

                // Audited read-only int-indexed flag/option getters
                if (rec.descriptor.endsWith(".IHEVService")) {
                    probeHevFlagsReadOnly(pw, ifaceCls, proxy, phaseStart, summary);
                } else if (rec.descriptor.endsWith(".IVehicleOptionService")) {
                    probeVehicleOptionsReadOnly(pw, ifaceCls, proxy, phaseStart, summary);
                }
                pw.println();
            }

            System.out.println("[IceProbeMain] Phase 3 complete: invoked " + summary.totalGettersInvoked
                    + " strict read-only getters (" + summary.totalGettersSucceeded + " succeeded).");
        } catch (Throwable t) {
            if (pw != null) t.printStackTrace(pw);
            System.err.println("[IceProbeMain] Phase 3 error: " + t);
        } finally {
            if (pw != null) pw.close();
        }
    }

    static boolean shouldProbeServiceGetters(String serviceName) {
        if (serviceName == null || serviceName.isEmpty()) return false;
        String low = serviceName.toLowerCase(Locale.US);
        // Always evaluate excludes FIRST so services like com.hkmc.engineeringmode
        // ("engineeringmode".contains("engine")) or com.hkmc.factory NEVER bypass excludes.
        for (String excl : PROBE_SERVICE_EXCLUDES) {
            if (low.contains(excl)) return false;
        }
        if (low.contains("nmode") || low.contains("highperf") || low.contains("perf")
                || low.contains("engine") || low.contains("fuel") || low.contains("turbo")
                || low.contains("boost") || low.contains("torque") || low.contains("gauge")
                || low.contains("drive") || low.contains("gear") || low.contains("dipo")) {
            return true;
        }
        return low.contains("hkmc") || low.contains("mobis") || low.contains("hscan")
                || low.contains("micom") || low.contains("car") || low.contains("vehicle")
                || low.contains("can");
    }

    private static void probeHevFlagsReadOnly(PrintWriter pw, Class<?> ifaceCls, Object proxy, long phaseStart, SummaryData summary) {
        Map<Integer, String> flagNames = new LinkedHashMap<Integer, String>();
        for (String cName : new String[] { "com.hkmc.hev.HEVManager$HEVFlag", "com.hkmc.hev.HEVConstants" }) {
            Class<?> c = loadClassSafe(cName);
            if (c == null) continue;
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) || f.getType() != int.class) continue;
                try {
                    f.setAccessible(true);
                    int v = f.getInt(null);
                    if (!flagNames.containsKey(Integer.valueOf(v))) {
                        flagNames.put(Integer.valueOf(v), f.getName());
                    }
                } catch (Throwable ignored) {}
            }
        }
        try {
            Method m = ifaceCls.getMethod("getHEVStatus", int.class);
            if (!isSafeReadOnlyMethod(m)) return;
            pw.println("  --- Read-Only getHEVStatus(0x00..0x9F) ---");
            for (int flag = 0; flag <= 0x9F; flag++) {
                if (isExpired(phaseStart, GETTER_PROBE_BUDGET_MS + 1000L)) {
                    pw.println("    [budget reached during HEV flag scan]");
                    break;
                }
                summary.totalGettersInvoked++;
                try {
                    Object res = m.invoke(proxy, Integer.valueOf(flag));
                    summary.totalGettersSucceeded++;
                    String label = flagNames.get(Integer.valueOf(flag));
                    String suffix = label != null ? " [" + label + "]" : "";
                    pw.println(String.format(Locale.US, "    getHEVStatus(0x%02X)%s = %s", flag, suffix, formatValue(res)));
                } catch (Throwable t) {
                    Throwable cause = t.getCause() != null ? t.getCause() : t;
                    pw.println(String.format(Locale.US, "    getHEVStatus(0x%02X) -> THREW %s (stopping scan)", flag, cause));
                    break;
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void probeVehicleOptionsReadOnly(PrintWriter pw, Class<?> ifaceCls, Object proxy, long phaseStart, SummaryData summary) {
        try {
            Method m = ifaceCls.getMethod("getVehicleOption", int.class);
            if (!isSafeReadOnlyMethod(m)) return;
            pw.println("  --- Read-Only getVehicleOption(0..64) ---");
            StringBuilder nonZero = new StringBuilder();
            for (int i = 0; i <= 64; i++) {
                if (isExpired(phaseStart, GETTER_PROBE_BUDGET_MS + 1000L)) {
                    pw.println("    [budget reached during vehicle option scan]");
                    break;
                }
                summary.totalGettersInvoked++;
                try {
                    Object res = m.invoke(proxy, Integer.valueOf(i));
                    summary.totalGettersSucceeded++;
                    String valStr = formatValue(res);
                    pw.println("    getVehicleOption(" + i + ") = " + valStr);
                    if (!"0".equals(valStr) && !"-1".equals(valStr) && !"null".equals(valStr)) {
                        if (nonZero.length() > 0) nonZero.append(", ");
                        nonZero.append(i).append("=").append(valStr);
                    }
                } catch (Throwable t) {
                    Throwable cause = t.getCause() != null ? t.getCause() : t;
                    pw.println("    getVehicleOption(" + i + ") -> THREW " + cause + " (stopping scan)");
                    break;
                }
            }
            if (nonZero.length() > 0) {
                summary.liveReadings.put("vehicle.options.nonzero", nonZero.toString());
            }
        } catch (Throwable ignored) {}
    }

    private static void recordInterestingGetter(String svcName, String methodName, String formatted, SummaryData summary) {
        if (formatted == null || formatted.isEmpty() || "null".equals(formatted)) return;
        String low = methodName.toLowerCase(Locale.US);
        if (low.contains("rpm") || low.contains("oil") || low.contains("coolant")
                || low.contains("boost") || low.contains("turbo") || low.contains("torque")
                || low.contains("fuel") || low.contains("gear") || low.contains("drive")
                || low.contains("terrain") || low.contains("engine") || low.contains("speed")
                || low.contains("odometer") || low.contains("distance") || low.contains("accel")
                || low.contains("cylprsr") || low.contains("sas") || low.contains("batsoc")
                || low.contains("trim") || low.contains("candb") || low.contains("performace")
                || low.contains("performance") || low.contains("modelname") || low.contains("temp")
                || low.contains("gforce") || low.contains("tire")) {
            summary.liveReadings.put(svcName + "." + methodName, formatted);
        }
    }

    // =========================================================================
    // Phase 4: Brief Live Read-Only Callback Capture (callbacks.txt)
    // =========================================================================

    private static void phase4CaptureLiveCallbacks(File outFile, List<ServiceRecord> matchedServices, SummaryData summary) {
        long captureWindowMs = Math.min(CALLBACK_CAPTURE_MS, Math.max(2000L, remainingTotalMs() - 2500L));
        final List<CallbackEvent> events = Collections.synchronizedList(new ArrayList<CallbackEvent>());
        final AtomicBoolean capturing = new AtomicBoolean(true);
        final AtomicInteger totalEventCounter = new AtomicInteger(0);
        final List<RegisteredListener> registered = new ArrayList<RegisteredListener>();
        final List<String> setupLog = new ArrayList<String>();
        final long captureStartMs = nowMs();

        List<ListenerPair> candidates = discoverListenerPairs(matchedServices, setupLog);

        try {
            // 1. Register every safe discovered listener pair (strictly requiring a verified matching unregister method)
            for (final ListenerPair pair : candidates) {
                final Map<Integer, String> txToMethodName = resolveStubTxMap(pair.listenerDescriptor + "$Stub");
                final Map<String, Method> methodByName = resolveInterfaceMethodMap(pair.listenerInterface);
                final Binder tokenBinder = (pair.regStyle == 2 || pair.unregStyle == 2) ? new Binder() : null;
                final String tag = "com.gen5w.diag.iceprobe";

                final AtomicInteger perListenerCount = new AtomicInteger(0);
                Binder listenerBinder = new Binder() {
                    {
                        attachInterface(null, pair.listenerDescriptor);
                    }

                    @Override
                    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                        if (code == INTERFACE_TRANSACTION) {
                            if (reply != null) reply.writeString(pair.listenerDescriptor);
                            return true;
                        }
                        if (capturing.get()) {
                            int lCount = perListenerCount.incrementAndGet();
                            int gCount = totalEventCounter.incrementAndGet();
                            if (lCount <= MAX_EVENTS_PER_LISTENER && gCount <= MAX_TOTAL_CALLBACK_EVENTS) {
                                long dt = nowMs() - captureStartMs;
                                String mName = txToMethodName.get(Integer.valueOf(code));
                                if (mName == null) mName = "tx_" + code;
                                Method targetMethod = methodByName.get(mName);
                                DecodedParcel decoded = decodeCallbackParcel(data, pair.listenerDescriptor, targetMethod);
                                events.add(new CallbackEvent(dt, pair.serviceName, pair.listenerDescriptor,
                                        code, mName, decoded.text, decoded.primaryBytes));
                            }
                        }
                        if ((flags & IBinder.FLAG_ONEWAY) == 0 && reply != null) {
                            reply.writeNoException();
                        }
                        return true;
                    }
                };

                RegisteredListener rl = new RegisteredListener(pair, listenerBinder, tokenBinder, tag);
                registered.add(rl);
                summary.listenerAttempts++;
                try {
                    boolean ok = transactRegisterOrUnregister(pair.serviceBinder, pair.serviceDescriptor,
                            pair.regTxCode, pair.regStyle, listenerBinder, tokenBinder, tag);
                    if (!ok) {
                        summary.callbackPhaseFailed = true;
                        summary.cleanupUnconfirmed = true;
                        capturing.set(false);
                        setupLog.add("  REGISTER_UNCONFIRMED " + pair.serviceName + "." + pair.regMethodName);
                        break;
                    }
                    rl.registrationAcknowledged = true;
                    summary.totalListenersRegistered++;
                    setupLog.add("  REGISTERED   " + pair.serviceName + "." + pair.regMethodName
                            + "(" + pair.listenerDescriptor + ") tx=" + pair.regTxCode + " style=" + pair.regStyle
                            + " ok=" + ok + " [unreg=" + pair.unregMethodName + " tx=" + pair.unregTxCode + "]");
                } catch (Throwable t) {
                    summary.callbackPhaseFailed = true;
                    summary.cleanupUnconfirmed = true;
                    capturing.set(false);
                    setupLog.add("  REGISTER_ERR " + pair.serviceName + "." + pair.regMethodName
                            + " -> " + t.getClass().getSimpleName() + ": " + t.getMessage());
                    break;
                }
            }

            if (!summary.callbackPhaseFailed && summary.totalListenersRegistered > 0 && captureWindowMs > 0L) {
                setupLog.add("  --- Listening passively for " + captureWindowMs + "ms (" + summary.totalListenersRegistered + " acknowledged listeners) ---");
                System.out.println("[IceProbeMain] Phase 4: capturing live callbacks for " + captureWindowMs
                        + "ms across " + summary.totalListenersRegistered + " acknowledged listeners...");
                long sleepEnd = nowMs() + captureWindowMs;
                while (nowMs() < sleepEnd) {
                    long rem = sleepEnd - nowMs();
                    if (rem <= 0L) break;
                    try {
                        Thread.sleep(Math.min(250L, rem));
                    } catch (InterruptedException ie) {
                        summary.callbackPhaseFailed = true;
                        break;
                    }
                }
            }
        } catch (Throwable t) {
            summary.callbackPhaseFailed = true;
            setupLog.add("  CAPTURE_ERR: " + t);
        } finally {
            // Stop recording before unregistering to avoid races
            capturing.set(false);
            // Attempt cleanup once for acknowledged registrations.
            for (RegisteredListener rl : registered) {
                if (!rl.registrationAcknowledged) {
                    summary.cleanupUnconfirmed = true;
                    rl.unregisterNote = "NOT_ATTEMPTED (registration unconfirmed)";
                    summary.listenerCleanupAudit.add(rl.pair.serviceName + "." + rl.pair.unregMethodName
                            + "(" + rl.pair.listenerDescriptor + ") -> " + rl.unregisterNote);
                    continue;
                }
                try {
                    boolean ok = transactRegisterOrUnregister(rl.pair.serviceBinder, rl.pair.serviceDescriptor,
                            rl.pair.unregTxCode, rl.pair.unregStyle, rl.listenerBinder, rl.tokenBinder, rl.tag);
                    rl.unregisteredOk = ok;
                    rl.unregisterNote = ok ? "API_ACKNOWLEDGED (remote detach unverified)" : "UNCONFIRMED (transact=false)";
                    if (ok) {
                        summary.totalListenersUnregistered++;
                    } else {
                        summary.cleanupUnconfirmed = true;
                        summary.callbackPhaseFailed = true;
                    }
                } catch (Throwable t) {
                    summary.cleanupUnconfirmed = true;
                    summary.callbackPhaseFailed = true;
                    rl.unregisteredOk = false;
                    rl.unregisterNote = "ERR: " + t.getClass().getSimpleName() + ": " + t.getMessage();
                }
                summary.listenerCleanupAudit.add(rl.pair.serviceName + "." + rl.pair.unregMethodName
                        + "(" + rl.pair.listenerDescriptor + ") -> " + rl.unregisterNote);
            }
        }

        // Write callbacks.txt after cleanup attempts, including uncertain outcomes.
        PrintWriter pw = null;
        try {
            pw = openWriter(outFile);
            pw.println("=== PHASE 4: BRIEF LIVE READ-ONLY CALLBACK CAPTURE ===");
            pw.println("CaptureWindowMs: " + captureWindowMs);
            pw.println("RegistrationAttempts: " + summary.listenerAttempts);
            pw.println("RegistrationAcknowledgments: " + summary.totalListenersRegistered);
            pw.println("UnregisterAcknowledgments: " + summary.totalListenersUnregistered);
            pw.println("CleanupUnconfirmed: " + summary.cleanupUnconfirmed);
            pw.println("RemoteDetachVerified: false");
            pw.println("TotalEventsCaptured: " + events.size() + " (raw counter=" + totalEventCounter.get() + ")");
            pw.println();

            pw.println("--- LISTENER REGISTRATION LOG ---");
            for (String line : setupLog) {
                pw.println(line);
            }
            pw.println();

            pw.println("--- UNREGISTER ATTEMPT AUDIT (finally block) ---");
            for (String line : summary.listenerCleanupAudit) {
                pw.println("  " + line);
            }
            pw.println();

            // Group events by service + listener + method for frequency & byte-diff analysis
            Map<String, List<CallbackEvent>> grouped = new LinkedHashMap<String, List<CallbackEvent>>();
            synchronized (events) {
                summary.totalCallbackEvents = events.size();
                for (CallbackEvent ev : events) {
                    String key = ev.serviceName + " :: " + shortName(ev.listenerDescriptor) + "." + ev.methodName
                            + " (tx=" + ev.txCode + ")";
                    List<CallbackEvent> list = grouped.get(key);
                    if (list == null) {
                        list = new ArrayList<CallbackEvent>();
                        grouped.put(key, list);
                    }
                    list.add(ev);
                }
            }

            pw.println("=== CALLBACK STREAM ANALYSIS (" + grouped.size() + " distinct callbacks fired) ===");
            for (Map.Entry<String, List<CallbackEvent>> e : grouped.entrySet()) {
                String key = e.getKey();
                List<CallbackEvent> list = e.getValue();
                long firstT = list.get(0).elapsedMs;
                long lastT = list.get(list.size() - 1).elapsedMs;
                String avgInterval = list.size() > 1
                        ? String.format(Locale.US, "~%.0fms", (double) (lastT - firstT) / (list.size() - 1))
                        : "single-shot";
                String header = key + " | count=" + list.size() + " | interval=" + avgInterval
                        + " | window=+" + firstT + "ms..+" + lastT + "ms";
                pw.println("-----------------------------------------------------------------");
                pw.println(header);

                CallbackEvent latest = list.get(list.size() - 1);
                pw.println("  Latest decoded: " + latest.decodedArgs);

                // Byte-level diff & ICE candidate decoding if payload is byte[]
                byte[] firstBytes = null;
                byte[] lastBytes = null;
                List<byte[]> allBytePayloads = new ArrayList<byte[]>();
                for (CallbackEvent ev : list) {
                    if (ev.primaryBytes != null && ev.primaryBytes.length > 0) {
                        if (firstBytes == null) firstBytes = ev.primaryBytes;
                        lastBytes = ev.primaryBytes;
                        allBytePayloads.add(ev.primaryBytes);
                    }
                }
                if (lastBytes != null) {
                    String diffDesc = describeChangingByteOffsets(allBytePayloads);
                    pw.println("  Byte diff across " + allBytePayloads.size() + " packets: " + diffDesc);
                    String candidatesText = formatByteArrayCandidates(latest.methodName, lastBytes);
                    pw.println(candidatesText);
                    summary.callbackSummaries.add(header + " | latestHex=" + toHex(lastBytes, 0, Math.min(lastBytes.length, 32))
                            + " | " + diffDesc);
                    summary.liveReadings.put("cb." + shortName(latest.listenerDescriptor) + "." + latest.methodName,
                            "count=" + list.size() + " (" + avgInterval + ") hex=" + toHex(lastBytes, 0, Math.min(lastBytes.length, 32)));
                } else {
                    summary.callbackSummaries.add(header + " | latest=" + truncate(latest.decodedArgs, 120));
                    summary.liveReadings.put("cb." + shortName(latest.listenerDescriptor) + "." + latest.methodName,
                            "count=" + list.size() + " (" + avgInterval + ") " + truncate(latest.decodedArgs, 120));
                }
            }
            pw.println();

            pw.println("=== CHRONOLOGICAL EVENT LOG (" + events.size() + " events) ===");
            synchronized (events) {
                for (CallbackEvent ev : events) {
                    pw.println(String.format(Locale.US, "[+%5dms] %s :: %s.%s (tx=%d) -> %s",
                            ev.elapsedMs, ev.serviceName, shortName(ev.listenerDescriptor),
                            ev.methodName, ev.txCode, ev.decodedArgs));
                }
            }

            System.out.println("[IceProbeMain] Phase 4 complete: captured " + events.size() + " callback events; "
                    + summary.totalListenersUnregistered + "/" + summary.listenerAttempts + " unregister acknowledgments.");
        } catch (Throwable t) {
            summary.callbackPhaseFailed = true;
            if (pw != null) t.printStackTrace(pw);
            System.err.println("[IceProbeMain] Phase 4 error: " + t);
        } finally {
            if (pw != null) pw.close();
        }
    }

    private static List<ListenerPair> discoverListenerPairs(List<ServiceRecord> matchedServices, List<String> setupLog) {
        List<ListenerPair> pairs = new ArrayList<ListenerPair>();
        Set<String> seenKeys = new HashSet<String>();

        for (ServiceRecord rec : matchedServices) {
            if (rec.binder == null || !rec.alive || rec.descriptor.isEmpty() || rec.descriptor.startsWith("(")) {
                continue;
            }
            if (!shouldProbeServiceGetters(rec.name)) continue;

            Class<?> svcIface = loadClassSafe(rec.descriptor);
            if (svcIface == null) continue;

            Method[] methods = svcIface.getDeclaredMethods();
            Arrays.sort(methods, new Comparator<Method>() {
                @Override
                public int compare(Method a, Method b) {
                    return a.getName().compareTo(b.getName());
                }
            });

            for (Method regM : methods) {
                if (!isSafeListenerRegisterMethod(regM)) continue;
                Class<?>[] regPts = regM.getParameterTypes();
                int regStyle = classifyListenerMethodStyle(regPts);
                if (regStyle == 0) continue;

                Class<?> listenerIface = regPts[0];
                Method unregM = findMatchingUnregisterMethod(methods, regM.getName(), listenerIface);
                if (unregM == null) {
                    setupLog.add("  SKIP_NO_UNREG " + rec.name + "." + regM.getName() + " (guaranteed-unregister policy)");
                    continue;
                }
                int unregStyle = classifyListenerMethodStyle(unregM.getParameterTypes());
                if (unregStyle == 0) continue;

                int regTx = resolveStubTx(rec.descriptor, regM.getName());
                int unregTx = resolveStubTx(rec.descriptor, unregM.getName());
                if (regTx <= 0 || unregTx <= 0) {
                    setupLog.add("  SKIP_NO_TX    " + rec.name + "." + regM.getName()
                            + " (regTx=" + regTx + ", unregTx=" + unregTx + ")");
                    continue;
                }

                String key = rec.name + "#" + regM.getName() + "#" + listenerIface.getName();
                if (seenKeys.add(key)) {
                    pairs.add(new ListenerPair(rec.name, rec.binder, rec.descriptor,
                            regM.getName(), regTx, regStyle,
                            unregM.getName(), unregTx, unregStyle,
                            listenerIface.getName(), listenerIface));
                }
            }
        }
        return pairs;
    }

    static boolean isSafeListenerRegisterMethod(Method m) {
        if (m == null) return false;
        String name = m.getName();
        if (!isSafeListenerRegisterMethodName(name)) return false;
        Class<?>[] pts = m.getParameterTypes();
        if (pts.length < 1 || pts.length > 2) return false;
        if (!pts[0].isInterface()) return false;
        // Also check forbidden parts against listener interface simple name (e.g. IClusterBrightnessSensorListener)
        String ifaceLow = pts[0].getSimpleName().toLowerCase(Locale.US);
        for (String bad : LISTENER_FORBIDDEN_NAME_PARTS) {
            if (ifaceLow.contains(bad)) return false;
        }
        // Require AIDL IInterface listener for Binder transact safety
        return IInterface.class.isAssignableFrom(pts[0]);
    }

    static boolean isSafeListenerRegisterMethodName(String name) {
        if (name == null || name.isEmpty()) return false;
        String low = name.toLowerCase(Locale.US);
        boolean matchesPrefix = name.startsWith("register") || name.startsWith("add") || "regStatusListener".equals(name);
        boolean matchesSuffix = low.endsWith("listener") || low.endsWith("callback");
        if (!matchesPrefix || !matchesSuffix) return false;
        for (String bad : LISTENER_FORBIDDEN_NAME_PARTS) {
            if (low.contains(bad)) return false;
        }
        return true;
    }

    static int classifyListenerMethodStyle(Class<?>[] pts) {
        if (pts == null || pts.length == 0 || pts.length > 2) return 0;
        if (!pts[0].isInterface()) return 0;
        if (pts.length == 1) return 1;
        if (pts[1] == IBinder.class) return 2;
        if (pts[1] == String.class) return 3;
        return 0;
    }

    static Method findMatchingUnregisterMethod(Method[] allMethods, String regName, Class<?> listenerType) {
        if (allMethods == null || regName == null || listenerType == null) return null;
        List<String> expectedNames = new ArrayList<String>();
        if (regName.startsWith("register")) {
            expectedNames.add("unregister" + regName.substring("register".length()));
            expectedNames.add("remove" + regName.substring("register".length()));
        } else if (regName.startsWith("add")) {
            expectedNames.add("remove" + regName.substring("add".length()));
            expectedNames.add("unregister" + regName.substring("add".length()));
        } else if ("regStatusListener".equals(regName)) {
            expectedNames.add("unRegListener");
            expectedNames.add("unRegStatusListener");
        }
        for (String target : expectedNames) {
            for (Method m : allMethods) {
                if (target.equals(m.getName())) {
                    Class<?>[] pts = m.getParameterTypes();
                    if (pts.length >= 1 && pts.length <= 2 && pts[0] == listenerType) {
                        return m;
                    }
                }
            }
        }
        // Secondary fallback: any unregister/remove method accepting the exact same listener interface
        for (Method m : allMethods) {
            String mn = m.getName();
            if (mn.startsWith("unregister") || mn.startsWith("remove") || mn.startsWith("unReg")) {
                Class<?>[] pts = m.getParameterTypes();
                if (pts.length >= 1 && pts.length <= 2 && pts[0] == listenerType) {
                    return m;
                }
            }
        }
        return null;
    }

    private static boolean transactRegisterOrUnregister(IBinder serviceBinder, String serviceDescriptor,
                                                        int txCode, int style,
                                                        IBinder listenerBinder, IBinder tokenBinder,
                                                        String tag) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(serviceDescriptor);
            data.writeStrongBinder(listenerBinder);
            if (style == 2) {
                data.writeStrongBinder(tokenBinder);
            } else if (style == 3) {
                data.writeString(tag);
            }
            boolean ok = serviceBinder.transact(txCode, data, reply, 0);
            reply.readException();
            return ok;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static final class DecodedParcel {
        final String text;
        final byte[] primaryBytes;

        DecodedParcel(String text, byte[] primaryBytes) {
            this.text = text;
            this.primaryBytes = primaryBytes;
        }
    }

    private static DecodedParcel decodeCallbackParcel(Parcel data, String listenerDescriptor, Method targetMethod) {
        StringBuilder sb = new StringBuilder();
        byte[] firstBytes = null;
        try {
            data.setDataPosition(0);
            data.enforceInterface(listenerDescriptor);
            int posAfterHeader = data.dataPosition();
            if (targetMethod != null) {
                Class<?>[] pts = targetMethod.getParameterTypes();
                sb.append("(");
                for (int i = 0; i < pts.length; i++) {
                    if (i > 0) sb.append(", ");
                    Class<?> pt = pts[i];
                    if (pt == byte[].class) {
                        byte[] arr = data.createByteArray();
                        if (firstBytes == null && arr != null) firstBytes = arr;
                        sb.append("byte[").append(arr == null ? "null" : arr.length).append("]=");
                        sb.append(arr == null ? "null" : toHex(arr, 0, Math.min(arr.length, 64)));
                        if (arr != null && arr.length > 0 && arr.length <= 32) {
                            sb.append(" u8=").append(toUnsignedDec(arr));
                        }
                    } else if (pt == int[].class) {
                        int[] arr = data.createIntArray();
                        sb.append("int[]=").append(Arrays.toString(arr));
                    } else if (pt == float[].class) {
                        float[] arr = data.createFloatArray();
                        sb.append("float[]=").append(Arrays.toString(arr));
                    } else if (pt == int.class) {
                        sb.append(data.readInt());
                    } else if (pt == byte.class) {
                        byte bv = data.readByte();
                        sb.append(String.format(Locale.US, "0x%02X(%d)", bv & 0xFF, bv & 0xFF));
                    } else if (pt == boolean.class) {
                        sb.append(data.readInt() != 0);
                    } else if (pt == long.class) {
                        sb.append(data.readLong());
                    } else if (pt == float.class) {
                        sb.append(data.readFloat());
                    } else if (pt == double.class) {
                        sb.append(data.readDouble());
                    } else if (pt == String.class) {
                        sb.append('"').append(String.valueOf(data.readString())).append('"');
                    } else if (Parcelable.class.isAssignableFrom(pt)) {
                        int present = data.readInt();
                        if (present != 0) {
                            Object obj = readParcelableViaCreator(pt, data);
                            sb.append(pt.getSimpleName()).append("=").append(formatValue(obj));
                        } else {
                            sb.append(pt.getSimpleName()).append("=null");
                        }
                    } else {
                        sb.append("<").append(pt.getSimpleName()).append(" avail=").append(data.dataAvail()).append(">");
                    }
                }
                sb.append(")");
            } else {
                // Unknown transaction code: dump raw remaining int32s & hex safely
                sb.append("avail=").append(data.dataAvail());
                List<Integer> ints = new ArrayList<Integer>();
                while (data.dataAvail() >= 4 && ints.size() < 16) {
                    ints.add(Integer.valueOf(data.readInt()));
                }
                sb.append(" ints=").append(ints);
                data.setDataPosition(posAfterHeader);
                try {
                    byte[] raw = data.marshall();
                    sb.append(" rawHex=").append(toHex(raw, 0, Math.min(raw.length, 96)));
                } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            sb.append(" [decode note: ").append(t.getClass().getSimpleName()).append(": ").append(t.getMessage()).append("]");
            try {
                data.setDataPosition(0);
                byte[] raw = data.marshall();
                sb.append(" rawHex=").append(toHex(raw, 0, Math.min(raw.length, 96)));
            } catch (Throwable ignored) {}
        }
        return new DecodedParcel(sb.toString(), firstBytes);
    }

    private static Object readParcelableViaCreator(Class<?> cls, Parcel data) {
        try {
            Field f = cls.getField("CREATOR");
            Object creator = f.get(null);
            if (creator instanceof Parcelable.Creator) {
                return ((Parcelable.Creator<?>) creator).createFromParcel(data);
            }
        } catch (Throwable ignored) {}
        return "<unreadable Parcelable>";
    }

    /**
     * Reusable read-only dynamic proxy factory for pure Java listener interfaces (non-AIDL managers).
     */
    static Object createReadOnlyJavaListenerProxy(Class<?> listenerIface, final List<String> sink) {
        return Proxy.newProxyInstance(
                listenerIface.getClassLoader(),
                new Class<?>[] { listenerIface },
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String mn = method.getName();
                        if ("toString".equals(mn)) return "IceProbeReadOnlyProxy(" + listenerIface.getName() + ")";
                        if ("hashCode".equals(mn)) return Integer.valueOf(System.identityHashCode(proxy));
                        if ("equals".equals(mn)) return Boolean.valueOf(proxy == (args != null && args.length > 0 ? args[0] : null));
                        StringBuilder sb = new StringBuilder();
                        sb.append(listenerIface.getSimpleName()).append('.').append(mn).append('(');
                        if (args != null) {
                            for (int i = 0; i < args.length; i++) {
                                if (i > 0) sb.append(", ");
                                sb.append(formatValue(args[i]));
                            }
                        }
                        sb.append(')');
                        if (sink != null) sink.add(sb.toString());
                        return defaultReturnValue(method.getReturnType());
                    }
                }
        );
    }

    private static Object defaultReturnValue(Class<?> rt) {
        if (rt == boolean.class) return Boolean.FALSE;
        if (rt == byte.class) return Byte.valueOf((byte) 0);
        if (rt == short.class) return Short.valueOf((short) 0);
        if (rt == int.class) return Integer.valueOf(0);
        if (rt == long.class) return Long.valueOf(0L);
        if (rt == float.class) return Float.valueOf(0f);
        if (rt == double.class) return Double.valueOf(0d);
        if (rt == char.class) return Character.valueOf('\0');
        return null;
    }

    // =========================================================================
    // Phase 5: HSCAN / CAN-FD Read-Only Probe (hscan.txt)
    // =========================================================================

    private static void phase5ProbeHscan(File outFile, SummaryData summary) {
        PrintWriter pw = null;
        try {
            pw = openWriter(outFile);
            pw.println("=== PHASE 5: HSCAN / CAN-FD READ-ONLY TELEMETRY & RAW FRAME PROBE ===");
            IBinder binder = getServiceBinder("tm_hscan_service");
            if (binder == null || !binder.isBinderAlive()) {
                pw.println("tm_hscan_service is NOT registered or not alive on this vehicle.");
                return;
            }
            String desc = "";
            try { desc = binder.getInterfaceDescriptor(); } catch (Throwable ignored) {}
            if (desc == null || desc.isEmpty()) {
                desc = "com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService";
            }
            pw.println("Service: tm_hscan_service | Descriptor: " + desc);
            Class<?> hscanCls = loadClassSafe(desc);
            if (hscanCls == null) {
                pw.println("Interface class not found in ClassLoader: " + desc);
                return;
            }

            Method[] methods = hscanCls.getDeclaredMethods();
            Arrays.sort(methods, new Comparator<Method>() {
                @Override
                public int compare(Method a, Method b) {
                    return a.getName().compareTo(b.getName());
                }
            });
            pw.println("Declared methods (" + methods.length + "):");
            for (Method m : methods) {
                pw.println("  " + formatMethodSig(m));
            }
            pw.println();

            Object proxy = asInterfaceProxy(hscanCls, binder);
            if (proxy == null) {
                pw.println("$Stub.asInterface returned null.");
                return;
            }

            pw.println("--- HSCAN Safe Read-Only 0-Arg Getters ---");
            for (Method m : methods) {
                if (m.getParameterTypes().length != 0) continue;
                String mn = m.getName();
                if ("getOneTimeServiceData".equals(mn)) continue;
                boolean allowed = isSafeReadOnlyMethod(m) || isInArray(mn, HSCAN_VERIFIED_NOARG_GETTERS);
                if (!allowed) continue;
                summary.totalGettersInvoked++;
                try {
                    Object val = m.invoke(proxy);
                    summary.totalGettersSucceeded++;
                    String formatted = formatValue(val);
                    pw.println("  " + mn + "() : " + m.getReturnType().getSimpleName() + " = " + formatted);
                    recordInterestingGetter("hscan", mn, formatted, summary);
                } catch (Throwable t) {
                    Throwable cause = t.getCause() != null ? t.getCause() : t;
                    pw.println("  " + mn + "() -> THREW " + cause.getClass().getSimpleName() + ": " + cause.getMessage());
                }
            }
            pw.println();

            pw.println("--- HSCAN Verified Read-Only (byte 0) Getters ---");
            for (String mn : HSCAN_VERIFIED_BYTE0_GETTERS) {
                try {
                    Method m = hscanCls.getMethod(mn, byte.class);
                    summary.totalGettersInvoked++;
                    Object val = m.invoke(proxy, Byte.valueOf((byte) 0));
                    summary.totalGettersSucceeded++;
                    String formatted = formatValue(val);
                    pw.println("  " + mn + "(0) : " + m.getReturnType().getSimpleName() + " = " + formatted);
                    recordInterestingGetter("hscan", mn, formatted, summary);
                } catch (NoSuchMethodException ignored) {
                } catch (Throwable t) {
                    Throwable cause = t.getCause() != null ? t.getCause() : t;
                    pw.println("  " + mn + "(0) -> THREW " + cause.getClass().getSimpleName() + ": " + cause.getMessage());
                }
            }
            pw.println();

            // Multi-sample read-only CAN snapshot via getOneTimeServiceData()
            Method getOneTime = null;
            try {
                getOneTime = hscanCls.getMethod("getOneTimeServiceData");
            } catch (Throwable ignored) {}

            if (getOneTime == null) {
                pw.println("getOneTimeServiceData() not present on this firmware.");
                return;
            }

            pw.println("--- HSCAN getOneTimeServiceData() Multi-Sample Capture (4 samples @ 500ms) ---");
            List<byte[]> samples = new ArrayList<byte[]>();
            long t0 = nowMs();
            int sampleCount = remainingTotalMs() > 1500L ? 4 : 2;
            for (int i = 0; i < sampleCount; i++) {
                if (i > 0) {
                    try { Thread.sleep(500L); } catch (InterruptedException ie) { break; }
                }
                long dt = nowMs() - t0;
                try {
                    Object raw = getOneTime.invoke(proxy);
                    byte[] buf = (raw instanceof byte[]) ? (byte[]) raw : null;
                    samples.add(buf);
                    pw.println("  Sample #" + (i + 1) + " at +" + dt + "ms: len=" + (buf == null ? -1 : buf.length)
                            + (buf != null ? (" (mod10=" + (buf.length % 10) + ", mod12=" + (buf.length % 12) + ")") : ""));
                } catch (Throwable t) {
                    Throwable cause = t.getCause() != null ? t.getCause() : t;
                    pw.println("  Sample #" + (i + 1) + " THREW " + cause);
                    break;
                }
            }
            pw.println();

            byte[] first = null;
            byte[] last = null;
            for (byte[] b : samples) {
                if (b != null && b.length > 0) {
                    if (first == null) first = b;
                    last = b;
                }
            }
            if (first == null) {
                pw.println("All getOneTimeServiceData() samples were null or empty.");
                return;
            }

            if (first.length >= 10) {
                Map<Integer, List<String>> historyById = new TreeMap<Integer, List<String>>();
                Map<Integer, byte[]> firstPayById = new LinkedHashMap<Integer, byte[]>();
                Map<Integer, Boolean> changedById = new LinkedHashMap<Integer, Boolean>();

                for (int sIdx = 0; sIdx < samples.size(); sIdx++) {
                    byte[] buf = samples.get(sIdx);
                    if (buf == null) continue;
                    for (int pos = 0; pos + 10 <= buf.length; pos += 10) {
                        int canId = ((buf[pos] & 0xFF) << 8) | (buf[pos + 1] & 0xFF);
                        byte[] pay = Arrays.copyOfRange(buf, pos + 2, pos + 10);
                        Integer key = Integer.valueOf(canId);
                        if (!historyById.containsKey(key)) {
                            historyById.put(key, new ArrayList<String>());
                            firstPayById.put(key, pay);
                            changedById.put(key, Boolean.FALSE);
                        } else if (!Arrays.equals(firstPayById.get(key), pay)) {
                            changedById.put(key, Boolean.TRUE);
                        }
                        historyById.get(key).add(String.format(Locale.US, "S%d: %s | u8=%s",
                                sIdx + 1, toHex(pay, 0, 8), toUnsignedDec(pay)));
                    }
                }

                summary.hscanUniqueIds = historyById.size();
                pw.println("Unique 10-byte CAN IDs observed: " + historyById.size());
                for (Map.Entry<Integer, List<String>> e : historyById.entrySet()) {
                    int canId = e.getKey().intValue();
                    boolean changed = Boolean.TRUE.equals(changedById.get(e.getKey()));
                    String idHex = String.format(Locale.US, "0x%04X", canId);
                    if (changed) {
                        summary.hscanChangingIds.add(idHex);
                    }
                    pw.println("CAN " + idHex + (changed ? " [LIVE/CHANGING]" : " [STATIC]"));
                    List<String> hist = e.getValue();
                    if (changed) {
                        for (String h : hist) pw.println("    " + h);
                    } else if (!hist.isEmpty()) {
                        pw.println("    " + hist.get(0));
                    }
                }
                pw.println();
            }

            pw.println("=== RAW BUFFER HEX DUMP (SAMPLE #1, " + first.length + " BYTES) ===");
            dumpHexBlock(pw, first);
            if (last != null && last != first) {
                pw.println();
                pw.println("=== RAW BUFFER HEX DUMP (LAST SAMPLE, " + last.length + " BYTES) ===");
                dumpHexBlock(pw, last);
            }
            System.out.println("[IceProbeMain] Phase 5 complete: " + summary.hscanUniqueIds
                    + " CAN IDs (" + summary.hscanChangingIds.size() + " changing).");
        } catch (Throwable t) {
            if (pw != null) t.printStackTrace(pw);
            System.err.println("[IceProbeMain] Phase 5 error: " + t);
        } finally {
            if (pw != null) pw.close();
        }
    }

    // =========================================================================
    // Phase 6: Human-Readable Executive Summary (SUMMARY.txt)
    // =========================================================================

    private static void phase6WriteSummary(File outFile, SummaryData summary) {
        PrintWriter pw = null;
        try {
            pw = openWriter(outFile);
            pw.println("=================================================================");
            pw.println("GEN5W ICE / TURBO / N-SERIES ENGINE DIAGNOSTIC SUMMARY");
            pw.println("=================================================================");
            pw.println("ElapsedMs:             " + (nowMs() - sStartMs));
            pw.println("Probe Scope:           existing discovery filters; service effects not verified");
            pw.println("Getters Invoked:       " + summary.totalGettersInvoked + " (" + summary.totalGettersSucceeded + " succeeded)");
            pw.println("Registration Attempts: " + summary.listenerAttempts);
            pw.println("Registration Acks:     " + summary.totalListenersRegistered);
            pw.println("Unregister Acks:       " + summary.totalListenersUnregistered);
            pw.println("Callback Phase Failed: " + summary.callbackPhaseFailed);
            pw.println("Cleanup Unconfirmed:   " + summary.cleanupUnconfirmed);
            pw.println("Remote Detach Verified: false");
            pw.println("Callback Events:       " + summary.totalCallbackEvents);
            pw.println("HSCAN CAN IDs:         " + summary.hscanUniqueIds + " (" + summary.hscanChangingIds.size() + " changing live)");
            pw.println();

            pw.println("--- 1. KEY LIVE READINGS FOUND ---");
            if (summary.liveReadings.isEmpty()) {
                pw.println("  (no live getter or callback values recorded)");
            } else {
                for (Map.Entry<String, String> e : summary.liveReadings.entrySet()) {
                    pw.println("  " + e.getKey() + " = " + e.getValue());
                }
            }
            pw.println();

            pw.println("--- 2. LIVE CALLBACK STREAMS (RPM / POWER / THERMAL / G-FORCE / MICOM) ---");
            if (summary.callbackSummaries.isEmpty()) {
                pw.println("  (no callbacks fired during capture window — engine may be off or N-mode inactive)");
            } else {
                for (String s : summary.callbackSummaries) {
                    pw.println("  " + s);
                }
            }
            pw.println();

            pw.println("--- 3. DISCOVERED OEM / ICE BINDER SERVICES (" + summary.matchedServices.size() + ") ---");
            for (String s : summary.matchedServices) {
                pw.println("  " + s);
            }
            pw.println();

            pw.println("--- 4. HIGH-PRIORITY ICE / N-MODE FRAMEWORK CLASSES (" + summary.keyFrameworkClasses.size() + ") ---");
            for (String c : summary.keyFrameworkClasses) {
                pw.println("  " + c);
            }
            pw.println();

            pw.println("--- 5. HSCAN LIVE / CHANGING CAN IDs ---");
            if (summary.hscanChangingIds.isEmpty()) {
                pw.println("  (none)");
            } else {
                pw.println("  " + joinStrings(summary.hscanChangingIds, ", "));
            }
            pw.println();

            pw.println("--- 6. LISTENER CLEANUP AUDIT ---");
            if (summary.listenerCleanupAudit.isEmpty()) {
                pw.println("  (no listeners were registered)");
            } else {
                for (String a : summary.listenerCleanupAudit) {
                    pw.println("  " + a);
                }
            }
            pw.println();
            pw.println("Detailed logs saved alongside SUMMARY.txt:");
            pw.println("  00_probe_run_log.txt  - Dalvik stdout/stderr & exit code");
            pw.println("  01_system_info.txt    - Device props, service list, framework & APK listings");
            pw.println("  services.txt          - Full Binder service & descriptor discovery");
            pw.println("  framework_classes.txt - Discovered OEM managers, listeners, methods & constants");
            pw.println("  getters.txt           - All safe read-only OEM getter results");
            pw.println("  callbacks.txt         - Live callback dump, frequency & byte-diff analysis");
            pw.println("  hscan.txt             - HSCAN telemetry getters & raw CAN frame samples");
        } catch (Throwable t) {
            if (pw != null) t.printStackTrace(pw);
        } finally {
            if (pw != null) pw.close();
        }
    }

    // =========================================================================
    // Strict Read-Only Safety Filter (Audited & Unit-Tested via --selftest)
    // =========================================================================

    static boolean isSafeReadOnlyMethod(Method m) {
        if (m == null) return false;
        if (m.isSynthetic() || m.isBridge()) return false;
        Class<?> decl = m.getDeclaringClass();
        if (decl == Object.class || decl == IInterface.class) return false;
        Class<?> rt = m.getReturnType();
        if (rt == void.class || rt == Void.class) return false;
        return isSafeReadOnlyMethodName(m.getName());
    }

    static boolean isSafeReadOnlyMethodName(String name) {
        if (name == null || name.isEmpty()) return false;
        List<String> tokens = splitIdentifierWords(name);
        if (tokens.isEmpty()) return false;
        String first = tokens.get(0);
        if (!ALLOWED_READ_FIRST_TOKENS.contains(first)) {
            return false;
        }
        // Reject ANY forbidden mutator/command/action word anywhere in the identifier
        for (String tok : tokens) {
            if (FORBIDDEN_ACTION_TOKENS.contains(tok)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Splits Java camelCase and snake_case identifiers into lowercase word tokens.
     * Examples:
     *   "getEngineRunningTime" -> ["get", "engine", "running", "time"]
     *   "getAndResetCounter"   -> ["get", "and", "reset", "counter"]
     *   "IsCarMoving"          -> ["is", "car", "moving"]
     *   "get_BAT_AuxBattOpt"   -> ["get", "bat", "aux", "batt", "opt"]
     *   "requestNModeData"     -> ["request", "n", "mode", "data"]
     */
    static List<String> splitIdentifierWords(String name) {
        List<String> out = new ArrayList<String>();
        if (name == null || name.isEmpty()) return out;
        StringBuilder cur = new StringBuilder();
        int len = name.length();
        for (int i = 0; i < len; i++) {
            char c = name.charAt(i);
            if (c == '_' || c == '-' || c == '$') {
                if (cur.length() > 0) {
                    out.add(cur.toString().toLowerCase(Locale.US));
                    cur.setLength(0);
                }
                continue;
            }
            if (Character.isUpperCase(c) && cur.length() > 0) {
                char prev = name.charAt(i - 1);
                boolean prevUpper = Character.isUpperCase(prev);
                boolean nextLower = (i + 1 < len) && Character.isLowerCase(name.charAt(i + 1));
                if (!prevUpper || nextLower) {
                    out.add(cur.toString().toLowerCase(Locale.US));
                    cur.setLength(0);
                }
            }
            cur.append(c);
        }
        if (cur.length() > 0) {
            out.add(cur.toString().toLowerCase(Locale.US));
        }
        return out;
    }

    // =========================================================================
    // Reflection, Binder & Value Formatting Helpers
    // =========================================================================

    private static Object asInterfaceProxy(Class<?> ifaceCls, IBinder binder) {
        try {
            Class<?> stubCls = loadClassSafe(ifaceCls.getName() + "$Stub");
            if (stubCls == null) return null;
            Method asIface = stubCls.getMethod("asInterface", IBinder.class);
            return asIface.invoke(null, binder);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int resolveStubTx(String ifaceName, String methodName) {
        Class<?> stub = loadClassSafe(ifaceName + "$Stub");
        if (stub == null) return -1;
        try {
            Field f = stub.getDeclaredField("TRANSACTION_" + methodName);
            f.setAccessible(true);
            return f.getInt(null);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static Map<Integer, String> resolveStubTxMap(String stubClassName) {
        Map<Integer, String> map = new HashMap<Integer, String>();
        Class<?> stub = loadClassSafe(stubClassName);
        if (stub == null) return map;
        for (Field f : stub.getDeclaredFields()) {
            String fn = f.getName();
            if (fn.startsWith("TRANSACTION_")) {
                try {
                    f.setAccessible(true);
                    int code = f.getInt(null);
                    map.put(Integer.valueOf(code), fn.substring("TRANSACTION_".length()));
                } catch (Throwable ignored) {}
            }
        }
        return map;
    }

    private static Map<String, Method> resolveInterfaceMethodMap(Class<?> ifaceCls) {
        Map<String, Method> map = new HashMap<String, Method>();
        if (ifaceCls == null) return map;
        for (Method m : ifaceCls.getDeclaredMethods()) {
            map.put(m.getName(), m);
        }
        return map;
    }

    private static void dumpStubTransactions(PrintWriter pw, String stubClassName) {
        Class<?> stub = loadClassSafe(stubClassName);
        if (stub == null) {
            pw.println("  Stub class not found: " + stubClassName);
            return;
        }
        Map<Integer, String> sorted = new TreeMap<Integer, String>();
        for (Field f : stub.getDeclaredFields()) {
            if (f.getName().startsWith("TRANSACTION_")) {
                try {
                    f.setAccessible(true);
                    sorted.put(Integer.valueOf(f.getInt(null)), f.getName());
                } catch (Throwable ignored) {}
            }
        }
        pw.println("  --- Stub Transactions (" + sorted.size() + ") ---");
        for (Map.Entry<Integer, String> e : sorted.entrySet()) {
            pw.println(String.format(Locale.US, "    #%-3d %s", e.getKey().intValue(), e.getValue()));
        }
    }

    static String formatValue(Object val) {
        return formatValueInternal(val, 0, new IdentityHashMap<Object, Boolean>());
    }

    private static String formatValueInternal(Object val, int depth, IdentityHashMap<Object, Boolean> seen) {
        if (val == null) return "null";
        if (val instanceof String) return "\"" + truncate((String) val, 200) + "\"";
        if (val instanceof Number || val instanceof Boolean || val instanceof Character) {
            return String.valueOf(val);
        }
        if (val instanceof byte[]) {
            byte[] b = (byte[]) val;
            int lim = Math.min(b.length, 64);
            StringBuilder sb = new StringBuilder();
            sb.append("byte[").append(b.length).append("]{hex=").append(toHex(b, 0, lim));
            if (b.length > lim) sb.append("...");
            if (b.length > 0 && b.length <= 32) {
                sb.append(", u8=").append(toUnsignedDec(b));
            }
            sb.append("}");
            return sb.toString();
        }
        if (val instanceof int[]) {
            int[] a = (int[]) val;
            return a.length <= 48 ? Arrays.toString(a) : ("int[" + a.length + "] first16=" + Arrays.toString(Arrays.copyOf(a, 16)));
        }
        if (val instanceof long[]) {
            long[] a = (long[]) val;
            return a.length <= 32 ? Arrays.toString(a) : ("long[" + a.length + "] first16=" + Arrays.toString(Arrays.copyOf(a, 16)));
        }
        if (val instanceof float[]) {
            float[] a = (float[]) val;
            return a.length <= 32 ? Arrays.toString(a) : ("float[" + a.length + "] first16=" + Arrays.toString(Arrays.copyOf(a, 16)));
        }
        if (val instanceof double[]) {
            double[] a = (double[]) val;
            return a.length <= 32 ? Arrays.toString(a) : ("double[" + a.length + "] first16=" + Arrays.toString(Arrays.copyOf(a, 16)));
        }
        if (val instanceof boolean[]) {
            return Arrays.toString((boolean[]) val);
        }
        if (val instanceof short[]) {
            return Arrays.toString((short[]) val);
        }
        if (depth >= 2) {
            return val.getClass().getSimpleName() + "@" + Integer.toHexString(System.identityHashCode(val));
        }
        if (seen.containsKey(val)) {
            return "<cycle:" + val.getClass().getSimpleName() + ">";
        }
        seen.put(val, Boolean.TRUE);

        if (val.getClass().isArray()) {
            int len = Array.getLength(val);
            int lim = Math.min(len, 16);
            StringBuilder sb = new StringBuilder();
            sb.append(val.getClass().getComponentType().getSimpleName()).append('[').append(len).append("][");
            for (int i = 0; i < lim; i++) {
                if (i > 0) sb.append(", ");
                sb.append(formatValueInternal(Array.get(val, i), depth + 1, seen));
            }
            if (len > lim) sb.append(", ...");
            sb.append(']');
            return sb.toString();
        }
        if (val instanceof Bundle) {
            Bundle b = (Bundle) val;
            StringBuilder sb = new StringBuilder("Bundle{");
            try {
                int n = 0;
                for (String k : b.keySet()) {
                    if (n > 0) sb.append(", ");
                    if (n >= 24) { sb.append("..."); break; }
                    sb.append(k).append('=').append(formatValueInternal(b.get(k), depth + 1, seen));
                    n++;
                }
            } catch (Throwable t) {
                sb.append("err=").append(t.getMessage());
            }
            sb.append('}');
            return sb.toString();
        }
        if (val instanceof Collection) {
            Collection<?> col = (Collection<?>) val;
            StringBuilder sb = new StringBuilder("[");
            int n = 0;
            for (Object item : col) {
                if (n > 0) sb.append(", ");
                if (n >= 16) { sb.append("...(").append(col.size()).append(")"); break; }
                sb.append(formatValueInternal(item, depth + 1, seen));
                n++;
            }
            sb.append(']');
            return sb.toString();
        }
        if (val instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) val;
            StringBuilder sb = new StringBuilder("{");
            int n = 0;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (n > 0) sb.append(", ");
                if (n >= 16) { sb.append("...(").append(map.size()).append(")"); break; }
                sb.append(e.getKey()).append('=').append(formatValueInternal(e.getValue(), depth + 1, seen));
                n++;
            }
            sb.append('}');
            return sb.toString();
        }

        // Reflectively format OEM DTOs & Parcelables (like DriveMode, NModeSplitStatus, etc.)
        Class<?> cls = val.getClass();
        String cn = cls.getName();
        if (val instanceof Parcelable || cn.startsWith("com.hkmc.") || cn.startsWith("com.mobis.") || cn.startsWith("com.gen5w.")) {
            StringBuilder sb = new StringBuilder();
            sb.append(cls.getSimpleName()).append('{');
            Field[] fields = cls.getDeclaredFields();
            int n = 0;
            for (Field f : fields) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (n >= 32) { sb.append(", ..."); break; }
                try {
                    f.setAccessible(true);
                    Object fv = f.get(val);
                    if (n > 0) sb.append(", ");
                    sb.append(f.getName()).append('=').append(formatValueInternal(fv, depth + 1, seen));
                    n++;
                } catch (Throwable ignored) {}
            }
            sb.append('}');
            return sb.toString();
        }
        return truncate(String.valueOf(val), 200);
    }

    static String describeChangingByteOffsets(List<byte[]> payloads) {
        if (payloads == null || payloads.size() <= 1) {
            return "single packet (no diff)";
        }
        byte[] ref = payloads.get(0);
        int maxLen = ref.length;
        boolean lengthVaried = false;
        for (byte[] p : payloads) {
            if (p.length != ref.length) lengthVaried = true;
            if (p.length > maxLen) maxLen = p.length;
        }
        List<String> changed = new ArrayList<String>();
        for (int i = 0; i < maxLen; i++) {
            int minV = 256;
            int maxV = -1;
            for (byte[] p : payloads) {
                if (i < p.length) {
                    int v = p[i] & 0xFF;
                    if (v < minV) minV = v;
                    if (v > maxV) maxV = v;
                }
            }
            if (maxV > minV) {
                changed.add(String.format(Locale.US, "b[%d]:%d..%d", i, minV, maxV));
            }
        }
        StringBuilder sb = new StringBuilder();
        if (lengthVaried) sb.append("LENGTH_VARIED ");
        if (changed.isEmpty()) {
            sb.append("all bytes static");
        } else {
            sb.append("changing=").append(joinStrings(changed, ", "));
        }
        return sb.toString();
    }

    static String formatByteArrayCandidates(String methodName, byte[] data) {
        StringBuilder sb = new StringBuilder();
        sb.append("  Bytes (len=").append(data.length).append("): hex=").append(toHex(data, 0, Math.min(data.length, 64))).append('\n');
        sb.append("    u8 : ").append(toUnsignedDec(data)).append('\n');
        sb.append("    s8 : ").append(toSignedDec(data)).append('\n');

        if (data.length >= 2 && data.length <= 32) {
            StringBuilder be = new StringBuilder();
            StringBuilder le = new StringBuilder();
            for (int i = 0; i + 1 < data.length; i++) {
                if (i > 0) { be.append(", "); le.append(", "); }
                int u16be = ((data[i] & 0xFF) << 8) | (data[i + 1] & 0xFF);
                int u16le = ((data[i + 1] & 0xFF) << 8) | (data[i] & 0xFF);
                be.append("[").append(i).append("..").append(i + 1).append("]=").append(u16be);
                le.append("[").append(i).append("..").append(i + 1).append("]=").append(u16le);
            }
            sb.append("    u16BE: ").append(be).append('\n');
            sb.append("    u16LE: ").append(le).append('\n');
        }

        String low = methodName == null ? "" : methodName.toLowerCase(Locale.US);
        if ((low.contains("temp") || low.contains("oil") || low.contains("coolant")) && data.length <= 24) {
            StringBuilder c40 = new StringBuilder();
            StringBuilder c48 = new StringBuilder();
            for (int i = 0; i < data.length; i++) {
                int u = data[i] & 0xFF;
                if (i > 0) { c40.append(", "); c48.append(", "); }
                double t40c = u - 40.0;
                double t40f = t40c * 9.0 / 5.0 + 32.0;
                double t48c = u * 0.75 - 48.0;
                double t48f = t48c * 9.0 / 5.0 + 32.0;
                c40.append(String.format(Locale.US, "b[%d]=%.0fC/%.1fF", i, t40c, t40f));
                c48.append(String.format(Locale.US, "b[%d]=%.1fC/%.1fF", i, t48c, t48f));
            }
            sb.append("    temp(u8-40):      ").append(c40).append('\n');
            sb.append("    temp(u8*0.75-48): ").append(c48).append('\n');
        }
        return sb.toString();
    }

    private static String formatMethodSig(Method m) {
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

    private static String shortName(String fqcn) {
        if (fqcn == null) return "";
        int idx = fqcn.lastIndexOf('.');
        return idx >= 0 ? fqcn.substring(idx + 1) : fqcn;
    }

    private static String truncate(String s, int max) {
        if (s == null) return "null";
        return s.length() <= max ? s : (s.substring(0, max) + "...");
    }

    private static boolean matchesAny(String text, String[] keywords) {
        if (text == null) return false;
        for (String k : keywords) {
            if (text.contains(k)) return true;
        }
        return false;
    }

    private static boolean isInArray(String target, String[] arr) {
        for (String s : arr) {
            if (s.equals(target)) return true;
        }
        return false;
    }

    private static String joinStrings(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    static String toHex(byte[] buf, int offset, int length) {
        if (buf == null) return "null";
        StringBuilder sb = new StringBuilder(length * 3);
        int end = Math.min(buf.length, offset + length);
        for (int i = offset; i < end; i++) {
            if (i > offset) sb.append(' ');
            sb.append(String.format(Locale.US, "%02X", buf[i] & 0xFF));
        }
        return sb.toString();
    }

    private static String toUnsignedDec(byte[] buf) {
        StringBuilder sb = new StringBuilder("[");
        int lim = Math.min(buf.length, 32);
        for (int i = 0; i < lim; i++) {
            if (i > 0) sb.append(", ");
            sb.append(buf[i] & 0xFF);
        }
        if (buf.length > lim) sb.append(", ...");
        sb.append(']');
        return sb.toString();
    }

    private static String toSignedDec(byte[] buf) {
        StringBuilder sb = new StringBuilder("[");
        int lim = Math.min(buf.length, 32);
        for (int i = 0; i < lim; i++) {
            if (i > 0) sb.append(", ");
            sb.append(buf[i]);
        }
        if (buf.length > lim) sb.append(", ...");
        sb.append(']');
        return sb.toString();
    }

    private static void dumpHexBlock(PrintWriter pw, byte[] buf) {
        for (int off = 0; off < buf.length; off += 16) {
            int len = Math.min(16, buf.length - off);
            pw.println(String.format(Locale.US, "  %04X: %s", off, toHex(buf, off, len)));
        }
    }

    // =========================================================================
    // Host JVM Self-Test (--selftest)
    // =========================================================================

    private interface FakeJavaListener {
        void onEnginePower(int rpm, float boostPsi);
        void onThermal(byte[] payload);
    }

    private interface FakeAidlListener extends IInterface {
        void onSample(byte[] payload);
    }

    private interface IClusterBrightnessSensorListener extends IInterface {
        void onBrightness(int lvl);
    }

    @SuppressWarnings("unused")
    private interface FakeServiceApi {
        // Safe read-only getters (MUST PASS)
        int getFuelType();
        int getGearPStatus();
        long getEngineRunningTime();
        boolean isTerrainModeSupported();
        boolean IsCarMoving();
        boolean hasTurboBoost();
        byte[] readSensorSnapshot();
        int queryOilLevel();
        float fetchCoolantTemp();
        int currentDriveMode();
        int getSettingAirConTemperature();
        // Unsafe / void / mutators (MUST FAIL)
        void getDriveMode();
        void getGearStatusInfo();
        void setTurboBoostUnit(int unit);
        int setIndividualDriveMode(int a, int b);
        int sendBalletModeStatus(int s);
        int reqResetSignals(int a);
        int requestOilCoolantTemperature();
        int requestNModeData(int m);
        int writeConfig(int x);
        int startEngine();
        int stopEngine();
        int getStartEngine();
        int getStopEngine();
        int toggleMode();
        int resetIndividualDriveModeInstance();
        int getAndResetCounter();
        int clearFaults();
        int readAndClearDtc();
        int enableBoost();
        int disableDischargePopUp(boolean b);
        int controlValve(int v);
        int cmdReboot();
        int putState(int x);
        int postEvent(int x);
        int updateClusterInfo(int x);
        int changeCenterNumber(int x);
        int deleteProfile(int id);
        int removeListener(FakeAidlListener l);
        int addListener(FakeAidlListener l);
        int registerNModeListener(FakeAidlListener l);
        int unregisterNModeListener(FakeAidlListener l);
        int registerBCMListener(FakeAidlListener l, IBinder token);
        int unregisterBCMListener(FakeAidlListener l, IBinder token);
        int registerSystemOffResponder(FakeAidlListener l, String pkg);
        int registerClusterListener(IClusterBrightnessSensorListener l, IBinder token);
        int unregisterClusterListener(IClusterBrightnessSensorListener l, IBinder token);
        int registerEngineCallBack(FakeAidlListener l);
        int unregisterEngineCallBack(FakeAidlListener l);
    }

    private static final class FakeDto {
        int rpm = 998;
        float oilTempF = 76.1f;
        byte[] raw = new byte[] { 0x03, (byte) 0xE6 };
        FakeDto selfRef;
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("SELFTEST FAILED: " + msg);
        }
    }

    private static void runSelfTest() {
        System.out.println("[IceProbeMain --selftest] Running read-only safety & formatting tests...");

        // 1. Verify read-only method filter against FakeServiceApi
        Set<String> expectedAllowed = new HashSet<String>(Arrays.asList(
                "getFuelType", "getGearPStatus", "getEngineRunningTime",
                "isTerrainModeSupported", "IsCarMoving", "hasTurboBoost",
                "readSensorSnapshot", "queryOilLevel", "fetchCoolantTemp",
                "currentDriveMode", "getSettingAirConTemperature"
        ));
        int allowedCount = 0;
        int blockedCount = 0;
        for (Method m : FakeServiceApi.class.getDeclaredMethods()) {
            boolean allowed = isSafeReadOnlyMethod(m);
            boolean shouldAllow = expectedAllowed.contains(m.getName());
            assertTrue(allowed == shouldAllow,
                    "Method " + m.getName() + " expected=" + shouldAllow + " got=" + allowed);
            if (allowed) allowedCount++; else blockedCount++;
        }
        assertTrue(allowedCount == expectedAllowed.size(), "Expected " + expectedAllowed.size() + " allowed getters");
        assertTrue(blockedCount >= 30, "Expected >=30 blocked mutators/voids, got " + blockedCount);

        // 2. Verify camelCase & underscore word tokenizer
        assertTrue(splitIdentifierWords("getEngineRunningTime").equals(Arrays.asList("get", "engine", "running", "time")),
                "Tokenizer failed on getEngineRunningTime");
        assertTrue(splitIdentifierWords("getAndResetCounter").equals(Arrays.asList("get", "and", "reset", "counter")),
                "Tokenizer failed on getAndResetCounter");
        assertTrue(splitIdentifierWords("get_BAT_AuxBattOpt").equals(Arrays.asList("get", "bat", "aux", "batt", "opt")),
                "Tokenizer failed on get_BAT_AuxBattOpt");

        // 3. Verify listener registration safety & unregister pairing
        Method[] fakeMethods = FakeServiceApi.class.getDeclaredMethods();
        Method mRegNMode = null;
        Method mRegBcm = null;
        Method mRegResponder = null;
        Method mRegBrightness = null;
        Method mRegCallBackCasing = null;
        for (Method m : fakeMethods) {
            if ("registerNModeListener".equals(m.getName())) mRegNMode = m;
            if ("registerBCMListener".equals(m.getName())) mRegBcm = m;
            if ("registerSystemOffResponder".equals(m.getName())) mRegResponder = m;
            if ("registerClusterListener".equals(m.getName())) mRegBrightness = m;
            if ("registerEngineCallBack".equals(m.getName())) mRegCallBackCasing = m;
        }
        assertTrue(isSafeListenerRegisterMethod(mRegNMode), "registerNModeListener must be safe");
        assertTrue(isSafeListenerRegisterMethod(mRegBcm), "registerBCMListener must be safe");
        assertTrue(isSafeListenerRegisterMethod(mRegCallBackCasing), "registerEngineCallBack (CallBack casing) must be safe");
        assertTrue(!isSafeListenerRegisterMethod(mRegResponder), "registerSystemOffResponder must be BLOCKED");
        assertTrue(!isSafeListenerRegisterMethod(mRegBrightness), "IClusterBrightnessSensorListener must be BLOCKED via interface name");

        Method unregNMode = findMatchingUnregisterMethod(fakeMethods, "registerNModeListener", FakeAidlListener.class);
        assertTrue(unregNMode != null && "unregisterNModeListener".equals(unregNMode.getName()),
                "Unregister pairing failed for registerNModeListener");
        Method unregBcm = findMatchingUnregisterMethod(fakeMethods, "registerBCMListener", FakeAidlListener.class);
        assertTrue(unregBcm != null && "unregisterBCMListener".equals(unregBcm.getName()),
                "Unregister pairing failed for registerBCMListener");

        // 3b. Verify service exclusion precedence (engineeringmode/factory/osd/splitscreen/carlife blocked)
        assertTrue(!shouldProbeServiceGetters("com.hkmc.engineeringmode"), "com.hkmc.engineeringmode MUST be excluded");
        assertTrue(!shouldProbeServiceGetters("com.hkmc.factory"), "com.hkmc.factory MUST be excluded");
        assertTrue(!shouldProbeServiceGetters("com.mobis.auto.server.OsdService"), "OsdService MUST be excluded");
        assertTrue(!shouldProbeServiceGetters("com.hkmc.splitscreen"), "splitscreen MUST be excluded");
        assertTrue(!shouldProbeServiceGetters("com.hkmc.carlife"), "carlife MUST be excluded");
        assertTrue(shouldProbeServiceGetters("com.hkmc.micom.system"), "com.hkmc.micom.system MUST be included");
        assertTrue(shouldProbeServiceGetters("tm_hscan_service"), "tm_hscan_service MUST be included");
        assertTrue(shouldProbeServiceGetters("com.hkmc.micom.nmode"), "com.hkmc.micom.nmode MUST be included");

        // 3c. Verify dalvik-cache path mangling & zero-footprint pre-optimized jar gating
        assertTrue("/data/dalvik-cache/system@framework@com.broadcom.bt.jar@classes.dex"
                .equals(dalvikCachePathForJar("/system/framework/com.broadcom.bt.jar")),
                "dalvikCachePathForJar mangling mismatch");
        assertTrue(!isPreOptimizedJarReadOnly(new File("/nonexistent/unodexed.jar"), Collections.<String>emptySet()),
                "Un-odexed non-BOOTCLASSPATH jar MUST be gated out");
        Set<String> fakeBoot = new HashSet<String>(Collections.singletonList(new File("/nonexistent/boot.jar").getAbsolutePath()));
        assertTrue(isPreOptimizedJarReadOnly(new File("/nonexistent/boot.jar"), fakeBoot),
                "BOOTCLASSPATH jar MUST be allowed");

        // 4. Verify DTO formatting + cycle guard
        FakeDto dto = new FakeDto();
        dto.selfRef = dto;
        String dtoStr = formatValue(dto);
        assertTrue(dtoStr.contains("rpm=998") && dtoStr.contains("oilTempF=76.1") && dtoStr.contains("<cycle:FakeDto>"),
                "DTO formatting/cycle guard failed: " + dtoStr);

        // 5. Verify byte-array diff & thermal candidate decoding (65 - 40 = 25C = 77.0F, 84 - 40 = 44C = 111.2F)
        byte[] p1 = new byte[] { 65, 84, 0x03, (byte) 0xE6 };
        byte[] p2 = new byte[] { 65, 85, 0x03, (byte) 0xE8 };
        String diff = describeChangingByteOffsets(Arrays.asList(p1, p2));
        assertTrue(diff.contains("b[1]:84..85") && diff.contains("b[3]:230..232"),
                "Byte diff failed: " + diff);
        String thermal = formatByteArrayCandidates("onOilCoolantTemperature", p1);
        assertTrue(thermal.contains("25C/77.0F") && thermal.contains("44C/111.2F"),
                "Thermal decoding failed: " + thermal);

        // 6. Verify Java Proxy read-only listener capture
        List<String> sink = new ArrayList<String>();
        FakeJavaListener jl = (FakeJavaListener) createReadOnlyJavaListenerProxy(FakeJavaListener.class, sink);
        jl.onEnginePower(998, 12.4f);
        jl.onThermal(p1);
        assertTrue(sink.size() == 2 && sink.get(0).contains("998") && sink.get(1).contains("41 54 03 E6"),
                "Java proxy listener capture failed: " + sink);

        // 7. Verify framework class filter avoids noise & matches ICE classes
        assertTrue(isInterestingFrameworkClass("com.hkmc.micom.NModeManager"), "Should match NModeManager");
        assertTrue(isInterestingFrameworkClass("com.hkmc.micom.INModeListener"), "Should match INModeListener");
        assertTrue(isInterestingFrameworkClass("com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService"), "Should match ITM_HSCANService");
        assertTrue(!isInterestingFrameworkClass("com.hkmc.micom.INModeListener$Stub$Proxy"), "Should skip $Stub$Proxy");
        assertTrue(!isInterestingFrameworkClass("com.hkmc.micom.NModeManager$1"), "Should skip anonymous $1");
        assertTrue(!isInterestingFrameworkClass("android.support.v4.app.Fragment"), "Should skip android.support");

        // 8. Verify monotonic timeout math
        long t0 = nowMs();
        assertTrue(!isExpired(t0, 60000L), "Fresh timer should not be expired");
        assertTrue(isExpired(t0 - 5000L, 1000L), "Past timer should be expired");

        System.out.println("[IceProbeMain --selftest] PASS (" + allowedCount + " allowed, "
                + blockedCount + " blocked, proxy/DTO/diff/thermal/timeout all verified).");
    }
}
