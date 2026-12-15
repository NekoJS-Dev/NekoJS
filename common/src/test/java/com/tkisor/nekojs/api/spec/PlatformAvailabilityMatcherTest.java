package com.tkisor.nekojs.api.spec;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Unit tests for [PlatformAvailabilityMatcher].
class PlatformAvailabilityMatcherTest {

    @PlatformAvailability
    private interface AllSpec {}

    @PlatformAvailability(loaders = {"neoforge", "fabric"})
    private interface ModernLoadersSpec {}

    @PlatformAvailability(loaders = {" NeoForge ", "FABRIC", "neoforge"})
    private interface MixedCaseLoadersSpec {}

    @PlatformAvailability(minMc = "26.1")
    private interface MinMcSpec {}

    @PlatformAvailability(maxMc = "1.21.1")
    private interface MaxMcSpec {}

    @PlatformAvailability(loaders = {"neoforge"}, minMc = "26.1", maxMc = "26.2")
    private interface CombinedSpec {}

    @PlatformAvailability(minMc = "not-a-version")
    private interface InvalidMinSpec {}

    @PlatformAvailability(loaders = "fabric", minMc = "26.1", maxMc = "26.2147483648")
    private interface OverflowingMaxSpec {}

    @Test
    void matchesNullOrDefaultOnAnyFutureLoaderAndVersion() {
        PlatformAvailability all = AllSpec.class.getAnnotation(PlatformAvailability.class);
        assertTrue(PlatformAvailabilityMatcher.matches(null, "quilt", "27.0"));
        assertTrue(PlatformAvailabilityMatcher.matches(all, "quilt", "27.0"));
        assertTrue(PlatformAvailabilityMatcher.matches(all, "neoforge", null));
        assertTrue(PlatformAvailabilityMatcher.matches(all, null, null));
    }

    @Test
    void matchesLoadersCaseInsensitively() {
        PlatformAvailability modern = ModernLoadersSpec.class.getAnnotation(PlatformAvailability.class);
        assertTrue(PlatformAvailabilityMatcher.matches(modern, "neoforge", "26.1.2"));
        assertTrue(PlatformAvailabilityMatcher.matches(modern, "NEOFORGE", "1.21.1"));
        assertTrue(PlatformAvailabilityMatcher.matches(modern, " fabric ", "26.2"));
        assertTrue(PlatformAvailabilityMatcher.matches(modern, "fabric", null));
        assertFalse(PlatformAvailabilityMatcher.matches(modern, "cleanroom", "1.12.2"));
        assertFalse(PlatformAvailabilityMatcher.matches(modern, "quilt", "27.0"));
        assertFalse(PlatformAvailabilityMatcher.matches(modern, "", "26.1.2"));
        assertFalse(PlatformAvailabilityMatcher.matches(modern, null, "26.1.2"));
    }

    @Test
    void matchesMinAndMaxMcVersionsInclusively() {
        PlatformAvailability minOnly = MinMcSpec.class.getAnnotation(PlatformAvailability.class);
        assertTrue(PlatformAvailabilityMatcher.matches(minOnly, "quilt", "26.1"));
        assertTrue(PlatformAvailabilityMatcher.matches(minOnly, "fabric", "26.1.2"));
        assertTrue(PlatformAvailabilityMatcher.matches(minOnly, "fabric", "26.2"));
        assertTrue(PlatformAvailabilityMatcher.matches(minOnly, "neoforge", "27.0"));
        assertFalse(PlatformAvailabilityMatcher.matches(minOnly, "neoforge", "1.21.1"));
        assertFalse(PlatformAvailabilityMatcher.matches(minOnly, "neoforge", null));
        assertFalse(PlatformAvailabilityMatcher.matches(minOnly, "neoforge", "   "));

        PlatformAvailability maxOnly = MaxMcSpec.class.getAnnotation(PlatformAvailability.class);
        assertTrue(PlatformAvailabilityMatcher.matches(maxOnly, "neoforge", "1.21.1"));
        assertTrue(PlatformAvailabilityMatcher.matches(maxOnly, "cleanroom", "1.12.2"));
        assertFalse(PlatformAvailabilityMatcher.matches(maxOnly, "neoforge", "26.1"));
        assertFalse(PlatformAvailabilityMatcher.matches(maxOnly, "neoforge", null));
    }

