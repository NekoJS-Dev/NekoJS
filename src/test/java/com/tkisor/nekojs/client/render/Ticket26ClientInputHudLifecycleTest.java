//? if >=26 {
package com.tkisor.nekojs.client.render;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.bindings.event.client.KeyBindEvents;
import com.tkisor.nekojs.core.lifecycle.CandidateDomainCollector;
import com.tkisor.nekojs.core.lifecycle.NekoReloadException;
import com.tkisor.nekojs.core.state.CandidateStatePlan;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// HUD renderers and key listeners stay pending until the candidate commits.
/// A commit replaces the active batch atomically; a rejected candidate leaves it intact.
class Ticket26ClientInputHudLifecycleTest {

    private Ticket26ClientInputHudHarness harness;

    @BeforeAll
    static void initPlatform() {
        Ticket26ClientInputHudHarness.ensurePlatformInitialized();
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

    @Test
    void jointPackageRenderersPublishTogetherRetainOnFailureAndRemoveDeletedContributions() throws Exception {
        Path packs = NekoJSPaths.get().packsRoot();
        Files.createDirectories(packs);
        List<Path> created = new ArrayList<>();
        try {
            for (String id : List.of("packjoint_alpha", "packjoint_beta")) {
                Path directory = packs.resolve(id);
                Files.createDirectory(directory); created.add(directory);
                Files.createDirectory(directory.resolve("client_scripts"));
                Files.writeString(directory.resolve("manifest.json"),
                        "{\"formatVersion\":1,\"id\":\"" + id + "\",\"version\":\"1.0.0\",\"entries\":{\"client\":[\"main.js\"]}}");
                Files.writeString(directory.resolve("client_scripts/main.js"), hudScript(id));
            }
            harness.root.reload(ScriptType.CLIENT);
            assertEquals(Set.of("packjoint_alpha", "packjoint_beta"), Set.copyOf(Ticket26ClientInputHudHarness.dispatchHud("normal")));
            List<List<String>> seen = observeDuringCandidate(true);
            assertTrue(!harness.root.reloadPack(ScriptType.CLIENT, "packjoint_alpha").success());
            assertEquals(Set.of("packjoint_alpha", "packjoint_beta"), Set.copyOf(seen.getFirst()));
            assertEquals(Set.of("packjoint_alpha", "packjoint_beta"), Set.copyOf(Ticket26ClientInputHudHarness.dispatchHud("normal")));
            assertEquals(0, ClientRenderRegistry.pendingCandidateRegistrations());
            Files.writeString(created.getFirst().resolve("client_scripts/main.js"), "global.noRenderer=true;");
            var replacement = harness.root.reloadPack(ScriptType.CLIENT, "packjoint_alpha");
            assertTrue(replacement.success(), replacement.toString());
            assertEquals(List.of("packjoint_beta"), Ticket26ClientInputHudHarness.dispatchHud("normal"));
            assertEquals(0, ClientRenderRegistry.pendingCandidateRegistrations());
            harness.root.close();
            assertTrue(Ticket26ClientInputHudHarness.dispatchHud("normal").isEmpty());
        } finally {
            for (Path directory : created) {
                try (var files = Files.walk(directory)) {
                    for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
                }
            }
            ScriptPackRegistry.get().refreshGlobalPacks();
        }
    }

    /// Records active renderers via [Ticket26ClientInputHudHarness#dispatchHud(String)] during collection.
    /// Optionally rejects the first preflight only, so the next reload can exercise recovery.
    private List<List<String>> observeDuringCandidate(boolean rejectOnce) {
        List<List<String>> seen = new ArrayList<>();
        boolean[] rejected = {false};
        harness.root.registerDomainCollector(new CandidateDomainCollector() {
            @Override public String domain() { return "ticket26-observation-peer"; }

            @Override public ScriptType scriptType() { return ScriptType.CLIENT; }

            @Override public void collect(Handle handle) {
                seen.add(Ticket26ClientInputHudHarness.dispatchHud("normal"));
                if (rejectOnce && !rejected[0]) {
                    rejected[0] = true;
                    handle.registerPlan(new CandidateStatePlan() {
                        @Override public String domain() { return "ticket26-failing-peer"; }
                        @Override public void preflight() { throw new IllegalStateException("peer domain rejected"); }
                        @Override public void publish() { }
                    });
                }
            }
        });
        return seen;
    }

    @Test
    void candidateRegistrationsAreInvisibleUntilCommitThenSwapExactlyOnce() throws Exception {
        harness.writeClientScript("hud.js", hudScript("first"));
        harness.loadClientScripts();

        assertEquals(List.of("first"), Ticket26ClientInputHudHarness.dispatchHud("normal"),
                "the initial (non-transactional) load installs the renderer as the active generation");

        List<List<String>> seenDuringCandidate = observeDuringCandidate(false);

        harness.writeClientScript("hud.js", hudScript("second"));
        harness.reloadClientScripts();

        assertEquals(List.of(List.of("first")), seenDuringCandidate,
                "candidate registrations must not reach the production route (the old generation"
                        + " is what a frame renders while the candidate is being built)");
        assertEquals(List.of("second"), Ticket26ClientInputHudHarness.dispatchHud("normal"),
                "the commit point swaps the generation in one step: the new renderer runs exactly"
                        + " once and the previous generation's renderer is gone");
        assertTrue(Ticket26ClientInputHudHarness.hasHud("normal"),
                "the committed renderer is visible to the per-frame fast path");
    }

    @Test
    void aRejectedCandidateKeepsServingThePreviousActiveRenderer() throws Exception {
        harness.writeClientScript("hud.js", hudScript("first"));
        harness.loadClientScripts();
        assertEquals(List.of("first"), Ticket26ClientInputHudHarness.dispatchHud("normal"));

        observeDuringCandidate(true);
        harness.writeClientScript("hud.js", hudScript("second"));
        NekoReloadException failure = assertThrows(NekoReloadException.class, harness::reloadClientScripts);
        assertTrue(failure.report().domain() != null && failure.report().domain().contains("ticket26-failing-peer"),
                "the rejected candidate is attributed to the failing peer plan: " + failure.report().domain());

        assertEquals(List.of("first"), Ticket26ClientInputHudHarness.dispatchHud("normal"),
                "a rejected candidate must not disturb the previous active generation (AC4)");
        assertTrue(Ticket26ClientInputHudHarness.hasHud("normal"),
                "the previous generation's renderer is still installed, so the frame keeps drawing it");

        harness.writeClientScript("hud.js", hudScript("third"));
        harness.reloadClientScripts();
        assertEquals(List.of("third"), Ticket26ClientInputHudHarness.dispatchHud("normal"),
                "a later candidate commits normally (no pending batch leak)");
    }

    @Test
    void aGenerationThatRegistersNothingRetiresThePreviousRenderers() throws Exception {
        harness.writeClientScript("hud.js", hudScript("first"));
        harness.loadClientScripts();
        assertEquals(List.of("first"), Ticket26ClientInputHudHarness.dispatchHud("normal"));

        harness.writeClientScript("hud.js", "global.noHud = true\n");
        harness.reloadClientScripts();

        // An empty batch also replaces the active generation.
        assertTrue(Ticket26ClientInputHudHarness.dispatchHud("normal").isEmpty(),
                "an empty committed batch retires the previous generation's renderer");
        assertTrue(!Ticket26ClientInputHudHarness.hasHud("normal"),
                "the fast path agrees: the layer has no renderer left");
    }

    @Test
    void keyBindListenersFollowTheSameCandidateBoundaryWithoutDuplication() throws Exception {
        // Key bindings persist across reloads, but their listeners belong to a generation.
        harness.writeClientScript("keys.js", """
                const { KeyBindEvents } = require('nekojs:event/versioned');
                KeyBindEvents.pressed('ticket26:key_a', event => { global.pressedId = event.id })
                KeyBindEvents.register('ticket26:key_a', 'key.keyboard.g')
                """);
        harness.loadClientScripts();

        assertEquals(Set.of("ticket26:key_a"), KeyBindEvents.PRESSED.registeredKeys(),
                "the initial load installs exactly one keyed listener for the declared binding id");

        List<List<String>> seenDuringCandidate = new ArrayList<>();
        harness.root.registerDomainCollector(new CandidateDomainCollector() {
            @Override public String domain() { return "ticket26-keybind-observation-peer"; }

            @Override public ScriptType scriptType() { return ScriptType.CLIENT; }

            @Override public void collect(Handle handle) {
                seenDuringCandidate.add(List.copyOf(KeyBindEvents.PRESSED.registeredKeys()));
            }
        });

        harness.writeClientScript("keys.js", """
                const { KeyBindEvents } = require('nekojs:event/versioned');
                KeyBindEvents.pressed('ticket26:key_a', event => { global.pressedId = event.id })
                KeyBindEvents.register('ticket26:key_a', 'key.keyboard.g')
                """);
        harness.reloadClientScripts();

        assertEquals(List.of(List.of("ticket26:key_a")), seenDuringCandidate,
                "during DOMAIN_PLAN the production route still serves the old generation, so the"
                        + " id is present exactly once: the candidate listener is pending, not installed");
        assertEquals(Set.of("ticket26:key_a"), KeyBindEvents.PRESSED.registeredKeys(),
                "the commit point activates exactly one listener for the id (no duplicate)");
    }
}
//?}
