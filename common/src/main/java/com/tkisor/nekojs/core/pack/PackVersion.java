package com.tkisor.nekojs.core.pack;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/// Numeric versions with SemVer prerelease ordering. Only mod versions can specify a fourth component.
public record PackVersion(int major, int minor, int patch, int revision, List<String> prerelease) implements Comparable<PackVersion> {
    static final String NUMERIC_PATTERN = "(?:0|[1-9][0-9]{0,8})";
    static final String PRERELEASE_PATTERN = "(?:0|[1-9][0-9]*|[0-9]*[A-Za-z-][0-9A-Za-z-]*)";
    static String pattern(boolean threeParts) {
        return pattern(threeParts, false);
    }
    static String pattern(boolean threeParts, boolean mod) {
        return NUMERIC_PATTERN + (threeParts ? "\\." + NUMERIC_PATTERN + "\\." + NUMERIC_PATTERN
                : "(?:\\." + NUMERIC_PATTERN + ")" + (mod ? "{0,3}" : "{0,2}"))
                + "(?:-" + PRERELEASE_PATTERN + "(?:\\." + PRERELEASE_PATTERN + ")*)?"
                + "(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?";
    }
    private static final Pattern VERSION = Pattern.compile(
            "(" + NUMERIC_PATTERN + ")" + ("(?:\\.(" + NUMERIC_PATTERN + "))?").repeat(3)
                    + "(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?");

    public PackVersion { prerelease = List.copyOf(prerelease); }

    public PackVersion(int major, int minor, int patch, List<String> prerelease) {
        this(major, minor, patch, 0, prerelease);
    }

    public static PackVersion parse(String text) {
        return parse(text, false);
    }

    private static PackVersion parse(String text, boolean mod) {
        var match = VERSION.matcher(text == null ? "" : text);
        if (!match.matches() || (!mod && match.group(4) != null)) throw invalid("version", text);
        List<String> prerelease = match.group(5) == null ? List.of() : Arrays.asList(match.group(5).split("\\."));
        for (String identifier : prerelease) {
            if (identifier.matches("[0-9]+") && identifier.length() > 1 && identifier.startsWith("0")) {
                throw invalid("prerelease", text);
            }
        }
        return new PackVersion(Integer.parseInt(match.group(1)),
                match.group(2) == null ? 0 : Integer.parseInt(match.group(2)),
                match.group(3) == null ? 0 : Integer.parseInt(match.group(3)),
                match.group(4) == null ? 0 : Integer.parseInt(match.group(4)), prerelease);
    }

    public static void validateRange(String range) {
        validateRange(range, false);
    }

    static void validateRange(String range, boolean mod) {
        if ("*".equals(range)) return;
        if (range == null || range.isBlank() || !range.equals(range.trim())) throw invalid("range", range);
        for (String term : range.split(" +")) {
            String version = term.replaceFirst("^(>=|<=|>|<|=)", "");
            parse(version, mod);
        }
    }

    public static boolean satisfies(String version, String range) {
        validateRange(range);
        if ("*".equals(range)) return true;
        try { return parse(version).matches(range, false); }
        catch (IllegalArgumentException invalid) { return false; }
    }

    /// The descriptor already validated this range. Preserve unparseable installed versions for diagnostics.
    static boolean satisfiesMod(String version, String range) {
        return "*".equals(range) || parse(version, true).matches(range, true);
    }

    private boolean matches(String range, boolean mod) {
        for (String term : range.split(" +")) {
            String operator = term.startsWith(">=") || term.startsWith("<=") ? term.substring(0, 2)
                    : term.startsWith(">") || term.startsWith("<") || term.startsWith("=") ? term.substring(0, 1) : "";
            int order = compareTo(parse(term.substring(operator.length()), mod));
            boolean accepted = switch (operator) {
                case ">=" -> order >= 0;
                case "<=" -> order <= 0;
                case ">" -> order > 0;
                case "<" -> order < 0;
                default -> order == 0;
            };
            if (!accepted) return false;
        }
        return true;
    }

    @Override
    public int compareTo(PackVersion other) {
        int order = Integer.compare(major, other.major);
        if (order == 0) order = Integer.compare(minor, other.minor);
        if (order == 0) order = Integer.compare(patch, other.patch);
        if (order == 0) order = Integer.compare(revision, other.revision);
        if (order != 0) return order;
        if (prerelease.isEmpty()) return other.prerelease.isEmpty() ? 0 : 1;
        if (other.prerelease.isEmpty()) return -1;
        for (int index = 0; index < Math.min(prerelease.size(), other.prerelease.size()); index++) {
            String left = prerelease.get(index), right = other.prerelease.get(index);
            boolean leftNumeric = left.matches("[0-9]+"), rightNumeric = right.matches("[0-9]+");
            if (leftNumeric && rightNumeric) {
                order = Integer.compare(left.length(), right.length());
                if (order == 0) order = left.compareTo(right);
            } else if (leftNumeric != rightNumeric) order = leftNumeric ? -1 : 1;
            else order = left.compareTo(right);
            if (order != 0) return order;
        }
        return Integer.compare(prerelease.size(), other.prerelease.size());
    }

    private static IllegalArgumentException invalid(String field, String value) {
        return new IllegalArgumentException("[NEKO-1016] Invalid pack " + field + ": " + value);
    }
}
