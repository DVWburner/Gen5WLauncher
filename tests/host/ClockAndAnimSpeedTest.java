import com.gen5w.launcher.model.AnimSpeedSpec;
import com.gen5w.launcher.model.BackgroundSpec;
import com.gen5w.launcher.model.ClockFormatter;
import com.gen5w.launcher.model.DistanceUnitNormalizer;
import com.gen5w.launcher.model.PanelSpec;
import com.gen5w.launcher.model.ThemePack;
import com.gen5w.launcher.model.WidgetSpec;

import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Host JVM unit test suite for Issue #16:
 *  - Custom Clock Format ({@code clockFormat}/{@code format}, {@code clockUppercase}/{@code uppercase},
 *    single-line rendering, seconds detection, and invalid-pattern safe fallback)
 *  - Speed-Linked Animation Rate ({@code animSpeedKey}, {@code animMinFps}, {@code animMaxFps},
 *    {@code animSpeedRange}, linear interpolation/clamping, 0-FPS pause, 2 ms delay hysteresis,
 *    and {@code speed_mph}/{@code speed_kmh}/{@code speed}/{@code car.speed} unit conversion).
 */
public final class ClockAndAnimSpeedTest {

    public static void main(String[] args) throws Exception {
        testClockFormatValidPatternsAndUppercase();
        testClockFormatInvalidFallbackSafety();
        testClockDefaultModeAndUppercase();
        testClockJsonSchemaAndAliases();
        testAnimSpeedInterpolationClampingAndPause();
        testAnimSpeedDelayAndHysteresis();
        testSpeedUnitConversionAndTelemetryAliases();
        testThemePackAnimSpeedParsingAndDayNight();
        System.out.println("ALL CLOCK FORMAT & SPEED-LINKED ANIMATION TESTS PASSED");
    }

    /** Fixed UTC instant: Wednesday, 2026-10-21 15:07:09 UTC (3:07:09 PM). */
    private static Date fixedUtcDate() {
        Calendar cal = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
        cal.set(2026, Calendar.OCTOBER, 21, 15, 7, 9);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTime();
    }

    private static ClockFormatter utcFormatter(String pattern, boolean uppercase, Locale locale) {
        ClockFormatter fmt = ClockFormatter.create(pattern, uppercase, locale);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt;
    }

    private static void testClockFormatValidPatternsAndUppercase() {
        Date d = fixedUtcDate();

        // Month abbreviation (normal vs uppercase) + single-line hides date line
        ClockFormatter mmm = utcFormatter("MMM", false, Locale.US);
        check(mmm.singleLine && !mmm.fallbackUsed && !mmm.usesSeconds, "MMM metadata mismatch");
        check("Oct".equals(mmm.formatPrimary(d)), "Expected 'Oct', got: " + mmm.formatPrimary(d));
        check(mmm.formatDate(d) == null, "Custom clockFormat must hide secondary date line");

        ClockFormatter mmmUpper = utcFormatter("MMM", true, Locale.US);
        check("OCT".equals(mmmUpper.formatPrimary(d)), "Expected 'OCT', got: " + mmmUpper.formatPrimary(d));
        check(mmmUpper.formatDate(d) == null, "Custom uppercase clockFormat must hide secondary date line");

        // Individual date/time parts (Back to the Future / multi-widget clock boards!)
        check("21".equals(utcFormatter("dd", false, Locale.US).formatPrimary(d)), "dd mismatch");
        check("2026".equals(utcFormatter("yyyy", false, Locale.US).formatPrimary(d)), "yyyy mismatch");
        check("03".equals(utcFormatter("hh", false, Locale.US).formatPrimary(d)), "hh mismatch");
        check("07".equals(utcFormatter("mm", false, Locale.US).formatPrimary(d)), "mm mismatch");
        check("PM".equals(utcFormatter("a", false, Locale.US).formatPrimary(d)), "a mismatch");
        check("WEDNESDAY".equals(utcFormatter("EEEE", true, Locale.US).formatPrimary(d)), "EEEE uppercase mismatch");

        // Seconds detection (unquoted s/S vs quoted literal 'secs')
        ClockFormatter hms = utcFormatter("HH:mm:ss", false, Locale.US);
        check(hms.singleLine && hms.usesSeconds && !hms.fallbackUsed, "HH:mm:ss must detect seconds token");
        check("15:07:09".equals(hms.formatPrimary(d)), "Expected '15:07:09', got: " + hms.formatPrimary(d));
        check(ClockFormatter.patternUsesSeconds("HH:mm:ss.SSS"), "SSS must detect seconds/millis");
        check(!ClockFormatter.patternUsesSeconds("MMM 'secs' dd"), "Quoted 'secs' literal must NOT count as seconds token");
        check(ClockFormatter.patternUsesSeconds("MMM ''s'' dd"), "Escaped quote before real s must detect seconds");
        check(!ClockFormatter.patternUsesSeconds("h:mm a"), "h:mm a has no seconds token");

        System.out.println("ok  ClockFormatter valid SimpleDateFormat patterns, single-line mode, uppercase & seconds detection verified");
    }

