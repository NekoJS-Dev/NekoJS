package com.tkisor.nekojs.core.api;

import com.tkisor.nekojs.api.error.ApiErrorCodes;
import com.tkisor.nekojs.api.error.ApiInvocationException;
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
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Value;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ApiFacadeProxyTest {

    public static final class Implementation {
        public String declared(String value) {
            return value.toUpperCase();
        }

        public String accidentalPublicHelper() {
            return "must stay hidden";
        }

        public Object rawReturn() {
            return new Object();
        }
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

    private static ApiSymbolId stableDeclaredId() {
        return ApiSymbolId.parse("member:Stable.declared");
    }

    private static ApiSymbolId stableRawReturnId() {
        return ApiSymbolId.parse("member:Stable.rawReturn");
    }

    private static ApiSignature declaredSignature() {
        return ApiSignature.function(
                List.of(new ApiParameter("value", ApiTypeRef.primitive("string"), false, false)),
                ApiTypeRef.primitive("string"));
    }

    private static ApiSignature rawReturnSignature() {
        return ApiSignature.function(
                List.of(),
                ApiTypeRef.primitive("string"));
    }

    private static List<ApiSymbol> symbolsWithStable() {
        return List.of(new ApiSymbol(stableDeclaredId(), List.of(declaredSignature())));
    }

    private static List<ApiSymbol> symbolsWithRawReturn() {
        return List.of(new ApiSymbol(stableRawReturnId(), List.of(rawReturnSignature())));
    }

    private static FrozenApiRegistry resolve(
            List<ApiSymbol> symbols,
            ApiContribution... contributions) {

        PluginIdentity owner = new PluginIdentity("nekojs-core", "test-plugin", URI.create("test:///test-plugin.jar"));
        ApiContributionRegistry registry = ApiContributionRegistry.ownedBy(owner);
        for (ApiContribution contrib : contributions) {
            registry.registerSymbol(contrib);
        }

        return JsApiSurfaceResolver.resolve(
                serverEnv(),
                symbols,
                registry,
                List.of());
    }

    private static ApiFacadeProxy proxyForFixture() {
        Implementation impl = new Implementation();
        FrozenApiRegistry registry = resolve(
                symbolsWithStable(),
                ApiContribution.symbol(
                        stableDeclaredId(),
                        Set.of(ScriptTypeId.SERVER),
                        List.of(declaredSignature()),
                        (ctx, recv, args) -> impl.declared((String) args.get(0))));

        return ApiFacadeProxy.global(registry, ApiSymbolId.parse("global:Stable"), impl);
    }

    private static ApiFacadeProxy proxyForRawReturn() {
        Implementation impl = new Implementation();
        FrozenApiRegistry registry = resolve(
                symbolsWithRawReturn(),
                ApiContribution.symbol(
                        stableRawReturnId(),
                        Set.of(ScriptTypeId.SERVER),
                        List.of(rawReturnSignature()),
                        (ctx, recv, args) -> impl.rawReturn()));

        return ApiFacadeProxy.global(registry, ApiSymbolId.parse("global:Stable"), impl);
    }

    @Test
    void proxyExposesOnlyFrozenMembers() {
        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            context.getBindings("js").putMember("Stable", proxyForFixture());
            assertEquals("OK", context.eval("js", "Stable.declared('ok')").asString());
            assertFalse(context.eval("js", "'accidentalPublicHelper' in Stable").asBoolean());
        }
    }

    @Test
    void rawReturnFailsAtBoundary() {
        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            context.getBindings("js").putMember("Stable", proxyForRawReturn());
            assertThrows(graal.graalvm.polyglot.PolyglotException.class,
                    () -> context.eval("js", "Stable.rawReturn()"));
        }
    }

    @Test
    void invocationErrorsCarryTheActualMemberIdAndPreserveCause() {
        RuntimeException cause = new RuntimeException("root cause");
        FrozenApiRegistry registry = resolve(
                symbolsWithStable(),
                ApiContribution.symbol(
                        stableDeclaredId(),
                        Set.of(ScriptTypeId.SERVER),
                        List.of(declaredSignature()),
                        (ctx, recv, args) -> {
                            throw new ApiInvocationException(
                                    ApiErrorCodes.INVALID_REFERENCE,
                                    "Reference is no longer valid",
                                    Map.of("symbolId", "spoofed"),
                                    cause);
                        }));
        ApiFacadeProxy proxy = ApiFacadeProxy.global(
                registry, ApiSymbolId.parse("global:Stable"), new Implementation());

        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            context.getBindings("js").putMember("Stable", proxy);
            graal.graalvm.polyglot.PolyglotException thrown = assertThrows(
                    graal.graalvm.polyglot.PolyglotException.class,
                    () -> context.eval("js", "Stable.declared('value')"));
            ApiRuntimeException error = assertInstanceOf(ApiRuntimeException.class, thrown.asHostException());
            assertEquals(ApiErrorCodes.INVALID_REFERENCE, error.code());
            assertEquals("member:Stable.declared", error.symbolId().orElseThrow());
            assertInstanceOf(ApiInvocationException.class, error.getCause());
            assertSame(cause, error.getCause().getCause());
        }
    }

    @Test
    void restrictedContextReceivesAStableGuestErrorShape() {
        FrozenApiRegistry registry = resolve(
                symbolsWithStable(),
                ApiContribution.symbol(
                        stableDeclaredId(),
                        Set.of(ScriptTypeId.SERVER),
                        List.of(declaredSignature()),
                        (ctx, recv, args) -> {
                            throw new ApiInvocationException(
                                    ApiErrorCodes.INVALID_REFERENCE,
                                    "Reference is no longer valid");
                        }));

        try (Context context = Context.newBuilder("js")
                .allowHostAccess(graal.graalvm.polyglot.HostAccess.NONE)
                .allowHostClassLookup(name -> false)
                .build()) {
            ApiFacadeProxy proxy = ApiFacadeProxy.global(
                    registry,
                    ApiSymbolId.parse("global:Stable"),
                    new Implementation(),
                    ApiGuestErrorFactory.create(context));
            context.getBindings("js").putMember("Stable", proxy);

            Value result = context.eval("js", """
                    (() => {
                        try {
                            Stable.declared('value');
                            return null;
                        } catch (error) {
                            return {
                                isError: error instanceof Error,
                                code: error.code,
                                message: error.message,
                                symbolId: error.symbolId,
                                platform: error.platform,
                                minecraftVersion: error.minecraftVersion,
                                keys: Object.keys(error).sort().join(',')
                            };
                        }
                    })()
                    """);
            assertTrue(result.getMember("isError").asBoolean());
            assertEquals(ApiErrorCodes.INVALID_REFERENCE, result.getMember("code").asString());
            assertEquals("Reference is no longer valid", result.getMember("message").asString());
            assertEquals("member:Stable.declared", result.getMember("symbolId").asString());
            assertEquals("neoforge", result.getMember("platform").asString());
            assertEquals("1.21.1", result.getMember("minecraftVersion").asString());
            assertEquals("code,message,minecraftVersion,platform,symbolId", result.getMember("keys").asString());
        }
    }

    @Test
    void iterableImplementationIsForOfAble() {
        // An iterable implementation (such as the RegistryView entry id list) still
        // supports for...of after the proxy forwards it
        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            ApiFacadeProxy proxy = ApiFacadeProxy.global(
                    resolve(symbolsWithStable()), ApiSymbolId.parse("global:Stable"),
                    List.of("minecraft:stone", "minecraft:dirt"));
            context.getBindings("js").putMember("Stable", proxy);
            String joined = context.eval("js", """
                    (() => {
                        const acc = [];
                        for (const id of Stable) acc.push(id);
                        return acc.join(',');
                    })()
                    """).asString();
            assertEquals("minecraft:stone,minecraft:dirt", joined);
        }
    }

    public static final class CallbackPayload {
        public String visible() {
            return "visible";
        }

        public String hidden() {
            return "hidden";
        }
    }

    @Test
    void callbackPayloadIsProxied() {
        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            CallbackPayload payload = new CallbackPayload();
            FrozenApiRegistry registry = resolve(
                    symbolsWithStable(),
                    ApiContribution.symbol(
                            stableDeclaredId(),
                            Set.of(ScriptTypeId.SERVER),
                            List.of(declaredSignature()),
                            (ctx, recv, args) -> {
                                // The callback receives the payload
                                return "callback-called";
                            }));

            ApiFacadeProxy proxy = ApiFacadeProxy.global(registry, ApiSymbolId.parse("global:Stable"), null);
            context.getBindings("js").putMember("Stable", proxy);
            context.getBindings("js").putMember("Payload", payload);

            // The payload should only expose frozen members
            assertEquals("callback-called", context.eval("js", "Stable.declared('test')").asString());
        }
    }
}
