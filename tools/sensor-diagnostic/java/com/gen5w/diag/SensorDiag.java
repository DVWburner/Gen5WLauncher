package com.gen5w.diag;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import dalvik.system.DexFile;
import dalvik.system.PathClassLoader;

/**
 * Read-only on-car sensor & OEM Binder diagnostic probe for Gen5W head units (Android 4.4.2 KitKat).
 * Invoked via: CLASSPATH=... /system/bin/app_process /system/bin com.gen5w.diag.SensorDiag <outDir>
 */
public final class SensorDiag {

    private static final String[][] TARGET_SERVICES = {
            { "tm_hscan_service", "com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService" },
            { "com.hkmc.micom.cluster", "com.hkmc.cluster.IClusterService" },
            { "com.hkmc.micom.hev", "com.hkmc.hev.IHEVService" },
            { "com.hkmc.micom.datc", "com.hkmc.datc.IDATCService" },
            { "com.hkmc.micom.system", "com.hkmc.micom.ISystemService" },
            { "com.hkmc.micom.bcm", "com.hkmc.bcm.IBCMService" },
            { "com.hkmc.micom.usm", "com.hkmc.usm.IUSMService" },
            { "com.hkmc.regulation", "com.hkmc.regulation.IRegulationManager" },
            { "com.hkmc.micom.regulation", "com.hkmc.regulation.IRegulationManager" }
    };

    private static Method sGetService;
    private static Method sListServices;
    private static ClassLoader sOemLoader;

    public static void main(String[] args) {
        if (args == null || args.length < 1 || args[0].trim().isEmpty()) {
            System.err.println("Usage: SensorDiag <output_dir>");
            System.exit(2);
            return;
        }
        File outDir = new File(args[0]);
        if (!outDir.exists()) {
            outDir.mkdirs();
        }
        System.out.println("[SensorDiag] Starting read-only probe -> " + outDir.getAbsolutePath());

        initServiceManager();
        initOemClassLoader();

        dumpHomeSwitcherLive(new File(outDir, "02_homeswitcher_live.txt"));
        dumpServicesAndGetters(new File(outDir, "03_oem_services_and_getters.txt"));
        dumpClusterBatteryCallback(new File(outDir, "04_cluster_battery_callback.txt"));
        dumpHscanFrames(new File(outDir, "05_hscan_can_frames.txt"));

        System.out.println("[SensorDiag] Completed all diagnostic dumps cleanly.");
    }

