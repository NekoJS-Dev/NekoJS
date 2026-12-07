package com.tkisor.nekojs.core.api;

import com.tkisor.nekojs.api.plugin.PluginIdentity;
import com.tkisor.nekojs.api.surface.ApiContribution;
import com.tkisor.nekojs.api.surface.ApiParameter;
import com.tkisor.nekojs.api.surface.ApiResolutionException;
import com.tkisor.nekojs.api.surface.ApiSignature;
import com.tkisor.nekojs.api.surface.ApiSymbol;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.ApiTypeRef;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import com.tkisor.nekojs.api.surface.LegacyGlobalReservation;
import com.tkisor.nekojs.api.surface.LoaderVersion;
import com.tkisor.nekojs.api.surface.RuntimeDist;
import com.tkisor.nekojs.api.surface.ScriptTypeId;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class JsApiSurfaceResolverTest {

    private static EnvironmentKey env(ScriptTypeId scriptType) {
        return new EnvironmentKey(
                scriptType,
                RuntimeDist.DEDICATED_SERVER,
                "neoforge",
                "21.1.0",
                LoaderVersion.parse("21.1.0"),
                "1.21.1",
                Map.of());
    }

    private static EnvironmentKey serverEnv() {
        return env(ScriptTypeId.SERVER);
    }

    private static EnvironmentKey startupEnv() {
        return env(ScriptTypeId.STARTUP);
    }

    private static EnvironmentKey clientEnv() {
        return env(ScriptTypeId.CLIENT);
    }

    private static ApiSymbolId finderFindId() {
        return ApiSymbolId.parse("member:type:Finder.find");
    }

    private static ApiSignature stringSignature() {
        return ApiSignature.function(
                List.of(new ApiParameter("query", ApiTypeRef.primitive("string"), false, false)),
                ApiTypeRef.primitive("string"));
    }

    private static ApiSignature numberSignature() {
        return ApiSignature.function(
                List.of(new ApiParameter("id", ApiTypeRef.primitive("number"), false, false)),
                ApiTypeRef.primitive("string"));
    }

    private static ApiSignature booleanSignature() {
        return ApiSignature.function(
                List.of(new ApiParameter("flag", ApiTypeRef.primitive("boolean"), false, false)),
                ApiTypeRef.primitive("string"));
    }

    private static List<ApiSymbol> findOverloadSymbols() {
        return List.of(new ApiSymbol(finderFindId(), List.of(stringSignature(), numberSignature())));
    }

    private static ApiContribution contribution(String symbolId, Set<ScriptTypeId> scriptTypes, ApiSignature... signatures) {
        return ApiContribution.symbol(
                ApiSymbolId.parse(symbolId),
                scriptTypes,
                List.of(signatures),
                (ctx, recv, args) -> "ok");
    }

    private static FrozenApiRegistry resolve(
            EnvironmentKey env,
            List<ApiSymbol> coreSymbols,
            List<LegacyGlobalReservation> reservations,
            ApiContribution... contributions) {
        PluginIdentity owner = new PluginIdentity("nekojs-core", "test-plugin", URI.create("test:///test-plugin.jar"));
        ApiContributionRegistry registry = ApiContributionRegistry.ownedBy(owner);
        for (ApiContribution contrib : contributions) {
            registry.registerSymbol(contrib);
        }
        return JsApiSurfaceResolver.resolve(env, coreSymbols, registry, reservations);
    }

    @Test
    void rejectsExternalTypeMissingFromCoreSymbols() {
        ApiSymbol unresolved = new ApiSymbol(
                ApiSymbolId.parse("global:Example"),
                List.of(ApiSignature.function(
                        List.of(), ApiTypeRef.symbol(ApiSymbolId.parse("type:MissingType")))));

        ApiResolutionException error = assertThrows(ApiResolutionException.class, () ->
                resolve(serverEnv(), List.of(unresolved), List.of()));
        assertEquals("UNRESOLVED_TYPE_REFERENCE", error.code());
    }

    @Test
    void keepsDistinctOverloadsUnderOneSymbol() {
        FrozenApiRegistry registry = resolve(
                serverEnv(),
                findOverloadSymbols(),
                List.of(),
                contribution("member:type:Finder.find", Set.of(ScriptTypeId.SERVER), stringSignature()),
                contribution("member:type:Finder.find", Set.of(ScriptTypeId.SERVER), numberSignature()));

        ApiSymbol symbol = registry.require(finderFindId());
        assertEquals(2, symbol.signatures().size());
    }

    @Test
    void rejectsDuplicateCallKey() {
        ApiResolutionException error = assertThrows(ApiResolutionException.class,
                () -> resolve(
                        serverEnv(),
                        findOverloadSymbols(),
                        List.of(),
                        contribution("member:type:Finder.find", Set.of(ScriptTypeId.SERVER), stringSignature()),
                        contribution("member:type:Finder.find", Set.of(ScriptTypeId.SERVER), stringSignature())));
        assertEquals("DUPLICATE_CALL_KEY", error.code());
    }

    @Test
    void rejectsContributionWithoutMatchingCoreSymbol() {
        ApiResolutionException error = assertThrows(ApiResolutionException.class,
                () -> resolve(
                        serverEnv(),
                        findOverloadSymbols(),
                        List.of(),
                        contribution("member:type:Unknown.method", Set.of(ScriptTypeId.SERVER), stringSignature())));
        assertEquals("CONTRIBUTION_NO_CONTRACT", error.code());
    }

    @Test
    void rejectsUndeclaredCallKeyForCoreSymbol() {
        ApiResolutionException error = assertThrows(ApiResolutionException.class,
                () -> resolve(
                        serverEnv(),
                        findOverloadSymbols(),
                        List.of(),
                        contribution("member:type:Finder.find", Set.of(ScriptTypeId.SERVER), booleanSignature())));
        assertEquals("UNDECLARED_SIGNATURE", error.code());
    }

    @Test
    void rejectsMismatchedReturnSignatureForCoreSymbol() {
        ApiSignature mismatchedReturn = ApiSignature.function(
                List.of(new ApiParameter("query", ApiTypeRef.primitive("string"), false, false)),
                ApiTypeRef.primitive("number"));

        ApiResolutionException error = assertThrows(ApiResolutionException.class,
                () -> resolve(
                        serverEnv(),
                        findOverloadSymbols(),
                        List.of(),
                        contribution("member:type:Finder.find", Set.of(ScriptTypeId.SERVER), mismatchedReturn)));
        assertEquals("SIGNATURE_MISMATCH", error.code());
    }

    @Test
    void rejectsLegacyNameCollision() {
        ApiSymbolId finderId = ApiSymbolId.parse("global:Finder");
        ApiSignature voidSig = ApiSignature.function(List.of(), ApiTypeRef.voidType());
        List<ApiSymbol> coreSymbols = List.of(new ApiSymbol(finderId, List.of(voidSig)));
        LegacyGlobalReservation reservation = new LegacyGlobalReservation(
                "Finder", ApiSymbolId.parse("global:LegacyFinder"));

        ApiResolutionException error = assertThrows(ApiResolutionException.class,
                () -> resolve(
                        serverEnv(),
                        coreSymbols,
                        List.of(reservation),
                        contribution("global:Finder", Set.of(ScriptTypeId.SERVER), voidSig)));
        assertEquals("LEGACY_NAME_COLLISION", error.code());
    }

    @Test
    void resolvesGlobalsForMatchingScriptType() {
        ApiSymbolId symbolId = ApiSymbolId.parse("global:TestGlobal");
        ApiSignature voidSig = ApiSignature.function(List.of(), ApiTypeRef.voidType());
        List<ApiSymbol> coreSymbols = List.of(new ApiSymbol(symbolId, List.of(voidSig)));

        FrozenApiRegistry registry = resolve(
                serverEnv(),
                coreSymbols,
                List.of(),
                contribution("global:TestGlobal", Set.of(ScriptTypeId.SERVER), voidSig));

        Map<String, ApiSymbol> globals = registry.globalsByScriptTypeId(ScriptTypeId.SERVER);
        assertEquals(1, globals.size());
        assertTrue(globals.containsKey("TestGlobal"));
        assertTrue(registry.globalsByScriptTypeId(ScriptTypeId.STARTUP).isEmpty());
    }

    @Test
    void isolatesStartupOnlyContributionsFromServerEnvironment() {
        ApiSymbolId startupGlobalId = ApiSymbolId.parse("global:StartupOnly");
        ApiSymbolId startupMemberId = ApiSymbolId.parse("member:StartupOnly.run");
        ApiSignature voidSig = ApiSignature.function(List.of(), ApiTypeRef.voidType());
        List<ApiSymbol> coreSymbols = List.of(
                new ApiSymbol(startupGlobalId, List.of(voidSig)),
                new ApiSymbol(startupMemberId, List.of(voidSig)));

        ApiContribution globalContribution = contribution("global:StartupOnly", Set.of(ScriptTypeId.STARTUP), voidSig);
        ApiContribution memberContribution = contribution("member:StartupOnly.run", Set.of(ScriptTypeId.STARTUP), voidSig);

        FrozenApiRegistry startupRegistry = resolve(
                startupEnv(), coreSymbols, List.of(), globalContribution, memberContribution);
        assertTrue(startupRegistry.find(startupGlobalId).isPresent(), "STARTUP must see STARTUP-scoped global");
        assertTrue(startupRegistry.find(startupMemberId).isPresent(), "STARTUP must see STARTUP-scoped member");
        assertTrue(startupRegistry.globalsByScriptTypeId(ScriptTypeId.STARTUP).containsKey("StartupOnly"));
        assertNotNull(startupRegistry.invoker(startupMemberId, voidSig.callKey()));

        FrozenApiRegistry serverRegistry = resolve(
                serverEnv(), coreSymbols, List.of(), globalContribution, memberContribution);
        assertTrue(serverRegistry.find(startupGlobalId).isEmpty(), "SERVER must not expose STARTUP-only global symbol");
        assertTrue(serverRegistry.find(startupMemberId).isEmpty(), "SERVER must not expose STARTUP-only member symbol");
        assertFalse(serverRegistry.globalsByScriptTypeId(ScriptTypeId.SERVER).containsKey("StartupOnly"),
                "SERVER globals must not include STARTUP-only symbol");
        assertTrue(serverRegistry.environmentSnapshot().surfaceSnapshot().symbols().isEmpty(),
                "SERVER surface snapshot must not include STARTUP-only symbols");
        ApiResolutionException missingInvoker = assertThrows(ApiResolutionException.class,
                () -> serverRegistry.invoker(startupMemberId, voidSig.callKey()));
        assertEquals("INVOKER_NOT_FOUND", missingInvoker.code());
    }

    @Test
    void uncontributedCoreDataContractSymbolsRemainInSurfaceWithoutBecomingGlobals() {
        ApiSymbolId globalId = ApiSymbolId.parse("global:UncontributedGlobal");
        ApiSymbolId memberId = ApiSymbolId.parse("member:ScriptEventRegistrationEvent.register");
        ApiSignature voidSig = ApiSignature.function(List.of(), ApiTypeRef.voidType());
        List<ApiSymbol> coreSymbols = List.of(
                new ApiSymbol(globalId, List.of(voidSig)),
                new ApiSymbol(memberId, List.of(voidSig)));

        FrozenApiRegistry registry = resolve(serverEnv(), coreSymbols, List.of());

        assertTrue(registry.find(memberId).isPresent(), "uncontributed data-contract member must stay in surface");
        assertTrue(registry.globalsByScriptTypeId(ScriptTypeId.SERVER).isEmpty(),
                "uncontributed symbols must not enter globals");
    }

    @Test
    void prunesOrphanedMembersWhenParentGlobalIsHiddenInEnvironment() {
        ApiSymbolId fooGlobalId = ApiSymbolId.parse("global:Foo");
        ApiSymbolId fooMemberId = ApiSymbolId.parse("member:Foo.bar");
        ApiSignature voidSig = ApiSignature.function(List.of(), ApiTypeRef.voidType());
        List<ApiSymbol> coreSymbols = List.of(
                new ApiSymbol(fooGlobalId, List.of(voidSig)),
                new ApiSymbol(fooMemberId, List.of(voidSig)));

        ApiContribution serverGlobal = contribution("global:Foo", Set.of(ScriptTypeId.SERVER), voidSig);
        ApiContribution clientMember = contribution("member:Foo.bar", Set.of(ScriptTypeId.CLIENT), voidSig);

        FrozenApiRegistry clientRegistry = resolve(
                clientEnv(), coreSymbols, List.of(), serverGlobal, clientMember);
        assertTrue(clientRegistry.find(fooGlobalId).isEmpty(), "CLIENT must not expose SERVER-only global:Foo");
        assertTrue(clientRegistry.find(fooMemberId).isEmpty(), "CLIENT must prune orphaned member:Foo.bar");
        assertTrue(clientRegistry.environmentSnapshot().surfaceSnapshot().symbols().isEmpty(),
                "CLIENT surface snapshot must not contain orphaned member:Foo.bar");
        assertTrue(clientRegistry.globalsByScriptTypeId(ScriptTypeId.CLIENT).isEmpty(),
                "CLIENT globals must not contain Foo");
        ApiResolutionException missingClientInvoker = assertThrows(ApiResolutionException.class,
                () -> clientRegistry.invoker(fooMemberId, voidSig.callKey()));
        assertEquals("INVOKER_NOT_FOUND", missingClientInvoker.code());

        FrozenApiRegistry serverRegistry = resolve(
                serverEnv(), coreSymbols, List.of(), serverGlobal, clientMember);
        assertTrue(serverRegistry.find(fooGlobalId).isPresent(), "SERVER must expose global:Foo");
        assertTrue(serverRegistry.globalsByScriptTypeId(ScriptTypeId.SERVER).containsKey("Foo"),
                "SERVER globals must contain Foo");
        assertTrue(serverRegistry.find(fooMemberId).isEmpty(), "SERVER must not expose CLIENT-only member:Foo.bar");
        ApiResolutionException missingServerInvoker = assertThrows(ApiResolutionException.class,
                () -> serverRegistry.invoker(fooMemberId, voidSig.callKey()));
        assertEquals("INVOKER_NOT_FOUND", missingServerInvoker.code());
    }

    @Test
    void rejectsDuplicateCallKeyInCoreSymbolDeclarations() {
        ApiSignature duplicateCallKeyDifferentReturn = ApiSignature.function(
                List.of(new ApiParameter("query", ApiTypeRef.primitive("string"), false, false)),
                ApiTypeRef.primitive("number"));
        List<ApiSymbol> duplicateCoreSymbols = List.of(
                new ApiSymbol(finderFindId(), List.of(stringSignature())),
                new ApiSymbol(finderFindId(), List.of(duplicateCallKeyDifferentReturn)));

        ApiResolutionException error = assertThrows(ApiResolutionException.class,
                () -> resolve(serverEnv(), duplicateCoreSymbols, List.of()));
        assertEquals("DUPLICATE_CALL_KEY", error.code());
    }

    @Test
    void rejectsConstructorMismatchForCoreSymbol() {
        ApiSignature constructorSignature = ApiSignature.constructor(
                List.of(new ApiParameter("query", ApiTypeRef.primitive("string"), false, false)),
                ApiTypeRef.primitive("string"));

        ApiResolutionException error = assertThrows(ApiResolutionException.class,
                () -> resolve(
                        serverEnv(),
                        findOverloadSymbols(),
                        List.of(),
                        contribution("member:type:Finder.find", Set.of(ScriptTypeId.SERVER), constructorSignature)));
        assertEquals("SIGNATURE_MISMATCH", error.code());
    }
}
