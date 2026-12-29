// SPDX-License-Identifier: Apache-2.0
package porter;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Build-time driver that pairs clean-room HomeMap.dex with upstream xwtk/hmg_nemesis `porter`
 * to emit a NEMESIS version=1.3 zero-OEM-code fingerprint pack (fp/, delta/, ref/) for HKMC_GPM,
 * audits the output for zero OEM bytecode, and runs end-to-end `porter device` and `porter serve`
 * round-trip verification against the local HKMC_GPM.odex + HKMC_GPM.apk + framework/.
 *
 * Usage:
 *   java -cp ... porter.AamapPackDriver <HKMC_GPM.odex> <HKMC_GPM.apk> <frameworkDir> \
 *        <HomeMap.dex> <smaliPackDir> <fpOutDir> <verifyDir>
 */
public final class AamapPackDriver {
    private static final String APP = "HKMC_GPM";
    private static final String GAL_PATH = "com/google/android/projection/protocol/GalReceiver.smali";
    private static final String SENSOR_PATH = "com/google/android/projection/protocol/SensorSource.smali";
    private static final String HOMEMAP_PREFIX = "com/google/android/projection/protocol/HomeMap";

    private static final Pattern BANNED_FP_OPCODES = Pattern.compile(
            "^\\s+(?:invoke-|iget|iput|sget|sput|const-string|move-result|return-|if-(?:eq|ne|lt|ge|gt|le)|goto\\b)");