    private static void testClockFormatInvalidFallbackSafety() {
        Date d = fixedUtcDate();
        String[] badPatterns = new String[] {
                "INVALID_PATTERN_XYZ",
                "qqq",
                "pp:mm",
                "yyyy 'unterminated literal"
        };
        for (String bad : badPatterns) {
            ClockFormatter fmt = utcFormatter(bad, false, Locale.US);
            check(fmt.fallbackUsed, "Invalid pattern must trigger fallback: " + bad);
            check(fmt.singleLine, "Malformed non-empty clockFormat stays single-line: " + bad);
            check(!fmt.usesSeconds, "Fallback 'h:mm a' has no seconds token");
            check(ClockFormatter.DEFAULT_TIME_PATTERN.equals(fmt.effectivePattern), "Fallback pattern mismatch");
            check("3:07 PM".equals(fmt.formatPrimary(d)), "Fallback formatted value mismatch: " + fmt.formatPrimary(d));
            check(fmt.formatDate(d) == null, "Fallback single-line mode must keep date hidden");
        }
        System.out.println("ok  ClockFormatter malformed SimpleDateFormat patterns fall back safely to 'h:mm a' without crashing");
    }

    private static void testClockDefaultModeAndUppercase() {
        Date d = fixedUtcDate();
        for (String empty : new String[] { null, "", "   " }) {
            ClockFormatter def = utcFormatter(empty, false, Locale.US);
            check(!def.singleLine && !def.fallbackUsed && !def.usesSeconds, "Default mode flags mismatch");
            check("3:07 PM".equals(def.formatPrimary(d)), "Default time mismatch: " + def.formatPrimary(d));
            check("WED, OCT 21".equals(def.formatDate(d)), "Default date mismatch: " + def.formatDate(d));
        }

        // Uppercase in default mode also uppercases lowercase locale AM/PM & date
        ClockFormatter ukLower = utcFormatter("", false, Locale.UK);
        ClockFormatter ukUpper = utcFormatter("", true, Locale.UK);
        String upperPrimary = ukUpper.formatPrimary(d);
        String upperDate = ukUpper.formatDate(d);
        check(upperPrimary.equals(upperPrimary.toUpperCase(Locale.UK)), "Default uppercase primary must be uppercase: " + upperPrimary);
        check(upperDate != null && upperDate.equals(upperDate.toUpperCase(Locale.UK)), "Default uppercase date must be uppercase: " + upperDate);
        check(ukLower.formatDate(d) != null, "Default mode must keep secondary date line");

        System.out.println("ok  ClockFormatter default two-line mode & uppercase behavior verified");
    }

