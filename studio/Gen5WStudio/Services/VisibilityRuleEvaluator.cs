using System;
using System.Collections.Generic;
using System.Globalization;

namespace Gen5WStudio.Services;

/// <summary>
/// Resolved telemetry value returned to <see cref="VisibilityRuleEvaluator"/>.
/// Carries raw string, display string (e.g. "PARK", "ON", "CHARGING"), and optional numeric value
/// so rules work whether written as <c>gear.park == 1</c>, <c>gear.park == 'PARK'</c>, or <c>gear.park</c>.
/// </summary>
public readonly struct TelemetryEvalValue
{
    public static readonly TelemetryEvalValue Missing = new(null, null, null, false);

    public string? Raw { get; }
    public string? Display { get; }
    public double? Numeric { get; }
    public bool HasValue { get; }

    public TelemetryEvalValue(string? raw, string? display, double? numeric, bool hasValue = true)
    {
        Raw = raw;
        Display = display;
        Numeric = numeric;
        HasValue = hasValue;
    }
}

/// <summary>
/// Pure-C# recursive-descent evaluator for <c>visibleWhen</c> conditional visibility expressions.
/// Matches Android <c>VisibilityRuleEvaluator.java</c> grammar and fail-open safety semantics:
/// blank or malformed expressions ALWAYS return <c>true</c> (visible) and never throw.
/// </summary>
public static class VisibilityRuleEvaluator
{
    public const int MaxExpressionLength = 2048;
    private const double NumericEpsilon = 1e-6;

    private static readonly HashSet<string> KnownStateWordsExact = new(StringComparer.Ordinal)
    {
        "PARK", "DRIVE", "ON", "OFF", "OPEN", "CLOSED", "CHARGING", "IDLE",
        "READY", "STANDBY", "MOVING", "STOPPED", "LOCKED", "UNLOCKED",
        "PLAYING", "PAUSED", "MUTED", "ACTIVE", "OK", "LOW", "MED", "HIGH",
        "FAULT", "LO", "HI", "AUTO",
        "DAY", "NIGHT", "PHONE", "CAR", "NONE"
    };

    private static readonly HashSet<string> KnownStateWordsIgnoreCase = new(KnownStateWordsExact, StringComparer.OrdinalIgnoreCase);

    private static readonly HashSet<string> FalsyStrings = new(StringComparer.OrdinalIgnoreCase)
    {
        "0", "false", "off", "no", "--", "none", "idle", "stopped",
        "closed", "all closed", "paused", "standby", "released", "unlocked"
    };

    public delegate TelemetryEvalValue ValueResolver(string telemetryKey);

    private enum TokenKind
    {
        End,
        LParen,
        RParen,
        Not,
        And,
        Or,
        Eq,
        Neq,
        Gt,
        Gte,
        Lt,
        Lte,
        Number,
        String,
        Ident
    }

    private readonly struct Token
    {
        public readonly TokenKind Kind;
        public readonly string Text;
        public readonly double Number;

        public Token(TokenKind kind, string text, double number = 0)
        {
            Kind = kind;
            Text = text;
            Number = number;
        }
    }