    public static void main(String[] args) throws Exception {
        if (args.length != 7) {
            System.err.println("usage: porter.AamapPackDriver <odex> <apk> <frameworkDir> <HomeMap.dex> <smaliPackDir> <fpOutDir> <verifyDir>");
            System.exit(2);
        }
        File odex = new File(args[0]);
        File apk = new File(args[1]);
        List<String> frameworkDirs = Collections.singletonList(args[2]);
        File homeMapDex = new File(args[3]);
        File smaliPackDir = new File(args[4]);
        File fpOutDir = new File(args[5]);
        File verifyDir = new File(args[6]);

        System.out.println("[porter] Step 1: Deodexing " + odex.getName() + " against " + args[2] + "...");
        Map<String, String> stock = Dex.target(odex, frameworkDirs);
        System.out.println("[porter]   stock classes: " + stock.size());

        System.out.println("[porter] Step 2: Verifying API-17 smali/baksmali round-trip...");
        Map<String, String> rt = Dex.disassemble(Dex.assemble(stock, 17), 17);
        if (!rt.equals(stock)) {
            throw new IOException("Stock HKMC_GPM tree does not survive smali a / baksmali d -a 17 round-trip");
        }

        System.out.println("[porter] Step 3: Disassembling HomeMap.dex at API 17...");
        Map<String, String> homeMapSmali = Dex.disassemble(Py.readBytes(homeMapDex), 17);
        if (homeMapSmali.isEmpty()) {
            throw new IOException("HomeMap.dex contains no classes");
        }
        for (String path : homeMapSmali.keySet()) {
            if (!path.equals(HOMEMAP_PREFIX + ".smali") && !path.startsWith(HOMEMAP_PREFIX + "$")) {
                throw new IOException("Unexpected non-HomeMap class leaked into HomeMap.dex: " + path);
            }
            if (stock.containsKey(path)) {
                throw new IOException("HomeMap class collides with stock HKMC_GPM class: " + path);
            }
        }
        System.out.println("[porter]   HomeMap classes: " + homeMapSmali.size() + " " + homeMapSmali.keySet());

        System.out.println("[porter] Step 4: Applying 3 deterministic HomeMap hooks to GalReceiver & SensorSource...");
        String galStock = stock.get(GAL_PATH);
        String sensorStock = stock.get(SENSOR_PATH);
        if (galStock == null) throw new IOException("Missing " + GAL_PATH + " in stock HKMC_GPM.odex");
        if (sensorStock == null) throw new IOException("Missing " + SENSOR_PATH + " in stock HKMC_GPM.odex");

        String galPatched = patchGalReceiver(galStock);
        String sensorPatched = patchSensorSource(sensorStock);

        Map<String, String> patchedDelta = new LinkedHashMap<String, String>();
        patchedDelta.put(GAL_PATH, galPatched);
        patchedDelta.put(SENSOR_PATH, sensorPatched);
        patchedDelta.putAll(homeMapSmali);

        System.out.println("[porter] Step 5: Writing intermediate smali pack and converting via Fp.convert (version=1.3)...");
        StringBuilder resBuf = new StringBuilder();
        for (Map.Entry<String, String> e : Arsc.resIds(apk).entrySet()) {
            resBuf.append(e.getKey()).append(' ').append(e.getValue()).append('\n');
        }
        Py.writeText(new File(smaliPackDir, "ref/" + APP + ".res"), resBuf.toString());
        Py.writeBytes(new File(smaliPackDir, "ref/" + APP + ".zip"), Main.zipTree(rt));
        Main.writeTree(new File(smaliPackDir, "patched/" + APP), patchedDelta);
        new File(smaliPackDir, "overrides/" + APP).mkdirs();

        Fp.convert(smaliPackDir, fpOutDir, Collections.singletonList(APP));

        File fpZip = new File(fpOutDir, "fp/" + APP + ".zip");
        File fpIds = new File(fpOutDir, "fp/" + APP + ".ids");
        File deltaFile = new File(fpOutDir, "delta/" + APP + ".delta");
        File refRes = new File(fpOutDir, "ref/" + APP + ".res");
        for (File req : new File[] {fpZip, fpIds, deltaFile, refRes}) {
            if (!req.isFile() || req.length() == 0) {
                throw new IOException("Expected fingerprint pack file missing or empty: " + req);
            }
        }
        System.out.println("[porter]   fp/" + APP + ".zip     : " + fpZip.length() + " bytes");
        System.out.println("[porter]   fp/" + APP + ".ids     : " + fpIds.length() + " bytes");
        System.out.println("[porter]   delta/" + APP + ".delta: " + deltaFile.length() + " bytes");
        System.out.println("[porter]   ref/" + APP + ".res     : " + refRes.length() + " bytes");

        System.out.println("[porter] Step 6: Auditing fingerprint pack for ZERO OEM bytecode...");
        auditZeroOemCode(fpZip, deltaFile, homeMapSmali.size());
        System.out.println("[porter]   zero-OEM-code audit PASSED");

        System.out.println("[porter] Step 7: End-to-end `porter device` verification against local HKMC_GPM.odex...");
        verifyDir.mkdirs();
        File outDz = new File(verifyDir, APP + ".dz");
        File reportJson = new File(verifyDir, APP + "-device-report.json");
        boolean deviceOk = Main.device(fpOutDir, APP, odex, apk, outDz, reportJson, frameworkDirs);
        if (!deviceOk || !outDz.isFile() || outDz.length() == 0) {
            throw new IOException("porter device verification FAILED (see " + reportJson + ")");
        }
        String reportText = Py.readText(reportJson);
        if (!reportText.contains("\"merged\": 3") || !reportText.contains("\"conflicts\": []")
                || !reportText.contains("\"refs_differ\": []")) {
            throw new IOException("Unexpected porter device report:\n" + reportText);
        }
        System.out.println("[porter]   porter device PASSED (merged=3, new_classes=" + homeMapSmali.size()
                + ", conflicts=0, refs_differ=0, dz=" + outDz.length() + " bytes)");

        System.out.println("[porter] Step 8: End-to-end `porter serve` verification (LivePatch protocol)...");
        File serveDex = new File(verifyDir, APP + "-serve.dex");
        File serveReport = new File(verifyDir, APP + "-serve-report.json");
        String serveReq = String.join("\t",
                "port", APP, fpOutDir.getAbsolutePath(),
                odex.getAbsolutePath(), odex.getAbsolutePath(), apk.getAbsolutePath(),
                serveDex.getAbsolutePath(), "1", "-", "-", "0", "100",
                serveReport.getAbsolutePath(), "-", "-", "1");
        String reply = Main.serveOne(serveReq.split("\t", -1), frameworkDirs);
        if (reply == null || !reply.startsWith("ok ") || !serveDex.isFile() || serveDex.length() == 0) {
            throw new IOException("porter serve verification FAILED: reply=" + reply);
        }
        byte[] serveBytes = Py.readBytes(serveDex);
        if (!Dex.whole(serveBytes)) {
            throw new IOException("porter serve output DEX failed Adler-32 / header check");
        }
        System.out.println("[porter]   porter serve PASSED (reply=\"" + reply + "\", dex=" + serveBytes.length + " bytes)");
    }

    private static String patchGalReceiver(String src) throws IOException {
        List<String> lines = new ArrayList<String>(Arrays.asList(src.split("\n", -1)));
        List<String> out = new ArrayList<String>(lines.size() + 8);
        boolean inStart = false, inDoStop = false;
        boolean patchedStart = false, patchedDoStop = false;

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.equals(".method public start()V")) {
                inStart = true;
            } else if (line.startsWith(".method ") && line.endsWith(" doStop(Z)V")) {
                inDoStop = true;
            } else if (line.equals(".end method")) {
                inStart = false;
                inDoStop = false;
            }

            out.add(line);