    private static void testClockJsonSchemaAndAliases() throws Exception {
        String json = "{\n"
                + "  \"formatVersion\": 2,\n"
                + "  \"id\": \"clock-schema-test\",\n"
                + "  \"name\": \"Clock Schema Test\",\n"
                + "  \"root\": {\n"
                + "    \"id\": \"r\", \"type\": \"panel\", \"layout\": \"flex_row\",\n"
                + "    \"children\": [\n"
                + "      { \"id\": \"c_canonical\", \"type\": \"clock\", \"clockFormat\": \"MMM\", \"clockUppercase\": true, \"showDate\": true,\n"
                + "        \"style\": { \"textAlign\": \"center\", \"textColor\": \"#FFEEEEEE\" },\n"
                + "        \"day\": { \"style\": { \"textColor\": \"#FF111111\" } } },\n"
                + "      { \"id\": \"c_alias\", \"kind\": \"clock\", \"format\": \"HH:mm:ss\", \"uppercase\": true },\n"
                + "      { \"id\": \"c_precedence\", \"kind\": \"clock\", \"clockFormat\": \"dd\", \"format\": \"yyyy\", \"clockUppercase\": false, \"uppercase\": true },\n"
                + "      { \"id\": \"c_nulls\", \"kind\": \"clock\", \"clockFormat\": null, \"clockUppercase\": null, \"showDate\": null }\n"
                + "    ]\n"
                + "  }\n"
                + "}\n";

        ThemePack pack = ThemePack.fromJson(json, "test", "");
        WidgetSpec cCan = (WidgetSpec) pack.root.children.get(0);
        WidgetSpec cAlias = (WidgetSpec) pack.root.children.get(1);
        WidgetSpec cPrec = (WidgetSpec) pack.root.children.get(2);
        WidgetSpec cNulls = (WidgetSpec) pack.root.children.get(3);

        check("clock".equals(cCan.kind) && "MMM".equals(cCan.clockFormat) && cCan.clockUppercase && cCan.showDate,
                "Canonical clockFormat/clockUppercase mismatch");
        check("center".equals(cCan.style.textAlign), "Clock textAlign must be preserved");
        check(ClockFormatter.create(cCan.clockFormat, cCan.clockUppercase, Locale.US).singleLine,
                "Non-empty clockFormat must force single-line mode even when showDate=true");

        check("HH:mm:ss".equals(cAlias.clockFormat) && cAlias.clockUppercase,
                "Legacy/hand-authored format/uppercase read aliases failed");
        check("dd".equals(cPrec.clockFormat) && !cPrec.clockUppercase,
                "Canonical clockFormat/clockUppercase must take precedence over format/uppercase aliases");
        check("".equals(cNulls.clockFormat) && !cNulls.clockUppercase && cNulls.showDate,
                "Null clock fields must default cleanly (not literal 'null')");

        // Day/night swap preserves clock style overrides
        check(cCan.style.textColor == 0xFFEEEEEE, "Night clock textColor mismatch");
        pack.setDay(true);
        check(cCan.style.textColor == 0xFF111111 && "MMM".equals(cCan.clockFormat) && cCan.clockUppercase,
                "Day clock override / clockFormat preservation mismatch");
        pack.setDay(false);
        check(cCan.style.textColor == 0xFFEEEEEE, "Night clock restore mismatch");

        System.out.println("ok  ThemePack clock JSON schema (clockFormat/format, clockUppercase/uppercase, null-safety & day/night) verified");
    }

