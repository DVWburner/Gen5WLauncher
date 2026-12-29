package com.gen5w.launcher.ipc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure-Java, zero-reflection, KitKat API 19 safe recursive-descent expression parser
 * and evaluator for conditional widget/panel visibility rules ({@code visibleWhen}).
 *
 * <p>Supported syntax (lowest to highest precedence):
 * <ul>
 *   <li>Logical OR: {@code ||}, {@code OR} (case-insensitive)</li>
 *   <li>Logical AND: {@code &&}, {@code AND} (case-insensitive)</li>
 *   <li>Logical NOT: {@code !}, {@code NOT} (case-insensitive)</li>
 *   <li>Grouping: {@code (...)}</li>
 *   <li>Comparisons: {@code ==}, {@code !=}, {@code >=}, {@code <=}, {@code >}, {@code <}</li>
 *   <li>Literals: numbers (int/float/negative), quoted strings ({@code 'PARK'}, {@code "DRIVE"}),
 *       booleans ({@code true}, {@code false}), and unquoted state literals ({@code PARK},
 *       {@code DRIVE}, {@code ON}, {@code OFF}, {@code OPEN}, {@code CLOSED}, {@code CHARGING},
 *       {@code IDLE}, {@code READY}, etc.)</li>
 *   <li>Telemetry identifiers: e.g. {@code gear.park}, {@code speed_mph}, {@code hv.soc},
 *       {@code charging}, {@code moving}, {@code door.any_open}</li>
 * </ul>
 *
 * <p>Safety invariant: blank rules, malformed syntax, or runtime resolution failures
 * ALWAYS evaluate to {@code true} (visible) and NEVER throw on the UI thread.
 */
public final class VisibilityRuleEvaluator {
    private static final double EPSILON_EQ = 1e-6;
    private static final double EPSILON_ZERO = 1e-9;
    private static final int MAX_EXPRESSION_LENGTH = 2048;
    private static final int MAX_DEPTH = 32;

    private VisibilityRuleEvaluator() {
    }

    /**
     * Normalized telemetry lookup result exposing raw bus value, human-readable display value,
     * and numeric value (when parseable) so rules like {@code gear.park == 1},
     * {@code gear.park == 'PARK'}, {@code speed_mph >= 30}, and {@code !gear.park} all work naturally.
     */
    public static final class ResolvedValue {
        public static final ResolvedValue UNAVAILABLE = new ResolvedValue("--", "--", Double.NaN, false, false);

        public final String raw;
        public final String display;
        public final double numeric;
        public final boolean hasNumeric;
        public final boolean available;

        public ResolvedValue(String raw, String display, double numeric, boolean hasNumeric, boolean available) {
            this.raw = raw == null ? "" : raw.trim();
            this.display = display == null ? "" : display.trim();
            this.numeric = hasNumeric && !Double.isNaN(numeric) && !Double.isInfinite(numeric) ? numeric : Double.NaN;
            this.hasNumeric = hasNumeric && !Double.isNaN(this.numeric);
            this.available = available;
        }

        public static ResolvedValue of(String raw, String display, double numeric, boolean hasNumeric) {
            String r = raw == null ? "" : raw.trim();
            String d = display == null ? "" : display.trim();
            boolean validNum = hasNumeric && !Double.isNaN(numeric) && !Double.isInfinite(numeric);
            boolean avail = validNum || (!isUnavailableToken(r) && !r.isEmpty()) || (!isUnavailableToken(d) && !d.isEmpty());
            if (!avail) {
                return UNAVAILABLE;
            }
            return new ResolvedValue(r, d, numeric, validNum, true);
        }

        public static ResolvedValue ofNumeric(double value, String raw, String display) {
            if (Double.isNaN(value) || Double.isInfinite(value)) {
                return of(raw, display, Double.NaN, false);
            }
            String r = (raw == null || raw.trim().isEmpty()) ? formatNumber(value) : raw.trim();
            String d = (display == null || display.trim().isEmpty()) ? r : display.trim();
            return new ResolvedValue(r, d, value, true, true);
        }

        public static ResolvedValue ofText(String raw, String display) {
            String r = raw == null ? "" : raw.trim();
            String d = display == null ? "" : display.trim();
            double parsed = parseDoubleOrNaN(r);
            boolean hasNum = !Double.isNaN(parsed);
            return of(r, d, parsed, hasNum);
        }

