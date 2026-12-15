//? if >=26 {
package com.tkisor.nekojs.client.render;

import com.mojang.brigadier.CommandDispatcher;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.bindings.event.StableCommandBridge;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.CandidateDomainCollector;
import com.tkisor.nekojs.core.lifecycle.NekoReloadException;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.core.state.CandidateStatePlan;
import com.tkisor.nekojs.script.ScriptContextRegistry;
import graal.graalvm.polyglot.Context;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import com.tkisor.nekojs.platform.Platform;
import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Candidate renderers and listeners stay hidden until a single switch at commit.
/// Failure or cancellation must release pending registrations immediately and
/// leave the previous generation active.
///
/// @see Ticket26ClientInputHudHarness#dispatchHud(String)
/// @see #dispatchWorldProbe()
/// @see #screenRenderBus()
/// @see #hudBus()
/// @see ClientRenderRegistry#pendingCandidateRegistrations()
class Ticket27ClientGuiRenderLifecycleTest {

    private Ticket26ClientInputHudHarness harness;

    @BeforeAll
    static void initPlatform() {
        // Gradle may reuse a test worker JVM whose Platform singleton was initialized by a
        // previous execution (e.g. the real NeoForgePlatform, which needs an FML bootstrap this
        // JVM never ran). Reclaim the stub in that case; a healthy worker is left untouched.
        try {
            Object current = platformInstance();
            if (current != null && current.getClass().getName().endsWith("NeoForgePlatform")) {
                platformInstanceField().set(null, null);
            }
        } catch (Throwable ignored) {
            // Reflective hygiene is best effort; ensurePlatformInitialized reports real failures.
        }
        Ticket26ClientInputHudHarness.ensurePlatformInitialized();
    }

    private static Object platformInstance() throws Exception {
        Field instance = platformInstanceField();
        instance.setAccessible(true);
        return instance.get(null);
    }

    private static Field platformInstanceField() throws Exception {
        return Platform.class.getDeclaredField("INSTANCE");
    }

    @BeforeEach
    void setUp() throws Exception {
        Ticket26ClientInputHudHarness.clearClientScripts();
        Ticket26ClientInputHudHarness.resetRegistry();
        harness = new Ticket26ClientInputHudHarness();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (harness != null) {
            harness.close();
            harness = null;
        }
        Ticket26ClientInputHudHarness.resetRegistry();
        Ticket26ClientInputHudHarness.clearClientScripts();
    }

    private static String hudScript(String id) {
        return "const { ClientEvents } = require('nekojs:event/versioned');\n"
                + "ClientEvents.hudRender('" + id + "', { layer: 'normal' }, ctx => ctx.add('" + id + "'))\n";
    }

    private static String worldScript(String id) {
        return "const { ClientEvents } = require('nekojs:event/versioned');\n"
                + "ClientEvents.worldRender('" + id + "', { layer: 'normal' }, ctx => ctx.add('" + id + "'))\n";
    }

    private static String listenerScript() {
        return """
                const { ClientEvents } = require('nekojs:event/versioned');
                ClientEvents.screenRender(event => { global.screenSeen = true })
                ClientEvents.hud(painter => { global.hudSeen = true })
                """;
    }

    /** World presentation probe: renderer ids actually invoked this frame (the script callback writes {@code ctx.add(id)}). */
    private static List<String> dispatchWorldProbe() {
        List<String> calls = new ArrayList<>();
        ClientRenderRegistry.dispatchWorld(ClientRenderRegistry.WorldLayer.NORMAL, calls);
        return calls;
    }

    /// Rejects one batch during joint preflight so the next reload can exercise recovery.
    private void rejectNextCandidateOnce() {
        boolean[] rejected = {false};
        harness.root.registerDomainCollector(new CandidateDomainCollector() {
            @Override public String domain() { return "ticket27-failing-peer"; }

            @Override public ScriptType scriptType() { return ScriptType.CLIENT; }

            @Override public void collect(Handle handle) {
                if (!rejected[0]) {
                    rejected[0] = true;
                    handle.registerPlan(new CandidateStatePlan() {
                        @Override public String domain() { return "ticket27-failing-peer-plan"; }
                        @Override public void preflight() { throw new IllegalStateException("peer domain rejected"); }
                        @Override public void publish() { }
                    });
                }
            }
        });
    }

    /**
     * DOMAIN_PLAN observation point: records what the production route looks like while the
     * candidate builds (both the HUD and the world presentation probes).
     */
    private List<List<String>> observeProductionRouteDuringCandidate() {
        List<List<String>> seen = new ArrayList<>();
        harness.root.registerDomainCollector(new CandidateDomainCollector() {
            @Override public String domain() { return "ticket27-observation-peer"; }

            @Override public ScriptType scriptType() { return ScriptType.CLIENT; }

            @Override public void collect(Handle handle) {
                seen.add(List.copyOf(Ticket26ClientInputHudHarness.dispatchHud("normal")));
                seen.add(List.copyOf(dispatchWorldProbe()));
            }
        });
        return seen;
    }

