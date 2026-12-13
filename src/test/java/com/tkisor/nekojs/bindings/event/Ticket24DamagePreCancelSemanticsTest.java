//? if neoforge {
package com.tkisor.nekojs.bindings.event;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.CancellableEventBus;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventListenerToken;
import com.tkisor.nekojs.eventbus.CommonPriority;
import com.tkisor.nekojs.platform.IModInfo;
import com.tkisor.nekojs.platform.IPlatform;
import com.tkisor.nekojs.platform.Platform;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import com.tkisor.nekojs.TestGameDirs;
import net.neoforged.bus.api.ICancellableEvent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks that cancelling `EntityEvents.damagePre` stops later script listeners
/// and returns `true` from `post`. NeoForge's bridge sets damage to zero without
/// aborting the native sequence; `EventBusForgeBridgeCancelActionTest` covers that action.
class Ticket24DamagePreCancelSemanticsTest {

    @BeforeAll
    static void initPlatformStub() {
        try {
            Platform.init(new StubPlatform());
        } catch (IllegalStateException alreadyInitialized) {
            // same-JVM reuse of an already initialized platform stub is fine
        }
    }

    @BeforeEach
    void initCancellabilityPredicate() {
        // Install the production predicate before the event family initializes.
        EventBusJS.setExternalCancellabilityPredicate(
                ICancellableEvent.class::isAssignableFrom);
    }

    @Test
    void damagePreBusIsCancellableDespiteNonCancellableNativeEvent() {
        assertTrue(EntityEvents.DAMAGE_PRE.canCancel(),
                "damagePre must be cancellable even though LivingDamageEvent.Pre"
                        + " does not implement ICancellableEvent (D4: silent no-op otherwise)");
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void damagePreCancellationShortCircuitsAndIsObservableOnPost() {
        List<String> order = new ArrayList<>();
        EventBusJS<Object, Object> bus = (EventBusJS) EntityEvents.DAMAGE_PRE;
        CancellableEventBus<Object> cancellable = (CancellableEventBus<Object>) bus.bus();
        List<EventListenerToken<Object>> tokens = new ArrayList<>();
        try {
            tokens.add(cancellable.listen(CommonPriority.HIGH, event -> {
                order.add("cancel");
                return true;
            }));
            tokens.add(cancellable.listen(event -> {
                order.add("after");
                return false;
            }));

            assertTrue(bus.post(new Object()),
                    "a cancelling damagePre listener must report cancellation from post");
            assertEquals(List.of("cancel"), order,
                    "listeners after the cancelling damagePre one are not run");
        } finally {
            for (EventListenerToken<Object> token : tokens) {
                cancellable.unregister(token);
            }
            EntityEvents.GROUP.clearListeners(ScriptType.SERVER);
        }
    }

    private static final class StubPlatform implements IPlatform {
        @Override public boolean isClient() { return false; }
        @Override public boolean isDevelopment() { return true; }
        @Override public String getMcVersion() { return "test"; }
        @Override public Path getGameDir() { return TestGameDirs.unique("nekojs-ticket24-damagepre"); }
        @Override public Map<String, IModInfo> getMods() { return Map.of(); }
        @Override public IModInfo getInfo(String modID) { return null; }
        @Override public String getLoaderId() { return "test"; }
        @Override public String getLoaderVersion() { return "0"; }
    }
}
//?}