    @Test
    void matchesCombinedLoaderAndVersionRange() {
        PlatformAvailability combined = CombinedSpec.class.getAnnotation(PlatformAvailability.class);
        assertTrue(PlatformAvailabilityMatcher.matches(combined, "neoforge", "26.1"));
        assertTrue(PlatformAvailabilityMatcher.matches(combined, "NeoForge", "26.1.2"));
        assertTrue(PlatformAvailabilityMatcher.matches(combined, "neoforge", "26.2"));
        assertTrue(PlatformAvailabilityMatcher.matches(combined, "neoforge", "26.2.0"));
        assertFalse(PlatformAvailabilityMatcher.matches(combined, "neoforge", "26.2.1"));
        assertFalse(PlatformAvailabilityMatcher.matches(combined, "neoforge", "1.21.1"));
        assertFalse(PlatformAvailabilityMatcher.matches(combined, "fabric", "26.1.2"));
    }

    @Test
    void compareVersionsPadsShorterListsAndComparesNumerically() {
        assertEquals(0, PlatformAvailabilityMatcher.compareVersions("26.2", "26.2.0"));
        assertEquals(0, PlatformAvailabilityMatcher.compareVersions("26.2.0", "26.2"));
        assertTrue(PlatformAvailabilityMatcher.compareVersions("26.1", "26.1.2") < 0);
        assertTrue(PlatformAvailabilityMatcher.compareVersions("1.21.1", "26.1") < 0);
        assertTrue(PlatformAvailabilityMatcher.compareVersions("27.0", "26.2.0") > 0);
        assertTrue(PlatformAvailabilityMatcher.compareVersions("1.21.10", "1.21.2") > 0);
        assertEquals(0, PlatformAvailabilityMatcher.compareVersions("26.1-rc1", "26.1.0"));
        assertEquals(0, PlatformAvailabilityMatcher.compareVersions("26.1+build.1", "26.1"));
    }

    @Test
    void isValidVersionRejectsInvalidStrings() {
        assertTrue(PlatformAvailabilityMatcher.isValidVersion("1.21.1"));
        assertTrue(PlatformAvailabilityMatcher.isValidVersion("26.1"));
        assertTrue(PlatformAvailabilityMatcher.isValidVersion("26.2.0"));
        assertTrue(PlatformAvailabilityMatcher.isValidVersion(" 26.1.2 "));
        assertTrue(PlatformAvailabilityMatcher.isValidVersion("26.1-rc1"));
        assertTrue(PlatformAvailabilityMatcher.isValidVersion("26.1+build.4"));

        assertFalse(PlatformAvailabilityMatcher.isValidVersion(null));
        assertFalse(PlatformAvailabilityMatcher.isValidVersion(""));
        assertFalse(PlatformAvailabilityMatcher.isValidVersion("   "));
        assertFalse(PlatformAvailabilityMatcher.isValidVersion("abc"));
        assertFalse(PlatformAvailabilityMatcher.isValidVersion("1..2"));
        assertFalse(PlatformAvailabilityMatcher.isValidVersion(".1.2"));
        assertFalse(PlatformAvailabilityMatcher.isValidVersion("1.2."));
        assertFalse(PlatformAvailabilityMatcher.isValidVersion("1.21.1-"));
        assertFalse(PlatformAvailabilityMatcher.isValidVersion("1.2.a"));
    }

