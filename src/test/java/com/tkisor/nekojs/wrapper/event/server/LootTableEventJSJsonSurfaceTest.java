package com.tkisor.nekojs.wrapper.event.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.core.NekoSharedHostAccess;
import graal.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks pending loot table JSON, not its application during a live reload.
/// New event instances see the same declarations until they are replaced or cleared.
class LootTableEventJSJsonSurfaceTest {

    private static String fresh(String prefix) {
        return prefix + "_" + System.nanoTime();
    }

    @Test
    void guestNumbersRangesAndBuilderCallbacksProduceLootJson() {
        String id = "nekojs:" + fresh("guest");
        var event = new LootTableEventJS();
        try (var context = Context.newBuilder("js")
                .allowHostAccess(new NekoSharedHostAccess(List.of()).get()).build()) {
            context.getBindings("js").putMember("event", event);
            context.getBindings("js").putMember("id", id);
            assertEquals(2, context.eval("js", """
                    let calls = 0
                    event.create(id, {type: 'minecraft:chest', pools: [{rolls: 1, entries: []}]})
                    event.modify(id, table => {
                      table.getPools().get(0).rolls([1, 2]).addEntry('#minecraft:planks')
                      table.addPool(pool => {
                        calls++
                        pool.rolls(3).when({condition: 'minecraft:survives_explosion'})
                        pool.addEntry(entry => {
                          calls++
                          entry.item('minecraft:stick').weight(5)
                            .when({condition: 'minecraft:random_chance', chance: 0.5})
                        })
                        pool.addEntry({type: 'minecraft:item', name: 'minecraft:apple'})
                      })
                      table.addPool(pool => pool.rolls("2"))
                      table.addPool({rolls: 4, entries: []})
                    })
                    calls
                    """).asInt());
        }
        var pools = event.getJson(id).getAsJsonObject().getAsJsonArray("pools");
        assertEquals(4, pools.size());
        assertEquals(JsonParser.parseString("""
                {"type":"minecraft:uniform","min":1,"max":2}
                """), pools.get(0).getAsJsonObject().get("rolls"));
        assertEquals(JsonParser.parseString("""
                {"rolls":3,"conditions":[{"condition":"minecraft:survives_explosion"}],
                 "entries":[{"type":"minecraft:item","name":"minecraft:stick","weight":5,
                             "conditions":[{"condition":"minecraft:random_chance","chance":0.5}]},
                            {"type":"minecraft:item","name":"minecraft:apple"}]}
                """), pools.get(1));
        assertEquals(JsonParser.parseString("""
                {"rolls":2,"entries":[]}
                """), pools.get(2));
        assertEquals(4, pools.get(3).getAsJsonObject().get("rolls").getAsInt());
    }

    @Test
    void tagShorthandAndItemEditsUseTheNativeEntryShape() {
        var entry = LootEntryJS.of("minecraft:stone").weight(5).item("#minecraft:planks");
        assertEquals(LootEntryJS.of("#minecraft:planks").weight(5).toJson(), entry.toJson());
        //? if >=26.3 {
        /*assertEquals(JsonParser.parseString("""
                {"type":"minecraft:tag","items":"#minecraft:planks","weight":5}
                """), entry.toJson());
        *///?} else {
        assertEquals(JsonParser.parseString("""
                {"type":"minecraft:tag","name":"minecraft:planks","expand":true,"weight":5}
                """), entry.toJson());
        //?}
        assertEquals(LootEntryJS.of("minecraft:stick").weight(5).toJson(), entry.item("minecraft:stick").toJson());
        var pool = new LootPoolJS(new JsonObject()).rolls(1);
        assertThrows(IllegalArgumentException.class, () -> pool.rolls(List.of(1)));
        assertEquals(1, pool.toJson().get("rolls").getAsInt());
    }

    @Test
    void setJsonCreatesModifiesAndReadsBackThroughThePendingSurface() {
        String id = "nekojs:" + fresh("chest");

        LootTableEventJS event = new LootTableEventJS();
        assertFalse(event.getIds().contains(id));
        assertNullJson(event, id);

        event.setJson(id, "{\"type\":\"minecraft:chest\"}");
        assertTrue(event.getIds().contains(id), "a declared table id is queryable immediately");
        assertEquals("minecraft:chest", event.getJson(id).getAsJsonObject().get("type").getAsString());

        LootTableEventJS nextReload = new LootTableEventJS();
        assertTrue(nextReload.getIds().contains(id));
        assertEquals("minecraft:chest",
                nextReload.getJson(id).getAsJsonObject().get("type").getAsString());
    }

