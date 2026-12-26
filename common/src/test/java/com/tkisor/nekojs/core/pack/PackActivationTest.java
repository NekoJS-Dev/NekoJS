package com.tkisor.nekojs.core.pack;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.core.NekoCoreContext;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.ScriptEventBridge;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.probe.ProbeCoordinator;
import com.tkisor.nekojs.script.prop.ScriptProperty;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.testfixture.NekoModuleTestFixtures;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Engine;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.event.ScriptEvents;
import com.tkisor.nekojs.core.DefaultScriptEventBridge;
import com.tkisor.nekojs.core.lifecycle.CandidateDomainCollector;
import com.tkisor.nekojs.core.state.CandidateStatePlan;
import com.tkisor.nekojs.script.ScriptManager;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Value;
import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.io.CleanupMode;

import static org.junit.jupiter.api.Assertions.*;

class PackActivationTest {
    static final String EVENT_IMPORT =
            "const { FixtureEvents } = require('nekojs:event/versioned/pack-fixture');\n";
    // Platform log appenders retain a Windows handle until the test JVM exits.
    @TempDir(cleanup = CleanupMode.NEVER) Path temporary;
    @BeforeAll static void initialize() { TestPlatformInit.ensureInitialized(); }

    @Test void probeSettingsFollowTheActiveGameWhenAPackWorkspaceCloses() throws Exception {
        String previous = ProbeCoordinator.config().baseDir();
        try (Fixture fixture = new Fixture(Files.createDirectory(temporary.resolve("pack-game")))) {
            Path config = fixture.paths.probeConfig();
            Files.createDirectories(config.getParent());
            Files.writeString(config, "baseDir = \"pack-types\"\n");
            ProbeCoordinator.reloadConfig();
            assertEquals("pack-types", ProbeCoordinator.config().baseDir());
            ProbeCoordinator.setEnabled(false);
            assertFalse(ProbeCoordinator.isEnabled());
            assertTrue(Files.readString(config).contains("enabled = false"));
        }
        assertEquals(previous, ProbeCoordinator.config().baseDir());
    }

