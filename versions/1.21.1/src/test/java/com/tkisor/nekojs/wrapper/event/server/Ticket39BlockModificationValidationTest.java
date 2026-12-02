package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.core.modification.ModificationCandidatePlan;
import com.tkisor.nekojs.core.modification.ModificationDeclaration;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Verifies 1.21.1 block modification reflective field resolution, range validation, and
/// [ModificationDomainOwner] kind dispatch without requiring vanilla registry bootstrap.
class Ticket39BlockModificationValidationTest {

    @Test
    void blockModificationReflectiveFieldsAndRangesWorkOn1211() {
        BlockModificationJS.validateRanges(2.0f, 6.0f, 15, 0.8f);
        assertThrows(IllegalArgumentException.class, () -> BlockModificationJS.validateRanges(-1.0f, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> BlockModificationJS.validateRanges(null, -0.5f, null, null));
        assertThrows(IllegalArgumentException.class, () -> BlockModificationJS.validateRanges(null, null, 16, null));
        assertThrows(IllegalArgumentException.class, () -> BlockModificationJS.validateRanges(null, null, null, 1.5f));
    }

    @Test
    void unknownModificationKindNamesBothItemAndBlockOn1211() {
        try (ModificationDomainOwner owner = new ModificationDomainOwner()) {
            ModificationCandidatePlan plan = new ModificationCandidatePlan(owner);
            plan.add(new ModificationDeclaration("fluid", "minecraft:water", Map.of(), null));
            IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, plan::preflight);
            assertTrue(failure.getMessage().contains("expected item or block"), failure.getMessage());
            assertEquals(ModificationDomainOwner.Outcome.INITIAL, owner.lastDiagnostics().outcome());
        }
    }
}
