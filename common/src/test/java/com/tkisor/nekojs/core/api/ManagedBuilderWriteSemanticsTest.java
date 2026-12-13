package com.tkisor.nekojs.core.api;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.api.ApiSurfaceTestSupport;
import com.tkisor.nekojs.api.data.NbtEntry;
import com.tkisor.nekojs.api.data.NbtValue;
import com.tkisor.nekojs.api.surface.ApiManifest;
import com.tkisor.nekojs.api.surface.ApiRuntimeVersions;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import com.tkisor.nekojs.api.surface.LoaderVersion;
import com.tkisor.nekojs.api.surface.RuntimeDist;
import com.tkisor.nekojs.api.surface.ScriptTypeId;
import com.tkisor.nekojs.platform.IModInfo;
import com.tkisor.nekojs.platform.IPlatform;
import com.tkisor.nekojs.probe.backend.typescript.ManagedApiDeclarationGenerator;
import com.tkisor.nekojs.wrapper.nbt.CompoundTagBuilderJS;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import graal.graalvm.polyglot.Context;
import java.lang.reflect.Modifier;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks managed builder field writes, equivalent NBT writes and snapshot isolation.
/// The contract exposes NBT builder creation and read-only entry accessors.
class ManagedBuilderWriteSemanticsTest {

    private static final URI CODE_SOURCE = URI.create("file:///test-nekojs-builder.jar");

    /// Compares script assignment with direct Java field writes, not implicit JavaBean setter calls.
    @Test
    void propertyAssignmentWritesPublicFieldThroughGraalRuntime() {
        try (Context context = Context.newBuilder("js")
                .allowAllAccess(true).build()) {
            FieldSemanticsBuilder viaScript = new FieldSemanticsBuilder();
            FieldSemanticsBuilder viaJava = new FieldSemanticsBuilder();
            context.getBindings("js").putMember("b", viaScript);

            context.eval("js", "b.maxStackSize = 16; b.rarity = 'rare';");
            viaJava.maxStackSize = 16;
            viaJava.rarity = "rare";

            assertEquals(viaJava.maxStackSize, viaScript.maxStackSize,
                    "script property write must hit the public field exactly like a Java write");
            assertEquals(viaJava.rarity, viaScript.rarity,
                    "script property write must hit the public field exactly like a Java write");
        }
    }

    /// Public fields without setters isolate host field assignment.
    public static final class FieldSemanticsBuilder {
        public int maxStackSize = 64;
        public String rarity = "common";
    }

    @Test
    void explicitSetterAndTypedPutNormalizeThroughOnePath() {
        CompoundTagBuilderJS viaSetter = new CompoundTagBuilderJS();
        viaSetter.putString("name", "neko").putInt("count", 2);

        CompoundTagBuilderJS viaTypedPut = new CompoundTagBuilderJS();
        viaTypedPut.put("name", NbtValue.string("neko")).put("count", NbtValue.intValue(2));

        assertEquals(viaSetter.build(), viaTypedPut.build(),
                "explicit setter and typed put must normalize to the identical compound value");

        // Nested compounds and lists go through the same single normalization path
        CompoundTagBuilderJS nestedSetter = new CompoundTagBuilderJS();
        nestedSetter.putCompound("inner", new CompoundTagBuilderJS().putString("a", "b"))
                .putList("items", List.of(NbtValue.intValue(1), NbtValue.intValue(2)));
        CompoundTagBuilderJS nestedTyped = new CompoundTagBuilderJS();
        nestedTyped.put("inner", NbtValue.compound(Map.of("a", NbtValue.string("b"))))
                .put("items", NbtValue.list(List.of(NbtValue.intValue(1), NbtValue.intValue(2))));
        assertEquals(nestedSetter.build(), nestedTyped.build(),
                "nested writes must normalize identically across both spellings");
    }

    @Test
    void builtValueKeepsFinalIdentity() {
        CompoundTagBuilderJS builder = new CompoundTagBuilderJS();
        builder.putString("a", "1");
        NbtValue.CompoundValue snapshot = builder.build();

        builder.putInt("b", 2);
        builder.putString("a", "overwritten");

        assertEquals(NbtValue.compound(Map.of("a", NbtValue.string("1"))), snapshot,
                "built snapshot must not be affected by later builder mutations (final identity)");
        assertEquals(2, builder.build().values().size());
    }

    @Test
    void readOnlyMembersPromiseAccessorsOnly() {
        Set<String> contractIds = contractIds();
        assertTrue(contractIds.contains("member:NbtEntry.key"), "NbtEntry.key accessor must be promised");
        assertTrue(contractIds.contains("member:NbtEntry.value"), "NbtEntry.value accessor must be promised");
        assertTrue(contractIds.stream().noneMatch(id -> id.startsWith("member:NbtEntry.set")
                        || id.startsWith("member:NbtEntry.with") || id.startsWith("member:NbtEntry.clear")),
                "read-only members must not gain setter symbols in the contract");
        for (var method : NbtEntry.class.getDeclaredMethods()) {
            if (method.isSynthetic() || method.isBridge()) continue;
            assertTrue(Modifier.isPublic(method.getModifiers()),
                    "NbtEntry must not expose non-public surprises");
        }
    }

    @Test
    void builderCreationIsContractPromiseWithDerivationParity() {
        Set<String> contractIds = contractIds();
        assertTrue(contractIds.contains("member:NBT.compound"),
                "NBT.compound builder creation must be a contract promise");

        CoreManagedApiBootstrap.CoreManagedApi core = CoreManagedApiBootstrap.load(
                new EmptyPlatform(), CODE_SOURCE);
        FrozenApiRegistry registry = JsApiSurfaceResolver.resolve(
                ApiSurfaceTestSupport.serverEnvironment(), core.symbols(), core.contributions(), List.of());

        ApiManifest manifest = ApiManifestGenerator.generate(
                ApiRuntimeVersionReader.read(), "test", "1.21.1",
                registry.environmentSnapshot().surfaceSnapshot());
        assertTrue(manifest.symbols().stream().anyMatch(s -> s.id().equals("member:NBT.compound")),
                "manifest must carry the builder creation symbol");

        String ts = new ManagedApiDeclarationGenerator()
                .generate(Map.of(ScriptType.SERVER, registry.environmentSnapshot()), ScriptType.SERVER);
        assertTrue(ts.contains("compound("), "TS declaration must declare the builder creation");
        assertFalse(ts.contains("putCompoundKey"), "declaration must not invent non-runtime members");
    }

    // ---------- helpers ----------

    private static Set<String> contractIds() {
        return CoreManagedApiBootstrap.buildContractSymbols().stream()
                .map(s -> s.id().value()).collect(Collectors.toSet());
    }

    private static final class EmptyPlatform implements IPlatform {
        @Override public boolean isClient() { return false; }
        @Override public boolean isDevelopment() { return true; }
        @Override public String getMcVersion() { return "1.21.1"; }
        @Override public Path getGameDir() { return Path.of("."); }
        @Override public Map<String, IModInfo> getMods() { return Map.of(); }
        @Override public IModInfo getInfo(String modID) { return null; }
        @Override public String getLoaderId() { return "test"; }
        @Override public String getLoaderVersion() { return "0.0.0"; }
    }
}