    @Test void isolatedContextsJointReplacementFailureAndDisabledConsumer() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            fixture.pack("economy", "", "\"provides\":[\"wallet\"]", "globalThis.privateSecret=42; Pack.provide('wallet', data => ({balance:42})); Recorder.record('economy');");
            fixture.pack("shop", "\"economy\":\"*\"", "\"requires\":{\"economy\":[\"wallet\"]}",
                    "if(typeof privateSecret !== 'undefined') throw Error('context leaked'); const wallet=Pack.require('economy','wallet'); Recorder.record('shop'+wallet({}).balance);");
            fixture.pack("quests", "\"economy\":\"*\"", "", "Recorder.record('quests');");
            fixture.pack("chat", "", "", "Recorder.record('chat');");
            fixture.root.reload(ScriptType.SERVER);
            assertEquals(1, fixture.recorder.calls("shop42"));
            assertEquals(4, fixture.root.packActivations(ScriptType.SERVER).stream().filter(view -> view.status().equals("ACTIVE")).count());
            Map<String, Long> initial = fixture.activations();
            fixture.script("economy", "Pack.provide('wallet', data => ({balance:43})); Recorder.record('economy');");
            var replacement = fixture.root.reloadPack(ScriptType.SERVER, "economy");
            assertTrue(replacement.success(), replacement.toString());
            assertEquals(1, fixture.recorder.calls("shop43"));
            assertEquals(initial.get("GLOBAL:chat"), fixture.activations().get("GLOBAL:chat"));
            assertNotEquals(initial.get("GLOBAL:economy"), fixture.activations().get("GLOBAL:economy"));
            Map<String, Long> healthy = fixture.activations();
            fixture.script("quests", "throw Error('candidate failure');");
            assertFalse(fixture.root.reloadPack(ScriptType.SERVER, "economy").success());
            assertEquals(healthy, fixture.activations());
            fixture.script("quests", "Recorder.record('quests');");
            assertTrue(ScriptPackRegistry.get().setEnabled("GLOBAL:shop", false).succeeded());
            assertTrue(fixture.root.reloadPack(ScriptType.SERVER, "economy").success());
            assertFalse(fixture.activations().containsKey("GLOBAL:shop"));
            assertTrue(fixture.root.reloadPack(ScriptType.SERVER, "economy").success());
            assertFalse(fixture.activations().containsKey("GLOBAL:shop"));
        }
    }

    @Test void sharedWriteConflictsRejectAllCandidatesAndKeepCommittedState() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            fixture.pack("economy", "", "", "Recorder.record('economy');");
            fixture.pack("shop", "\"economy\":\"*\"", "", "Recorder.record('shop');");
            fixture.root.reload(ScriptType.SERVER);
            fixture.root.globalState().sharedStore().put("balance", 7);
            Map<String, Long> healthy = fixture.activations();
            fixture.script("economy", "shared.balance=8;");
            fixture.script("shop", "shared.balance=9;");
            var result = fixture.root.reloadPack(ScriptType.SERVER, "economy");
            assertFalse(result.success(), result.toString());
            assertTrue(result.failure().contains("pack-batch-write-conflict"), result.failure());
            assertEquals(7, fixture.root.globalState().sharedStore().get("balance"));
            assertEquals(healthy, fixture.activations());
        }
    }

    @Test void missingProviderWaitsAndRestoresAfterAppearance() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            fixture.pack("shop", "\"economy\":\"*\"", "\"requires\":{\"economy\":[\"wallet\"]}", "Pack.require('economy','wallet'); Recorder.record('shop');");
            fixture.root.reload(ScriptType.SERVER);
            assertEquals(0, fixture.recorder.calls("shop"));
            fixture.pack("economy", "", "\"provides\":[\"wallet\"]", "Pack.provide('wallet', data => ({balance:1}));");
            assertTrue(fixture.root.reloadPack(ScriptType.SERVER, "economy").success());
            assertEquals(1, fixture.recorder.calls("shop"));
        }
    }

    @Test void worldSessionsReleasePrivateStateAndOldCapabilityHandles() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            Path worldA = temporary.resolve("world-a"), worldB = temporary.resolve("world-b");
            String code = "global.count=(global.count||0)+1; Recorder.record('world'+global.count); Pack.provide('wallet', data=>({balance:1}));";
            fixture.packAt(worldA.resolve("nekojs_packs"), "economy", "", "\"provides\":[\"wallet\"]", code);
            fixture.packAt(worldB.resolve("nekojs_packs"), "economy", "", "\"provides\":[\"wallet\"]", code);
            fixture.packAt(worldA.resolve("nekojs_packs"), "shop", "\"economy\":\"*\"", "\"requires\":{\"economy\":[\"wallet\"]}",
                    "Recorder.keep('old-wallet', Pack.require('economy','wallet')); ");
            ScriptPackRegistry.get().activateWorldPacks(worldA); fixture.root.reload(ScriptType.SERVER);
            String instanceA = fixture.root.packActivations(ScriptType.SERVER).getFirst().sourceInstance();
            var removed = ScriptPackRegistry.get().deactivateWorldPacks(); fixture.root.clearWorldPackListeners(ScriptType.SERVER, removed);
            assertFalse(fixture.activations().containsKey("WORLD:economy"));
            assertThrows(RuntimeException.class, () -> fixture.recorder.handles.get("old-wallet").execute());
            ScriptPackRegistry.get().activateWorldPacks(worldB); fixture.root.reload(ScriptType.SERVER);
            assertNotEquals(instanceA, fixture.root.packActivations(ScriptType.SERVER).getFirst().sourceInstance());
            assertEquals(2, fixture.recorder.calls("world1"));
            removed = ScriptPackRegistry.get().deactivateWorldPacks(); fixture.root.clearWorldPackListeners(ScriptType.SERVER, removed);
            ScriptPackRegistry.get().activateWorldPacks(worldA); fixture.root.reload(ScriptType.SERVER);
            assertEquals(3, fixture.recorder.calls("world1"));
        }
    }

    @Test void candidateClosePreemptsTheWholeBatchAndReleasesRootResources() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            fixture.pack("economy", "", "", "Recorder.record('healthy');"); fixture.root.reload(ScriptType.SERVER);
            fixture.recorder.closeAction = fixture.root::close;
            fixture.script("economy", "Recorder.closeRoot(); Recorder.record('candidate');");
            assertFalse(fixture.root.reloadPack(ScriptType.SERVER, "economy").success());
            assertTrue(fixture.root.globalState().isClosed());
            assertTrue(fixture.root.packActivations(ScriptType.SERVER).isEmpty());
        }
    }

    @Test void activeEventCloseWaitsForGuestReturnAndStopsSiblingCallbacks() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            fixture.pack("economy", "", "", EVENT_IMPORT + "Recorder.keep('old',()=>42); FixtureEvents.pulse(e=>{Recorder.closeRoot(); Recorder.record('returned');});");
            fixture.pack("shop", "\"economy\":\"*\"", "", EVENT_IMPORT + "FixtureEvents.pulse(e=>Recorder.record('sibling')); ");
            fixture.root.reload(ScriptType.SERVER);
            fixture.recorder.closeAction = fixture.root::close;
            fixture.pulse.post(new Object());
            assertEquals(1, fixture.recorder.calls("returned"));
            assertEquals(0, fixture.recorder.calls("sibling"));
            assertTrue(fixture.root.globalState().isClosed());
            assertThrows(IllegalStateException.class, () -> fixture.recorder.handles.get("old").execute());
            assertTrue(fixture.root.packActivations(ScriptType.SERVER).isEmpty());
        }
    }

    @Test void timerWithNestedCapabilityCloseWaitsForTheOutermostGuestReturn() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            fixture.pack("economy", "", "\"provides\":[\"wallet\"]", "Pack.provide('wallet',data=>{Recorder.closeRoot(); Recorder.record('provider-returned'); return {balance:42};});");
            fixture.pack("shop", "\"economy\":\"*\"", "\"requires\":{\"economy\":[\"wallet\"]}",
                    "Recorder.keep('old',()=>42); const wallet=Pack.require('economy','wallet'); setTimeout(()=>Recorder.record('consumer'+wallet({}).balance),0);");
            fixture.root.reload(ScriptType.SERVER);
            fixture.recorder.closeAction = fixture.root::close;
            fixture.awaitTimer("consumer42");
            assertEquals(1, fixture.recorder.calls("provider-returned"));
            assertTrue(fixture.root.globalState().isClosed());
            assertThrows(IllegalStateException.class, () -> fixture.recorder.handles.get("old").execute());
        }
    }

    @Test void packageLibrariesStayLocalAndInvalidDescriptorRetainsHealthyActivation() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            fixture.pack("economy", "", "", "Recorder.record('healthy');"); fixture.root.reload(ScriptType.SERVER);
            Map<String, Long> healthy = fixture.activations();
            Path manifest = fixture.paths.packsRoot().resolve("economy/manifest.json");
            String original = Files.readString(manifest); Files.writeString(manifest, original.replace("\"version\":\"1.0.0\"", "\"version\":\"bad\""));
            assertFalse(fixture.root.reloadPack(ScriptType.SERVER, "economy").success());
            assertEquals(healthy, fixture.activations()); Files.writeString(manifest, original);
            Files.writeString(fixture.paths.packsRoot().resolve("outside.js"), "export const answer=42;");
            fixture.script("economy", "import {answer} from '../../outside.js'; Recorder.record('escaped');");
            assertFalse(fixture.root.reloadPack(ScriptType.SERVER, "economy").success());
            assertEquals(healthy, fixture.activations());
        }
    }

    @Test void providerCancellationStopsConsumersAndExplicitRecoveryKeepsDisabledIntent() throws Exception {
        SandboxConfig config = new SandboxConfig(false, false, false, false, true, true, false, true);
        try (Fixture fixture = new Fixture(temporary, config)) {
            fixture.pack("economy", "", "\"provides\":[\"wallet\"]", "Pack.provide('wallet', data=>{Recorder.cancelContext();});");
            fixture.pack("shop", "\"economy\":\"*\"", "\"requires\":{\"economy\":[\"wallet\"]}",
                    "Recorder.keep('wallet',Pack.require('economy','wallet')); Recorder.record('shop');");
            fixture.pack("chat", "", "", "Recorder.record('chat');");
            fixture.root.reload(ScriptType.SERVER);
            long chat = fixture.activations().get("GLOBAL:chat");
            assertThrows(RuntimeException.class, () -> fixture.recorder.handles.get("wallet").execute("go"));
            fixture.root.flushReadyNodeTimers(ScriptType.SERVER);
            assertFalse(fixture.activations().containsKey("GLOBAL:economy"));
            assertFalse(fixture.activations().containsKey("GLOBAL:shop"));
            assertEquals(chat, fixture.activations().get("GLOBAL:chat"));
            assertTrue(ScriptPackRegistry.get().setEnabled("shop", false).succeeded());
            fixture.script("economy", "Pack.provide('wallet',data=>({balance:1}));");
            assertTrue(fixture.root.reloadPack(ScriptType.SERVER, "economy").success());
            assertFalse(fixture.activations().containsKey("GLOBAL:shop"));
            assertTrue(ScriptPackRegistry.get().setEnabled("shop", true).succeeded());
            assertTrue(fixture.root.reloadPack(ScriptType.SERVER, "economy").success());
            assertEquals(2, fixture.recorder.calls("shop"));
        }
    }

    @ParameterizedTest(name = "retire terminated owner after deferred reload (commit={0})")
    @ValueSource(booleans = {false, true})
    void terminatedOwnerRetiresOnceAfterCancellationOrRejectedCommit(boolean commit) throws Exception {
        SandboxConfig config = new SandboxConfig(false, false, false, false, true, true, false, true);
        try (Fixture fixture = new Fixture(temporary, config)) {
            fixture.pack("economy", "", "\"provides\":[\"wallet\"]", """
                    Recorder.keep('provider', () => 1);
                    Pack.provide('wallet', data => Recorder.cancelContext());
                    """);
            fixture.pack("shop", "\"economy\":\"*\"", "\"requires\":{\"economy\":[\"wallet\"]}",
                    "Recorder.keep('shop', () => 1); Recorder.keep('wallet', Pack.require('economy','wallet'));");
            fixture.pack("chat", "", "", EVENT_IMPORT + "FixtureEvents.pulse(e => Recorder.record('chat'));");
            var oldPlan = new ReleasePlan();
            try (var initial = fixture.root.prepareServerResourceScripts()) {
                assertTrue(initial.prepared());
                assertTrue(ScriptManager.registerCandidatePlan(fixture.recorder.handles.get("provider").getContext(), oldPlan));
                assertTrue(initial.commit().success());
            }
            var oldContext = fixture.recorder.handles.get("provider").getContext();
            var owner = ScriptManager.from(oldContext);
            var wallet = fixture.recorder.handles.get("wallet");
            var shop = ScriptManager.from(fixture.recorder.handles.get("shop").getContext());
            var chat = fixture.activations().get("GLOBAL:chat");
            fixture.script("economy", "Recorder.keep('provider', () => 2); Pack.provide('wallet', data => 2);");
            var candidatePlan = new ReleasePlan();
            Context candidate;
            try (var pending = fixture.root.prepareServerResourceScripts()) {
                assertTrue(pending.prepared());
                candidate = fixture.recorder.handles.get("provider").getContext();
                assertNotEquals(oldContext, candidate);
                assertSame(owner, ScriptManager.from(candidate));
                assertTrue(ScriptManager.registerCandidatePlan(candidate, candidatePlan));
                assertThrows(RuntimeException.class, () -> wallet.execute("go"));
                assertTrue(owner.isActiveFailed());
                fixture.root.flushReadyNodeTimers(ScriptType.SERVER);
                assertEquals(Map.of("GLOBAL:chat", chat), fixture.activations());
                assertTrue(owner.isCloseRequested());
                assertFalse(owner.isClosed());
                assertEquals(0, oldPlan.releases);
                if (commit) {
                    var result = fixture.root.commitServerResourceScripts(pending);
                    assertFalse(result.success());
                    assertTrue(result.failure().contains("preempted before commit"), result.failure());
                }
            }
            assertTrue(owner.isClosed());
            assertTrue(shop.isClosed());
            assertThrows(IllegalStateException.class, () -> ScriptManager.from(oldContext));
            assertThrows(IllegalStateException.class, () -> ScriptManager.from(candidate));
            assertEquals(1, oldPlan.releases);
            assertEquals(1, candidatePlan.releases);
            fixture.pulse.post(new Object());
            assertEquals(1, fixture.recorder.calls("chat"));
            assertTrue(fixture.root.reloadPack(ScriptType.SERVER, null).success());
            assertEquals(2, fixture.recorder.handles.get("wallet").execute("go").asInt());
            fixture.root.close();
            assertEquals(1, oldPlan.releases);
            assertEquals(1, candidatePlan.releases);
        }
    }

    @Test void afterCommitErrorPropagatesAfterRetirementAndKeepsPublishedRoutes() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            fixture.pack("economy", "", "\"provides\":[\"wallet\"]", EVENT_IMPORT + """
                    Recorder.keep('old', () => 1);
                    FixtureEvents.pulse(e => Recorder.record('old'));
                    Pack.provide('wallet', data => 1);
                    """);
            fixture.pack("removed", "", "", "Recorder.keep('removed', () => 1);");
            fixture.root.reload(ScriptType.SERVER);
            var old = fixture.recorder.handles.get("old").getContext();
            var removed = ScriptManager.from(fixture.recorder.handles.get("removed").getContext());
            var activation = fixture.activations().get("GLOBAL:economy");
            assertTrue(ScriptPackRegistry.get().setEnabled("removed", false).succeeded());
            fixture.script("economy", EVENT_IMPORT + """
                    global.balance = 42;
                    shared.published = 'yes';
                    Recorder.keep('provider', () => global.balance);
                    FixtureEvents.pulse(e => Recorder.record('new'));
                    Pack.provide('wallet', data => global.balance);
                    """);
            fixture.pack("shop", "\"economy\":\"*\"", "\"requires\":{\"economy\":[\"wallet\"]}",
                    "Recorder.keep('wallet', Pack.require('economy','wallet'));");
            var fault = new AssertionError("injected afterCommit failure");
            var plan = new ReleasePlan() {
                @Override public void afterCommit() { throw fault; }
            };
            try (var pending = fixture.root.prepareServerResourceScripts()) {
                assertTrue(pending.prepared());
                var provider = fixture.recorder.handles.get("provider").getContext();
                assertSame(ScriptManager.from(old), ScriptManager.from(provider));
                assertTrue(ScriptManager.registerCandidatePlan(provider, plan));
                assertSame(fault, assertThrows(AssertionError.class, () -> fixture.root.commitServerResourceScripts(pending)));
            }
            assertEquals(0, plan.releases);
            assertTrue(removed.isClosed());
            assertThrows(IllegalStateException.class, () -> ScriptManager.from(old));
            assertEquals(Set.of("GLOBAL:economy", "GLOBAL:shop"), fixture.activations().keySet());
            assertNotEquals(activation, fixture.activations().get("GLOBAL:economy"));
            assertEquals("yes", fixture.root.globalState().sharedStore().get("published"));
            assertEquals(42, fixture.recorder.handles.get("provider").execute().asInt());
            assertEquals(42, fixture.recorder.handles.get("wallet").execute("go").asInt());
            fixture.root.flushReadyNodeTimers(ScriptType.SERVER);
            fixture.pulse.post(new Object());
            assertEquals(0, fixture.recorder.calls("old"));
            assertEquals(1, fixture.recorder.calls("new"));
            assertTrue(fixture.root.reloadPack(ScriptType.SERVER, null).success());
            assertEquals(1, plan.releases);
        }
    }

    private static class ReleasePlan implements CandidateStatePlan {
        int releases;
        public String domain() { return "pack-retirement-fixture"; }
        public void preflight() {}
        public void publish() {}
        public void discard() { releases++; }
    }

    @Test void listenersTimersAndPartialInitializationKeepTheirActivationOwner() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            fixture.pack("economy", "", "", EVENT_IMPORT + "FixtureEvents.pulse(e=>Recorder.record('economy')); setTimeout(()=>Recorder.record('economy-timer'),0);");
            fixture.pack("chat", "", "", EVENT_IMPORT + "FixtureEvents.pulse(e=>Recorder.record('chat')); setTimeout(()=>Recorder.record('chat-timer'),0);");
            fixture.root.reload(ScriptType.SERVER); fixture.root.flushReadyNodeTimers(ScriptType.SERVER);
            fixture.awaitTimer("economy-timer"); fixture.awaitTimer("chat-timer");
            fixture.pulse.post(new Object());
            assertEquals(1, fixture.recorder.calls("economy")); assertEquals(1, fixture.recorder.calls("chat"));
            assertEquals(1, fixture.recorder.calls("economy-timer")); assertEquals(1, fixture.recorder.calls("chat-timer"));
            fixture.script("economy", EVENT_IMPORT + "FixtureEvents.pulse(e=>Recorder.record('bad-listener')); setTimeout(()=>Recorder.record('bad-timer'),0); throw Error('partial candidate');");
            var rejected = fixture.root.reloadPack(ScriptType.SERVER, "economy");
            assertFalse(rejected.success()); assertNotNull(rejected.report().sourceLocation());
            fixture.root.flushReadyNodeTimers(ScriptType.SERVER); fixture.pulse.post(new Object());
            assertEquals(2, fixture.recorder.calls("economy")); assertEquals(2, fixture.recorder.calls("chat"));
            assertEquals(0, fixture.recorder.calls("bad-listener")); assertEquals(0, fixture.recorder.calls("bad-timer"));
            fixture.script("economy", EVENT_IMPORT + "FixtureEvents.pulse(e=>Recorder.record('new-listener')); setTimeout(()=>Recorder.record('new-timer'),0);");
            assertTrue(fixture.root.reloadPack(ScriptType.SERVER, "economy").success());
            fixture.root.flushReadyNodeTimers(ScriptType.SERVER); fixture.pulse.post(new Object());
            assertEquals(2, fixture.recorder.calls("economy")); assertEquals(3, fixture.recorder.calls("chat"));
            fixture.awaitTimer("new-timer");
            assertEquals(1, fixture.recorder.calls("new-listener")); assertEquals(1, fixture.recorder.calls("new-timer"));
            fixture.root.close(); fixture.pulse.post(new Object());
            assertEquals(3, fixture.recorder.calls("chat")); assertEquals(1, fixture.recorder.calls("new-listener"));
        }
    }

    @Test void concurrentCloseInterruptsCandidateAndRejectsQueuedReplacement() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            fixture.pack("economy", "", "", "global.balance=7;"); fixture.root.reload(ScriptType.SERVER);
            fixture.recorder.entered = new CountDownLatch(1);
            fixture.script("economy", "Recorder.signal(); const deadline = Date.now() + 10000; let remaining = 10000000; while(Date.now() < deadline && remaining-- > 0) { global.balance=8; }");
            var executor = Executors.newFixedThreadPool(2);
            try {
                var reload = executor.submit(() -> fixture.root.reloadPack(ScriptType.SERVER, "economy"));
                assertTrue(fixture.recorder.entered.await(10, TimeUnit.SECONDS));
                var close = executor.submit(fixture.root::close);
                assertFalse(reload.get(15, TimeUnit.SECONDS).success());
                close.get(15, TimeUnit.SECONDS);
                assertTrue(fixture.root.globalState().isClosed());
                assertTrue(fixture.root.packActivations(ScriptType.SERVER).isEmpty());
                assertFalse(fixture.root.reloadPack(ScriptType.SERVER, "economy").success());
            } finally { executor.shutdownNow(); }
        }
    }

    @Test void capabilityBridgeRejectsNonJsonValuesAndKeepsPlainDataDetached() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            fixture.pack("economy", "", "\"provides\":[\"wallet\"]", "Pack.provide('wallet',data=>data);");
            fixture.pack("shop", "\"economy\":\"*\"", "\"requires\":{\"economy\":[\"wallet\"]}", """
                    const wallet = Pack.require('economy','wallet');
                    for (const value of [undefined, ()=>1, NaN, Infinity, new Date(), new Map(), new Uint8Array([1]), Recorder]) {
                        let rejected=false;
                        try { wallet(value); } catch(e) { rejected=true; }
                        if(!rejected) throw Error('non-JSON value accepted');
                    }
                    const input={nested:[1,true,null,'value']};
                    const output=wallet(input); output.nested[0]=2;
                    if(input.nested[0]!==1 || output.nested[1]!==true) throw Error('JSON data was not detached');
                    Recorder.record('json-verified');
                    """);
            fixture.root.reload(ScriptType.SERVER);
            assertEquals(1, fixture.recorder.calls("json-verified"));
        }
    }

    @Test void concurrentWorldRevocationCancelsPreparationAndPreservesUnrelatedGlobalActivation() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            fixture.pack("chat", "", "", "Recorder.record('chat');");
            Path world = temporary.resolve("world");
            fixture.packAt(world.resolve("nekojs_packs"), "economy", "", "", "global.balance=7;");
            ScriptPackRegistry.get().activateWorldPacks(world); fixture.root.reload(ScriptType.SERVER);
            long chat = fixture.activations().get("GLOBAL:chat");
            fixture.recorder.entered = new CountDownLatch(1);
            Files.writeString(world.resolve("nekojs_packs/economy/server_scripts/main.js"), "Recorder.signal(); const deadline = Date.now() + 10000; let remaining = 10000000; while(Date.now() < deadline && remaining-- > 0) { global.balance=8; }");
            var executor = Executors.newFixedThreadPool(2);
            try {
                var reload = executor.submit(() -> fixture.root.reloadPack(ScriptType.SERVER, "WORLD:economy"));
                assertTrue(fixture.recorder.entered.await(10, TimeUnit.SECONDS));
                var revoke = executor.submit(() -> {
                    var removed = ScriptPackRegistry.get().deactivateWorldPacks();
                    fixture.root.clearWorldPackListeners(ScriptType.SERVER, removed);
                });
                assertFalse(reload.get(15, TimeUnit.SECONDS).success());
                revoke.get(15, TimeUnit.SECONDS);
                assertFalse(fixture.activations().containsKey("WORLD:economy"));
                assertEquals(chat, fixture.activations().get("GLOBAL:chat"));
                assertTrue(fixture.root.reloadPack(ScriptType.SERVER, "chat").success());
            } finally { executor.shutdownNow(); }
        }
    }

    private static AtomicReference<List<String>> collectContributions(Fixture fixture) {
        var committed = new AtomicReference<List<String>>(List.of());
        fixture.root.registerDomainCollector(new CandidateDomainCollector() {
            public String domain() { return "fixture-contributions"; }
            public ScriptType scriptType() { return ScriptType.SERVER; }
            public void collect(Handle handle) {
                var contributions = new ArrayList<String>();
                handle.dispatch(fixture.pulse, contributions);
                handle.registerPlan(new CandidateStatePlan() {
                    public String domain() { return "fixture-contributions"; }
                    public void preflight() {
                        if (contributions.contains("reject")) throw new IllegalStateException("invalid contribution");
                    }
                    public void publish() { committed.set(List.copyOf(contributions)); }
                });
            }
        });
        return committed;
    }

    @Test void sharedDomainRetainsUnrelatedPacksAndLegacyScriptsDuringTargetedReload() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            var committed = collectContributions(fixture);
            Files.createDirectories(fixture.paths.serverScripts());
            Files.writeString(fixture.paths.serverScripts().resolve("flat.js"),
                    EVENT_IMPORT + "Recorder.record('flat'); FixtureEvents.pulse(e => e.add('flat'));");
            fixture.pack("economy", "", "", EVENT_IMPORT + "FixtureEvents.pulse(e => e.add('old'));");
            fixture.pack("news", "", "", "// priority: 10\n" + EVENT_IMPORT
                    + "Recorder.record('news'); FixtureEvents.pulse(e => { e.add('news'); "
                    + "FixtureEvents.notifyNews(() => Recorder.record('nested')); });");
            fixture.pack("shop", "\"economy\":\"*\"", "", EVENT_IMPORT
                    + "Recorder.record('shop'); FixtureEvents.pulse(e => e.add('shop'));");
            var preview = fixture.root.packExecutionPlan(ScriptType.SERVER);
            assertEquals(List.of("workspace", "GLOBAL:economy", "GLOBAL:news", "GLOBAL:shop"),
                    preview.entries().stream().map(PackScriptView::selector).toList());
            assertEquals(0, fixture.recorder.calls("flat"));
            fixture.root.reload(ScriptType.SERVER);
            assertEquals(List.of("flat", "old", "news", "shop"), committed.get());
            assertEquals(preview.entries().stream().map(PackScriptView::scriptId).toList(),
                    fixture.root.packRuntimeView(ScriptType.SERVER).entries().stream().map(PackScriptView::scriptId).toList());
            var before = fixture.activations();
            fixture.script("news", "throw Error('unrelated script must not run');");
            fixture.script("economy", EVENT_IMPORT + "FixtureEvents.pulse(e => e.add('new'));");
            var reload = fixture.root.reloadPack(ScriptType.SERVER, "economy");
            assertTrue(reload.success(), reload.toString());
            assertEquals(Set.of("GLOBAL:economy", "GLOBAL:shop"), reload.affected().keySet());
            assertEquals(before.get("GLOBAL:news"), fixture.activations().get("GLOBAL:news"));
            assertEquals(2, fixture.recorder.calls("shop"));
            assertEquals(List.of("flat", "new", "news", "shop"), committed.get());
            var healthy = fixture.activations();
            fixture.script("economy", EVENT_IMPORT + "FixtureEvents.pulse(e => e.add('reject'));");
            assertFalse(fixture.root.reloadPack(ScriptType.SERVER, "economy").success());
            assertEquals(healthy, fixture.activations());
            fixture.notifyNews.post(new Object());
            assertEquals(1, fixture.recorder.calls("nested"));
            var live = new ArrayList<String>();
            fixture.pulse.post(live);
            assertEquals(4, live.size());
            assertEquals(Set.copyOf(committed.get()), Set.copyOf(live));
            assertTrue(ScriptPackRegistry.get().setEnabled("economy", false).succeeded());
            assertTrue(fixture.root.reloadPack(ScriptType.SERVER, "economy").success());
            assertEquals(List.of("flat", "news"), committed.get());
            live.clear();
            fixture.pulse.post(live);
            assertEquals(committed.get(), live);
            assertEquals(1, fixture.recorder.calls("news"));
            assertEquals(1, fixture.recorder.calls("flat"));
        }
    }

    @Test void worldRemovalReconcilesWholeDomainTablesWithoutReinitializingSurvivors() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            var committed = collectContributions(fixture);
            fixture.pack("chat", "", "", EVENT_IMPORT + "Recorder.record('chat'); FixtureEvents.pulse(event=>event.add('chat'));");
            Path world = temporary.resolve("contribution-world");
            fixture.packAt(world.resolve("nekojs_packs"), "economy", "", "",
                    EVENT_IMPORT + "FixtureEvents.pulse(event=>event.add('economy'));");
            fixture.packAt(world.resolve("nekojs_packs"), "shop", "\"economy\":\"*\"", "",
                    EVENT_IMPORT + "FixtureEvents.pulse(event=>event.add('shop'));");
            ScriptPackRegistry.get().activateWorldPacks(world); fixture.root.reload(ScriptType.SERVER);
            assertEquals(Set.of("chat", "economy", "shop"), Set.copyOf(committed.get()));
            long chat = fixture.activations().get("GLOBAL:chat");
            var removed = ScriptPackRegistry.get().deactivateWorldPacks();
            fixture.root.clearWorldPackListeners(ScriptType.SERVER, removed);
            assertEquals(List.of("chat"), committed.get());
            assertEquals(chat, fixture.activations().get("GLOBAL:chat"));
            assertEquals(1, fixture.recorder.calls("chat"));
        }
    }

    @Test void startupAddedAfterLegacyBootRequiresRestartWithoutEvaluatingItsEntry() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            fixture.root.createScriptManager(ScriptType.STARTUP).discoverScripts();
            fixture.root.load(ScriptType.STARTUP);
            fixture.startupPack();
            var result = fixture.root.reloadPack(ScriptType.STARTUP, "GLOBAL:bootpack");
            assertFalse(result.success(), result.toString());
            assertTrue(result.failure().contains("restart"), result.failure());
            assertEquals(0, fixture.recorder.calls("bootpack"));
        }
    }

    @Test void initialManagedStartupRunsOnceAndSubsequentReplacementRequiresRestart() throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            fixture.startupPack();
            fixture.root.createScriptManager(ScriptType.STARTUP).discoverScripts();
            fixture.root.load(ScriptType.STARTUP);
            assertEquals(1, fixture.recorder.calls("bootpack"));
            assertFalse(fixture.root.reloadPack(ScriptType.STARTUP, "GLOBAL:bootpack").success());
            assertEquals(1, fixture.recorder.calls("bootpack"));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void startupDrainsImmediateTasksBeforeAndAfterRegistrationEvents(boolean packed) throws Exception {
        try (Fixture fixture = new Fixture(temporary)) {
            Path entry;
            if (packed) {
                fixture.startupPack();
                entry = fixture.paths.packsRoot().resolve("bootpack/startup_scripts/main.js");
            } else {
                entry = Files.createDirectories(fixture.paths.startupScripts()).resolve("main.js");
            }
            Files.writeString(entry, """
                    import { ScriptEvents } from 'nekojs:event/versioned'
                    setImmediate(() => Recorder.record('before'))
                    clearImmediate(setImmediate(() => Recorder.record('cancelled')))
                    ScriptEvents.server(() => {
                        Recorder.record('server')
                        setTimeout(() => Recorder.record('after-server'), 0)
                    })
                    ScriptEvents.client(() => {
                        Recorder.record('client')
                        setImmediate(() => Recorder.record('after-client'))
                    })
                    Recorder.record('entry')
                    """);
            fixture.root.createScriptManager(ScriptType.STARTUP).discoverScripts();
            fixture.root.load(ScriptType.STARTUP);
            assertEquals(List.of("entry", "before", "server", "client", "after-server", "after-client"),
                    List.copyOf(fixture.recorder.counts.keySet()));
            fixture.root.flushReadyNodeTimers(ScriptType.STARTUP);
            assertTrue(fixture.recorder.counts.values().stream().allMatch(count -> count == 1));
        }
    }

    public static class Recorder {
        private final Map<String, Integer> counts = new LinkedHashMap<>();
        private final Map<String, Value> handles = new LinkedHashMap<>();
        Runnable closeAction;
        CountDownLatch entered;
        public void record(String value) { counts.merge(value, 1, Integer::sum); }
        public void keep(String name, Value handle) { handles.put(name, handle); }
        public void closeRoot() { closeAction.run(); }
        public void cancelContext() throws ReflectiveOperationException {
            var borrowed = Context.getCurrent();
            var field = ScriptManager.class.getDeclaredField("CONTEXT_TO_MANAGER");
            field.setAccessible(true);
            // Only the registered creator wrapper owns the right to cancel its Context.
            for (Object key : ((Map<?, ?>) field.get(null)).keySet()) {
                if (key instanceof Context owner && owner.equals(borrowed)) {
                    owner.close(true);
                    return;
                }
            }
            throw new AssertionError("Current Context has no registered creator wrapper");
        }
        public void signal() { entered.countDown(); }
        int calls(String key) { return counts.getOrDefault(key, 0); }
    }

    static final class Fixture implements AutoCloseable {
        final NekoJSPaths previous = NekoJSPaths.get();
        final NekoJSPaths paths;
        final Engine engine = Engine.newBuilder().build();
        final Recorder recorder = new Recorder();
        final EventGroup group = EventGroup.of("FixtureEvents");
        final EventBusJS<Object, Void> pulse = group.server("pulse", Object.class, api -> api.versioned());
        final EventBusJS<Object, Void> notifyNews = group.server("notifyNews", Object.class, api -> api.versioned());
        final NekoRuntimeRoot root;
        Fixture(Path directory) throws Exception {
            this(directory, SandboxConfig.defaultConfig());
        }
        Fixture(Path directory, SandboxConfig config) throws Exception {
            paths = NekoJSPaths.fromGameDir(directory);
            Field field = NekoJSPaths.class.getDeclaredField("INSTANCE"); field.setAccessible(true); field.set(null, paths);
            ScriptPackRegistry.get().deactivateWorldPacks(); ScriptPackRegistry.get().refreshGlobalPacks();
            var events = new EventGroupRegistry.Impl();
            events.scopedTo("pack-fixture").register(group);
            events.scopedTo("nekojs").register(ScriptEvents.GROUP);
            IPluginRuntime plugins = (IPluginRuntime) Proxy.newProxyInstance(IPluginRuntime.class.getClassLoader(), new Class[]{IPluginRuntime.class},
                    (proxy, method, arguments) -> {
                        if (method.getName().equals("bindings")) return Map.of("Recorder", Binding.of("Recorder", recorder));
                        if (method.getName().equals("eventGroups")) return events.view();
                        if (method.getName().equals("moduleEventGroups")) return events.moduleGroups();
                        if (method.getName().equals("lifecycleEventGroups")) return events.sources();
                        if (method.getReturnType() == Map.class) return Map.of();
                        if (method.getReturnType() == List.class) return List.of();
                        return null;
                    });
            var compiler = ScriptCompilerRegistry.createRuntimeRegistry();
            var tracker = new DefaultErrorTracker(paths, config);
            var core = new NekoCoreContext(engine, config, new ClassFilter(config), tracker);
            var cache = NekoModuleTestFixtures.newCache(paths, compiler, config);
            var sandbox = new NekoSandboxFactory(core, paths, compiler, plugins, cache);
            var properties = new ScriptPropertyRegistry.Impl();
            properties.register(ScriptProperty.AFTER); properties.register(ScriptProperty.MODLOADED);
            properties.register(ScriptProperty.DISABLE); properties.register(ScriptProperty.PRIORITY); properties.freeze();
            var bridge = new DefaultScriptEventBridge(null); bridge.setPluginRuntime(plugins);
            root = new NekoRuntimeRoot(core, plugins, bridge, properties, sandbox, cache);
            root.createScriptManager(ScriptType.SERVER).discoverScripts();
        }
        void pack(String id, String dependencies, String capabilities, String code) throws Exception {
            packAt(paths.packsRoot(), id, dependencies, capabilities, code);
        }
        void packAt(Path packs, String id, String dependencies, String capabilities, String code) throws Exception {
            Path directory = packs.resolve(id); Files.createDirectories(directory.resolve("server_scripts"));
            Files.writeString(directory.resolve("manifest.json"), "{\"formatVersion\":1,\"id\":\"" + id
                    + "\",\"version\":\"1.0.0\",\"entries\":{\"server\":[\"main.js\"]},\"dependencies\":{" + dependencies
                    + "},\"capabilities\":{" + capabilities + "}}"); Files.writeString(directory.resolve("server_scripts/main.js"), code);
        }
        void script(String id, String code) throws Exception { Files.writeString(paths.packsRoot().resolve(id).resolve("server_scripts/main.js"), code); }
        void startupPack() throws Exception {
            Path directory = paths.packsRoot().resolve("bootpack"); Files.createDirectories(directory.resolve("startup_scripts"));
            Files.writeString(directory.resolve("manifest.json"), "{\"formatVersion\":1,\"id\":\"bootpack\",\"version\":\"1.0.0\",\"entries\":{\"startup\":[\"main.js\"]}}");
            Files.writeString(directory.resolve("startup_scripts/main.js"), "Recorder.record('bootpack');");
        }
        void awaitTimer(String marker) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (recorder.calls(marker) == 0 && System.nanoTime() < deadline) {
                root.flushReadyNodeTimers(ScriptType.SERVER);
                Thread.sleep(5);
            }
            assertEquals(1, recorder.calls(marker), "scheduled callback must run exactly once: " + marker);
        }
        Map<String, Long> activations() {
            Map<String, Long> result = new LinkedHashMap<>();
            root.packActivations(ScriptType.SERVER).stream().filter(view -> view.status().equals("ACTIVE"))
                    .forEach(view -> result.put(view.selector(), view.activation())); return result;
        }
        public void close() throws Exception {
            root.close(); engine.close();
            ScriptPackRegistry.get().deactivateWorldPacks();
            Field field = NekoJSPaths.class.getDeclaredField("INSTANCE"); field.setAccessible(true); field.set(null, previous);
            ScriptPackRegistry.get().refreshGlobalPacks();
        }
    }
}
