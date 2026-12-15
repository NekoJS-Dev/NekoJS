package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.core.lifecycle.CandidateDomainCollector;
import com.tkisor.nekojs.core.modification.ModificationApplier;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import com.tkisor.nekojs.core.modification.ModificationCandidatePlan;
import com.tkisor.nekojs.core.modification.ModificationDeclaration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks the structure of the server-side modification API: snapshots belong to the
/// domain owner, and script-facing views must not expose live mutation methods.
class Ticket39ModificationOwnershipTest {

    /// Types that public view methods must not accept as parameters.
    private static final Set<String> LIVE_PLATFORM_TYPES = Set.of(
            "net.minecraft.world.item.Item",
            "net.minecraft.world.level.block.Block",
            "net.minecraft.world.level.block.state.BlockState",
            "net.minecraft.core.component.DataComponentMap");

    @Test
    void payloadsAndOwnerHoldNoProcessLevelStaticSnapshotState() {
        assertNoStaticSnapshotState(ItemModificationEventJS.class);
        assertNoStaticSnapshotState(ModificationDomainOwner.class);
        assertNoStaticSnapshotState(BlockModificationEventJS.class);
    }

    private static void assertNoStaticSnapshotState(Class<?> type) {
        for (Field field : type.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            assertFalse(Map.class.isAssignableFrom(field.getType())
                            || Collection.class.isAssignableFrom(field.getType()),
                    type.getSimpleName() + "." + field.getName()
                            + " is process-level static snapshot state; snapshots must be instance state "
                            + "owned by the root-authorized domain owner (ticket 39 AC5)");
        }
    }

    @Test
    void restoreAllThenReplayEntryPointsAreGone() {
        for (Class<?> type : List.of(ItemModificationEventJS.class, ModificationDomainOwner.class)) {
            for (Method method : type.getDeclaredMethods()) {
                if (!Modifier.isStatic(method.getModifiers())) {
                    continue;
                }
                String name = method.getName();
                assertFalse(name.equals("fire") || name.equals("restoreAll") || name.equals("restore"),
                        type.getSimpleName() + "." + name
                                + " is a legacy restore-all/replay entry point; collection+commit is the only path "
                                + "(ticket 39 AC3/AC14)");
            }
        }
        // The same owner must support collection, application and cleanup.
        assertTrue(CandidateDomainCollector.class.isAssignableFrom(ModificationDomainOwner.class),
                "the domain owner is the root-owned collection mount point");
        assertTrue(ModificationApplier.class.isAssignableFrom(ModificationDomainOwner.class),
                "the domain owner is the platform Adapter (preflight/apply seam)");
        assertTrue(AutoCloseable.class.isAssignableFrom(ModificationDomainOwner.class),
                "the root-owned domain owner must release its baselines on root close (AC5)");
    }

    @Test
    void modifyKeepsThePreRefactorFunctionalCallbackSignature() throws Exception {
        Method itemModify = ItemModificationEventJS.class
                .getDeclaredMethod("modify", String.class, Consumer.class);
        assertEquals(void.class, itemModify.getReturnType(),
                "modify only records a declaration; it applies nothing to live objects");

        Method blockModify = BlockModificationEventJS.class
                .getDeclaredMethod("modify", String.class, Consumer.class);
        assertEquals(void.class, blockModify.getReturnType());
    }

    @Test
    void viewsExposeNoLiveMutationSeam() {
        assertNoPublicLiveMutationSeam(ItemModificationJS.class);
        assertNoPublicLiveMutationSeam(BlockModificationJS.class);
    }

    private static void assertNoPublicLiveMutationSeam(Class<?> viewType) {
        for (Method method : viewType.getMethods()) {
            for (Class<?> parameter : method.getParameterTypes()) {
                assertFalse(LIVE_PLATFORM_TYPES.contains(parameter.getName()),
                        viewType.getSimpleName() + "." + method.getName() + "(" + parameter.getSimpleName()
                                + ") exposes a live-platform mutation seam to the script surface; writes must go "
                                + "through the normalized declaration plan (ticket 39 AC2)");
            }
        }
    }

    /// Checks declared field types and method signatures for network dependencies.
    /// This does not inspect method bodies or exercise client synchronization.
    @Test
    void modificationPathReferencesNoNetworkSymbols() {
        assertNoNetworkReference(ItemModificationEventJS.class);
        assertNoNetworkReference(ItemModificationJS.class);
        assertNoNetworkReference(ModificationDomainOwner.class);
        assertNoNetworkReference(ModificationCandidatePlan.class);
        assertNoNetworkReference(ModificationDeclaration.class);
        assertNoNetworkReference(BlockModificationEventJS.class);
        assertNoNetworkReference(BlockModificationJS.class);
    }

    private static void assertNoNetworkReference(Class<?> type) {
        for (Method method : type.getDeclaredMethods()) {
            assertNotNetwork(type, method.getReturnType().getName());
            for (Class<?> parameter : method.getParameterTypes()) {
                assertNotNetwork(type, parameter.getName());
            }
            for (Class<?> exception : method.getExceptionTypes()) {
                assertNotNetwork(type, exception.getName());
            }
        }
        for (Field field : type.getDeclaredFields()) {
            assertNotNetwork(type, field.getType().getName());
        }
    }

    private static void assertNotNetwork(Class<?> type, String referencedTypeName) {
        assertFalse(referencedTypeName.startsWith("net.minecraft.network")
                        || referencedTypeName.contains(".network."),
                type.getSimpleName() + " references " + referencedTypeName
                        + ": the modification path declares no automatic client-sync capability "
                        + "(ticket 39 AC10). Adding a sync path must update the capability record in the "
                        + "baseline REPORT first.");
    }
}
