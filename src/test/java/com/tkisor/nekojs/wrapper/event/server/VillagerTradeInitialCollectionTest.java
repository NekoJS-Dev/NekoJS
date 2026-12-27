package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.bindings.event.ServerEvents;
import com.tkisor.nekojs.core.NekoSharedHostAccess;
import com.tkisor.nekojs.script.ScriptContextRegistry;
import graal.graalvm.polyglot.Context;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VillagerTradeInitialCollectionTest {
    private Context context;

    @BeforeEach
    void setUp() {
        Ticket39ModificationScriptHarness.ensurePlatformInitialized();
        context = Context.newBuilder("js")
                .allowHostAccess(new NekoSharedHostAccess(List.of()).get())
                .build();
        ScriptContextRegistry.bind(context, ScriptType.SERVER);
    }

    @AfterEach
    void tearDown() {
        ServerEvents.TRADE_DECLARATION.clearTokens(ScriptType.SERVER);
        ServerEvents.TRADE_RELOAD.clearTokens(ScriptType.SERVER);
        ScriptContextRegistry.unbind(context);
        context.close();
    }

    @Test
    void failureAfterAnAdditionRejectsTheEntireInitialTradeBatch() {
        ServerEvents.TRADE_DECLARATION.execute(context.eval("js", """
                event => {
                  event.add('minecraft:farmer/level_1', {cost:'minecraft:emerald', result:'4x minecraft:apple'})
                  throw new Error('partial-trade-declaration')
                }
                """));
        assertRejectedBeforePreflight("partial-trade-declaration");
    }

    @Test
    void aFailingInitialReloadHookRejectsAlreadyCollectedTrades() {
        ServerEvents.TRADE_DECLARATION.execute(context.eval("js", """
                event => event.add('minecraft:farmer/level_1', {cost:'minecraft:emerald', result:'4x minecraft:apple'})
                """));
        ServerEvents.TRADE_RELOAD.execute(context.eval("js", "event => { throw new Error('initial-trade-reload') }"));
        assertRejectedBeforePreflight("initial-trade-reload");
    }

    private static void assertRejectedBeforePreflight(String marker) {
        var owner = new VillagerTradeDomainOwner();
        owner.applyInitialPlan(null);
        assertEquals(VillagerTradeDomainOwner.Outcome.COLLECTION_FAILED, owner.lastDiagnostics().outcome());
        assertTrue(owner.lastDiagnostics().detail().contains(marker), owner.lastDiagnostics().toString());
        assertFalse(owner.state().hasCommittedRecords());
        assertEquals(0, owner.state().committedSnapshot().total());
    }
}
