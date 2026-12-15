package com.tkisor.nekojs.wrapper.event.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class LootTableEditsTest {

    @AfterEach
    void clear() {
        LootTableEventJS.clearPending();
    }

    @Test
    void eachDispatchStartsFreshEvenWhenTheLastListenerIsGone() {
        LootTableEventJS.clearPending();
        assertFalse(LootTableEdits.collect(event -> {
            event.create("first", "{}");
            event.remove("removed");
            assertNotNull(new LootTableEventJS().getJson("first"));
        }));

        assertTrue(LootTableEdits.collect(event -> {
            assertFalse(LootTableEventJS.hasPending());
            assertNull(event.getJson("first"));
            event.create("second", "{}");
        }));
        assertTrue(LootTableEdits.collect(event -> assertNull(event.getJson("second"))));
        assertFalse(LootTableEventJS.hasPending());
        assertFalse(LootTableEdits.collect(event -> {}));
    }

    @Test
    void abortedDispatchRestoresThePreviousEditsAndDetachesTheFailedEvent() {
        LootTableEdits.collect(event -> event.create("accepted", "{}"));
        var rejected = new AtomicReference<LootTableEventJS>();
        assertThrows(IllegalStateException.class, () -> LootTableEdits.collect(event -> {
            event.remove("accepted");
            event.create("rejected", "{}");
            rejected.set(event);
            throw new IllegalStateException("abort");
        }));

        rejected.get().create("late", "{}");
        LootTableEventJS current = new LootTableEventJS();
        assertNotNull(current.getJson("accepted"));
        assertNull(current.getJson("rejected"));
        assertNull(current.getJson("late"));
    }

    @Test
    void failingOlderDispatchDoesNotRollBackANewerBatch() {
        assertThrows(IllegalStateException.class, () -> LootTableEdits.collect(older -> {
            LootTableEdits.collect(newer -> newer.create("newer", "{}"));
            older.create("older", "{}");
            throw new IllegalStateException("late failure");
        }));
        LootTableEventJS current = new LootTableEventJS();
        assertNotNull(current.getJson("newer"));
        assertNull(current.getJson("older"));
    }
}