        public boolean isTruthy() {
            if (!available) {
                return false;
            }
            if (hasNumeric) {
                return Math.abs(numeric) > EPSILON_ZERO;
            }
            if (!raw.isEmpty() && !isUnavailableToken(raw)) {
                return !isFalsyString(raw);
            }
            if (!display.isEmpty() && !isUnavailableToken(display)) {
                return !isFalsyString(display);
            }
            return false;
        }
    }

    /** Callback used during evaluation to look up a telemetry key. Returning null treats the identifier as an unquoted string literal. */
    public interface ValueResolver {
        ResolvedValue resolve(String key);
    }

    /** Pre-compiled immutable AST for allocation-free evaluation on every telemetry tick. */
    public static final class CompiledRule {
        public static final CompiledRule ALWAYS_VISIBLE = new CompiledRule(null, Collections.<String>emptySet(), true, true);
        private static final CompiledRule INVALID_FALLBACK = new CompiledRule(null, Collections.<String>emptySet(), false, true);

        private final ExprNode root;
        private final Set<String> referencedKeys;
        private final boolean valid;
        private final boolean alwaysVisible;

        private CompiledRule(ExprNode root, Set<String> referencedKeys, boolean valid, boolean alwaysVisible) {
            this.root = root;
            this.referencedKeys = referencedKeys;
            this.valid = valid;
            this.alwaysVisible = alwaysVisible;
        }

        public boolean isValid() {
            return valid;
        }

        public boolean isAlwaysVisible() {
            return alwaysVisible;
        }

        /** Returns candidate telemetry keys referenced by this rule (excludes known state literals). */
        public Set<String> getReferencedKeys() {
            return referencedKeys;
        }

        /** Evaluates the compiled rule safely. Never throws; defaults to {@code true} on any error. */
        public boolean evaluate(ValueResolver resolver) {
            if (alwaysVisible || root == null) {
                return true;
            }
            try {
                return root.evalBool(resolver);
            } catch (Throwable ignored) {
                return true;
            }
        }
    }

    /** Compiles a {@code visibleWhen} rule once for repeated evaluation on telemetry ticks. */
    public static CompiledRule compile(String expression) {
        if (expression == null) {
            return CompiledRule.ALWAYS_VISIBLE;
        }
        String trimmed = expression.trim();
        if (trimmed.isEmpty()) {
            return CompiledRule.ALWAYS_VISIBLE;
        }
        if (trimmed.length() > MAX_EXPRESSION_LENGTH) {
            return CompiledRule.INVALID_FALLBACK;
        }
        try {
            List<Token> tokens = tokenize(trimmed);
            if (tokens == null || tokens.isEmpty()) {
                return CompiledRule.INVALID_FALLBACK;
            }
            Parser parser = new Parser(tokens);
            ExprNode root = parser.parseExpression();
            if (root == null || !parser.isAtEnd()) {
                return CompiledRule.INVALID_FALLBACK;
            }
            Set<String> keys = new LinkedHashSet<String>();
            root.collectKeys(keys);
            return new CompiledRule(root, Collections.unmodifiableSet(keys), true, false);
        } catch (Throwable ignored) {
            return CompiledRule.INVALID_FALLBACK;
        }
    }

    /** One-shot compile + evaluate convenience method. Never throws; blank/invalid defaults to {@code true}. */
    public static boolean evaluate(String expression, ValueResolver resolver) {
        return compile(expression).evaluate(resolver);
    }

    /** Extracts candidate telemetry keys referenced by a valid rule (empty if blank or invalid). */
    public static Set<String> extractKeys(String expression) {
        return compile(expression).getReferencedKeys();
    }

