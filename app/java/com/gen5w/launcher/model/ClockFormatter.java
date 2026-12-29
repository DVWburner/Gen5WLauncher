package com.gen5w.launcher.model;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Pure-Java clock formatting helper supporting Issue #16 custom {@link SimpleDateFormat}
 * patterns, safe fallback on malformed patterns, single-line rendering, and uppercase mode.
 */
public final class ClockFormatter {
    public static final String DEFAULT_TIME_PATTERN = "h:mm a";
    public static final String DEFAULT_DATE_PATTERN = "EEE, MMM d";

    public final boolean singleLine;
    public final boolean uppercase;
    public final boolean fallbackUsed;
    public final boolean usesSeconds;
    public final String effectivePattern;

    private final Locale uppercaseLocale;
    private final Locale defaultDateLocale;
    private final SimpleDateFormat primaryFormat;
    private final SimpleDateFormat dateFormat;

    private ClockFormatter(
            boolean singleLine,
            boolean uppercase,
            boolean fallbackUsed,
            boolean usesSeconds,
            String effectivePattern,
            Locale uppercaseLocale,
            Locale defaultDateLocale,
            SimpleDateFormat primaryFormat,
            SimpleDateFormat dateFormat) {
        this.singleLine = singleLine;
        this.uppercase = uppercase;
        this.fallbackUsed = fallbackUsed;
        this.usesSeconds = usesSeconds;
        this.effectivePattern = effectivePattern;
        this.uppercaseLocale = uppercaseLocale;
        this.defaultDateLocale = defaultDateLocale;
        this.primaryFormat = primaryFormat;
        this.dateFormat = dateFormat;
    }

    /**
     * Creates a formatter using runtime launcher locales:
     * - Default mode (null/empty pattern): preserves existing {@code Locale.US} {@code "h:mm a"}
     *   + {@code "EEE, MMM d"} behavior (applying {@code Locale.getDefault()} uppercasing when requested).
     * - Custom pattern mode: compiles {@code new SimpleDateFormat(pattern, Locale.getDefault())}
     *   safely with fallback to {@code "h:mm a"} on {@link IllegalArgumentException}.
     */
    public static ClockFormatter create(String rawClockFormat, boolean uppercase) {
        String trimmed = rawClockFormat == null ? "" : rawClockFormat.trim();
        if (trimmed.isEmpty()) {
            return createInternal("", uppercase, Locale.US, Locale.getDefault(), Locale.US);
        }
        Locale def = Locale.getDefault();
        return createInternal(trimmed, uppercase, def, def, def);
    }

    /** Creates a formatter pinned to an explicit {@link Locale} (ideal for deterministic tests). */
    public static ClockFormatter create(String rawClockFormat, boolean uppercase, Locale locale) {
        Locale loc = locale != null ? locale : Locale.getDefault();
        String trimmed = rawClockFormat == null ? "" : rawClockFormat.trim();
        return createInternal(trimmed, uppercase, loc, loc, loc);
    }

    private static ClockFormatter createInternal(
            String trimmedPattern,
            boolean uppercase,
            Locale formatLocale,
            Locale uppercaseLocale,
            Locale defaultDateLocale) {
        if (trimmedPattern.isEmpty()) {
            SimpleDateFormat timeFmt = new SimpleDateFormat(DEFAULT_TIME_PATTERN, formatLocale);
            SimpleDateFormat dateFmt = new SimpleDateFormat(DEFAULT_DATE_PATTERN, defaultDateLocale);
            return new ClockFormatter(
                    false,
                    uppercase,
                    false,
                    false,
                    DEFAULT_TIME_PATTERN,
                    uppercaseLocale,
                    defaultDateLocale,
                    timeFmt,
                    dateFmt);
        }

        SimpleDateFormat compiled;
        boolean fellBack = false;
        String effective = trimmedPattern;
        try {
            compiled = new SimpleDateFormat(trimmedPattern, formatLocale);
        } catch (IllegalArgumentException ignored) {
            fellBack = true;
            effective = DEFAULT_TIME_PATTERN;
            compiled = new SimpleDateFormat(DEFAULT_TIME_PATTERN, formatLocale);
        }
        boolean hasSec = patternUsesSeconds(effective);
        return new ClockFormatter(
                true,
                uppercase,
                fellBack,
                hasSec,
                effective,
                uppercaseLocale,
                defaultDateLocale,
                compiled,
                null);
    }

    /** Formats the primary clock line (custom single-line pattern, or default time line). */
    public String formatPrimary(Date now) {
        Date d = now != null ? now : new Date();
        String text = primaryFormat.format(d);
        if (uppercase) {
            return text.toUpperCase(uppercaseLocale);
        }
        return text;
    }

    /**
     * Formats the secondary date line in default mode, or returns {@code null} when in custom
     * single-line {@code clockFormat} mode (where the secondary date line is always hidden).
     */
    public String formatDate(Date now) {
        if (singleLine || dateFormat == null) {
            return null;
        }
        Date d = now != null ? now : new Date();
        String text = dateFormat.format(d);
        return text.toUpperCase(uppercase ? uppercaseLocale : defaultDateLocale);
    }

    /** Overrides timezone on underlying formatters (useful for deterministic unit tests). */
    public void setTimeZone(TimeZone timeZone) {
        if (timeZone == null) {
            return;
        }
        primaryFormat.setTimeZone(timeZone);
        if (dateFormat != null) {
            dateFormat.setTimeZone(timeZone);
        }
    }

    /**
     * Returns {@code true} if the given {@link SimpleDateFormat} pattern contains an unquoted
     * seconds ({@code s}) or milliseconds ({@code S}) field token.
     */
    public static boolean patternUsesSeconds(String pattern) {
        if (pattern == null || pattern.isEmpty()) {
            return false;
        }
        boolean inQuote = false;
        int len = pattern.length();
        for (int i = 0; i < len; i++) {
            char c = pattern.charAt(i);
            if (c == '\'') {
                if (i + 1 < len && pattern.charAt(i + 1) == '\'') {
                    i++; // escaped literal single quote
                } else {
                    inQuote = !inQuote;
                }
            } else if (!inQuote && (c == 's' || c == 'S')) {
                return true;
            }
        }
        return false;
    }
}