    private static void testAnimSpeedInterpolationClampingAndPause() throws Exception {
        // 1. DeLorean 0..88 mph -> 0..30 FPS (0-FPS pause when parked)
        AnimSpeedSpec delorean = new AnimSpeedSpec();
        delorean.speedKey = "speed_mph";
        delorean.minFps = 0f;
        delorean.maxFps = 30f;
        delorean.speedRange = new float[] { 0f, 88f };

        check(delorean.isActive(), "Valid speedKey + range [0,88] must be active");
        expectNear(0f, delorean.computeEffectiveFps(0f, 15f), 0.001f);
        expectNear(0f, delorean.computeEffectiveFps(-5f, 15f), 0.001f);
        expectNear(0f, delorean.computeEffectiveFps(0.1f, 15f), 0.001f); // 0.034 <= 0.05 -> paused cleanly
        expectNear(0f, delorean.computeEffectiveFps(Float.NaN, 15f), 0.001f); // unavailable -> minFps (0f)
        expectNear(15f, delorean.computeEffectiveFps(44f, 15f), 0.01f);
        expectNear(30f, delorean.computeEffectiveFps(88f, 15f), 0.01f);
        expectNear(30f, delorean.computeEffectiveFps(140f, 15f), 0.01f); // clamped at 30 FPS max

        // 2. Non-zero floor [10, 90] -> [4, 24] FPS
        AnimSpeedSpec cruise = new AnimSpeedSpec();
        cruise.speedKey = "speed_mph";
        cruise.minFps = 4f;
        cruise.maxFps = 24f;
        cruise.speedRange = new float[] { 10f, 90f };
        expectNear(4f, cruise.computeEffectiveFps(0f, 15f), 0.01f);
        expectNear(4f, cruise.computeEffectiveFps(10f, 15f), 0.01f);
        expectNear(4f, cruise.computeEffectiveFps(Float.NaN, 15f), 0.01f); // unavailable -> minFps (4f)
        expectNear(14f, cruise.computeEffectiveFps(50f, 15f), 0.01f);
        expectNear(24f, cruise.computeEffectiveFps(90f, 15f), 0.01f);
        expectNear(24f, cruise.computeEffectiveFps(120f, 15f), 0.01f);

        // 3. Invalid/missing range falls back safely to static FPS
        AnimSpeedSpec noRange = new AnimSpeedSpec();
        noRange.speedKey = "speed_mph";
        check(!noRange.isActive(), "Missing range must be inactive");
        expectNear(16f, noRange.computeEffectiveFps(50f, 16f), 0.01f);

        AnimSpeedSpec badRangeReversed = new AnimSpeedSpec();
        badRangeReversed.speedKey = "speed_mph";
        badRangeReversed.speedRange = new float[] { 88f, 0f };
        check(!badRangeReversed.isActive(), "Reversed range [88,0] must be inactive");
        expectNear(18f, badRangeReversed.computeEffectiveFps(44f, 18f), 0.01f);

        AnimSpeedSpec badRangeEqual = new AnimSpeedSpec();
        badRangeEqual.speedKey = "speed_mph";
        badRangeEqual.speedRange = new float[] { 50f, 50f };
        check(!badRangeEqual.isActive(), "Zero-width range [50,50] must be inactive");
        expectNear(12f, badRangeEqual.computeEffectiveFps(50f, 12f), 0.01f);

        // 4. JSON parsing clamps [0,30] / [1,30] & enforces maxFps >= minFps
        org.json.JSONObject extreme = new org.json.JSONObject(
                "{\"animSpeedKey\":\"speed_mph\",\"animMinFps\":-10,\"animMaxFps\":120,\"animSpeedRange\":[0,88]}");
        AnimSpeedSpec parsedExtreme = AnimSpeedSpec.fromJson(extreme);
        expectNear(0f, parsedExtreme.minFps, 0.001f);
        expectNear(30f, parsedExtreme.maxFps, 0.001f);

        org.json.JSONObject invertedFps = new org.json.JSONObject(
                "{\"animSpeedKey\":\"speed_mph\",\"animMinFps\":25,\"animMaxFps\":10,\"animSpeedRange\":[0,88]}");
        AnimSpeedSpec parsedInv = AnimSpeedSpec.fromJson(invertedFps);
        expectNear(25f, parsedInv.minFps, 0.001f);
        expectNear(25f, parsedInv.maxFps, 0.001f);

        org.json.JSONObject zeroMax = new org.json.JSONObject(
                "{\"animSpeedKey\":\"speed_mph\",\"animMinFps\":0,\"animMaxFps\":0,\"animSpeedRange\":[0,88]}");
        AnimSpeedSpec parsedZeroMax = AnimSpeedSpec.fromJson(zeroMax);
        expectNear(0f, parsedZeroMax.minFps, 0.001f);
        expectNear(1f, parsedZeroMax.maxFps, 0.001f);

        org.json.JSONObject omittedFps = new org.json.JSONObject(
                "{\"animSpeedKey\":\"speed_mph\",\"animSpeedRange\":[0,88]}");
        AnimSpeedSpec parsedDef = AnimSpeedSpec.fromJson(omittedFps);
        expectNear(0f, parsedDef.minFps, 0.001f);
        expectNear(30f, parsedDef.maxFps, 0.001f);

        System.out.println("ok  AnimSpeedSpec interpolation, [0,30]/[1,30] clamping, 0-FPS pause & invalid-range fallback verified");
    }

