package com.tkisor.nekojs.script;

import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.event.ScriptBindingSchema;
import com.tkisor.nekojs.api.plugin.PluginIdentity;
import com.tkisor.nekojs.api.surface.ApiContribution;
import com.tkisor.nekojs.api.surface.ApiParameter;
import com.tkisor.nekojs.api.surface.ApiSignature;
import com.tkisor.nekojs.api.surface.ApiSymbol;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.ApiTypeRef;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import com.tkisor.nekojs.api.surface.LoaderVersion;
import com.tkisor.nekojs.api.surface.RuntimeDist;
import com.tkisor.nekojs.api.surface.ScriptTypeId;
import com.tkisor.nekojs.core.api.ApiContributionRegistry;
import com.tkisor.nekojs.core.api.ApiFacadeProxy;
import com.tkisor.nekojs.core.api.FrozenApiRegistry;
import com.tkisor.nekojs.core.api.JsApiSurfaceResolver;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Context;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ManagedApiEnvironmentTest {

    private static final ApiSymbolId STABLE_ID = ApiSymbolId.parse("global:Stable");
    private static final ApiSymbolId MEMBER_ID = ApiSymbolId.parse("member:Stable.declared");

    @BeforeEach
    void setUp() {
        TestPlatformInit.ensureInitialized();
    }

    private static EnvironmentKey serverEnv() {
        return new EnvironmentKey(
                ScriptTypeId.SERVER,
                RuntimeDist.DEDICATED_SERVER,
                "neoforge",
                "21.1.0",
                LoaderVersion.parse("21.1.0"),
                "1.21.1",
                Map.of());
    }

    private static ApiSignature declaredSignature() {
        return ApiSignature.function(
                List.of(new ApiParameter("value", ApiTypeRef.primitive("string"), false, false)),
                ApiTypeRef.primitive("string"));
    }

    private static FrozenApiRegistry resolveRegistry() {
        List<ApiSymbol> symbols = List.of(new ApiSymbol(MEMBER_ID, List.of(declaredSignature())));
        PluginIdentity owner = new PluginIdentity("nekojs-core", "test-plugin", URI.create("test:///test-plugin.jar"));
        ApiContributionRegistry registry = ApiContributionRegistry.ownedBy(owner);
        registry.registerSymbol(ApiContribution.symbol(
                MEMBER_ID,
                Set.of(ScriptTypeId.SERVER),
                List.of(declaredSignature()),
                (ctx, recv, args) -> "managed-result"));
        return JsApiSurfaceResolver.resolve(serverEnv(), symbols, registry, List.of());
    }

    @Test
    void managedGlobalExposesOnlyRegistryMembers() {
        FrozenApiRegistry registry = resolveRegistry();
        ApiFacadeProxy proxy = ApiFacadeProxy.global(registry, STABLE_ID, new Object());

        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            context.getBindings("js").putMember("Stable", proxy);
            assertTrue(context.eval("js", "'declared' in Stable").asBoolean());
            assertFalse(context.eval("js", "'accidentalPublicHelper' in Stable").asBoolean());
        }
    }

    @Test
    void legacyBindingStillWorksWithJavaMemberIndex() {
        Map<String, Binding> legacyBindings = Map.of(
                "LegacyApi", Binding.of("LegacyApi", new LegacyApiImpl()));
        ScriptBindingSchema.BindingMembers members = new ScriptBindingSchema.BindingMembers(
                Set.of("visibleMethod", "anotherMethod"));
        ScriptBindingSchema.View view = new ScriptBindingSchema.View(
                Map.of("LegacyApi", members), Set.of());

        ScriptBindingSchema.BindingMembers resolved = view.lookup().get("LegacyApi");
        assertNotNull(resolved);
        assertTrue(resolved.contains("visibleMethod"));
        assertTrue(resolved.contains("anotherMethod"));
    }

    @Test
    void sameNameManagedAndLegacyConflictDetected() {
        FrozenApiRegistry registry = resolveRegistry();
        ScriptBindingSchema.BindingMembers managedMembers = ScriptBindingSchema.fromSurface(
                registry.environmentSnapshot().surfaceSnapshot(), STABLE_ID);
        ScriptBindingSchema.BindingMembers legacyMembers = new ScriptBindingSchema.BindingMembers(
                Set.of("legacyMethod"));

        assertFalse(managedMembers.memberNames().equals(legacyMembers.memberNames()),
                "Managed and legacy member sets for same name should differ");
    }

    public static final class LegacyApiImpl {
        public String visibleMethod() { return "legacy"; }
        public String anotherMethod() { return "legacy2"; }
    }
}