    private readonly struct EvalOperand
    {
        public readonly bool IsLiteral;
        public readonly bool IsBoolLiteral;
        public readonly bool BoolValue;
        public readonly bool IsNumber;
        public readonly double NumberValue;
        public readonly string? RawString;
        public readonly string? DisplayString;
        public readonly bool HasValue;

        public EvalOperand(
            bool isLiteral,
            bool isBoolLiteral,
            bool boolValue,
            bool isNumber,
            double numberValue,
            string? rawString,
            string? displayString,
            bool hasValue)
        {
            IsLiteral = isLiteral;
            IsBoolLiteral = isBoolLiteral;
            BoolValue = boolValue;
            IsNumber = isNumber;
            NumberValue = numberValue;
            RawString = rawString;
            DisplayString = displayString;
            HasValue = hasValue;
        }

        public static EvalOperand FromBool(bool b) =>
            new(true, true, b, true, b ? 1.0 : 0.0, b ? "true" : "false", b ? "true" : "false", true);

        public static EvalOperand FromNumber(double n) =>
            new(true, false, Math.Abs(n) > NumericEpsilon, true, n,
                n.ToString(CultureInfo.InvariantCulture), n.ToString(CultureInfo.InvariantCulture), true);

        public static EvalOperand FromString(string s)
        {
            bool parsedNum = double.TryParse(s, NumberStyles.Float, CultureInfo.InvariantCulture, out double n);
            return new(true, false, IsTruthyString(s), parsedNum, parsedNum ? n : 0.0, s, s, true);
        }

        public static EvalOperand FromTelemetry(TelemetryEvalValue tv)
        {
            if (!tv.HasValue)
                return new(false, false, false, false, 0.0, null, null, false);

            string? rawTrim = tv.Raw?.Trim();
            string? dispTrim = tv.Display?.Trim();
            if (string.Equals(rawTrim, "--", StringComparison.Ordinal)
                && (string.IsNullOrEmpty(dispTrim) || string.Equals(dispTrim, "--", StringComparison.Ordinal)))
            {
                return new(false, false, false, false, 0.0, rawTrim, dispTrim, false);
            }

            double num = 0;
            bool hasNum = tv.Numeric.HasValue;
            if (hasNum)
            {
                num = tv.Numeric!.Value;
            }
            else if (!string.IsNullOrWhiteSpace(rawTrim)
                     && double.TryParse(rawTrim, NumberStyles.Float, CultureInfo.InvariantCulture, out double parsedRaw))
            {
                hasNum = true;
                num = parsedRaw;
            }

            bool truthy = hasNum
                ? Math.Abs(num) > NumericEpsilon
                : ((!string.IsNullOrEmpty(rawTrim) && !string.Equals(rawTrim, "--", StringComparison.Ordinal))
                    ? IsTruthyString(rawTrim)
                    : IsTruthyString(dispTrim));

            return new(false, false, truthy, hasNum, num, rawTrim, dispTrim, true);
        }

        public bool ToTruthValue()
        {
            if (IsBoolLiteral) return BoolValue;
            if (!HasValue) return false;
            if (IsNumber) return Math.Abs(NumberValue) > NumericEpsilon;
            string? raw = RawString?.Trim();
            if (!string.IsNullOrEmpty(raw) && !string.Equals(raw, "--", StringComparison.Ordinal))
                return IsTruthyString(raw);
            return IsTruthyString(DisplayString);
        }
    }

    public static bool Evaluate(string? expression, ValueResolver resolver)
    {
        if (string.IsNullOrWhiteSpace(expression)) return true;
        if (expression.Length > MaxExpressionLength) return true;
        if (resolver == null) return true;

        try
        {
            var tokens = Tokenize(expression, out string? lexError);
            if (lexError != null || tokens.Count == 0) return true;

            var parser = new Parser(tokens, resolver);
            bool result = parser.ParseOr();
            if (parser.HasError || !parser.IsAtEnd)
                return true; // fail-open on trailing garbage or syntax error
            return result;
        }
        catch
        {
            return true;
        }
    }

    /// <summary>
    /// Validates expression syntax without throwing. Blank/null expressions are valid.
    /// </summary>
    public static bool TryValidate(string? expression, out string? error)
    {
        error = null;
        if (string.IsNullOrWhiteSpace(expression)) return true;
        if (expression.Length > MaxExpressionLength)
        {
            error = $"Expression exceeds maximum length ({MaxExpressionLength} characters).";
            return false;
        }

        try
        {
            var tokens = Tokenize(expression, out string? lexError);
            if (lexError != null)
            {
                error = lexError;
                return false;
            }
            var parser = new Parser(tokens, _ => TelemetryEvalValue.Missing);
            parser.ParseOr();
            if (parser.HasError)
            {
                error = parser.ErrorMessage ?? "Invalid expression syntax.";
                return false;
            }
            if (!parser.IsAtEnd)
            {
                error = $"Unexpected token '{parser.Current.Text}'.";
                return false;
            }
            return true;
        }
        catch (Exception ex)
        {
            error = ex.Message;
            return false;
        }
    }