    private static void testAnimSpeedDelayAndHysteresis() {
        check(AnimSpeedSpec.fpsToDelayMs(0f) == 0L, "0 FPS must map to 0L (paused)");
        check(AnimSpeedSpec.fpsToDelayMs(0.05f) == 0L, "0.05 FPS must map to 0L (paused)");
        check(AnimSpeedSpec.fpsToDelayMs(Float.NaN) == 0L, "NaN FPS must map to 0L (paused)");
        check(AnimSpeedSpec.fpsToDelayMs(30f) == 33L, "30 FPS must map to 33L ms");
        check(AnimSpeedSpec.fpsToDelayMs(60f) == 33L, ">30 FPS must remain hard-capped at 33L ms");
        check(AnimSpeedSpec.fpsToDelayMs(15f) == 67L, "15 FPS must map to 67L ms");
        check(AnimSpeedSpec.fpsToDelayMs(10f) == 100L, "10 FPS must map to 100L ms");

        // < 2ms hysteresis skips rescheduling; >= 2ms and pause transitions reschedule immediately
        check(!AnimSpeedSpec.shouldUpdateFrameDelay(67L, 67L), "Identical delay must skip");
        check(!AnimSpeedSpec.shouldUpdateFrameDelay(67L, 68L), "1ms delta must skip (< 2ms hysteresis)");
        check(!AnimSpeedSpec.shouldUpdateFrameDelay(67L, 66L), "-1ms delta must skip (< 2ms hysteresis)");
        check(AnimSpeedSpec.shouldUpdateFrameDelay(67L, 69L), "2ms delta must update");
        check(AnimSpeedSpec.shouldUpdateFrameDelay(0L, 67L), "Paused -> active must update immediately");
        check(AnimSpeedSpec.shouldUpdateFrameDelay(67L, 0L), "Active -> paused must update immediately");
        check(!AnimSpeedSpec.shouldUpdateFrameDelay(0L, 0L), "Paused -> paused must skip");
        check(AnimSpeedSpec.shouldUpdateFrameDelay(-1L, 0L), "Static -> paused must update");
        check(AnimSpeedSpec.shouldUpdateFrameDelay(33L, -1L), "Dynamic -> static must update");

        System.out.println("ok  AnimSpeedSpec frame-delay calculation, 30 FPS cap & 2ms hysteresis verified");
    }

