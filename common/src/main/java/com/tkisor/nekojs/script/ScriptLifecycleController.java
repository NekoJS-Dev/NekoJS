package com.tkisor.nekojs.script;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.lifecycle.NekoReloadException;
import com.tkisor.nekojs.core.lifecycle.ReloadFailureReport;
import com.tkisor.nekojs.core.lifecycle.ReloadPhase;
import com.tkisor.nekojs.core.lifecycle.ScriptLifecycleGate;
import com.tkisor.nekojs.core.lifecycle.ScriptLifecycleGate.Decision;
import com.tkisor.nekojs.core.lifecycle.ScriptLifecycleGate.Operation;

import java.io.IOException;
import java.util.function.LongSupplier;

/// Serializes admission decisions under the owning manager's monitor. Close announces itself
/// before taking that monitor so it can preempt an evaluation already running on another thread.
final class ScriptLifecycleController {
    enum Action {
        LOAD(Operation.LOAD, "load"),
        RELOAD(Operation.RELOAD, "reload"),
        TEST(Operation.RELOAD, "test-run"),
        PACK_PREPARE(Operation.RELOAD, "pack-prepare");

        final Operation operation;
        final String label;

        Action(Operation operation, String label) {
            this.operation = operation;
            this.label = label;
        }
    }

    private final ScriptLifecycleGate gate = new ScriptLifecycleGate();
    private final ScriptType type;
    private final LongSupplier generation;

    ScriptLifecycleController(ScriptType type, LongSupplier generation) {
        this.type = type;
        this.generation = generation;
    }

    /// A prepared pack keeps its permit until commit or discard completes.
    final class Permit implements AutoCloseable {
        private final Operation operation;

        private Permit(Operation operation) {
            this.operation = operation;
        }

        @Override
        public void close() {
            gate.exit(operation);
        }
    }

    Permit enter(Action action) {
        Decision decision = gate.tryEnter(action.operation);
        if (decision != Decision.EXECUTED) {
            String owner = "ScriptManager[" + type.name + "]";
            throw new NekoReloadException(new ReloadFailureReport(type, generation.getAsLong(),
                    ReloadPhase.PREPARATION, null, owner, action.label + "-rejected:" + decision.name(),
                    new IllegalStateException(owner + " " + action.label + rejection(decision))));
        }
        return new Permit(action.operation);
    }

    Permit enterFile(String filePath) throws IOException {
        Decision decision = gate.tryEnter(Operation.RELOAD);
        if (decision != Decision.EXECUTED) {
            throw new IOException("ScriptManager[" + type.name + "] reload file " + filePath + rejection(decision));
        }
        return new Permit(Operation.RELOAD);
    }

    Decision requestReload(Runnable reload) {
        Decision decision = gate.tryEnter(Operation.RELOAD);
        if (decision == Decision.EXECUTED) {
            try (var ignored = new Permit(Operation.RELOAD)) {
                reload.run();
            }
        }
        return decision;
    }

    private static String rejection(Decision decision) {
        String reason = switch (decision) {
            case REJECTED_REENTRANT -> "reentrant lifecycle or managed-callback request; recursion refused";
            case REJECTED_CLOSING -> "close in progress; close is prioritized over not-started work";
            case REJECTED_CLOSED -> "manager is closed";
            default -> "unexpected decision " + decision;
        };
        return " rejected (" + decision.name() + "): " + reason;
    }

    void close(ScriptManager owner) {
        requestClose();
        owner.interruptCandidateBestEffort();
        synchronized (owner) {
            if (gate.isClosed()) return;
            if (gate.tryEnter(Operation.CLOSE) != Decision.EXECUTED) {
                // The in-flight caller will observe the close request at its next cancellation point.
                ScriptTypeEnv.logger(type).warn(
                        "{} close deferred: another lifecycle operation is running on this thread; "
                                + "it will fail at its cancellation point", type.name);
                return;
            }
            try {
                owner.closeResources();
            } finally {
                gate.markClosed();
                gate.exit(Operation.CLOSE);
            }
        }
    }

    void requestClose() { gate.requestClose(); }
    boolean isCloseRequested() { return gate.isCloseRequested(); }
    boolean isClosed() { return gate.isClosed(); }
    boolean isStopping() { return gate.isCloseRequested() || gate.isClosed(); }
    boolean isActiveFailed() { return gate.isActiveFailed(); }
    void markActiveFailed() { gate.markActiveFailed(); }
    void clearActiveFailed() { gate.clearActiveFailed(); }
}