    private static StableCommandBridge.Slot registerCommand(Context owner, CommandDispatcher<?> dispatcher,
                                                             String name, int result) {
        owner.enter();
        try {
            var previous = ScriptContextRegistry.switchCurrentScriptId(owner, "main.js");
            try {
                return StableCommandBridge.acquireClientSlot(dispatcher, name, 0, ignored -> result);
            } finally {
                ScriptContextRegistry.restoreCurrentScriptId(owner, previous);
            }
        } finally {
            owner.leave();
        }
    }

    @Test
    void targetedReloadPreservesLiveCommandsAndRestoresShadowedRenderers() throws Exception {
        var world = Files.createTempDirectory(NekoJSPaths.get().gameDir(), "render-pack-world");
        var pack = world.resolve("nekojs_packs/overlay");
        var scripts = Files.createDirectories(pack.resolve("client_scripts"));
        var entry = scripts.resolve("main.js");
        Files.writeString(pack.resolve("manifest.json"), """
                {"formatVersion":1,"id":"overlay","version":"1.0.0","entries":{"client":["main.js"]}}
                """);
        Files.writeString(entry, hudScript("base").replace("ctx.add('base')", "ctx.add('overlay')"));
        harness.writeClientScript("hud.js", hudScript("base"));
        var registry = ScriptPackRegistry.get();
        var dispatcher = new CommandDispatcher<>();
        var participants = new ArrayList<Context>();
        harness.root.registerDomainCollector(new CandidateDomainCollector() {
            @Override public String domain() { return "pack-command-owners"; }
            @Override public ScriptType scriptType() { return ScriptType.CLIENT; }
            @Override public void collect(Handle handle) {
                participants.clear();
                participants.addAll(handle.participantContexts());
            }
        });
        registry.activateWorldPacks(world);
        try {
            harness.reloadClientScripts();
            assertEquals(List.of("overlay"), Ticket26ClientInputHudHarness.dispatchHud("normal"));
            var retained = registerCommand(participants.getFirst(), dispatcher, "base", 1);
            var replaced = registerCommand(participants.getLast(), dispatcher, "overlay", 2);
            harness.writeClientScript("hud.js", "throw Error('unrelated script must not run');");
            Files.writeString(entry, worldScript("replacement"));
            rejectNextCandidateOnce();
            assertFalse(harness.root.reloadPack(ScriptType.CLIENT, "WORLD:overlay").success());
            assertEquals(List.of("overlay"), Ticket26ClientInputHudHarness.dispatchHud("normal"));
            assertEquals(2, replaced.execute(null));
            assertEquals(0, ClientRenderRegistry.pendingCandidateRegistrations());
            var result = harness.root.reloadPack(ScriptType.CLIENT, "WORLD:overlay");
            assertTrue(result.success(), result.toString());
            assertEquals(1, retained.execute(null));
            assertFalse(replaced.isActive());
            registerCommand(participants.getLast(), dispatcher, "overlay", 3);
            assertEquals(3, replaced.execute(null));
            assertEquals(List.of("base"), Ticket26ClientInputHudHarness.dispatchHud("normal"));
            assertEquals(List.of("replacement"), dispatchWorldProbe());
            harness.root.clearWorldPackListeners(ScriptType.CLIENT, registry.deactivateWorldPacks());
            assertEquals(1, retained.execute(null));
            assertFalse(replaced.isActive());
            assertEquals(List.of("base"), Ticket26ClientInputHudHarness.dispatchHud("normal"));
            assertEquals(List.of(), dispatchWorldProbe());
            assertEquals(0, ClientRenderRegistry.pendingCandidateRegistrations());
        } finally {
            registry.deactivateWorldPacks();
            try (var paths = Files.walk(world)) {
                for (var path : paths.toList().reversed()) Files.deleteIfExists(path);
            }
        }
    }

    @Test
    void aRejectedCandidateReleasesItsPendingRendererBatchAtFailureTime() throws Exception {
        harness.writeClientScript("hud.js", hudScript("first"));
        harness.loadClientScripts();
        assertEquals(List.of("first"), Ticket26ClientInputHudHarness.dispatchHud("normal"));

        rejectNextCandidateOnce();
        harness.writeClientScript("hud.js", hudScript("second"));
        assertThrows(NekoReloadException.class, harness::reloadClientScripts);

        assertEquals(List.of("first"), Ticket26ClientInputHudHarness.dispatchHud("normal"),
                "a rejected candidate must not disturb the previous active generation");
        assertEquals(0, ClientRenderRegistry.pendingCandidateRegistrations(),
                "a failed candidate must release its pending registration batch at failure time"
                        + " (AC4: candidate resources fully released; today the inert batch lingers"
                        + " keyed by the dead candidate Context until the next round prunes it)");

        harness.writeClientScript("hud.js", hudScript("third"));
        harness.reloadClientScripts();
        assertEquals(List.of("third"), Ticket26ClientInputHudHarness.dispatchHud("normal"),
                "a later candidate commits normally (no pending batch leak)");
    }

