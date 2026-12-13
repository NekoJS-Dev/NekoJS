package com.tkisor.nekojs.api.spec;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/// Evaluates and formats [PlatformAvailability] constraints for compile-time checks
/// and verification of the compiled API.
public final class PlatformAvailabilityMatcher {

    private static final Pattern VERSION_PATTERN =
            Pattern.compile("^([0-9]+(?:\\.[0-9]+)*)(?:[+-][0-9A-Za-z._-]+)?$");

    private PlatformAvailabilityMatcher() {}

    /// Returns whether the given target `loader` and `mcVersion` satisfy `availability`.
    ///
    /// - A `null` availability matches every target.
    /// - If `availability.loaders()` is non-empty, `loader` must be non-blank and match at least
    ///   one entry case-insensitively after trimming.
    /// - If `availability.minMc()` is non-blank, `mcVersion` must be non-blank and `>= minMc`.
    /// - If `availability.maxMc()` is non-blank, `mcVersion` must be non-blank and `<= maxMc`.
    ///
    /// @throws IllegalArgumentException if a non-blank `minMc`, `maxMc`, or evaluated `mcVersion`
    ///         is not a valid dot-separated numeric version string
    public static boolean matches(PlatformAvailability availability, String loader, String mcVersion) {
        if (availability == null) {
            return true;
        }

        String[] loaders = availability.loaders();
        if (loaders.length > 0) {
            if (loader == null || loader.isBlank()) {
                return false;
            }
            String normalizedLoader = loader.trim().toLowerCase(Locale.ROOT);
            boolean loaderMatched = false;
            for (String candidate : loaders) {
                if (candidate != null && !candidate.isBlank()
                        && candidate.trim().toLowerCase(Locale.ROOT).equals(normalizedLoader)) {
                    loaderMatched = true;
                    break;
                }
            }
            if (!loaderMatched) {
                return false;
            }
        }

        int[] target = null;
        String minMc = availability.minMc();
        if (minMc != null && !minMc.isBlank()) {
            int[] minimum = requireVersion(minMc, "minMc");
            if (mcVersion == null || mcVersion.isBlank()) return false;
            target = requireVersion(mcVersion, "Minecraft");
            if (compareSegments(target, minimum) < 0) return false;
        }

        String maxMc = availability.maxMc();
        if (maxMc != null && !maxMc.isBlank()) {
            int[] maximum = requireVersion(maxMc, "maxMc");
            if (mcVersion == null || mcVersion.isBlank()) return false;
            if (target == null) target = requireVersion(mcVersion, "Minecraft");
            return compareSegments(target, maximum) <= 0;
        }
        return true;
    }

    /// Returns whether `availability` specifies a `minMc` or `maxMc` version bound.
    public static boolean hasVersionBounds(PlatformAvailability availability) {
        if (availability == null) {
            return false;
        }
        return (availability.minMc() != null && !availability.minMc().isBlank())
                || (availability.maxMc() != null && !availability.maxMc().isBlank());
    }

    /// Compares two dot-separated numeric Minecraft version strings.
    ///
    /// Pre-release (`-...`) or build (`+...`) suffixes are stripped before comparing numeric
    /// segments, and shorter segment lists are zero-padded so `26.2` equals `26.2.0` and
    /// `26.1` is less than `26.1.2`.
    ///
    /// @throws IllegalArgumentException if either argument is null, blank, or not a valid version
    public static int compareVersions(String left, String right) {
        return compareSegments(requireVersion(left, "Minecraft"), requireVersion(right, "Minecraft"));
    }

    private static int compareSegments(int[] leftParts, int[] rightParts) {
        int len = Math.max(leftParts.length, rightParts.length);
        for (int i = 0; i < len; i++) {
            int l = i < leftParts.length ? leftParts[i] : 0;
            int r = i < rightParts.length ? rightParts[i] : 0;
            if (l != r) {
                return Integer.compare(l, r);
            }
        }
        return 0;
    }

    /// Returns whether `version` is a valid dot-separated numeric version string (optionally
    /// followed by a `-qualifier` or `+build` suffix).
    public static boolean isValidVersion(String version) {
        return parseVersionSegments(version) != null;
    }

    /// Returns a canonical, deterministic description of `availability`:
    /// - `"all"` if `availability` is `null` or leaves all dimensions unconstrained
    /// - Otherwise, non-empty parts joined by `";"` in fixed order:
    ///   `loaders=<sorted lowercase comma-joined>`, `minMc=<trimmed>`, `maxMc=<trimmed>`.
    public static String describe(PlatformAvailability availability) {
        if (availability == null) {
            return "all";
        }

        List<String> parts = new ArrayList<>(3);

        String[] loaders = availability.loaders();
        if (loaders.length > 0) {
            Set<String> sortedLoaders = new TreeSet<>();
            for (String loader : loaders) {
                if (loader != null && !loader.isBlank()) {
                    sortedLoaders.add(loader.trim().toLowerCase(Locale.ROOT));
                }
            }
            if (!sortedLoaders.isEmpty()) {
                parts.add("loaders=" + String.join(",", sortedLoaders));
            }
        }

        String minMc = availability.minMc();
        if (minMc != null && !minMc.isBlank()) {
            parts.add("minMc=" + minMc.trim());
        }

        String maxMc = availability.maxMc();
        if (maxMc != null && !maxMc.isBlank()) {
            parts.add("maxMc=" + maxMc.trim());
        }

        return parts.isEmpty() ? "all" : String.join(";", parts);
    }

    private static int[] requireVersion(String version, String field) {
        int[] segments = parseVersionSegments(version);
        if (segments == null) {
            throw new IllegalArgumentException("Invalid " + field + " version: '" + version + "'");
        }
        return segments;
    }

    private static int[] parseVersionSegments(String version) {
        if (version == null || version.isBlank()) return null;
        var match = VERSION_PATTERN.matcher(version.trim());
        if (!match.matches()) return null;
        String[] tokens = match.group(1).split("\\.");
        int[] segments = new int[tokens.length];
        try {
            for (int i = 0; i < tokens.length; i++) {
                segments[i] = Integer.parseInt(tokens[i]);
            }
        } catch (NumberFormatException overflow) {
            return null;
        }
        return segments;
    }
}
