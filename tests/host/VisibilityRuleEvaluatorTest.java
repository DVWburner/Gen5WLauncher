import com.gen5w.launcher.ipc.VisibilityRuleEvaluator;
import com.gen5w.launcher.ipc.VisibilityRuleEvaluator.CompiledRule;
import com.gen5w.launcher.ipc.VisibilityRuleEvaluator.ResolvedValue;
import com.gen5w.launcher.ipc.VisibilityRuleEvaluator.ValueResolver;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Host JVM unit test suite for {@link VisibilityRuleEvaluator} (Issue #10).
 */
public final class VisibilityRuleEvaluatorTest {

    public static void main(String[] args) {
        testBlankAndMalformedAlwaysVisible();
        testBareTruthyAndNegation();
        testNumericComparisonsAndNegatives();
        testRawAndDisplayEquality();
        testBooleanOperatorsAndPrecedence();
        testUnavailableAndDisconnectedSafety();
        testReferencedKeyExtraction();
        testResolverExceptionSafety();
        System.out.println("ALL VISIBILITY RULE EVALUATOR TESTS PASSED");
    }

    private static ValueResolver mapResolver(final Map<String, ResolvedValue> map) {
        return new ValueResolver() {
            @Override
            public ResolvedValue resolve(String key) {
                return map.get(key);
            }
        };
    }

    private static Map<String, ResolvedValue> sampleDrivingState() {
        Map<String, ResolvedValue> m = new LinkedHashMap<String, ResolvedValue>();
        m.put("gear.park", ResolvedValue.of("0", "DRIVE", 0.0, true));
        m.put("moving", ResolvedValue.of("1", "MOVING", 1.0, true));
        m.put("charging", ResolvedValue.of("0", "IDLE", 0.0, true));
        m.put("hv.ready", ResolvedValue.of("1", "READY", 1.0, true));
        m.put("hv.soc", ResolvedValue.of("18", "18%", 18.0, true));
        m.put("speed_mph", ResolvedValue.of("56", "35 mph", 35.0, true));
        m.put("speed", ResolvedValue.of("56", "56 km/h", 56.0, true));
        m.put("outside_temp", ResolvedValue.of("-5.5", "-5.5\u00B0C", -5.5, true));
        m.put("door.any_open", ResolvedValue.of("0", "ALL CLOSED", 0.0, true));
        m.put("door.fl", ResolvedValue.of("1", "OPEN", 1.0, true));
        m.put("climate.on", ResolvedValue.of("1", "ON", 1.0, true));
        m.put("hv.utility_mode", ResolvedValue.of("0", "OFF", 0.0, true));
        m.put("media.playing", ResolvedValue.of("1", "PLAYING", 1.0, true));
        m.put("media.source", ResolvedValue.ofText("CarPlay", "CarPlay"));
        m.put("media.album", ResolvedValue.of("", "", Double.NaN, false));
        m.put("hev.average", ResolvedValue.of("52.4", "52.4 MPG", 52.4, true));
        m.put("engine.drive_mode", ResolvedValue.ofText("N", "N"));
        return m;
    }

    private static void testBlankAndMalformedAlwaysVisible() {
        ValueResolver res = mapResolver(sampleDrivingState());
        String[] safeTrueCases = new String[] {
                null,
                "",
                "   \t\n ",
                "(((",
                "gear.park ==",
                "== 1",
                "speed_mph >= ",
                "gear.park = 1",
                "gear.park & moving",
                "gear.park | moving",
                "gear.park == 'unterminated",
                "gear.park == \"unterminated",
                "speed_mph >= 30mph",
                "gear..park == 1",
                "gear. == 1",
                "()",
                "AND gear.park",
                "gear.park OR",
                "gear.park moving",
                "speed_mph @ 30",
                "!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!gear.park" // exceeds max nesting depth
        };
        for (String expr : safeTrueCases) {
            CompiledRule compiled = VisibilityRuleEvaluator.compile(expr);
            check(compiled.evaluate(res), "Blank/malformed rule must default to visible (true): " + expr);
            check(VisibilityRuleEvaluator.evaluate(expr, res), "One-shot must default to visible (true): " + expr);
        }
        check(VisibilityRuleEvaluator.compile("").isValid(), "Blank rule is valid");
        check(!VisibilityRuleEvaluator.compile("gear.park ==").isValid(), "Malformed rule should report isValid()==false");
        System.out.println("ok  Blank & malformed expressions fail safe to true (visible) without throwing");
    }

    private static void testBareTruthyAndNegation() {
        Map<String, ResolvedValue> m = sampleDrivingState();
        ValueResolver res = mapResolver(m);

        check(!VisibilityRuleEvaluator.evaluate("gear.park", res), "gear.park=0 must be falsy");
        check(VisibilityRuleEvaluator.evaluate("!gear.park", res), "!gear.park must be true when driving");
        check(VisibilityRuleEvaluator.evaluate("NOT gear.park", res), "NOT gear.park must be true when driving");
        check(VisibilityRuleEvaluator.evaluate("not gear.park", res), "case-insensitive not must work");
        check(!VisibilityRuleEvaluator.evaluate("!!gear.park", res), "double negation !!gear.park");
        check(VisibilityRuleEvaluator.evaluate("moving", res), "moving=1 must be truthy");
        check(!VisibilityRuleEvaluator.evaluate("charging", res), "charging=0 must be falsy");
        check(!VisibilityRuleEvaluator.evaluate("door.any_open", res), "door.any_open=0 must be falsy");
        check(VisibilityRuleEvaluator.evaluate("media.playing", res), "media.playing=1 must be truthy");
        check(VisibilityRuleEvaluator.evaluate("climate.on", res), "climate.on=1 must be truthy");
        check(VisibilityRuleEvaluator.evaluate("true", res), "true literal must be true");
        check(!VisibilityRuleEvaluator.evaluate("false", res), "false literal must be false");
        check(!VisibilityRuleEvaluator.evaluate("!true", res), "!true must be false");
        check(VisibilityRuleEvaluator.evaluate("!false", res), "!false must be true");

        // Switch to parked & charging
        m.put("gear.park", ResolvedValue.of("1", "PARK", 1.0, true));
        m.put("charging", ResolvedValue.of("1", "CHARGING", 1.0, true));
        check(VisibilityRuleEvaluator.evaluate("gear.park", res), "gear.park=1 must be truthy");
        check(!VisibilityRuleEvaluator.evaluate("!gear.park", res), "!gear.park must be false when parked");
        check(VisibilityRuleEvaluator.evaluate("charging", res), "charging=1 must be truthy");
        check(!VisibilityRuleEvaluator.evaluate("hv.utility_mode", res), "hv.utility_mode=0 must be falsy");
        check(!VisibilityRuleEvaluator.evaluate("hv.utility_mode == ON", res), "hv.utility_mode == ON must be false when OFF");
        check(VisibilityRuleEvaluator.evaluate("hv.utility_mode == OFF", res), "hv.utility_mode == OFF must be true when OFF");
        m.put("hv.utility_mode", ResolvedValue.of("1", "ON", 1.0, true));
        check(VisibilityRuleEvaluator.evaluate("hv.utility_mode", res), "hv.utility_mode=1 must be truthy");
        check(VisibilityRuleEvaluator.evaluate("hv.utility_mode == ON", res), "hv.utility_mode == ON must be true when ON");
        check(!VisibilityRuleEvaluator.evaluate("hv.utility_mode == OFF", res), "hv.utility_mode == OFF must be false when ON");
        System.out.println("ok  Bare truthy checks and ! / NOT negation verified");
    }

    private static void testNumericComparisonsAndNegatives() {
        ValueResolver res = mapResolver(sampleDrivingState());

        check(VisibilityRuleEvaluator.evaluate("speed_mph >= 30", res), "35 >= 30");
        check(VisibilityRuleEvaluator.evaluate("speed_mph >= 35", res), "35 >= 35");
        check(!VisibilityRuleEvaluator.evaluate("speed_mph > 35", res), "!(35 > 35)");
        check(VisibilityRuleEvaluator.evaluate("speed_mph > 34.9", res), "35 > 34.9");
        check(VisibilityRuleEvaluator.evaluate("speed_mph <= 35", res), "35 <= 35");
        check(VisibilityRuleEvaluator.evaluate("speed_mph < 40", res), "35 < 40");
        check(!VisibilityRuleEvaluator.evaluate("speed_mph < 35", res), "!(35 < 35)");
        check(VisibilityRuleEvaluator.evaluate("speed_mph == 35", res), "35 == 35");
        check(VisibilityRuleEvaluator.evaluate("speed_mph == 35.0", res), "35 == 35.0");
        check(VisibilityRuleEvaluator.evaluate("speed_mph != 0", res), "35 != 0");
        check(VisibilityRuleEvaluator.evaluate("hv.soc < 20", res), "18 < 20");
        check(VisibilityRuleEvaluator.evaluate("outside_temp < 0", res), "-5.5 < 0");
        check(VisibilityRuleEvaluator.evaluate("outside_temp <= -5.5", res), "-5.5 <= -5.5");
        check(VisibilityRuleEvaluator.evaluate("outside_temp == -5.5", res), "-5.5 == -5.5");
        check(VisibilityRuleEvaluator.evaluate("outside_temp > -10", res), "-5.5 > -10");
        check(VisibilityRuleEvaluator.evaluate("hev.average >= 50.0", res), "52.4 >= 50.0");
        System.out.println("ok  Numeric comparisons (int, float, negative, boundary tolerance) verified");
    }

    private static void testRawAndDisplayEquality() {
        Map<String, ResolvedValue> m = sampleDrivingState();
        ValueResolver res = mapResolver(m);

        // Numeric + string + unquoted keyword comparisons on the same sensor
        check(VisibilityRuleEvaluator.evaluate("gear.park == 0", res), "gear.park == 0");
        check(VisibilityRuleEvaluator.evaluate("gear.park == 'DRIVE'", res), "gear.park == 'DRIVE'");
        check(VisibilityRuleEvaluator.evaluate("gear.park == \"drive\"", res), "case-insensitive quoted string");
        check(VisibilityRuleEvaluator.evaluate("gear.park == DRIVE", res), "unquoted state keyword DRIVE");
        check(VisibilityRuleEvaluator.evaluate("gear.park != PARK", res), "unquoted state keyword != PARK");
        check(VisibilityRuleEvaluator.evaluate("gear.park == false", res), "gear.park == false");
        check(VisibilityRuleEvaluator.evaluate("gear.park != true", res), "gear.park != true");

        m.put("gear.park", ResolvedValue.of("1", "PARK", 1.0, true));
        check(VisibilityRuleEvaluator.evaluate("gear.park == 1", res), "gear.park == 1");
        check(VisibilityRuleEvaluator.evaluate("gear.park == 'PARK'", res), "gear.park == 'PARK'");
        check(VisibilityRuleEvaluator.evaluate("gear.park == PARK", res), "gear.park == PARK");
        check(VisibilityRuleEvaluator.evaluate("gear.park == true", res), "gear.park == true");

        check(VisibilityRuleEvaluator.evaluate("door.fl == OPEN", res), "door.fl == OPEN");
        check(VisibilityRuleEvaluator.evaluate("door.fl == 'OPEN'", res), "door.fl == 'OPEN'");
        check(VisibilityRuleEvaluator.evaluate("door.fl == 1", res), "door.fl == 1");
        check(VisibilityRuleEvaluator.evaluate("climate.on == ON", res), "climate.on == ON");
        check(VisibilityRuleEvaluator.evaluate("climate.on != OFF", res), "climate.on != OFF");
        check(VisibilityRuleEvaluator.evaluate("charging == IDLE", res), "charging == IDLE");
        check(VisibilityRuleEvaluator.evaluate("hv.ready == READY", res), "hv.ready == READY");
        check(VisibilityRuleEvaluator.evaluate("media.source == 'CarPlay'", res), "media.source == 'CarPlay'");
        check(VisibilityRuleEvaluator.evaluate("media.source == CarPlay", res), "media.source == CarPlay unquoted");
        check(VisibilityRuleEvaluator.evaluate("media.source != 'Spotify'", res), "media.source != 'Spotify'");

        // Switch charging on
        m.put("charging", ResolvedValue.of("1", "CHARGING", 1.0, true));
        check(VisibilityRuleEvaluator.evaluate("charging == CHARGING", res), "charging == CHARGING");
        check(VisibilityRuleEvaluator.evaluate("charging == 'CHARGING'", res), "charging == 'CHARGING'");

        // ICE / N-Series drive mode rules
        check(VisibilityRuleEvaluator.evaluate("engine.drive_mode == 'N'", res), "engine.drive_mode == 'N'");
        check(VisibilityRuleEvaluator.evaluate("engine.drive_mode == N", res), "engine.drive_mode == N unquoted");
        check(!VisibilityRuleEvaluator.evaluate("engine.drive_mode == 'SPORT'", res), "engine.drive_mode != 'SPORT'");
        m.put("engine.drive_mode", ResolvedValue.ofText("CUSTOM 1", "CUSTOM 1"));
        check(VisibilityRuleEvaluator.evaluate("engine.drive_mode == 'CUSTOM 1'", res), "engine.drive_mode == 'CUSTOM 1'");
        check(!VisibilityRuleEvaluator.evaluate("engine.drive_mode == 'N'", res), "CUSTOM 1 != N");
        System.out.println("ok  Raw, display, quoted, boolean, and unquoted state keyword equality verified");
    }

    private static void testBooleanOperatorsAndPrecedence() {
        ValueResolver res = mapResolver(sampleDrivingState());
        // AND binds tighter than OR: false && false || true -> true; true || false && false -> true
        check(VisibilityRuleEvaluator.evaluate("gear.park && charging || moving", res),
                "(false && false) || true == true");
        check(VisibilityRuleEvaluator.evaluate("moving || gear.park && charging", res),
                "true || (false && false) == true");
        check(!VisibilityRuleEvaluator.evaluate("(moving || gear.park) && charging", res),
                "(true || false) && false == false");
        check(VisibilityRuleEvaluator.evaluate("(!gear.park AND speed_mph >= 30) OR charging", res),
                "Keyword AND/OR with parentheses");
        check(VisibilityRuleEvaluator.evaluate("NOT (gear.park OR charging) AND hv.soc < 20", res),
                "NOT (...) AND comparison");
        check(VisibilityRuleEvaluator.evaluate("hv.soc < 20 && !charging && moving", res),
                "Chained AND");
        check(!VisibilityRuleEvaluator.evaluate("hv.soc > 80 || charging || gear.park", res),
                "Chained OR all false");
        System.out.println("ok  Logical operator precedence (||/OR, &&/AND, !/NOT, parentheses) verified");
    }

    private static void testUnavailableAndDisconnectedSafety() {
        Map<String, ResolvedValue> m = new LinkedHashMap<String, ResolvedValue>();
        m.put("gear.park", ResolvedValue.UNAVAILABLE);
        m.put("speed_mph", ResolvedValue.UNAVAILABLE);
        ValueResolver res = mapResolver(m);

        // Missing or "--" sensors must NOT match numeric ranges, state words, or bare truthy!
        check(!VisibilityRuleEvaluator.evaluate("gear.park", res), "Unavailable key must be falsy");
        check(!VisibilityRuleEvaluator.evaluate("charging", res), "Absent key must be falsy");
        check(!VisibilityRuleEvaluator.evaluate("charging == CHARGING", res),
                "Absent charging must NEVER accidentally equal CHARGING literal!");
        check(!VisibilityRuleEvaluator.evaluate("gear.park == PARK", res), "Unavailable gear.park != PARK");
        check(!VisibilityRuleEvaluator.evaluate("gear.park == 1", res), "Unavailable gear.park != 1");
        check(!VisibilityRuleEvaluator.evaluate("gear.park == 0", res), "Unavailable gear.park != 0");
        check(!VisibilityRuleEvaluator.evaluate("speed_mph >= 0", res), "Unavailable speed_mph >= 0 must be false");
        check(!VisibilityRuleEvaluator.evaluate("speed_mph <= 100", res), "Unavailable speed_mph <= 100 must be false");
        check(VisibilityRuleEvaluator.evaluate("gear.park != PARK", res), "Unavailable gear.park != PARK is true");
        check(VisibilityRuleEvaluator.evaluate("!charging", res), "!absent is true");
        System.out.println("ok  Unavailable / disconnected telemetry edge cases verified");
    }

    private static void testReferencedKeyExtraction() {
        Set<String> keys = VisibilityRuleEvaluator.extractKeys(
                "(gear.park == PARK || charging == CHARGING) && speed_mph < 5 && !door.any_open && hv.soc < 20");
        check(keys.contains("gear.park"), "Expected gear.park in referenced keys");
        check(keys.contains("charging"), "Expected charging in referenced keys");
        check(keys.contains("speed_mph"), "Expected speed_mph in referenced keys");
        check(keys.contains("door.any_open"), "Expected door.any_open in referenced keys");
        check(keys.contains("hv.soc"), "Expected hv.soc in referenced keys");
        check(!keys.contains("PARK"), "State literal PARK must NOT be extracted as a telemetry key");
        check(!keys.contains("CHARGING"), "State literal CHARGING must NOT be extracted as a telemetry key");
        Set<String> dmKeys = VisibilityRuleEvaluator.extractKeys("engine.drive_mode == N || engine.drive_mode == SPORT");
        check(dmKeys.contains("engine.drive_mode"), "Expected engine.drive_mode in referenced keys");
        check(!dmKeys.contains("N"), "State literal N must NOT be extracted as a telemetry key");
        check(!dmKeys.contains("SPORT"), "State literal SPORT must NOT be extracted as a telemetry key");
        check(VisibilityRuleEvaluator.extractKeys("invalid ===").isEmpty(), "Invalid rule extracts no keys");
        System.out.println("ok  Telemetry key extraction from visibleWhen rules verified");
    }

    private static void testResolverExceptionSafety() {
        ValueResolver exploding = new ValueResolver() {
            @Override
            public ResolvedValue resolve(String key) {
                throw new RuntimeException("simulated bus failure");
            }
        };
        check(VisibilityRuleEvaluator.evaluate("gear.park == PARK", exploding),
                "Resolver exception must fail safe to true (visible) and never crash UI thread");
        check(!VisibilityRuleEvaluator.evaluate("gear.park", null),
                "Null resolver must never throw and unavailable gear.park is falsy");
        check(VisibilityRuleEvaluator.evaluate("!gear.park", null),
                "Null resolver !gear.park must be true");
        System.out.println("ok  Null / throwing ValueResolver safety verified");
    }

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("TEST FAILED: " + msg);
        }
    }
}