    /** Returns true if an unquoted identifier matches a well-known state/status word rather than a telemetry key. */
    public static boolean isKnownStateLiteral(String ident) {
        if (ident == null || ident.isEmpty()) {
            return false;
        }
        // Real telemetry keys contain dots or underscores or are lowercase; known state words
        // are single-word status labels (e.g. PARK, DRIVE, ON, OFF, CHARGING, OPEN, CLOSED, etc.).
        if (ident.indexOf('.') >= 0 || ident.indexOf('_') >= 0) {
            return false;
        }
        String upper = ident.toUpperCase(Locale.US);
        // Require uppercase (or Title Case with at least one uppercase letter) for words that collide
        // with telemetry key names such as "charging" or "moving"!
        if (ident.equals(ident.toLowerCase(Locale.US))) {
            // Lowercase single words that are NEVER telemetry keys:
            return "park".equals(ident)
                    || "drive".equals(ident)
                    || "on".equals(ident)
                    || "off".equals(ident)
                    || "open".equals(ident)
                    || "closed".equals(ident)
                    || "idle".equals(ident)
                    || "ready".equals(ident)
                    || "standby".equals(ident)
                    || "stopped".equals(ident)
                    || "locked".equals(ident)
                    || "unlocked".equals(ident)
                    || "playing".equals(ident)
                    || "paused".equals(ident)
                    || "muted".equals(ident)
                    || "active".equals(ident)
                    || "ok".equals(ident)
                    || "low".equals(ident)
                    || "med".equals(ident)
                    || "high".equals(ident)
                    || "fault".equals(ident)
                    || "lo".equals(ident)
                    || "hi".equals(ident)
                    || "auto".equals(ident)
                    || "day".equals(ident)
                    || "night".equals(ident)
                    || "phone".equals(ident)
                    || "car".equals(ident)
                    || "none".equals(ident);
        }
        return "PARK".equals(upper)
                || "DRIVE".equals(upper)
                || "ON".equals(upper)
                || "OFF".equals(upper)
                || "OPEN".equals(upper)
                || "CLOSED".equals(upper)
                || "CHARGING".equals(upper)
                || "IDLE".equals(upper)
                || "READY".equals(upper)
                || "STANDBY".equals(upper)
                || "MOVING".equals(upper)
                || "STOPPED".equals(upper)
                || "LOCKED".equals(upper)
                || "UNLOCKED".equals(upper)
                || "PLAYING".equals(upper)
                || "PAUSED".equals(upper)
                || "MUTED".equals(upper)
                || "ACTIVE".equals(upper)
                || "OK".equals(upper)
                || "LOW".equals(upper)
                || "MED".equals(upper)
                || "HIGH".equals(upper)
                || "FAULT".equals(upper)
                || "LO".equals(upper)
                || "HI".equals(upper)
                || "AUTO".equals(upper)
                || "NORMAL".equals(upper)
                || "SPORT".equals(upper)
                || "ECO".equals(upper)
                || "N".equals(upper)
                || "DAY".equals(upper)
                || "NIGHT".equals(upper)
                || "PHONE".equals(upper)
                || "CAR".equals(upper)
                || "NONE".equals(upper);
    }

    static boolean isUnavailableToken(String s) {
        if (s == null) return true;
        String t = s.trim();
        return t.isEmpty() || "--".equals(t) || "-".equals(t);
    }

    static boolean isFalsyString(String s) {
        if (s == null) return true;
        String low = s.trim().toLowerCase(Locale.US);
        return low.isEmpty()
                || "0".equals(low)
                || "0.0".equals(low)
                || "false".equals(low)
                || "off".equals(low)
                || "no".equals(low)
                || "--".equals(low)
                || "-".equals(low)
                || "none".equals(low)
                || "idle".equals(low)
                || "stopped".equals(low)
                || "closed".equals(low)
                || "all closed".equals(low)
                || "paused".equals(low)
                || "standby".equals(low)
                || "released".equals(low)
                || "unlocked".equals(low);
    }

    private static double parseDoubleOrNaN(String s) {
        if (s == null || s.isEmpty() || "--".equals(s) || "-".equals(s)) {
            return Double.NaN;
        }
        try {
            double v = Double.parseDouble(s);
            return Double.isNaN(v) || Double.isInfinite(v) ? Double.NaN : v;
        } catch (NumberFormatException ignored) {
            return Double.NaN;
        }
    }