    @Test
    void invalidVersionsThrowIllegalArgumentException() {
        assertThrows(IllegalArgumentException.class,
                () -> PlatformAvailabilityMatcher.compareVersions("abc", "26.1"));
        assertThrows(IllegalArgumentException.class,
                () -> PlatformAvailabilityMatcher.compareVersions("26.1", "1..2"));
        PlatformAvailability invalidMin = InvalidMinSpec.class.getAnnotation(PlatformAvailability.class);
        assertThrows(IllegalArgumentException.class,
                () -> PlatformAvailabilityMatcher.matches(invalidMin, "neoforge", "26.1.2"));
    }

    @Test
    void boundsValidateOnlyWhenReachedAndKeepTheirDiagnostics() {
        PlatformAvailability all = AllSpec.class.getAnnotation(PlatformAvailability.class);
        PlatformAvailability bounded = OverflowingMaxSpec.class.getAnnotation(PlatformAvailability.class);
        assertTrue(PlatformAvailabilityMatcher.matches(all, "fabric", "not-a-version"));
        assertFalse(PlatformAvailabilityMatcher.matches(bounded, "neoforge", "not-a-version"));
        assertFalse(PlatformAvailabilityMatcher.matches(bounded, "fabric", "26.0"));
        assertFalse(PlatformAvailabilityMatcher.isValidVersion("26.2147483648"));
        assertTrue(PlatformAvailabilityMatcher.isValidVersion("26.2147483647-rc1"));
        assertEquals("Invalid maxMc version: '26.2147483648'", assertThrows(IllegalArgumentException.class,
                () -> PlatformAvailabilityMatcher.matches(bounded, "fabric", "26.1")).getMessage());
        assertEquals("Invalid Minecraft version: 'broken'", assertThrows(IllegalArgumentException.class,
                () -> PlatformAvailabilityMatcher.matches(bounded, "fabric", "broken")).getMessage());
    }

    @Test
    void describeProducesCanonicalDeterministicStrings() {
        assertEquals("all", PlatformAvailabilityMatcher.describe(null));
        assertEquals("all", PlatformAvailabilityMatcher.describe(
                AllSpec.class.getAnnotation(PlatformAvailability.class)));
        assertEquals("loaders=fabric,neoforge", PlatformAvailabilityMatcher.describe(
                ModernLoadersSpec.class.getAnnotation(PlatformAvailability.class)));
        assertEquals("loaders=fabric,neoforge", PlatformAvailabilityMatcher.describe(
                MixedCaseLoadersSpec.class.getAnnotation(PlatformAvailability.class)));
        assertEquals("minMc=26.1", PlatformAvailabilityMatcher.describe(
                MinMcSpec.class.getAnnotation(PlatformAvailability.class)));
        assertEquals("maxMc=1.21.1", PlatformAvailabilityMatcher.describe(
                MaxMcSpec.class.getAnnotation(PlatformAvailability.class)));
        assertEquals("loaders=neoforge;minMc=26.1;maxMc=26.2", PlatformAvailabilityMatcher.describe(
                CombinedSpec.class.getAnnotation(PlatformAvailability.class)));
    }

    @Test
    void hasVersionBoundsDetectsMinOrMax() {
        assertFalse(PlatformAvailabilityMatcher.hasVersionBounds(null));
        assertFalse(PlatformAvailabilityMatcher.hasVersionBounds(
                AllSpec.class.getAnnotation(PlatformAvailability.class)));
        assertFalse(PlatformAvailabilityMatcher.hasVersionBounds(
                ModernLoadersSpec.class.getAnnotation(PlatformAvailability.class)));
        assertTrue(PlatformAvailabilityMatcher.hasVersionBounds(
                MinMcSpec.class.getAnnotation(PlatformAvailability.class)));
        assertTrue(PlatformAvailabilityMatcher.hasVersionBounds(
                MaxMcSpec.class.getAnnotation(PlatformAvailability.class)));
        assertTrue(PlatformAvailabilityMatcher.hasVersionBounds(
                CombinedSpec.class.getAnnotation(PlatformAvailability.class)));
    }
}
