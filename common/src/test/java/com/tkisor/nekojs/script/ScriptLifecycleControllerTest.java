package com.tkisor.nekojs.script;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.lifecycle.NekoReloadException;
import com.tkisor.nekojs.core.lifecycle.ReloadPhase;
import com.tkisor.nekojs.core.lifecycle.ScriptLifecycleGate;
import com.tkisor.nekojs.core.lifecycle.ScriptLifecycleGate.Decision;
import com.tkisor.nekojs.script.ScriptLifecycleController.Action;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class ScriptLifecycleControllerTest {
    private final ScriptLifecycleController lifecycle = new ScriptLifecycleController(ScriptType.STARTUP, () -> 17L);

    @Test
    void callbackKeepsTheDistinctRejectionContracts() {
        ScriptLifecycleGate.enterCallback();
        try {
            assertEquals(Decision.REJECTED_REENTRANT, lifecycle.requestReload(() -> fail("Unexpected reload")));
            for (Action action : Action.values()) {
                var failure = assertThrows(NekoReloadException.class, () -> lifecycle.enter(action));
                assertEquals(ReloadPhase.PREPARATION, failure.report().phase());
                assertEquals(17L, failure.report().generation());
                assertEquals(action.label + "-rejected:REJECTED_REENTRANT", failure.report().domain());
            }
            var file = assertThrows(IOException.class, () -> lifecycle.enterFile("entry.js"));
            assertTrue(file.getMessage().contains("reload file entry.js rejected (REJECTED_REENTRANT)"));
        } finally {
            ScriptLifecycleGate.exitCallback();
        }
        assertEquals(Decision.EXECUTED, lifecycle.requestReload(() -> {}));
    }

    @Test
    void startupFileFallbackAllowsExactlyOneNestedLoadAndPrioritizesClose() throws IOException {
        try (var file = lifecycle.enterFile("entry.js")) {
            try (var load = lifecycle.enter(Action.LOAD)) {
                assertThrows(NekoReloadException.class, () -> lifecycle.enter(Action.LOAD));
                assertEquals(Decision.REJECTED_REENTRANT, lifecycle.requestReload(() -> fail("Unexpected reload")));
            }
            lifecycle.requestClose();
            var failure = assertThrows(NekoReloadException.class, () -> lifecycle.enter(Action.LOAD));
            assertEquals("load-rejected:REJECTED_CLOSING", failure.report().domain());
        }
        assertEquals(Decision.REJECTED_CLOSING, lifecycle.requestReload(() -> fail("Unexpected reload")));
    }

    @Test
    void failureReleasesThePermitAndPreservesTheOriginalException() {
        var failure = new IllegalStateException("failed reload");
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> lifecycle.requestReload(() -> { throw failure; })));
        assertEquals(Decision.EXECUTED, lifecycle.requestReload(() -> {}));
    }
}