    private static void testSpeedUnitConversionAndTelemetryAliases() {
        // 1. Safe leading-number parsing
        expectNear(42f, AnimSpeedSpec.parseLeadingNumber("42 mph"), 0.001f);
        expectNear(67.5f, AnimSpeedSpec.parseLeadingNumber("67.5"), 0.001f);
        expectNear(-12.25f, AnimSpeedSpec.parseLeadingNumber("  -12.25 km/h"), 0.001f);
        expectNear(3500f, AnimSpeedSpec.parseLeadingNumber("3500rpm"), 0.001f);
        check(Float.isNaN(AnimSpeedSpec.parseLeadingNumber("--")), "-- must parse as NaN");
        check(Float.isNaN(AnimSpeedSpec.parseLeadingNumber("-")), "- must parse as NaN");
        check(Float.isNaN(AnimSpeedSpec.parseLeadingNumber("")), "empty must parse as NaN");
        check(Float.isNaN(AnimSpeedSpec.parseLeadingNumber(null)), "null must parse as NaN");
        check(Float.isNaN(AnimSpeedSpec.parseLeadingNumber("PARK")), "PARK must parse as NaN");

        // 2. Real Gen5W HSCAN telemetry: "speed" is ALWAYS raw km/h regardless of distance.unit
        Map<String, String> usCar = new LinkedHashMap<String, String>();
        usCar.put("speed", "141.622"); // 88.0 mph in km/h
        usCar.put("distance.unit", "mi");
        usCar.put("engine.rpm", "4200");
        expectNear(88.0f, AnimSpeedSpec.resolveTelemetryValue("speed_mph", usCar, true), 0.05f);
        expectNear(141.622f, AnimSpeedSpec.resolveTelemetryValue("speed_kmh", usCar, true), 0.05f);
        expectNear(88.0f, AnimSpeedSpec.resolveTelemetryValue("speed", usCar, false), 0.05f); // distance.unit=mi
        expectNear(88.0f, AnimSpeedSpec.resolveTelemetryValue("car.speed", usCar, false), 0.05f); // falls back to speed
        expectNear(4200f, AnimSpeedSpec.resolveTelemetryValue("engine.rpm", usCar, true), 0.01f);

        Map<String, String> euCar = new LinkedHashMap<String, String>();
        euCar.put("speed", "100");
        euCar.put("distance.unit", "km");
        expectNear((float) (100.0 * DistanceUnitNormalizer.KM_TO_MI),
                AnimSpeedSpec.resolveTelemetryValue("speed_mph", euCar, false), 0.05f);
        expectNear(100.0f, AnimSpeedSpec.resolveTelemetryValue("speed_kmh", euCar, true), 0.05f);
        expectNear(100.0f, AnimSpeedSpec.resolveTelemetryValue("speed", euCar, true), 0.05f); // distance.unit=km wins

        // 3. car.speed with explicit car.speed_unit or distance.unit
        Map<String, String> carSpeedMph = new LinkedHashMap<String, String>();
        carSpeedMph.put("car.speed", "60");
        carSpeedMph.put("car.speed_unit", "mph");
        expectNear(60.0f, AnimSpeedSpec.resolveTelemetryValue("speed_mph", carSpeedMph, false), 0.01f);
        expectNear((float) (60.0 * DistanceUnitNormalizer.MI_TO_KM),
                AnimSpeedSpec.resolveTelemetryValue("speed_kmh", carSpeedMph, false), 0.05f);
        expectNear(60.0f, AnimSpeedSpec.resolveTelemetryValue("speed", carSpeedMph, false), 0.01f);
        expectNear(60.0f, AnimSpeedSpec.resolveTelemetryValue("car.speed", carSpeedMph, false), 0.01f);

        Map<String, String> carSpeedKmh = new LinkedHashMap<String, String>();
        carSpeedKmh.put("car.speed", "100");
        carSpeedKmh.put("car.speed_unit", "km/h");
        expectNear((float) (100.0 * DistanceUnitNormalizer.KM_TO_MI),
                AnimSpeedSpec.resolveTelemetryValue("speed_mph", carSpeedKmh, false), 0.05f);
        expectNear(100.0f, AnimSpeedSpec.resolveTelemetryValue("speed_kmh", carSpeedKmh, false), 0.01f);

        Map<String, String> carSpeedDistMi = new LinkedHashMap<String, String>();
        carSpeedDistMi.put("car.speed", "50");
        carSpeedDistMi.put("distance.unit", "mi");
        expectNear(50.0f, AnimSpeedSpec.resolveTelemetryValue("speed_mph", carSpeedDistMi, false), 0.01f);
        expectNear((float) (50.0 * DistanceUnitNormalizer.MI_TO_KM),
                AnimSpeedSpec.resolveTelemetryValue("speed_kmh", carSpeedDistMi, false), 0.05f);

        // 4. Unit-suffixed strings must convert cleanly without double-conversion
        Map<String, String> suffixedMph = new LinkedHashMap<String, String>();
        suffixedMph.put("speed", "42 mph");
        suffixedMph.put("distance.unit", "mi");
        expectNear(42.0f, AnimSpeedSpec.resolveTelemetryValue("speed_mph", suffixedMph, true), 0.01f);
        expectNear((float) (42.0 * DistanceUnitNormalizer.MI_TO_KM),
                AnimSpeedSpec.resolveTelemetryValue("speed_kmh", suffixedMph, true), 0.05f);
        expectNear(42.0f, AnimSpeedSpec.resolveTelemetryValue("speed", suffixedMph, true), 0.01f);

        Map<String, String> suffixedKmh = new LinkedHashMap<String, String>();
        suffixedKmh.put("speed", "100 km/h");
        expectNear((float) (100.0 * DistanceUnitNormalizer.KM_TO_MI),
                AnimSpeedSpec.resolveTelemetryValue("speed_mph", suffixedKmh, false), 0.05f);
        expectNear(100.0f, AnimSpeedSpec.resolveTelemetryValue("speed_kmh", suffixedKmh, false), 0.01f);

        // 5. Exact key takes priority, and opposite key converts cleanly
        Map<String, String> exactMphOnly = new LinkedHashMap<String, String>();
        exactMphOnly.put("speed_mph", "55");
        expectNear(55.0f, AnimSpeedSpec.resolveTelemetryValue("speed_mph", exactMphOnly, false), 0.01f);
        expectNear((float) (55.0 * DistanceUnitNormalizer.MI_TO_KM),
                AnimSpeedSpec.resolveTelemetryValue("speed_kmh", exactMphOnly, false), 0.05f);

        // 6. End-to-end evaluateFps on US car hitting 88 mph -> 30 FPS, parked -> 0 FPS
        AnimSpeedSpec spec = new AnimSpeedSpec();
        spec.speedKey = "speed_mph";
        spec.minFps = 0f;
        spec.maxFps = 30f;
        spec.speedRange = new float[] { 0f, 88f };
        expectNear(30f, spec.evaluateFps(usCar, true, 15f), 0.05f);

        Map<String, String> parkedCar = new LinkedHashMap<String, String>();
        parkedCar.put("speed", "0");
        parkedCar.put("distance.unit", "mi");
        expectNear(0f, spec.evaluateFps(parkedCar, true, 15f), 0.001f);

        Map<String, String> disconnected = new LinkedHashMap<String, String>();
        disconnected.put("speed", "--");
        expectNear(0f, spec.evaluateFps(disconnected, true, 15f), 0.001f);

        System.out.println("ok  speed_mph / speed_kmh / speed / car.speed / engine.rpm unit conversion & alias resolution verified");
    }

