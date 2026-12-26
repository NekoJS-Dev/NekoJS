package com.tkisor.nekojs.command;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.error.NekoErrorUIHelper;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.compiler.NekoModuleMode;
import com.tkisor.nekojs.core.lifecycle.ReloadFailureReport;
import com.tkisor.nekojs.core.lifecycle.ReloadPhase;
import com.tkisor.nekojs.core.lifecycle.RuntimeCommandResultFormatter;
import com.tkisor.nekojs.core.module.NekoModuleError;
import com.tkisor.nekojs.core.module.esm.NekoEsmDiagnostic;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinkException;
import com.tkisor.nekojs.core.module.esm.NekoEsmSpan;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReloadChatFeedbackTest {
    @Test
    void cleanupWarningShowsTheCommittedGenerationAndKeepsPrivateDetailsInTheLog() {
        var result = new NekoRuntimeRoot.ReloadResult(ScriptType.SERVER, true, null, 19,
                ReloadPhase.COMMIT, null, null, List.of("private path"));
        var text = assertInstanceOf(TranslatableContents.class, ReloadChatFeedback.cleanupWarning(result).getContents());
        assertEquals("nekojs.command.reload.committed_with_failure", text.getKey());
        assertEquals(19L, text.getArgs()[1]);
        var reason = assertInstanceOf(Component.class, text.getArgs()[2]);
        var cleanup = assertInstanceOf(TranslatableContents.class, reason.getContents());
        assertEquals("nekojs.command.reload.cleanup_failed", cleanup.getKey());
        assertEquals(1, cleanup.getArgs()[0]);
        var post = ReloadChatFeedback.postFailure(result, ReloadChatFeedback.PostReloadStage.RECIPE_REPLAY);
        var combined = assertInstanceOf(Component.class,
                assertInstanceOf(TranslatableContents.class, post.getContents()).getArgs()[2]);
        assertEquals("nekojs.command.reload.recipe_replay_failed",
                assertInstanceOf(TranslatableContents.class, combined.getContents()).getKey());
        assertEquals(cleanup.getKey(), assertInstanceOf(TranslatableContents.class,
                combined.getSiblings().getLast().getContents()).getKey());
    }

    @Test
    void resourceReplayReportsTheActiveGenerationAndKeepsEarlierCleanupFailures() {
        var initial = new NekoRuntimeRoot.ReloadResult(ScriptType.SERVER, true, null, 4,
                ReloadPhase.COMMIT, null, null, List.of("cleanup problem"));
        assertEquals(initial, ReloadChatFeedback.afterResourceReload(initial, 4));
        var latest = ReloadChatFeedback.afterResourceReload(initial, 5);
        assertEquals(initial.cleanupFailures(), latest.cleanupFailures());
        assertTrue(RuntimeCommandResultFormatter.reloadResult(latest, false).contains("generation=5"));
        assertTrue(RuntimeCommandResultFormatter.postReloadFailure(latest, "recipe replay", null).contains("generation=5"));
        var feedback = ReloadChatFeedback.postFailure(latest, ReloadChatFeedback.PostReloadStage.RECIPE_REPLAY);
        assertEquals(5L, assertInstanceOf(TranslatableContents.class, feedback.getContents()).getArgs()[1]);
    }

    @Test
    void targetedReplayFailureRetainsItsTranslationAndExplainsTheFailureOnDedicatedServers() {
        var failure = ReloadChatFeedback.packReplayFailure();
        assertEquals("nekojs.command.packs.post_reload_failed",
                assertInstanceOf(TranslatableContents.class, failure.getContents()).getKey());
        assertTrue(failure.getString().contains("Recipe replay failed"));
    }

    @Test
    void replayFailureKeepsTheGenerationAndNeverClaimsAnUnchangedRuntime() {
        var committed = NekoRuntimeRoot.ReloadResult.success(ScriptType.SERVER, 42);
        var feedback = ReloadChatFeedback.postFailure(committed, ReloadChatFeedback.PostReloadStage.RECIPE_REPLAY);
        var text = assertInstanceOf(TranslatableContents.class, feedback.getContents());
        assertEquals("nekojs.command.reload.committed_with_failure", text.getKey());
        assertEquals("server", text.getArgs()[0]);
        assertEquals(42L, text.getArgs()[1]);
        var reason = assertInstanceOf(Component.class, text.getArgs()[2]);
        assertEquals("nekojs.command.reload.recipe_replay_failed",
                assertInstanceOf(TranslatableContents.class, reason.getContents()).getKey());
    }

    @Test
    void aReplayBroadcastOnlyReportsThisPassEvenWithoutTrackerErrors() {
        assertEquals("nekojs.recipe.replay_completed", assertInstanceOf(TranslatableContents.class,
                NekoErrorUIHelper.recipeReplayStatus(true, 0).getContents()).getKey());
        assertEquals("nekojs.command.reload.recipe_replay_failed", assertInstanceOf(TranslatableContents.class,
                NekoErrorUIHelper.recipeReplayStatus(false, 0).getContents()).getKey());
    }

    @Test
    void syntaxFailureUsesAuthoredCoordinatesAndLeavesFullDetailsInTheConsole() {
        String path = "/game/profile/nekojs/client_scripts/ui/title.js";
        var cause = new NekoEsmLinkException(new NekoEsmDiagnostic(Path.of(path),
                new NekoEsmSpan(14, 15), 3, 15, "SyntaxError: Expected an operand"));
        var module = NekoModuleError.prepare(path, "javascript", NekoModuleMode.COMMONJS,
                1, 15, cause.getMessage(), cause);
        var report = report("client/entry.js", "script-execution", module);
        assertFeedback(report, false, "syntax", "client_scripts/ui/title.js:1:15", "unchanged");
        String console = RuntimeCommandResultFormatter.reloadFailure(report, false);
        assertTrue(console.contains("owner=ScriptManager[client] domain=script-execution"));
        assertTrue(console.contains(cause.getMessage()));
    }

    @Test
    void usesEntryWithoutBorrowingAnotherModulesLineOrPrintingTheException() {
        var module = NekoModuleError.execute("dependency", "/game/profile/unknown.js", 90, 1,
                "private detail", null);
        assertFeedback(report("client/sub/entry.js", "script-execution", module),
                false, "failed", "client_scripts/sub/entry.js", "unchanged");
    }

    @Test
    void cancelledAndIsolatedReloadsKeepDistinctFeedbackWithoutExposingUnknownPaths() {
        for (String source : new String[] {null, "/game/profile/unknown.js", "client/../unknown.js",
                "C:\\game\\profile\\unknown.js", "client/message\nowner=private"}) {
            assertFeedback(report(source, "close-preempted", new IllegalStateException("private detail")),
                    true, "cancelled", "client", "isolated");
        }
    }

    private static ReloadFailureReport report(String source, String domain, Throwable error) {
        return new ReloadFailureReport(ScriptType.CLIENT, 2, ReloadPhase.EXECUTION, source,
                "ScriptManager[client]", domain, error);
    }

    private static void assertFeedback(ReloadFailureReport report, boolean isolated,
                                       String key, String location, String outcome) {
        var text = assertInstanceOf(TranslatableContents.class,
                ReloadChatFeedback.failure(report, isolated).getContents());
        assertEquals("nekojs.command.reload." + key, text.getKey());
        assertEquals(2, text.getArgs().length);
        assertEquals(location, text.getArgs()[0]);
        var state = assertInstanceOf(Component.class, text.getArgs()[1]);
        var content = assertInstanceOf(TranslatableContents.class, state.getContents());
        assertEquals("nekojs.command.reload." + outcome, content.getKey());
        assertEquals(0, content.getArgs().length);
    }
}
