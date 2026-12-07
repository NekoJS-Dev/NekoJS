package com.tkisor.nekojs.api.surface;

import com.tkisor.nekojs.api.plugin.PluginIdentity;
import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.*;

class ApiDescriptorModelTest {

    @Test
    void loaderVersionParsesRealNeoForgeVersions() {
        LoaderVersion v1 = LoaderVersion.parse("26.1.2.36-beta");
        assertEquals(26, v1.segments().get(0));
        assertEquals(1, v1.segments().get(1));
        assertEquals(2, v1.segments().get(2));
        assertEquals(36, v1.segments().get(3));
        assertEquals("beta", v1.qualifier());

        LoaderVersion v2 = LoaderVersion.parse("26.2.0.7-beta");
        assertEquals(26, v2.segments().get(0));
        assertEquals(2, v2.segments().get(1));
        assertEquals(0, v2.segments().get(2));
        assertEquals(7, v2.segments().get(3));
        assertEquals("beta", v2.qualifier());

        LoaderVersion v3 = LoaderVersion.parse("0.5.14-alpha");
        assertEquals(0, v3.segments().get(0));
        assertEquals(5, v3.segments().get(1));
        assertEquals(14, v3.segments().get(2));
        assertEquals("alpha", v3.qualifier());
    }

    @Test
    void loaderVersionComparisonMissingSegmentsDefaultZero() {
        LoaderVersion short1 = LoaderVersion.parse("1.0");
        LoaderVersion long1 = LoaderVersion.parse("1.0.0.0");
        assertEquals(0, short1.compareTo(long1));
    }

    @Test
    void loaderVersionPrereleaseBelowRelease() {
        LoaderVersion pre = LoaderVersion.parse("1.0.0-beta");
        LoaderVersion rel = LoaderVersion.parse("1.0.0");
        assertTrue(pre.compareTo(rel) < 0);
    }

    @Test
    void loaderVersionQualifierComparisonByUnicode() {
        LoaderVersion alpha = LoaderVersion.parse("1.0.0-alpha");
        LoaderVersion beta = LoaderVersion.parse("1.0.0-beta");
        assertTrue(alpha.compareTo(beta) < 0);
    }

    @Test
    void pluginIdentityEquality() {
        PluginIdentity id1 = new PluginIdentity("nekojs", "core", URI.create("test:///core.jar"));
        PluginIdentity id2 = new PluginIdentity("nekojs", "core", URI.create("test:///core.jar"));
        assertEquals(id1, id2);
        assertEquals(id1.hashCode(), id2.hashCode());
    }

    @Test
    void legacyGlobalReservation() {
        LegacyGlobalReservation reservation = new LegacyGlobalReservation(
                "Item", ApiSymbolId.parse("global:Item"));
        assertEquals("Item", reservation.globalName());
        assertEquals("global:Item", reservation.targetId().value());
    }

    @Test
    void apiRuntimeVersionsPhase1Defaults() {
        ApiRuntimeVersions versions = new ApiRuntimeVersions(
                "0.1.0", ApiVersion.parse("0.0.0"),
                ApiVersion.parse("0.0.0"), ApiVersion.parse("0.0.0"), 1);
        assertEquals("0.1.0", versions.nekojsVersion());
        assertEquals(ApiVersion.parse("0.0.0"), versions.apiVersion());
        assertEquals(ApiVersion.parse("0.0.0"), versions.spiVersion());
        assertEquals(ApiVersion.parse("0.0.0"), versions.runtimeContractVersion());
        assertEquals(1, versions.catalogSchemaVersion());
    }
}
