package com.gen5w.launcher.ipc;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java ranked fuzzy matcher for "launch_search" actions.
 * Resolves human-friendly app names, partial keywords, NEMESIS package IDs, or exact Android
 * package/component strings against whatever apps are installed on the headunit.
 */
public final class AppSearchMatcher {
    public static final int SCORE_EXACT_ID = 1000;
    public static final int SCORE_EXACT_LABEL = 920;
    public static final int SCORE_EXACT_COMPACT = 840;
    public static final int SCORE_STARTS_WITH = 680;
    public static final int SCORE_STARTS_WITH_COMPACT = 560;
    public static final int SCORE_CONTAINS = 420;
    public static final int SCORE_CONTAINS_COMPACT = 320;

    private AppSearchMatcher() {
    }

    public static boolean isSlotQuery(String rawQuery) {
        if (rawQuery == null) {
            return false;
        }
        String t = rawQuery.trim().toLowerCase(Locale.US);
        return t.startsWith("slot:") && t.length() > "slot:".length();
    }

    public static String slotDisplayName(String rawQuery) {
        if (rawQuery == null) {
            return "";
        }
        String t = rawQuery.trim();
        if (t.toLowerCase(Locale.US).startsWith("slot:")) {
            return t.substring("slot:".length()).trim();
        }
        return t;
    }

    public static String normalizeBindingKey(String rawQuery) {
        if (rawQuery == null) {
            return "";
        }
        return rawQuery.trim().toLowerCase(Locale.US);
    }

    public static List<String> splitQueries(String rawQuery) {
        List<String> out = new ArrayList<String>();
        if (rawQuery == null || rawQuery.trim().isEmpty()) {
            return out;
        }
        String[] parts = rawQuery.split("[,;]");
        for (String p : parts) {
            String t = p == null ? "" : p.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    public static String normalizeCompact(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String lower = value.toLowerCase(Locale.US);
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    public static int scoreCandidateMulti(
            String rawQuery,
            String label,
            String defaultLabel,
            String modId,
            String packageName,
            String className,
            String stockId) {
        List<String> terms = splitQueries(rawQuery);
        int best = 0;
        int n = terms.size();
        for (int i = 0; i < n; i++) {
            int s = scoreCandidate(terms.get(i), label, defaultLabel, modId, packageName, className, stockId);
            if (s > 0) {
                int weighted = s + Math.max(0, Math.min(20, n - i));
                if (weighted > best) {
                    best = weighted;
                }
            }
        }
        return best;
    }

    public static int scoreCandidate(
            String queryTerm,
            String label,
            String defaultLabel,
            String modId,
            String packageName,
            String className,
            String stockId) {
        if (queryTerm == null) {
            return 0;
        }
        String q = queryTerm.trim().toLowerCase(Locale.US);
        if (q.isEmpty()) {
            return 0;
        }
        String qCompact = normalizeCompact(q);

        String lbl = safeLower(label);
        String defLbl = safeLower(defaultLabel);
        String mid = safeLower(modId);
        String pkg = safeLower(packageName);
        String cls = safeLower(className);
        String sid = safeLower(stockId);
        String comp = (!pkg.isEmpty() && !cls.isEmpty()) ? (pkg + "/" + cls) : "";
        String pkgTail = extractTail(pkg);
        String clsTail = extractTail(cls);

        // 1. Exact package / component / NEMESIS ID / stock preset ID
        if (q.equals(pkg) || q.equals(comp) || q.equals(mid) || q.equals(sid)) {
            return SCORE_EXACT_ID;
        }

        // 2. Exact display label
        if (q.equals(lbl) || q.equals(defLbl)) {
            return SCORE_EXACT_LABEL;
        }

        // 3. Exact compact match (ignoring spaces, dashes, underscores, dots)
        if (!qCompact.isEmpty()) {
            if (qCompact.equals(normalizeCompact(lbl))
                    || qCompact.equals(normalizeCompact(defLbl))
                    || qCompact.equals(normalizeCompact(mid))
                    || qCompact.equals(normalizeCompact(pkgTail))
                    || qCompact.equals(normalizeCompact(sid))) {
                return SCORE_EXACT_COMPACT;
            }
        }

        // 4. Starts-with match on label, NEMESIS ID, or package
        if (startsWithNonEmpty(lbl, q)
                || startsWithNonEmpty(defLbl, q)
                || startsWithNonEmpty(mid, q)
                || startsWithNonEmpty(pkg, q)
                || startsWithNonEmpty(pkgTail, q)) {
            return SCORE_STARTS_WITH;
        }

        // 5. Compact starts-with match
        if (qCompact.length() >= 3) {
            if (startsWithNonEmpty(normalizeCompact(lbl), qCompact)
                    || startsWithNonEmpty(normalizeCompact(defLbl), qCompact)
                    || startsWithNonEmpty(normalizeCompact(mid), qCompact)
                    || startsWithNonEmpty(normalizeCompact(pkgTail), qCompact)) {
                return SCORE_STARTS_WITH_COMPACT;
            }
        }

        // 6. Substring contains match on label, NEMESIS ID, or package
        if (containsNonEmpty(lbl, q)
                || containsNonEmpty(defLbl, q)
                || containsNonEmpty(mid, q)
                || containsNonEmpty(pkg, q)
                || containsNonEmpty(sid, q)) {
            return SCORE_CONTAINS;
        }

        // 7. Compact contains match across label, ID, package, or class tail
        if (qCompact.length() >= 3) {
            if (containsNonEmpty(normalizeCompact(lbl), qCompact)
                    || containsNonEmpty(normalizeCompact(defLbl), qCompact)
                    || containsNonEmpty(normalizeCompact(mid), qCompact)
                    || containsNonEmpty(normalizeCompact(pkg), qCompact)
                    || containsNonEmpty(normalizeCompact(clsTail), qCompact)) {
                return SCORE_CONTAINS_COMPACT;
            }
        }

        return 0;
    }

    private static String safeLower(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.US);
    }

    private static String extractTail(String dotted) {
        if (dotted == null || dotted.isEmpty()) {
            return "";
        }
        int dot = dotted.lastIndexOf('.');
        return dot >= 0 && dot + 1 < dotted.length() ? dotted.substring(dot + 1) : dotted;
    }

    private static boolean startsWithNonEmpty(String hay, String needle) {
        return !hay.isEmpty() && !needle.isEmpty() && hay.startsWith(needle);
    }

    private static boolean containsNonEmpty(String hay, String needle) {
        return !hay.isEmpty() && !needle.isEmpty() && hay.contains(needle);
    }
}
