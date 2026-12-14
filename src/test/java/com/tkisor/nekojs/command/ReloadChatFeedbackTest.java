package com.tkisor.nekojs.command;

import com.tkisor.nekojs.api.ScriptType;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReloadChatFeedbackTest {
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