    @Test
    void modifyBuildsOnExistingJsonAndEmptyIdsStartFromScratch() {
        String id = "nekojs:" + fresh("modify");

        LootTableEventJS event = new LootTableEventJS();
        event.setJson(id, "{\"type\":\"minecraft:chest\",\"pools\":[]}");

        event.modify(id, table -> {
            table.setType("minecraft:block");
            table.addPool("{\"rolls\":2}");
        });

        JsonObject json = event.getJson(id).getAsJsonObject();
        assertEquals("minecraft:block", json.get("type").getAsString());
        assertEquals(1, json.getAsJsonArray("pools").size(), "addPool appends to the emptied pools array");
        assertEquals(2, json.getAsJsonArray("pools").get(0).getAsJsonObject().get("rolls").getAsInt());

        // modify() of an unknown id starts from an empty object (documented convenience).
        String freshId = "nekojs:" + fresh("scratch");
        event.modify(freshId, table -> table.setType("minecraft:chest"));
        assertEquals("minecraft:chest", event.getJson(freshId).getAsJsonObject().get("type").getAsString());
    }

    @Test
    void failedModifyDoesNotLeakNestedChangesOrCreateAnUnknownTable() {
        String id = "nekojs:" + fresh("existing");
        String missing = "nekojs:" + fresh("missing");
        LootTableEventJS event = new LootTableEventJS();
        event.create(id, """
                {"type":"minecraft:chest","pools":[{"entries":[{"weight":1}]}]}
                """);
        JsonObject original = event.getJson(id).getAsJsonObject();
        JsonObject before = original.deepCopy();

        assertThrows(IllegalStateException.class, () -> event.modify(id, table -> {
            table.setType("minecraft:block");
            table.getPools().getFirst().getEntries().getFirst().weight(99);
            table.addPool("{}");
            throw new IllegalStateException("abort");
        }));
        assertSame(original, event.getJson(id));
        assertEquals(before, original);

        assertThrows(IllegalStateException.class, () -> event.modify(missing, table -> {
            table.addPool("{}");
            throw new IllegalStateException("abort");
        }));
        assertNullJson(event, missing);

        event.modify(id, table -> table.addPool("{}"));
        assertEquals(2, event.getJson(id).getAsJsonObject().getAsJsonArray("pools").size());
    }

    @Test
    void conflictingDeclarationsOnTheSameIdResolveLastCallWins() {
        String id = "nekojs:" + fresh("conflict");

        LootTableEventJS event = new LootTableEventJS();
        event.setJson(id, "{\"type\":\"minecraft:chest\"}");
        event.remove(id);
        // remove() declared after setJson(): the table is scheduled for deletion, not creation.
        assertFalse(event.getIds().contains(id), "remove must retract the pending creation");
        assertNullJson(event, id);

        // Re-declaring after remove() flips it back to a pending replacement.
        event.create(id, "{\"type\":\"minecraft:block\"}");
        assertTrue(event.getIds().contains(id));
        assertEquals("minecraft:block", event.getJson(id).getAsJsonObject().get("type").getAsString());
    }

    @Test
    void instancesInOneBatchSharePendingDeclarations() {
        String staleId = "nekojs:" + fresh("stale");
        new LootTableEventJS().setJson(staleId, "{\"type\":\"minecraft:chest\"}");

        LootTableEventJS laterReload = new LootTableEventJS();
        assertTrue(laterReload.getIds().contains(staleId),
                "events from one batch see the same pending state");

        // The next declaration for the same id replaces the stale content wholesale.
        laterReload.setJson(staleId, "{\"type\":\"minecraft:block\"}");
        assertEquals("minecraft:block",
                laterReload.getJson(staleId).getAsJsonObject().get("type").getAsString());
    }

    @Test
    void blockLootShorthandTargetsTheBlocksNamespacePath() {
        String block = fresh("myore");

        LootTableEventJS event = new LootTableEventJS();
        event.modifyBlockLoot("nekojs:" + block, table -> table.setType("minecraft:block"));

        String tableId = "nekojs:blocks/" + block;
        assertTrue(event.getIds().contains(tableId),
                "modifyBlockLoot maps a block id to its <ns>:blocks/<path> table id");
        assertEquals("minecraft:block",
                event.getJson(tableId).getAsJsonObject().get("type").getAsString());

        List<String> ids = event.getIds();
        assertTrue(ids.stream().noneMatch(candidate -> candidate.equals("nekojs:" + block)),
                "the raw block id is not itself a table id");
    }

    @Test
    void clearPendingClearsPreviousSetAndRemoveDeclarations() {
        String createdId = "nekojs:" + fresh("created");
        String removedId = "nekojs:" + fresh("removed");

        LootTableEventJS.clearPending();
        LootTableEventJS event = new LootTableEventJS();
        event.create(createdId, "{\"type\":\"minecraft:chest\",\"pools\":[]}");
        event.remove(removedId);
        assertTrue(LootTableEventJS.hasPending());
        assertTrue(event.getIds().contains(createdId));

        LootTableEventJS.clearPending();
        assertFalse(LootTableEventJS.hasPending(), "clearPending must clear both pending sets and removals");
        assertNullJson(new LootTableEventJS(), createdId);
    }

    private static void assertNullJson(LootTableEventJS event, String id) {
        assertTrue(event.getJson(id) == null, "no pending JSON expected for " + id);
    }
}