    @Test
    void aCandidateKilledDuringExecutionReleasesItsPendingBatchAndKeepsTheOldActive() throws Exception {
        harness.writeClientScript("hud.js", hudScript("first"));
        harness.loadClientScripts();
        assertEquals(List.of("first"), Ticket26ClientInputHudHarness.dispatchHud("normal"));

        // Register before cancelling so the candidate has a pending batch to discard.
        harness.writeClientScript("hud.js", hudScript("second") + "Recorder.cancelContext();\n");
        assertThrows(NekoReloadException.class, harness::reloadClientScripts);

        assertEquals(List.of("first"), Ticket26ClientInputHudHarness.dispatchHud("normal"),
                "a killed candidate leaves the previous active generation serving");
        assertEquals(0, ClientRenderRegistry.pendingCandidateRegistrations(),
                "a killed candidate must release its pending registration batch at failure time");

        harness.writeClientScript("hud.js", hudScript("third"));
        harness.reloadClientScripts();
        assertEquals(List.of("third"), Ticket26ClientInputHudHarness.dispatchHud("normal"),
                "a later candidate commits normally (no pending batch leak)");
    }

    @Test
    void worldRenderPresentationsSwapExactlyOnceAtTheCommitPoint() throws Exception {
        harness.writeClientScript("world.js", worldScript("first"));
        harness.loadClientScripts();
        assertEquals(List.of("first"), dispatchWorldProbe(),
                "the initial (non-transactional) load installs the world renderer as the active generation");

        List<List<String>> seenDuringCandidate = observeProductionRouteDuringCandidate();

        harness.writeClientScript("world.js", worldScript("second"));
        harness.reloadClientScripts();

        assertEquals(List.of(List.of(), List.of("first")), seenDuringCandidate,
                "candidate world renderer registrations must not reach the production route"
                        + " (observation pairs are [hud probe, world probe]; only the world layer is declared here)");
        assertEquals(List.of("second"), dispatchWorldProbe(),
                "the commit point swaps the world presentation in one step: the new renderer runs"
                        + " exactly once and the previous generation's renderer is gone");

        // This generation declares nothing, so the empty batch joins the commit and the previous
        // world renderer retires, the same way the HUD side does.
        harness.writeClientScript("world.js", "global.noWorldRender = true\n");
        harness.reloadClientScripts();
        assertTrue(dispatchWorldProbe().isEmpty(),
                "an empty committed batch retires the previous generation's world renderer");
        assertFalse(ClientRenderRegistry.hasWorld(ClientRenderRegistry.WorldLayer.NORMAL),
                "the per-frame fast path agrees: the world layer has no renderer left");
    }

    private static EventBusJS<?, ?> screenRenderBus() {
//? if neoforge {
        return com.tkisor.nekojs.bindings.event.client.ClientEvents.SCREEN_RENDER;
//?} else {
        /*return com.tkisor.nekojs.fabric.event.FabricClientEventBindings.SCREEN_RENDER;
*///?}
    }

    private static EventBusJS<?, ?> hudBus() {
//? if neoforge {
        return com.tkisor.nekojs.bindings.event.client.ClientEvents.HUD;
//?} else {
        /*return com.tkisor.nekojs.fabric.event.FabricClientEventBindings.HUD;
*///?}
    }

    @Test
    void screenRenderAndHudListenersFollowTheSameCandidateBoundary() throws Exception {
        harness.writeClientScript("listeners.js", listenerScript());
        harness.loadClientScripts();
        assertTrue(screenRenderBus().hasListeners(),
                "the initial load installs the screen render listener on the production bus");
        assertTrue(hudBus().hasListeners(),
                "the initial load installs the hud listener on the production bus");

        List<Boolean> screenDuringCandidate = new ArrayList<>();
        harness.root.registerDomainCollector(new CandidateDomainCollector() {
            @Override public String domain() { return "ticket27-listener-observation-peer"; }

            @Override public ScriptType scriptType() { return ScriptType.CLIENT; }

            @Override public void collect(Handle handle) {
                screenDuringCandidate.add(screenRenderBus().hasListeners());
            }
        });

        // The previous listeners must remain visible while their replacements are pending.
        harness.writeClientScript("listeners.js", listenerScript());
        harness.reloadClientScripts();
        assertEquals(List.of(true), screenDuringCandidate,
                "during DOMAIN_PLAN the production route still serves the old generation's listener");
        assertTrue(screenRenderBus().hasListeners(),
                "the committed generation serves the screen render listener");
        assertTrue(hudBus().hasListeners(), "the committed generation serves the hud listener");

        // A generation that declares no listener retires the old one at the commit, instead of
        // keeping the per-frame callback alive.
        harness.writeClientScript("listeners.js", "global.noListeners = true\n");
        harness.reloadClientScripts();
        assertFalse(screenRenderBus().hasListeners(),
                "a generation that declares no screen render listener retires the old one");
        assertFalse(hudBus().hasListeners(),
                "a generation that declares no hud listener retires the old one");
    }
}
//?}