    private static void initServiceManager() {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            sGetService = sm.getMethod("getService", String.class);
            sListServices = sm.getMethod("listServices");
        } catch (Throwable t) {
            System.err.println("[SensorDiag] ServiceManager init failed: " + t);
        }
    }

    private static IBinder getServiceBinder(String name) {
        if (sGetService == null) return null;
        try {
            Object obj = sGetService.invoke(null, name);
            return (obj instanceof IBinder) ? (IBinder) obj : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void initOemClassLoader() {
        ClassLoader cl = SensorDiag.class.getClassLoader();
        File fwDir = new File("/system/framework");
        File[] files = fwDir.listFiles();
        if (files != null) {
            Arrays.sort(files);
            StringBuilder dexPaths = new StringBuilder();
            for (File f : files) {
                String n = f.getName().toLowerCase(Locale.US);
                if (!n.endsWith(".jar")) continue;
                if (n.contains("hkmc") || n.contains("mobis") || n.contains("hcan") || n.contains("telematics") || n.contains("car")) {
                    if (dexPaths.length() > 0) dexPaths.append(':');
                    dexPaths.append(f.getAbsolutePath());
                }
            }
            if (dexPaths.length() > 0) {
                try {
                    cl = new PathClassLoader(dexPaths.toString(), cl);
                    System.out.println("[SensorDiag] Loaded OEM jars: " + dexPaths);
                } catch (Throwable t) {
                    System.err.println("[SensorDiag] PathClassLoader warning: " + t);
                }
            }
        }
        sOemLoader = cl;
    }

    private static Class<?> loadClassAny(String name) {
        try {
            return Class.forName(name, false, sOemLoader);
        } catch (Throwable ignored) {
            try {
                return Class.forName(name);
            } catch (Throwable ignored2) {
                return null;
            }
        }
    }

    private static PrintWriter openWriter(File f) throws Exception {
        return new PrintWriter(new OutputStreamWriter(new FileOutputStream(f), "UTF-8"), true);
    }

    // -------------------------------------------------------------------------
    // 02: HomeSwitcher Live Socket Check
    // -------------------------------------------------------------------------
    private static void dumpHomeSwitcherLive(File outFile) {
        PrintWriter pw = null;
        try {
            pw = openWriter(outFile);
            pw.println("=== HOMESWITCHER LIVE IPC CHECK (@gen5w_launcher_ctl) ===");
            pw.println("TimestampMs: " + System.currentTimeMillis());
            pw.println();

            pw.println("--- STATUS ---");
            pw.println(queryLocalSocket("STATUS"));
            pw.println();

            pw.println("--- VEHICLE (initial) ---");
            pw.println(queryLocalSocket("VEHICLE"));
            pw.println();

            String setKeys = "SET_KEYS|hv.battery_temp_min,hv.battery_temp_min_c,hv.battery_temp_min_f,"
                    + "tyre.fl_psi,tyre.fr_psi,tyre.rl_psi,tyre.rr_psi,"
                    + "tyre.fl_status,tyre.fr_status,tyre.rl_status,tyre.rr_status,"
                    + "ev.soc,ev.propulsion_kw,ev.climate_kw,ev.electronics_kw,ev.battery_care_kw";
            pw.println("--- " + setKeys + " ---");
            pw.println(queryLocalSocket(setKeys));
            Thread.sleep(1600L);

            pw.println();
            pw.println("--- VEHICLE (after 1.6s demand) ---");
            pw.println(queryLocalSocket("VEHICLE"));
        } catch (Throwable t) {
            if (pw != null) t.printStackTrace(pw);
        } finally {
            if (pw != null) pw.close();
        }
    }

    private static String queryLocalSocket(String cmd) {
        LocalSocket sock = new LocalSocket();
        try {
            sock.connect(new LocalSocketAddress("gen5w_launcher_ctl", LocalSocketAddress.Namespace.ABSTRACT));
            sock.setSoTimeout(2000);
            OutputStream os = sock.getOutputStream();
            os.write((cmd + "\n").getBytes("UTF-8"));
            os.flush();
            BufferedReader br = new BufferedReader(new InputStreamReader(sock.getInputStream(), "UTF-8"));
            String line = br.readLine();
            return line == null ? "(eof)" : line;
        } catch (Throwable t) {
            return "(socket unreachable or error: " + t + ")";
        } finally {
            try { sock.close(); } catch (Throwable ignored) {}
        }
    }

    // -------------------------------------------------------------------------
    // 03: OEM Binder Services, Dex Class Discovery, and Safe Read-Only Getters
    // -------------------------------------------------------------------------
    private static void dumpServicesAndGetters(File outFile) {
        PrintWriter pw = null;
        try {
            pw = openWriter(outFile);
            pw.println("=== ALL REGISTERED BINDER SERVICES (TPMS/CLUSTER/HEV/HSCAN/HKMC/CAR FILTER) ===");
            if (sListServices != null) {
                try {
                    String[] svcs = (String[]) sListServices.invoke(null);
                    if (svcs != null) {
                        Arrays.sort(svcs);
                        for (String s : svcs) {
                            IBinder b = getServiceBinder(s);
                            String desc = "";
                            if (b != null) {
                                try { desc = b.getInterfaceDescriptor(); } catch (Throwable ignored) {}
                            }
                            pw.println("  " + s + " -> alive=" + (b != null && b.isBinderAlive()) + " desc=" + desc);
                        }
                    }
                } catch (Throwable t) {
                    pw.println("  listServices failed: " + t);
                }
            }
            pw.println();

            pw.println("=== OEM FRAMEWORK DEX CLASS SCAN (TPMS / TIRE / BATTERY / BMS / CLUSTER / HEV / HSCAN) ===");
            scanOemFrameworkClasses(pw);
            pw.println();

            for (String[] entry : TARGET_SERVICES) {
                String svcName = entry[0];
                String ifaceName = entry[1];
                pw.println("=================================================================");
                pw.println("SERVICE: " + svcName + " | EXPECTED IFACE: " + ifaceName);
                IBinder binder = getServiceBinder(svcName);
                if (binder == null) {
                    pw.println("  Binder: NULL (not registered on this vehicle/firmware)");
                    pw.println();
                    continue;
                }
                String actualDesc = "";
                try { actualDesc = binder.getInterfaceDescriptor(); } catch (Throwable ignored) {}
                pw.println("  Binder alive=" + binder.isBinderAlive() + " actualDescriptor=" + actualDesc);

                String targetIface = (actualDesc != null && actualDesc.length() > 0) ? actualDesc : ifaceName;
                Class<?> ifaceCls = loadClassAny(targetIface);
                if (ifaceCls == null && !targetIface.equals(ifaceName)) {
                    ifaceCls = loadClassAny(ifaceName);
                }
                if (ifaceCls == null) {
                    pw.println("  Interface class NOT FOUND in ClassLoader: " + targetIface);
                    pw.println();
                    continue;
                }

                dumpStubTransactions(pw, ifaceCls.getName() + "$Stub");
                dumpDeclaredMethods(pw, ifaceCls);

                Object proxy = asInterfaceProxy(ifaceCls, binder);
                if (proxy == null) {
                    pw.println("  $Stub.asInterface returned NULL");
                    pw.println();
                    continue;
                }

                pw.println("  --- Zero-Arg Read-Only Getter Values ---");
                Method[] methods = ifaceCls.getMethods();
                Arrays.sort(methods, new java.util.Comparator<Method>() {
                    @Override
                    public int compare(Method a, Method b) {
                        return a.getName().compareTo(b.getName());
                    }
                });
                for (Method m : methods) {
                    if (m.getDeclaringClass() == Object.class || m.getDeclaringClass() == android.os.IInterface.class) {
                        continue;
                    }
                    if (m.getParameterTypes().length != 0) continue;
                    String mn = m.getName();
                    if (!isSafeReadOnlyGetterName(mn)) continue;
                    if ("getOneTimeServiceData".equals(mn)) {
                        pw.println("    " + mn + "() -> [see 05_hscan_can_frames.txt for multi-sample hex dump]");
                        continue;
                    }
                    try {
                        Object val = m.invoke(proxy);
                        pw.println("    " + mn + "() : " + m.getReturnType().getSimpleName() + " = " + formatValue(val));
                    } catch (Throwable t) {
                        Throwable cause = t.getCause() != null ? t.getCause() : t;
                        pw.println("    " + mn + "() -> THREW " + cause);
                    }
                }

                if (ifaceCls.getName().contains("IHEVService")) {
                    probeHevFlags(pw, ifaceCls, proxy);
                } else if (ifaceCls.getName().contains("IDATCService")) {
                    probeIntIndexedGetters(pw, ifaceCls, proxy, "getVRClimateStatus", 0, 32);
                } else if (ifaceCls.getName().contains("IUSMService")) {
                    probeAllSingleIntGetters(pw, ifaceCls, proxy, 0, 64);
                }
                pw.println();
            }

            // Also dump listener interfaces so we know exact callback signatures on this firmware
            for (String listenerName : new String[] {
                    "com.hkmc.cluster.INavigationClusterListener",
                    "com.hkmc.cluster.IClusterListener",
                    "com.hkmc.hev.IHEVListener",
                    "com.hkmc.datc.IDATCListener",
                    "com.hkmc.bcm.IBCMListener"
            }) {
                Class<?> lCls = loadClassAny(listenerName);
                if (lCls != null) {
                    pw.println("=== LISTENER INTERFACE: " + listenerName + " ===");
                    dumpStubTransactions(pw, listenerName + "$Stub");
                    dumpDeclaredMethods(pw, lCls);
                    pw.println();
                }
            }
        } catch (Throwable t) {
            if (pw != null) t.printStackTrace(pw);
        } finally {
            if (pw != null) pw.close();
        }
    }

    private static void scanOemFrameworkClasses(PrintWriter pw) {
        File fwDir = new File("/system/framework");
        File[] files = fwDir.listFiles();
        if (files == null) return;
        Arrays.sort(files);
        List<String> matched = new ArrayList<String>();
        for (File f : files) {
            String fn = f.getName();
            String low = fn.toLowerCase(Locale.US);
            if (!low.endsWith(".jar")) continue;
            if (!(low.contains("hkmc") || low.contains("mobis") || low.contains("hcan")
                    || low.contains("telematics") || low.equals("framework2.jar"))) {
                continue;
            }
            DexFile df = null;
            try {
                File tmpOpt = new File("/data/local/tmp/diag_" + fn + ".odex");
                df = DexFile.loadDex(f.getAbsolutePath(), tmpOpt.getAbsolutePath(), 0);
                Enumeration<String> entries = df.entries();
                while (entries.hasMoreElements()) {
                    String cn = entries.nextElement();
                    String clow = cn.toLowerCase(Locale.US);
                    if (clow.contains("tpms") || clow.contains("tire") || clow.contains("tyre")
                            || clow.contains("bms") || clow.contains("battery")
                            || clow.contains("cluster") || clow.contains("hev")
                            || clow.contains("hscan") || clow.contains("obd")) {
                        matched.add(fn + " :: " + cn);
                    }
                }
                tmpOpt.delete();
            } catch (Throwable t) {
                pw.println("  [DexScan skip " + fn + ": " + t + "]");
            } finally {
                if (df != null) {
                    try { df.close(); } catch (Throwable ignored) {}
                }
            }
        }
        Collections.sort(matched);
        for (String m : matched) {
            pw.println("  " + m);
            // If there is a dedicated TPMS or Battery interface/manager we haven't inspected yet, dump its methods!
            int idx = m.indexOf(" :: ");
            String cn = idx >= 0 ? m.substring(idx + 4) : m;
            String clow = cn.toLowerCase(Locale.US);
            if (!cn.contains("$") && (clow.contains("tpms") || clow.contains("tire") || clow.contains("battery") || clow.contains("bms"))) {
                Class<?> c = loadClassAny(cn);
                if (c != null) {
                    for (Method dm : c.getDeclaredMethods()) {
                        pw.println("      method: " + formatMethodSig(dm));
                    }
                    for (Field fld : c.getDeclaredFields()) {
                        if (Modifier.isStatic(fld.getModifiers())) {
                            try {
                                fld.setAccessible(true);
                                Class<?> ft = fld.getType();
                                if (ft.isPrimitive() || ft == String.class) {
                                    pw.println("      const: " + fld.getName() + " = " + fld.get(null));
                                }
                            } catch (Throwable ignored) {}
                        }
                    }
                }
            }
        }
    }

    private static void probeHevFlags(PrintWriter pw, Class<?> ifaceCls, Object proxy) {
        Map<Integer, String> flagNames = new LinkedHashMap<Integer, String>();
        for (String constClsName : new String[] {
                "com.hkmc.hev.HEVManager$HEVFlag",
                "com.hkmc.hev.HEVConstants",
                "com.hkmc.hev.HEVManager"
        }) {
            Class<?> c = loadClassAny(constClsName);
            if (c == null) continue;
            pw.println("  --- Constants from " + constClsName + " ---");
            Field[] fields = c.getDeclaredFields();
            for (Field f : fields) {
                if (!Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    if (f.getType() == int.class) {
                        int v = f.getInt(null);
                        pw.println(String.format(Locale.US, "    %s = %d (0x%02X)", f.getName(), v, v));
                        if (!flagNames.containsKey(Integer.valueOf(v))) {
                            flagNames.put(Integer.valueOf(v), f.getName());
                        }
                    }
                } catch (Throwable ignored) {}
            }
        }

        for (Method m : ifaceCls.getMethods()) {
            Class<?>[] pts = m.getParameterTypes();
            if (pts.length == 1 && pts[0] == int.class && isSafeReadOnlyGetterName(m.getName())) {
                pw.println("  --- Probing " + m.getName() + "(int flag) for 0x00..0x9F ---");
                for (int flag = 0; flag <= 0x9F; flag++) {
                    try {
                        Object res = m.invoke(proxy, Integer.valueOf(flag));
                        String label = flagNames.get(Integer.valueOf(flag));
                        String suffix = label != null ? " [" + label + "]" : "";
                        pw.println(String.format(Locale.US, "    %s(0x%02X / %3d)%s = %s",
                                m.getName(), flag, flag, suffix, formatValue(res)));
                    } catch (Throwable t) {
                        Throwable c = t.getCause() != null ? t.getCause() : t;
                        pw.println(String.format(Locale.US, "    %s(0x%02X) -> THREW %s", m.getName(), flag, c));
                        break;
                    }
                }
            }
        }
    }

    private static void probeIntIndexedGetters(PrintWriter pw, Class<?> ifaceCls, Object proxy, String methodName, int min, int max) {
        try {
            Method m = ifaceCls.getMethod(methodName, int.class);
            pw.println("  --- Probing " + methodName + "(" + min + ".." + max + ") ---");
            for (int i = min; i <= max; i++) {
                try {
                    Object res = m.invoke(proxy, Integer.valueOf(i));
                    pw.println("    " + methodName + "(" + i + ") = " + formatValue(res));
                } catch (Throwable t) {
                    Throwable c = t.getCause() != null ? t.getCause() : t;
                    pw.println("    " + methodName + "(" + i + ") -> THREW " + c);
                    break;
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void probeAllSingleIntGetters(PrintWriter pw, Class<?> ifaceCls, Object proxy, int min, int max) {
        for (Method m : ifaceCls.getMethods()) {
            Class<?>[] pts = m.getParameterTypes();
            if (pts.length == 1 && pts[0] == int.class && isSafeReadOnlyGetterName(m.getName())) {
                probeIntIndexedGetters(pw, ifaceCls, proxy, m.getName(), min, max);
            }
        }
    }

    private static boolean isSafeReadOnlyGetterName(String name) {
        if (name == null) return false;
        if (!(name.startsWith("get") || name.startsWith("is") || name.startsWith("has") || name.startsWith("query"))) {
            return false;
        }
        String low = name.toLowerCase(Locale.US);
        return !(low.contains("set") || low.contains("reset") || low.contains("clear")
                || low.contains("write") || low.contains("start") || low.contains("stop")
                || low.contains("enable") || low.contains("disable") || low.contains("delete")
                || low.contains("remove") || low.contains("add"));
    }

    private static Object asInterfaceProxy(Class<?> ifaceCls, IBinder binder) {
        try {
            Class<?> stubCls = loadClassAny(ifaceCls.getName() + "$Stub");
            if (stubCls == null) return null;
            Method asIface = stubCls.getMethod("asInterface", IBinder.class);
            return asIface.invoke(null, binder);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void dumpStubTransactions(PrintWriter pw, String stubClassName) {
        Class<?> stub = loadClassAny(stubClassName);
        if (stub == null) {
            pw.println("  Stub class not found: " + stubClassName);
            return;
        }
        pw.println("  --- Stub Transaction Codes (" + stubClassName + ") ---");
        Field[] fields = stub.getDeclaredFields();
        for (Field f : fields) {
            if (f.getName().startsWith("TRANSACTION_")) {
                try {
                    f.setAccessible(true);
                    pw.println("    " + f.getName() + " = " + f.getInt(null));
                } catch (Throwable ignored) {}
            }
        }
    }

    private static void dumpDeclaredMethods(PrintWriter pw, Class<?> cls) {
        pw.println("  --- Interface Methods (" + cls.getName() + ") ---");
        Method[] methods = cls.getDeclaredMethods();
        Arrays.sort(methods, new java.util.Comparator<Method>() {
            @Override
            public int compare(Method a, Method b) {
                return a.getName().compareTo(b.getName());
            }
        });
        for (Method m : methods) {
            pw.println("    " + formatMethodSig(m));
        }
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

    // -------------------------------------------------------------------------
    // 04: Cluster Battery Info Listener Callback Capture
    // -------------------------------------------------------------------------
    private static void dumpClusterBatteryCallback(File outFile) {
        PrintWriter pw = null;
        IBinder clusterBinder = null;
        Binder listenerBinder = null;
        int removeTxCode = -1;
        final String clusterIface = "com.hkmc.cluster.IClusterService";
        final String listenerIface = "com.hkmc.cluster.INavigationClusterListener";

        try {
            pw = openWriter(outFile);
            pw.println("=== CLUSTER BATTERY CALLBACK DIAGNOSTIC ===");
            clusterBinder = getServiceBinder("com.hkmc.micom.cluster");
            if (clusterBinder == null || !clusterBinder.isBinderAlive()) {
                pw.println("com.hkmc.micom.cluster Binder is NULL or dead on this vehicle.");
                return;
            }

            final List<String> callbackLogs = Collections.synchronizedList(new ArrayList<String>());
            final long startElapsed = SystemClock.elapsedRealtime();

            listenerBinder = new Binder() {
                {
                    attachInterface(null, listenerIface);
                }

                @Override
                protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                    if (code == INTERFACE_TRANSACTION) {
                        if (reply != null) reply.writeString(listenerIface);
                        return true;
                    }
                    long dt = SystemClock.elapsedRealtime() - startElapsed;
                    StringBuilder entry = new StringBuilder();
                    entry.append(String.format(Locale.US, "[+%4dms] onTransact code=%d flags=0x%X dataSize=%d",
                            dt, code, flags, data.dataSize()));
                    try {
                        data.setDataPosition(0);
                        byte[] raw = data.marshall();
                        entry.append("\n  rawParcelHex (").append(raw.length).append("B): ").append(toHex(raw, 0, Math.min(raw.length, 256)));
                    } catch (Throwable t) {
                        entry.append("\n  marshall error: ").append(t);
                    }
                    try {
                        data.setDataPosition(0);
                        data.enforceInterface(listenerIface);
                        int avail = data.dataAvail();
                        entry.append("\n  after enforceInterface(").append(listenerIface).append(") avail=").append(avail);
                        int posAfterHeader = data.dataPosition();
                        try {
                            int[] arr = data.createIntArray();
                            entry.append("\n  as createIntArray(): ").append(arr == null ? "null" : Arrays.toString(arr));
                        } catch (Throwable t) {
                            entry.append("\n  as createIntArray() failed: ").append(t);
                        }
                        data.setDataPosition(posAfterHeader);
                        List<Integer> rawInts = new ArrayList<Integer>();
                        while (data.dataAvail() >= 4 && rawInts.size() < 32) {
                            rawInts.add(Integer.valueOf(data.readInt()));
                        }
                        entry.append("\n  as sequential int32s: ").append(rawInts);
                    } catch (Throwable t) {
                        entry.append("\n  enforceInterface/parse note: ").append(t);
                    }
                    callbackLogs.add(entry.toString());
                    if ((flags & IBinder.FLAG_ONEWAY) == 0 && reply != null) {
                        reply.writeNoException();
                    }
                    return true;
                }
            };

            int addTxCode = resolveStubTx(clusterIface, "addNavigationClusterListener");
            removeTxCode = resolveStubTx(clusterIface, "removeNavigationClusterListener");
            int reqBattTxCode = resolveStubTx(clusterIface, "requestBatteryInfoReq");
            pw.println("Resolved tx codes: addNavigationClusterListener=" + addTxCode
                    + ", removeNavigationClusterListener=" + removeTxCode
                    + ", requestBatteryInfoReq=" + reqBattTxCode);

            if (addTxCode > 0) {
                Parcel d = Parcel.obtain();
                Parcel r = Parcel.obtain();
                try {
                    d.writeInterfaceToken(clusterIface);
                    d.writeStrongBinder(listenerBinder);
                    boolean ok = clusterBinder.transact(addTxCode, d, r, 0);
                    r.readException();
                    pw.println("Registered listener: transactOk=" + ok);
                } finally {
                    d.recycle();
                    r.recycle();
                }
            }

            if (reqBattTxCode > 0) {
                for (int attempt = 1; attempt <= 2; attempt++) {
                    Parcel d = Parcel.obtain();
                    Parcel r = Parcel.obtain();
                    try {
                        d.writeInterfaceToken(clusterIface);
                        boolean ok = clusterBinder.transact(reqBattTxCode, d, r, 0);
                        r.readException();
                        pw.println("Sent requestBatteryInfoReq() attempt #" + attempt + ": transactOk=" + ok);
                    } catch (Throwable t) {
                        pw.println("requestBatteryInfoReq() attempt #" + attempt + " threw: " + t);
                    } finally {
                        d.recycle();
                        r.recycle();
                    }
                    Thread.sleep(1750L);
                }
            } else {
                Thread.sleep(2000L);
            }

            pw.println();
            pw.println("=== CAPTURED CLUSTER CALLBACKS (" + callbackLogs.size() + " total) ===");
            for (String log : callbackLogs) {
                pw.println(log);
                pw.println();
            }
        } catch (Throwable t) {
            if (pw != null) t.printStackTrace(pw);
        } finally {
            if (clusterBinder != null && listenerBinder != null && removeTxCode > 0) {
                Parcel d = Parcel.obtain();
                Parcel r = Parcel.obtain();
                try {
                    d.writeInterfaceToken(clusterIface);
                    d.writeStrongBinder(listenerBinder);
                    clusterBinder.transact(removeTxCode, d, r, 0);
                } catch (Throwable ignored) {
                } finally {
                    d.recycle();
                    r.recycle();
                }
            }
            if (pw != null) pw.close();
        }
    }

    private static int resolveStubTx(String ifaceName, String methodName) {
        Class<?> stub = loadClassAny(ifaceName + "$Stub");
        if (stub == null) return -1;
        try {
            Field f = stub.getDeclaredField("TRANSACTION_" + methodName);
            f.setAccessible(true);
            return f.getInt(null);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    // -------------------------------------------------------------------------
    // 05: HSCAN Multi-Sample Raw CAN Frame Dump (6 samples over 5 seconds)
    // -------------------------------------------------------------------------
    private static void dumpHscanFrames(File outFile) {
        PrintWriter pw = null;
        try {
            pw = openWriter(outFile);
            pw.println("=== HSCAN MULTI-SAMPLE RAW CAN / TPMS / BMS DUMP ===");
            IBinder hscanBinder = getServiceBinder("tm_hscan_service");
            if (hscanBinder == null || !hscanBinder.isBinderAlive()) {
                pw.println("tm_hscan_service Binder is NULL or dead on this vehicle.");
                return;
            }
            Class<?> hscanCls = loadClassAny("com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService");
            if (hscanCls == null) {
                pw.println("ITM_HSCANService class could not be loaded.");
                return;
            }
            Object proxy = asInterfaceProxy(hscanCls, hscanBinder);
            if (proxy == null) {
                pw.println("ITM_HSCANService$Stub.asInterface returned NULL.");
                return;
            }

            Method getOneTime = null;
            try {
                getOneTime = hscanCls.getMethod("getOneTimeServiceData");
            } catch (Throwable t) {
                pw.println("getOneTimeServiceData() not found: " + t);
                return;
            }

            List<byte[]> samples = new ArrayList<byte[]>();
            List<Long> sampleTimes = new ArrayList<Long>();
            long t0 = SystemClock.elapsedRealtime();

            for (int i = 0; i < 6; i++) {
                if (i > 0) Thread.sleep(1000L);
                long dt = SystemClock.elapsedRealtime() - t0;
                Object raw = getOneTime.invoke(proxy);
                byte[] buf = (raw instanceof byte[]) ? (byte[]) raw : null;
                samples.add(buf);
                sampleTimes.add(Long.valueOf(dt));
                pw.println("Sample #" + (i + 1) + " at +" + dt + "ms: length=" + (buf == null ? -1 : buf.length)
                        + (buf != null ? (" (mod10=" + (buf.length % 10) + ", mod12=" + (buf.length % 12) + ", mod8=" + (buf.length % 8) + ")") : ""));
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
                pw.println("All samples returned null or empty byte[].");
                return;
            }

            // Parse 10-byte CAN-FD records [idHi, idLo, d0..d7] if length >= 10
            if (first.length >= 10) {
                pw.println("=== 10-BYTE RECORD TABLE (CAN ID = [b0<<8 | b1], PAYLOAD = b2..b9) ===");
                Map<Integer, List<String>> historyById = new TreeMap<Integer, List<String>>();
                Map<Integer, byte[]> firstPayloadById = new LinkedHashMap<Integer, byte[]>();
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
                            firstPayloadById.put(key, pay);
                            changedById.put(key, Boolean.FALSE);
                        } else if (!Arrays.equals(firstPayloadById.get(key), pay)) {
                            changedById.put(key, Boolean.TRUE);
                        }
                        historyById.get(key).add(String.format(Locale.US, "S%d(@%d): %s | dec=[%s]",
                                sIdx + 1, pos, toHex(pay, 0, 8), toUnsignedDec(pay)));
                    }
                }

                pw.println("Unique 10-byte CAN IDs seen: " + historyById.size());
                pw.println("0x03A1 (E-GMP TPMS_01_200ms_1) present: " + historyById.containsKey(Integer.valueOf(0x03A1)));
                pw.println();

                for (Map.Entry<Integer, List<String>> e : historyById.entrySet()) {
                    int canId = e.getKey().intValue();
                    boolean changed = Boolean.TRUE.equals(changedById.get(e.getKey()));
                    String tag = (canId == 0x03A1) ? " <--- CURRENT TPMS ID (0x03A1)" : "";
                    if (changed) tag += " [CHANGED ACROSS SAMPLES]";
                    List<String> hist = e.getValue();
                    pw.println(String.format(Locale.US, "CAN 0x%04X (%4d)%s", canId, canId, tag));
                    if (changed || canId == 0x03A1) {
                        for (String h : hist) {
                            pw.println("    " + h);
                        }
                    } else if (!hist.isEmpty()) {
                        pw.println("    " + hist.get(0) + " (static across all " + hist.size() + " samples)");
                    }
                }
                pw.println();
            }

            // Also dump raw hex of Sample #1 and Sample #6 so non-10-byte record strides can be decoded if needed
            pw.println("=== RAW BUFFER HEX DUMP (FIRST SAMPLE, " + first.length + " BYTES) ===");
            dumpHexBlock(pw, first);
            if (last != null && last != first) {
                pw.println();
                pw.println("=== RAW BUFFER HEX DUMP (LAST SAMPLE, " + last.length + " BYTES) ===");
                dumpHexBlock(pw, last);
            }
        } catch (Throwable t) {
            if (pw != null) t.printStackTrace(pw);
        } finally {
            if (pw != null) pw.close();
        }
    }

    private static void dumpHexBlock(PrintWriter pw, byte[] buf) {
        for (int i = 0; i < buf.length; i += 20) {
            int len = Math.min(20, buf.length - i);
            pw.println(String.format(Locale.US, "  %04d (0x%04X): %s", i, i, toHex(buf, i, len)));
        }
    }

    private static String toHex(byte[] b, int off, int len) {
        StringBuilder sb = new StringBuilder(len * 3);
        for (int i = 0; i < len; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format(Locale.US, "%02X", Integer.valueOf(b[off + i] & 0xFF)));
        }
        return sb.toString();
    }

    private static String toUnsignedDec(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < b.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(String.format(Locale.US, "%3d", Integer.valueOf(b[i] & 0xFF)));
        }
        return sb.toString();
    }

    private static String formatValue(Object val) {
        if (val == null) return "null";
        if (val instanceof byte[]) {
            byte[] b = (byte[]) val;
            int show = Math.min(b.length, 64);
            return "byte[" + b.length + "] { " + toHex(b, 0, show) + (b.length > show ? " ..." : "") + " }";
        }
        if (val instanceof int[]) {
            return "int[" + ((int[]) val).length + "] " + Arrays.toString((int[]) val);
        }
        if (val instanceof float[]) {
            return "float[" + ((float[]) val).length + "] " + Arrays.toString((float[]) val);
        }
        if (val instanceof double[]) {
            return "double[" + ((double[]) val).length + "] " + Arrays.toString((double[]) val);
        }
        if (val instanceof boolean[]) {
            return "boolean[" + ((boolean[]) val).length + "] " + Arrays.toString((boolean[]) val);
        }
        if (val instanceof Object[]) {
            return "Object[" + ((Object[]) val).length + "] " + Arrays.toString((Object[]) val);
        }
        if (val instanceof Byte) {
            int u = ((Byte) val).byteValue() & 0xFF;
            return val + " (unsigned=" + u + ", 0x" + String.format(Locale.US, "%02X", Integer.valueOf(u)) + ")";
        }
        return String.valueOf(val);
    }
}