            if (inStart && line.startsWith("    .registers ")) {
                int regs = Integer.parseInt(line.trim().substring(".registers ".length()).trim());
                if (regs < 3) {
                    throw new IOException("GalReceiver.start() has too few registers (" + regs + ") for wide mNativeGalReceiver");
                }
                if (patchedStart) throw new IOException("Multiple .registers directives in GalReceiver.start()");
                out.add("");
                out.add("    iget-wide v0, p0, Lcom/google/android/projection/protocol/GalReceiver;->mNativeGalReceiver:J");
                out.add("");
                out.add("    invoke-static {p0, v0, v1}, Lcom/google/android/projection/protocol/HomeMap;->start(Lcom/google/android/projection/protocol/GalReceiver;J)V");
                patchedStart = true;
            } else if (inDoStop && line.equals("    invoke-direct {p0}, Lcom/google/android/projection/protocol/GalReceiver;->nativePrepareShutdown()V")) {
                if (patchedDoStop) throw new IOException("Multiple nativePrepareShutdown() calls in GalReceiver.doStop(Z)");
                out.add("");
                out.add("    invoke-static {}, Lcom/google/android/projection/protocol/HomeMap;->stop()V");
                patchedDoStop = true;
            }
        }
        if (!patchedStart) throw new IOException("Failed to locate GalReceiver.start() hook point");
        if (!patchedDoStop) throw new IOException("Failed to locate GalReceiver.doStop(Z) hook point");
        return Py.join("\n", out);
    }

    private static String patchSensorSource(String src) throws IOException {
        List<String> lines = new ArrayList<String>(Arrays.asList(src.split("\n", -1)));
        List<String> out = new ArrayList<String>(lines.size() + 4);
        boolean inReport = false;
        boolean patchedReport = false;

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.equals(".method public reportNightModeData(Z)V")) {
                inReport = true;
            } else if (line.equals(".end method")) {
                inReport = false;
            }

            if (inReport && line.equals("    invoke-direct {p0, p1}, Lcom/google/android/projection/protocol/SensorSource;->nativeReportNightModeData(Z)I")) {
                if (patchedReport) throw new IOException("Multiple nativeReportNightModeData(Z) calls in SensorSource.reportNightModeData(Z)");
                out.add("    invoke-static {p1}, Lcom/google/android/projection/protocol/HomeMap;->night(Z)V");
                out.add("");
                patchedReport = true;
            }
            out.add(line);
        }
        if (!patchedReport) throw new IOException("Failed to locate SensorSource.reportNightModeData(Z) hook point");
        return Py.join("\n", out);
    }

    private static void auditZeroOemCode(File fpZip, File deltaFile, int expectedNewClasses) throws IOException {
        Map<String, String> fpEntries = Main.unzipTree(fpZip);
        if (fpEntries.isEmpty()) throw new IOException("fp zip is empty");
        for (Map.Entry<String, String> e : fpEntries.entrySet()) {
            String[] ls = e.getValue().split("\n", -1);
            for (int i = 0; i < ls.length; i++) {
                String l = ls[i];
                if (BANNED_FP_OPCODES.matcher(l).find()) {
                    throw new IOException("OEM bytecode opcode detected in fp zip " + e.getKey() + ":" + (i + 1) + ": " + l);
                }
            }
        }

        Fp.Delta d = Fp.read(deltaFile);
        int newClasses = 0, modifiedMethods = 0;
        List<String> touched = new ArrayList<String>();
        for (Fp.DCls dc : d.classes) {
            if (dc.text != null) {
                if (!dc.name.startsWith("Lcom/google/android/projection/protocol/HomeMap")) {
                    throw new IOException("Unexpected new class in delta: " + dc.name);
                }
                newClasses++;
                continue;
            }
            if (!dc.name.equals("Lcom/google/android/projection/protocol/GalReceiver;")
                    && !dc.name.equals("Lcom/google/android/projection/protocol/SensorSource;")) {
                throw new IOException("Unexpected modified OEM class in delta: " + dc.name);
            }
            for (Fp.Step st : dc.steps) {
                if (!st.kind.equals("M")) {
                    throw new IOException("Unexpected non-method edit " + st.kind + " in " + dc.name);
                }
                String sig = dc.name + "->" + st.key;
                touched.add(sig);
                modifiedMethods++;
                for (List<String> repl : st.mod.repl) {
                    for (String line : repl) {
                        if (!line.contains("HomeMap;") && !line.contains("mNativeGalReceiver:J")) {
                            throw new IOException("Unexpected OEM code line in delta hunk for " + sig + ": " + line);
                        }
                    }
                }
            }
        }
        if (newClasses != expectedNewClasses) {
            throw new IOException("Expected " + expectedNewClasses + " HomeMap new classes in delta, found " + newClasses);
        }
        if (modifiedMethods != 3) {
            throw new IOException("Expected exactly 3 hooked methods in delta, found " + modifiedMethods + ": " + touched);
        }
    }
}
