package com.tkisor.nekojs.api.spec;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/// Shared evaluator and canonical formatter for [PlatformAvailability] constraints.
///
/// Used as the single source of truth by both `SpecCoverageProcessor` (compile-time enforcement)
/// and `PlatformSpecContractGateTest` (compiled-surface gate verification).
public final class PlatformAvailabilityMatcher {

    private static final Pattern VERSION_PATTERN =
            Pattern.compile("^[0-9]+(\\.[0-9]+)*([+-][0-9A-Za-z._-]+)?$");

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

        String minMc = availability.minMc();
        if (minMc != null && !minMc.isBlank()) {
            if (!isValidVersion(minMc)) {
                throw new IllegalArgumentException("Invalid minMc version: '" + minMc + "'");
            }
            if (mcVersion == null || mcVersion.isBlank()) {
                return false;
            }
            if (compareVersions(mcVersion, minMc) < 0) {
                return false;
            }
        }

        String maxMc = availability.maxMc();
        if (maxMc != null && !maxMc.isBlank()) {
            if (!isValidVersion(maxMc)) {
                throw new IllegalArgumentException("Invalid maxMc version: '" + maxMc + "'");
            }
            if (mcVersion == null || mcVersion.isBlank()) {
                return false;
            }
            if (compareVersions(mcVersion, maxMc) > 0) {
                return false;
            }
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
        int[] leftParts = parseVersionSegments(left);
        int[] rightParts = parseVersionSegments(right);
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
        if (version == null || version.isBlank()) {
            return false;
        }
        String trimmed = version.trim();
        if (!VERSION_PATTERN.matcher(trimmed).matches()) {
            return false;
        }
        String core = stripSuffix(trimmed);
        for (String segment : core.split("\\.")) {
            try {
                Integer.parseInt(segment);
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return true;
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

    private static int[] parseVersionSegments(String version) {
        if (!isValidVersion(version)) {
            throw new IllegalArgumentException("Invalid Minecraft version: '" + version + "'");
        }
        String core = stripSuffix(version.trim());
        String[] tokens = core.split("\\.");
        int[] segments = new int[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            segments[i] = Integer.parseInt(tokens[i]);
        }
        return segments;
    }

    private static String stripSuffix(String trimmedVersion) {
        int dash = trimmedVersion.indexOf('-');
        int plus = trimmedVersion.indexOf('+');
        int cut = -1;
        if (dash >= 0 && plus >= 0) {
            cut = Math.min(dash, plus);
        } else if (dash >= 0) {
            cut = dash;
        } else if (plus >= 0) {
            cut = plus;
        }
        return cut >= 0 ? trimmedVersion.substring(0, cut) : trimmedVersion;
    }
}
