package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.bindings.event.ItemEvents;
import com.tkisor.nekojs.core.NekoSharedHostAccess;
import com.tkisor.nekojs.script.ScriptContextRegistry;
import graal.graalvm.polyglot.Context;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.tkisor.nekojs.bindings.event.BlockEvents;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Ticket39InitialCollectionAtomicityTest {
    private ModificationDomainOwner owner;
    private Context context;

    @BeforeAll
    static void initializePlatform() {
        Ticket39ModificationScriptHarness.ensurePlatformInitialized();
    }

    @BeforeEach
    void setUp() {
        owner = new ModificationDomainOwner();
        context = Context.newBuilder("js")
                .allowHostAccess(new NekoSharedHostAccess(List.of()).get())
                .build();
        ScriptContextRegistry.bind(context, ScriptType.SERVER);
    }

    @AfterEach
    void tearDown() {
        ItemEvents.MODIFICATION.clearTokens(ScriptType.SERVER);
        BlockEvents.MODIFICATION.clearTokens(ScriptType.SERVER);
        try {
            owner.close();
        } finally {
            ScriptContextRegistry.unbind(context);
            context.close();
        }
    }

    @Test
    void activeGuestItemCallbackFailureRejectsStartupCollectionWithoutRegistryAccess() {
        ItemEvents.MODIFICATION.execute(context.eval("js", """
                event => { throw new Error('startup-item-collection-failure'); }
                """));

        owner.applyInitialPlan(null);

        assertRejected("startup-item-collection-failure");
    }

    @Test
    void activeGuestBlockCallbackFailureRejectsStartupCollectionWithoutRegistryAccess() {
        BlockEvents.MODIFICATION.execute(context.eval("js", """
                event => { throw new Error('startup-block-collection-failure'); }
                """));

        owner.applyInitialPlan(null);

        assertRejected("startup-block-collection-failure");
    }

    private void assertRejected(String marker) {
        assertEquals(ModificationDomainOwner.Outcome.RECOVERY_FAILED, owner.lastDiagnostics().outcome());
        assertEquals("startup-dispatch", owner.lastDiagnostics().source());
        assertTrue(owner.lastDiagnostics().detail().contains(marker), owner.lastDiagnostics().toString());
    }
}