    private static List<Token> Tokenize(string src, out string? error)
    {
        error = null;
        var list = new List<Token>();
        int i = 0;
        int len = src.Length;

        while (i < len)
        {
            char c = src[i];
            if (char.IsWhiteSpace(c)) { i++; continue; }

            if (c == '(') { list.Add(new Token(TokenKind.LParen, "(")); i++; continue; }
            if (c == ')') { list.Add(new Token(TokenKind.RParen, ")")); i++; continue; }

            if (c == '&' && i + 1 < len && src[i + 1] == '&')
            {
                list.Add(new Token(TokenKind.And, "&&"));
                i += 2;
                continue;
            }
            if (c == '|' && i + 1 < len && src[i + 1] == '|')
            {
                list.Add(new Token(TokenKind.Or, "||"));
                i += 2;
                continue;
            }
            if (c == '=' && i + 1 < len && src[i + 1] == '=')
            {
                list.Add(new Token(TokenKind.Eq, "=="));
                i += 2;
                continue;
            }
            if (c == '!' && i + 1 < len && src[i + 1] == '=')
            {
                list.Add(new Token(TokenKind.Neq, "!="));
                i += 2;
                continue;
            }
            if (c == '!')
            {
                list.Add(new Token(TokenKind.Not, "!"));
                i++;
                continue;
            }
            if (c == '>' && i + 1 < len && src[i + 1] == '=')
            {
                list.Add(new Token(TokenKind.Gte, ">="));
                i += 2;
                continue;
            }
            if (c == '>')
            {
                list.Add(new Token(TokenKind.Gt, ">"));
                i++;
                continue;
            }
            if (c == '<' && i + 1 < len && src[i + 1] == '=')
            {
                list.Add(new Token(TokenKind.Lte, "<="));
                i += 2;
                continue;
            }
            if (c == '<')
            {
                list.Add(new Token(TokenKind.Lt, "<"));
                i++;
                continue;
            }

            // Quoted string literal ('...' or "...")
            if (c == '\'' || c == '"')
            {
                char quote = c;
                i++;
                var sb = new System.Text.StringBuilder();
                bool closed = false;
                while (i < len)
                {
                    char ch = src[i++];
                    if (ch == '\\' && i < len)
                    {
                        sb.Append(src[i++]);
                        continue;
                    }
                    if (ch == quote)
                    {
                        closed = true;
                        break;
                    }
                    sb.Append(ch);
                }
                if (!closed)
                {
                    error = "Unterminated string literal.";
                    return list;
                }
                list.Add(new Token(TokenKind.String, sb.ToString()));
                continue;
            }

            // Number literal (including leading '-' for negative numbers)
            if (char.IsDigit(c) || (c == '-' && i + 1 < len && (char.IsDigit(src[i + 1]) || src[i + 1] == '.')))
            {
                int start = i;
                if (c == '-') i++;
                bool seenDot = false;
                while (i < len && (char.IsDigit(src[i]) || (!seenDot && src[i] == '.')))
                {
                    if (src[i] == '.') seenDot = true;
                    i++;
                }
                string numText = src.Substring(start, i - start);
                if (!double.TryParse(numText, NumberStyles.Float, CultureInfo.InvariantCulture, out double val))
                {
                    error = $"Invalid number '{numText}'.";
                    return list;
                }
                list.Add(new Token(TokenKind.Number, numText, val));
                continue;
            }

            // Identifier / keyword / telemetry key ([A-Za-z_][A-Za-z0-9_.]*)
            if (char.IsLetter(c) || c == '_')
            {
                int start = i;
                while (i < len && (char.IsLetterOrDigit(src[i]) || src[i] == '.' || src[i] == '_'))
                    i++;
                string word = src.Substring(start, i - start);
                if (word.Equals("AND", StringComparison.OrdinalIgnoreCase))
                    list.Add(new Token(TokenKind.And, word));
                else if (word.Equals("OR", StringComparison.OrdinalIgnoreCase))
                    list.Add(new Token(TokenKind.Or, word));
                else if (word.Equals("NOT", StringComparison.OrdinalIgnoreCase))
                    list.Add(new Token(TokenKind.Not, word));
                else
                    list.Add(new Token(TokenKind.Ident, word));
                continue;
            }

            error = $"Unexpected character '{c}'.";
            return list;
        }

        list.Add(new Token(TokenKind.End, ""));
        return list;
    }

