package com.snykrewrite.dashboard.shared.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Comparable version following Maven's ordering rules closely enough for upgrade decisions:
 * numeric segments compare numerically; qualifiers order alpha &lt; beta &lt; milestone &lt; rc &lt; snapshot
 * &lt; release ("", final, ga, release) &lt; sp; unknown qualifiers sort lexically after known ones.
 */
public final class ArtifactVersion implements Comparable<ArtifactVersion> {

    private static final int RELEASE_RANK = 6;
    private static final int UNKNOWN_RANK = 8;
    private static final Map<String, Integer> QUALIFIER_RANK = Map.ofEntries(
            Map.entry("alpha", 1), Map.entry("a", 1),
            Map.entry("beta", 2), Map.entry("b", 2),
            Map.entry("milestone", 3), Map.entry("m", 3),
            Map.entry("rc", 4), Map.entry("cr", 4),
            Map.entry("snapshot", 5),
            Map.entry("", RELEASE_RANK), Map.entry("final", RELEASE_RANK),
            Map.entry("ga", RELEASE_RANK), Map.entry("release", RELEASE_RANK),
            Map.entry("sp", 7));

    private final String raw;
    private final List<Object> segments;

    private ArtifactVersion(String raw) {
        this.raw = raw;
        this.segments = tokenize(raw.toLowerCase(Locale.ROOT));
    }

    public static ArtifactVersion of(String raw) {
        return new ArtifactVersion(Objects.requireNonNull(raw, "version").trim());
    }

    public String raw() {
        return raw;
    }

    /** First numeric segment, or -1 when the version does not start with a number. */
    public long major() {
        return !segments.isEmpty() && segments.getFirst() instanceof Long l ? l : -1;
    }

    /** Second numeric segment; 0 when absent (1 == 1.0), -1 when the version has no numeric major. */
    public long minor() {
        if (major() < 0) {
            return -1;
        }
        return segments.size() > 1 && segments.get(1) instanceof Long l ? l : 0;
    }

    /** Same {@code major.minor} release line. */
    public boolean sameLine(ArtifactVersion other) {
        return major() == other.major() && minor() == other.minor();
    }

    /** Orders release lines: negative when this line is older than {@code other}'s. */
    public int compareLine(ArtifactVersion other) {
        int byMajor = Long.compare(major(), other.major());
        return byMajor != 0 ? byMajor : Long.compare(minor(), other.minor());
    }

    /** alpha / beta / milestone / rc / snapshot builds. */
    public boolean isPreRelease() {
        return segments.stream().anyMatch(s -> s instanceof String q
                && QUALIFIER_RANK.getOrDefault(q, UNKNOWN_RANK) < RELEASE_RANK);
    }

    public boolean isNewerThan(ArtifactVersion other) {
        return compareTo(other) > 0;
    }

    private static List<Object> tokenize(String v) {
        List<Object> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        Boolean digit = null;
        for (char ch : v.toCharArray()) {
            if (ch == '.' || ch == '-' || ch == '_' || ch == '+') {
                flush(out, current, digit);
                digit = null;
                continue;
            }
            boolean isDigit = Character.isDigit(ch);
            if (digit != null && digit != isDigit) {
                flush(out, current, digit);
            }
            digit = isDigit;
            current.append(ch);
        }
        flush(out, current, digit);
        // Zeros right before a qualifier are insignificant: 4.0.0-M1 == 4-M1 (so it sorts below 4.0.0).
        for (int i = out.size() - 2; i >= 0; i--) {
            if (Long.valueOf(0L).equals(out.get(i)) && out.get(i + 1) instanceof String && i > 0) {
                out.remove(i);
            }
        }
        // Trailing zeros and release qualifiers are insignificant: 1.0.0 == 1 == 1.0.Final
        while (!out.isEmpty() && (Long.valueOf(0L).equals(out.getLast())
                || out.getLast() instanceof String s && QUALIFIER_RANK.getOrDefault(s, -1) == RELEASE_RANK)) {
            out.removeLast();
        }
        return out;
    }

    private static void flush(List<Object> out, StringBuilder current, Boolean digit) {
        if (current.isEmpty()) {
            return;
        }
        String token = current.toString();
        if (Boolean.TRUE.equals(digit)) {
            try {
                out.add(Long.parseLong(token));
            } catch (NumberFormatException overflow) {
                out.add(token);
            }
        } else {
            out.add(token);
        }
        current.setLength(0);
    }

    @Override
    public int compareTo(ArtifactVersion o) {
        int n = Math.max(segments.size(), o.segments.size());
        for (int i = 0; i < n; i++) {
            Object a = i < segments.size() ? segments.get(i) : null;
            Object b = i < o.segments.size() ? o.segments.get(i) : null;
            int c = compareSegment(a, b);
            if (c != 0) {
                return c;
            }
        }
        return 0;
    }

    private static int compareSegment(Object a, Object b) {
        if (a instanceof Long x && b instanceof Long y) {
            return Long.compare(x, y);
        }
        if (a == null) {
            return b instanceof Long ? -1 : -compareQualifier((String) b, "");
        }
        if (b == null) {
            return a instanceof Long ? 1 : compareQualifier((String) a, "");
        }
        if (a instanceof Long) {
            return 1; // 1.0.1 > 1.0-rc1
        }
        if (b instanceof Long) {
            return -1;
        }
        return compareQualifier((String) a, (String) b);
    }

    private static int compareQualifier(String a, String b) {
        int ra = QUALIFIER_RANK.getOrDefault(a, UNKNOWN_RANK);
        int rb = QUALIFIER_RANK.getOrDefault(b, UNKNOWN_RANK);
        return ra != rb ? Integer.compare(ra, rb) : a.compareTo(b);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ArtifactVersion other && compareTo(other) == 0;
    }

    @Override
    public int hashCode() {
        return segments.hashCode();
    }

    @Override
    public String toString() {
        return raw;
    }
}