    private static void testThemePackAnimSpeedParsingAndDayNight() throws Exception {
        String json = "{\n"
                + "  \"formatVersion\": 2,\n"
                + "  \"id\": \"bttf-speed-anim-test\",\n"
                + "  \"name\": \"Speed Anim Test\",\n"
                + "  \"background\": {\n"
                + "    \"type\": \"animated_frames\",\n"
                + "    \"framesDir\": \"anim/road_night\",\n"
                + "    \"fps\": 16,\n"
                + "    \"animSpeedKey\": \"speed_mph\",\n"
                + "    \"animMinFps\": 0,\n"
                + "    \"animMaxFps\": 30,\n"
                + "    \"animSpeedRange\": [0, 88],\n"
                + "    \"day\": {\n"
                + "      \"framesDir\": \"anim/road_day\",\n"
                + "      \"animMaxFps\": 24\n"
                + "    }\n"
                + "  },\n"
                + "  \"root\": {\n"
                + "    \"id\": \"r\", \"type\": \"panel\", \"layout\": \"flex_row\",\n"
                + "    \"style\": {\n"
                + "      \"bgAnimAsset\": \"anim/flux_night\",\n"
                + "      \"bgAnimFps\": 12,\n"
                + "      \"animSpeedKey\": \"engine.rpm\",\n"
                + "      \"animMinFps\": 2,\n"
                + "      \"animMaxFps\": 28,\n"
                + "      \"animSpeedRange\": [800, 6500]\n"
                + "    },\n"
                + "    \"day\": {\n"
                + "      \"style\": {\n"
                + "        \"bgAnimAsset\": \"anim/flux_day\"\n"
                + "      }\n"
                + "    },\n"
                + "    \"children\": [\n"
                + "      {\n"
                + "        \"id\": \"w_node_fallback\", \"kind\": \"tile\", \"title\": \"Road\",\n"
                + "        \"animSpeedKey\": \"speed_kmh\", \"animMinFps\": 0, \"animMaxFps\": 25, \"animSpeedRange\": [0, 140],\n"
                + "        \"style\": { \"bgAnimAsset\": \"anim/card\" }\n"
                + "      },\n"
                + "      {\n"
                + "        \"id\": \"w_anim_fallback\", \"kind\": \"image\", \"animIcon\": \"anim/spinner\",\n"
                + "        \"animation\": { \"animSpeedKey\": \"speed_mph\", \"animMinFps\": 1, \"animMaxFps\": 20, \"animSpeedRange\": [0, 60] }\n"
                + "      }\n"
                + "    ]\n"
                + "  }\n"
                + "}\n";

        ThemePack pack = ThemePack.fromJson(json, "test", "");
        BackgroundSpec nightBg = pack.background;
        check(nightBg.animSpeed != null && nightBg.animSpeed.isActive(), "Background animSpeed must be active");
        check("speed_mph".equals(nightBg.animSpeed.speedKey), "Background animSpeedKey mismatch");
        expectNear(0f, nightBg.animSpeed.minFps, 0.001f);
        expectNear(30f, nightBg.animSpeed.maxFps, 0.001f);
        expectNear(88f, nightBg.animSpeed.speedRange[1], 0.001f);

        // Root panel style speed-linked anim
        PanelSpec root = pack.root;
        check(root.hasAnySpeedLinkedAnim(), "Root panel must report hasAnySpeedLinkedAnim");
        check("engine.rpm".equals(root.effectiveAnimSpeed().speedKey), "Root style animSpeedKey mismatch");
        expectNear(2f, root.effectiveAnimSpeed().minFps, 0.001f);
        expectNear(28f, root.effectiveAnimSpeed().maxFps, 0.001f);

        // Node-level & animation-level fallbacks
        WidgetSpec wNode = (WidgetSpec) root.children.get(0);
        WidgetSpec wAnim = (WidgetSpec) root.children.get(1);
        check(wNode.hasAnySpeedLinkedAnim() && "speed_kmh".equals(wNode.effectiveAnimSpeed().speedKey)
                && Math.abs(wNode.effectiveAnimSpeed().maxFps - 25f) < 0.01f,
                "Node-level animSpeed fallback failed");
        check(wAnim.hasAnySpeedLinkedAnim() && "speed_mph".equals(wAnim.effectiveAnimSpeed().speedKey)
                && Math.abs(wAnim.effectiveAnimSpeed().maxFps - 20f) < 0.01f,
                "Animation-level animSpeed fallback failed");

        // Day/night swap preserves inherited animSpeed & applies day overrides
        pack.setDay(true);
        check(!nightBg.visualsEqual(pack.background), "Day background override must not be visualsEqual to night");
        check("anim/road_day".equals(pack.background.framesDir)
                && "speed_mph".equals(pack.background.animSpeed.speedKey)
                && Math.abs(pack.background.animSpeed.maxFps - 24f) < 0.01f
                && Math.abs(pack.background.animSpeed.speedRange[1] - 88f) < 0.01f,
                "Day background animSpeed inheritance/override mismatch");
        check("anim/flux_day".equals(root.style.bgAnimAsset)
                && "engine.rpm".equals(root.effectiveAnimSpeed().speedKey)
                && Math.abs(root.effectiveAnimSpeed().maxFps - 28f) < 0.01f,
                "Day panel style must inherit animSpeed from base style");

        pack.setDay(false);
        check("anim/road_night".equals(pack.background.framesDir)
                && Math.abs(pack.background.animSpeed.maxFps - 30f) < 0.01f,
                "Night background animSpeed restore mismatch");

        System.out.println("ok  ThemePack animSpeed parsing (background, style, node, animation & day/night swap) verified");
    }

    private static void expectNear(float expected, float actual, float eps) {
        if (Float.isNaN(actual) || Math.abs(expected - actual) > eps) {
            throw new AssertionError("TEST FAILED: expected ~" + expected + " (+/- " + eps + "), got " + actual);
        }
    }

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("TEST FAILED: " + msg);
        }
    }
}