    private sealed class Parser
    {
        private readonly List<Token> _tokens;
        private readonly ValueResolver _resolver;
        private int _pos;

        public bool HasError { get; private set; }
        public string? ErrorMessage { get; private set; }
        public Token Current => _pos < _tokens.Count ? _tokens[_pos] : new Token(TokenKind.End, "");
        public bool IsAtEnd => Current.Kind == TokenKind.End;

        public Parser(List<Token> tokens, ValueResolver resolver)
        {
            _tokens = tokens;
            _resolver = resolver;
        }

        private Token Advance()
        {
            var t = Current;
            if (_pos < _tokens.Count - 1) _pos++;
            return t;
        }

        private void Fail(string msg)
        {
            if (!HasError)
            {
                HasError = true;
                ErrorMessage = msg;
            }
        }

        public bool ParseOr()
        {
            bool left = ParseAnd();
            while (!HasError && Current.Kind == TokenKind.Or)
            {
                Advance();
                bool right = ParseAnd();
                left = left || right;
            }
            return left;
        }

        private bool ParseAnd()
        {
            bool left = ParseNot();
            while (!HasError && Current.Kind == TokenKind.And)
            {
                Advance();
                bool right = ParseNot();
                left = left && right;
            }
            return left;
        }

        private bool ParseNot()
        {
            if (Current.Kind == TokenKind.Not)
            {
                Advance();
                return !ParseNot();
            }
            return ParseComparison();
        }

        private bool ParseComparison()
        {
            if (Current.Kind == TokenKind.LParen)
            {
                Advance();
                bool inner = ParseOr();
                if (Current.Kind != TokenKind.RParen)
                {
                    Fail("Missing closing ')'.");
                    return true;
                }
                Advance();
                return inner;
            }

            EvalOperand left = ParseOperand(allowUnquotedRhsLiteral: false);
            if (HasError) return true;

            TokenKind op = Current.Kind;
            if (op is TokenKind.Eq or TokenKind.Neq or TokenKind.Gt or TokenKind.Gte or TokenKind.Lt or TokenKind.Lte)
            {
                Advance();
                bool allowUnquotedRhs = op is TokenKind.Eq or TokenKind.Neq;
                EvalOperand right = ParseOperand(allowUnquotedRhsLiteral: allowUnquotedRhs);
                if (HasError) return true;
                return CompareOperands(left, op, right);
            }

            return left.ToTruthValue();
        }

        private static bool IsKnownStateLiteral(string text)
        {
            if (KnownStateWordsExact.Contains(text)) return true;
            // Lowercase "charging" and "moving" are telemetry keys, never bare state literals.
            if (text.Equals("charging", StringComparison.OrdinalIgnoreCase)
                || text.Equals("moving", StringComparison.OrdinalIgnoreCase))
            {
                return false;
            }
            return KnownStateWordsIgnoreCase.Contains(text);
        }