    private static String formatNumber(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9 && Math.abs(v) < 1e15) {
            return String.valueOf(Math.round(v));
        }
        return String.valueOf(v);
    }

    // ---- Tokenizer ----

    private enum TokenType {
        OR, AND, NOT,
        LPAREN, RPAREN,
        EQ, NEQ, GTE, LTE, GT, LT,
        NUMBER, STRING, BOOL, IDENT
    }

    private static final class Token {
        final TokenType type;
        final String text;
        final double numValue;
        final boolean boolValue;

        Token(TokenType type, String text) {
            this(type, text, Double.NaN, false);
        }

        Token(TokenType type, String text, double numValue, boolean boolValue) {
            this.type = type;
            this.text = text;
            this.numValue = numValue;
            this.boolValue = boolValue;
        }
    }

    private static List<Token> tokenize(String src) {
        List<Token> out = new ArrayList<Token>();
        int len = src.length();
        int i = 0;
        while (i < len) {
            char c = src.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (c == '(') {
                out.add(new Token(TokenType.LPAREN, "("));
                i++;
                continue;
            }
            if (c == ')') {
                out.add(new Token(TokenType.RPAREN, ")"));
                i++;
                continue;
            }
            if (c == '|') {
                if (i + 1 < len && src.charAt(i + 1) == '|') {
                    out.add(new Token(TokenType.OR, "||"));
                    i += 2;
                    continue;
                }
                return null;
            }
            if (c == '&') {
                if (i + 1 < len && src.charAt(i + 1) == '&') {
                    out.add(new Token(TokenType.AND, "&&"));
                    i += 2;
                    continue;
                }
                return null;
            }
            if (c == '!') {
                if (i + 1 < len && src.charAt(i + 1) == '=') {
                    out.add(new Token(TokenType.NEQ, "!="));
                    i += 2;
                } else {
                    out.add(new Token(TokenType.NOT, "!"));
                    i++;
                }
                continue;
            }
            if (c == '=') {
                if (i + 1 < len && src.charAt(i + 1) == '=') {
                    out.add(new Token(TokenType.EQ, "=="));
                    i += 2;
                    continue;
                }
                return null;
            }
            if (c == '>') {
                if (i + 1 < len && src.charAt(i + 1) == '=') {
                    out.add(new Token(TokenType.GTE, ">="));
                    i += 2;
                } else {
                    out.add(new Token(TokenType.GT, ">"));
                    i++;
                }
                continue;
            }
            if (c == '<') {
                if (i + 1 < len && src.charAt(i + 1) == '=') {
                    out.add(new Token(TokenType.LTE, "<="));
                    i += 2;
                } else {
                    out.add(new Token(TokenType.LT, "<"));
                    i++;
                }
                continue;
            }
            if (c == '\'' || c == '"') {
                char quote = c;
                i++;
                StringBuilder sb = new StringBuilder();
                boolean closed = false;
                while (i < len) {
                    char ch = src.charAt(i);
                    if (ch == '\\' && i + 1 < len) {
                        sb.append(src.charAt(i + 1));
                        i += 2;
                        continue;
                    }
                    if (ch == quote) {
                        closed = true;
                        i++;
                        break;
                    }
                    sb.append(ch);
                    i++;
                }
                if (!closed) {
                    return null;
                }
                out.add(new Token(TokenType.STRING, sb.toString()));
                continue;
            }
            // Number literal (including optional leading '-' followed by digit or '.digit')
            if (isDigit(c) || (c == '-' && i + 1 < len && (isDigit(src.charAt(i + 1))
                    || (src.charAt(i + 1) == '.' && i + 2 < len && isDigit(src.charAt(i + 2)))))) {
                int start = i;
                if (c == '-') {
                    i++;
                }
                boolean seenDot = false;
                boolean seenDigit = false;
                while (i < len) {
                    char ch = src.charAt(i);
                    if (isDigit(ch)) {
                        seenDigit = true;
                        i++;
                    } else if (ch == '.' && !seenDot) {
                        seenDot = true;
                        i++;
                    } else {
                        break;
                    }
                }
                // Reject trailing identifier characters glued directly onto a number (e.g., "30mph")
                if (!seenDigit || (i < len && isIdentPart(src.charAt(i)))) {
                    return null;
                }
                String numStr = src.substring(start, i);
                double val = parseDoubleOrNaN(numStr);
                if (Double.isNaN(val)) {
                    return null;
                }
                out.add(new Token(TokenType.NUMBER, numStr, val, false));
                continue;
            }
            // Identifier or keyword (AND / OR / NOT / true / false / telemetry key / state literal)
            if (isIdentStart(c)) {
                int start = i;
                i++;
                while (i < len && isIdentPart(src.charAt(i))) {
                    i++;
                }
                String word = src.substring(start, i);
                // Reject trailing dot like "gear." or double dot "gear..park"
                if (word.endsWith(".") || word.contains("..")) {
                    return null;
                }
                if ("AND".equalsIgnoreCase(word)) {
                    out.add(new Token(TokenType.AND, word));
                } else if ("OR".equalsIgnoreCase(word)) {
                    out.add(new Token(TokenType.OR, word));
                } else if ("NOT".equalsIgnoreCase(word)) {
                    out.add(new Token(TokenType.NOT, word));
                } else if ("true".equalsIgnoreCase(word)) {
                    out.add(new Token(TokenType.BOOL, word, 1.0, true));
                } else if ("false".equalsIgnoreCase(word)) {
                    out.add(new Token(TokenType.BOOL, word, 0.0, false));
                } else {
                    out.add(new Token(TokenType.IDENT, word));
                }
                continue;
            }
            return null;
        }
        return out;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isIdentStart(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
    }

    private static boolean isIdentPart(char c) {
        return isIdentStart(c) || isDigit(c) || c == '.';
    }

    // ---- Recursive-descent parser ----

    private static final class Parser {
        private final List<Token> tokens;
        private int pos = 0;
        private int depth = 0;

        Parser(List<Token> tokens) {
            this.tokens = tokens;
        }

        boolean isAtEnd() {
            return pos >= tokens.size();
        }

        private Token peek() {
            return pos < tokens.size() ? tokens.get(pos) : null;
        }

        private Token consume() {
            return tokens.get(pos++);
        }

        ExprNode parseExpression() {
            return parseOr();
        }

        private ExprNode parseOr() {
            ExprNode left = parseAnd();
            if (left == null) return null;
            while (!isAtEnd() && peek().type == TokenType.OR) {
                consume();
                ExprNode right = parseAnd();
                if (right == null) return null;
                left = new OrNode(left, right);
            }
            return left;
        }

        private ExprNode parseAnd() {
            ExprNode left = parseNot();
            if (left == null) return null;
            while (!isAtEnd() && peek().type == TokenType.AND) {
                consume();
                ExprNode right = parseNot();
                if (right == null) return null;
                left = new AndNode(left, right);
            }
            return left;
        }

        private ExprNode parseNot() {
            if (!isAtEnd() && peek().type == TokenType.NOT) {
                if (++depth > MAX_DEPTH) return null;
                consume();
                ExprNode inner = parseNot();
                depth--;
                return inner == null ? null : new NotNode(inner);
            }
            return parsePrimary();
        }

        private ExprNode parsePrimary() {
            if (isAtEnd()) {
                return null;
            }
            Token t = peek();
            if (t.type == TokenType.LPAREN) {
                if (++depth > MAX_DEPTH) return null;
                consume();
                ExprNode inner = parseOr();
                if (inner == null || isAtEnd() || peek().type != TokenType.RPAREN) {
                    return null;
                }
                consume();
                depth--;
                return inner;
            }
            OperandNode left = parseOperand();
            if (left == null) {
                return null;
            }
            if (!isAtEnd() && isComparisonOp(peek().type)) {
                TokenType op = consume().type;
                OperandNode right = parseOperand();
                if (right == null) {
                    return null;
                }
                return new CompareNode(left, op, right);
            }
            return new TruthyNode(left);
        }

        private OperandNode parseOperand() {
            if (isAtEnd()) {
                return null;
            }
            Token t = peek();
            switch (t.type) {
                case NUMBER:
                    consume();
                    return new NumberLiteralNode(t.numValue, t.text);
                case STRING:
                    consume();
                    return new StringLiteralNode(t.text);
                case BOOL:
                    consume();
                    return new BoolLiteralNode(t.boolValue);
                case IDENT:
                    consume();
                    return new IdentOperandNode(t.text);
                default:
                    return null;
            }
        }

        private static boolean isComparisonOp(TokenType type) {
            return type == TokenType.EQ
                    || type == TokenType.NEQ
                    || type == TokenType.GTE
                    || type == TokenType.LTE
                    || type == TokenType.GT
                    || type == TokenType.LT;
        }
    }

    // ---- AST Nodes ----

    private interface ExprNode {
        boolean evalBool(ValueResolver resolver);
        void collectKeys(Set<String> out);
    }

    private static final class OrNode implements ExprNode {
        final ExprNode left;
        final ExprNode right;

        OrNode(ExprNode left, ExprNode right) {
            this.left = left;
            this.right = right;
        }

        @Override
        public boolean evalBool(ValueResolver resolver) {
            return left.evalBool(resolver) || right.evalBool(resolver);
        }

        @Override
        public void collectKeys(Set<String> out) {
            left.collectKeys(out);
            right.collectKeys(out);
        }
    }

    private static final class AndNode implements ExprNode {
        final ExprNode left;
        final ExprNode right;

        AndNode(ExprNode left, ExprNode right) {
            this.left = left;
            this.right = right;
        }

        @Override
        public boolean evalBool(ValueResolver resolver) {
            return left.evalBool(resolver) && right.evalBool(resolver);
        }

        @Override
        public void collectKeys(Set<String> out) {
            left.collectKeys(out);
            right.collectKeys(out);
        }
    }

    private static final class NotNode implements ExprNode {
        final ExprNode inner;

        NotNode(ExprNode inner) {
            this.inner = inner;
        }

        @Override
        public boolean evalBool(ValueResolver resolver) {
            return !inner.evalBool(resolver);
        }

        @Override
        public void collectKeys(Set<String> out) {
            inner.collectKeys(out);
        }
    }

    private static final class TruthyNode implements ExprNode {
        final OperandNode operand;

        TruthyNode(OperandNode operand) {
            this.operand = operand;
        }

        @Override
        public boolean evalBool(ValueResolver resolver) {
            return operand.eval(resolver, false).isTruthy();
        }

        @Override
        public void collectKeys(Set<String> out) {
            operand.collectKeys(out);
        }
    }

    private static final class CompareNode implements ExprNode {
        final OperandNode left;
        final TokenType op;
        final OperandNode right;

        CompareNode(OperandNode left, TokenType op, OperandNode right) {
            this.left = left;
            this.op = op;
            this.right = right;
        }

        @Override
        public boolean evalBool(ValueResolver resolver) {
            boolean allowRhsUnquotedLiteral = (op == TokenType.EQ || op == TokenType.NEQ);
            EvalValue lv = left.eval(resolver, false);
            EvalValue rv = right.eval(resolver, allowRhsUnquotedLiteral);
            switch (op) {
                case EQ:
                    return valuesEqual(lv, rv);
                case NEQ:
                    return !valuesEqual(lv, rv);
                case GT:
                    return lv.hasNumeric && rv.hasNumeric && (lv.numeric > rv.numeric + EPSILON_ZERO);
                case GTE:
                    return lv.hasNumeric && rv.hasNumeric && (lv.numeric >= rv.numeric - EPSILON_EQ);
                case LT:
                    return lv.hasNumeric && rv.hasNumeric && (lv.numeric < rv.numeric - EPSILON_ZERO);
                case LTE:
                    return lv.hasNumeric && rv.hasNumeric && (lv.numeric <= rv.numeric + EPSILON_EQ);
                default:
                    return true;
            }
        }

        @Override
        public void collectKeys(Set<String> out) {
            left.collectKeys(out);
            right.collectKeys(out);
        }

        private static boolean valuesEqual(EvalValue a, EvalValue b) {
            if (a.isBoolLiteral || b.isBoolLiteral) {
                return a.isTruthy() == b.isTruthy();
            }
            if (a.hasNumeric && b.hasNumeric) {
                return Math.abs(a.numeric - b.numeric) < EPSILON_EQ;
            }
            return textMatches(a, b);
        }

        private static boolean textMatches(EvalValue a, EvalValue b) {
            if (!a.raw.isEmpty() && !b.raw.isEmpty() && a.raw.equalsIgnoreCase(b.raw)) {
                return true;
            }
            if (!a.raw.isEmpty() && !b.display.isEmpty() && a.raw.equalsIgnoreCase(b.display)) {
                return true;
            }
            if (!a.display.isEmpty() && !b.raw.isEmpty() && a.display.equalsIgnoreCase(b.raw)) {
                return true;
            }
            if (!a.display.isEmpty() && !b.display.isEmpty() && a.display.equalsIgnoreCase(b.display)) {
                return true;
            }
            if (b.isStringLiteral && b.raw.isEmpty()) {
                return a.display.isEmpty() || (a.raw.isEmpty() && !a.available);
            }
            if (a.isStringLiteral && a.raw.isEmpty()) {
                return b.display.isEmpty() || (b.raw.isEmpty() && !b.available);
            }
            return a.raw.isEmpty() && a.display.isEmpty() && b.raw.isEmpty() && b.display.isEmpty();
        }
    }

    // ---- Operands & Evaluation Values ----

    private static final class EvalValue {
        static final EvalValue UNAVAILABLE = new EvalValue("--", "--", Double.NaN, false, false, false, false, false);

        final String raw;
        final String display;
        final double numeric;
        final boolean hasNumeric;
        final boolean available;
        final boolean isBoolLiteral;
        final boolean boolLiteralValue;
        final boolean isStringLiteral;

        EvalValue(String raw, String display, double numeric, boolean hasNumeric,
                boolean available, boolean isBoolLiteral, boolean boolLiteralValue, boolean isStringLiteral) {
            this.raw = raw == null ? "" : raw.trim();
            this.display = display == null ? "" : display.trim();
            this.numeric = hasNumeric && !Double.isNaN(numeric) && !Double.isInfinite(numeric) ? numeric : Double.NaN;
            this.hasNumeric = hasNumeric && !Double.isNaN(this.numeric);
            this.available = available;
            this.isBoolLiteral = isBoolLiteral;
            this.boolLiteralValue = boolLiteralValue;
            this.isStringLiteral = isStringLiteral;
        }

        boolean isTruthy() {
            if (isBoolLiteral) {
                return boolLiteralValue;
            }
            if (!available) {
                return false;
            }
            if (hasNumeric) {
                return Math.abs(numeric) > EPSILON_ZERO;
            }
            if (!raw.isEmpty() && !isUnavailableToken(raw)) {
                return !isFalsyString(raw);
            }
            if (!display.isEmpty() && !isUnavailableToken(display)) {
                return !isFalsyString(display);
            }
            return false;
        }
    }

    private interface OperandNode {
        EvalValue eval(ValueResolver resolver, boolean allowUnquotedLiteralFallback);
        void collectKeys(Set<String> out);
    }

    private static final class NumberLiteralNode implements OperandNode {
        private final EvalValue cached;

        NumberLiteralNode(double value, String text) {
            this.cached = new EvalValue(text, text, value, true, true, false, false, false);
        }

        @Override
        public EvalValue eval(ValueResolver resolver, boolean allowUnquotedLiteralFallback) {
            return cached;
        }

        @Override
        public void collectKeys(Set<String> out) {
        }
    }

    private static final class StringLiteralNode implements OperandNode {
        private final EvalValue cached;

        StringLiteralNode(String text) {
            String t = text == null ? "" : text.trim();
            this.cached = new EvalValue(t, t, Double.NaN, false, !t.isEmpty(), false, false, true);
        }

        @Override
        public EvalValue eval(ValueResolver resolver, boolean allowUnquotedLiteralFallback) {
            return cached;
        }

        @Override
        public void collectKeys(Set<String> out) {
        }
    }

    private static final class BoolLiteralNode implements OperandNode {
        private final EvalValue cached;

        BoolLiteralNode(boolean value) {
            String s = value ? "true" : "false";
            this.cached = new EvalValue(s, s, value ? 1.0 : 0.0, true, true, true, value, false);
        }

        @Override
        public EvalValue eval(ValueResolver resolver, boolean allowUnquotedLiteralFallback) {
            return cached;
        }

        @Override
        public void collectKeys(Set<String> out) {
        }
    }

    private static final class IdentOperandNode implements OperandNode {
        private final String ident;
        private final boolean knownLiteral;
        private final boolean looksLikeCompositeKey;
        private final EvalValue literalFallback;

        IdentOperandNode(String ident) {
            this.ident = ident;
            this.knownLiteral = isKnownStateLiteral(ident);
            this.looksLikeCompositeKey = ident.indexOf('.') >= 0 || ident.indexOf('_') >= 0;
            this.literalFallback = new EvalValue(ident, ident, Double.NaN, false, true, false, false, true);
        }

        @Override
        public EvalValue eval(ValueResolver resolver, boolean allowUnquotedLiteralFallback) {
            if (knownLiteral) {
                return literalFallback;
            }
            if (resolver != null) {
                ResolvedValue rv = resolver.resolve(ident);
                if (rv != null) {
                    return new EvalValue(rv.raw, rv.display, rv.numeric, rv.hasNumeric, rv.available, false, false, false);
                }
            }
            if (allowUnquotedLiteralFallback && !looksLikeCompositeKey) {
                return literalFallback;
            }
            return EvalValue.UNAVAILABLE;
        }

        @Override
        public void collectKeys(Set<String> out) {
            if (!knownLiteral) {
                out.add(ident);
            }
        }
    }
}