        private EvalOperand ParseOperand(bool allowUnquotedRhsLiteral)
        {
            Token t = Current;
            switch (t.Kind)
            {
                case TokenKind.Number:
                    Advance();
                    return EvalOperand.FromNumber(t.Number);

                case TokenKind.String:
                    Advance();
                    return EvalOperand.FromString(t.Text);

                case TokenKind.Ident:
                    Advance();
                    if (t.Text.Equals("true", StringComparison.OrdinalIgnoreCase))
                        return EvalOperand.FromBool(true);
                    if (t.Text.Equals("false", StringComparison.OrdinalIgnoreCase))
                        return EvalOperand.FromBool(false);

                    if (KnownStateWordsExact.Contains(t.Text))
                        return EvalOperand.FromString(t.Text);

                    TelemetryEvalValue resolved = _resolver(t.Text);
                    if (resolved.HasValue)
                        return EvalOperand.FromTelemetry(resolved);

                    if (IsKnownStateLiteral(t.Text))
                        return EvalOperand.FromString(t.Text);

                    if (allowUnquotedRhsLiteral
                        && t.Text.IndexOf('.') < 0
                        && !t.Text.Equals("charging", StringComparison.OrdinalIgnoreCase)
                        && !t.Text.Equals("moving", StringComparison.OrdinalIgnoreCase))
                    {
                        return EvalOperand.FromString(t.Text);
                    }

                    return EvalOperand.FromTelemetry(TelemetryEvalValue.Missing);

                default:
                    Fail(t.Kind == TokenKind.End ? "Unexpected end of expression." : $"Unexpected token '{t.Text}'.");
                    return EvalOperand.FromBool(true);
            }
        }
    }

    private static bool CompareOperands(EvalOperand left, TokenKind op, EvalOperand right)
    {
        if (op is TokenKind.Gt or TokenKind.Gte or TokenKind.Lt or TokenKind.Lte)
        {
            if (!left.IsNumber || !right.IsNumber) return false;
            return op switch
            {
                TokenKind.Gt => left.NumberValue > right.NumberValue + NumericEpsilon,
                TokenKind.Gte => left.NumberValue >= right.NumberValue - NumericEpsilon,
                TokenKind.Lt => left.NumberValue < right.NumberValue - NumericEpsilon,
                TokenKind.Lte => left.NumberValue <= right.NumberValue + NumericEpsilon,
                _ => false
            };
        }

        bool equal = AreEqual(left, right);
        return op == TokenKind.Eq ? equal : !equal;
    }

    private static bool AreEqual(EvalOperand left, EvalOperand right)
    {
        // Boolean literal comparison (e.g. gear.park == true, charging == false)
        if (left.IsBoolLiteral || right.IsBoolLiteral)
        {
            return left.ToTruthValue() == right.ToTruthValue();
        }

        // Numeric comparison when both operands have numeric values
        if (left.IsNumber && right.IsNumber)
        {
            return Math.Abs(left.NumberValue - right.NumberValue) <= NumericEpsilon;
        }

        // String comparison across both Raw and Display representations (case-insensitive)
        string? lRaw = left.RawString?.Trim();
        string? lDisp = left.DisplayString?.Trim();
        string? rRaw = right.RawString?.Trim();
        string? rDisp = right.DisplayString?.Trim();

        if (!string.IsNullOrEmpty(lRaw) && !string.IsNullOrEmpty(rRaw)
            && lRaw.Equals(rRaw, StringComparison.OrdinalIgnoreCase))
            return true;
        if (!string.IsNullOrEmpty(lDisp) && !string.IsNullOrEmpty(rRaw)
            && lDisp.Equals(rRaw, StringComparison.OrdinalIgnoreCase))
            return true;
        if (!string.IsNullOrEmpty(lRaw) && !string.IsNullOrEmpty(rDisp)
            && lRaw.Equals(rDisp, StringComparison.OrdinalIgnoreCase))
            return true;
        if (!string.IsNullOrEmpty(lDisp) && !string.IsNullOrEmpty(rDisp)
            && lDisp.Equals(rDisp, StringComparison.OrdinalIgnoreCase))
            return true;

        return false;
    }

    private static bool IsTruthyString(string? s)
    {
        if (string.IsNullOrWhiteSpace(s)) return false;
        string t = s.Trim();
        if (double.TryParse(t, NumberStyles.Float, CultureInfo.InvariantCulture, out double d))
            return Math.Abs(d) > NumericEpsilon;
        return !FalsyStrings.Contains(t);
    }
}
