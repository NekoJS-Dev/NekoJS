package com.tkisor.nekojs.core.villager;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VillagerTradeDomainStateTest {
    private final RecordingApplier applier = new RecordingApplier();
    private final VillagerTradeDomainState state = new VillagerTradeDomainState(applier.adapterId(), true);

    @Test
    void retirementAndRedeclarationKeepRegistryOrderSeparateFromDeclaredCounts() {
        var a1 = trade("test:a", 1);
        var b1 = trade("test:b", 1);
        var a2 = trade("test:a", 2);
        var c1 = trade("test:c", 1);
        var b2 = trade("test:b", 2);
        plan(a1, b1, a2, c1, b2).publish();
        plan().publish();
        assertEquals(List.of(a1, b1, a2, c1, b2), applier.applied);
        assertEquals(List.of(a1.key(), a2.key(), b1.key(), b2.key(), c1.key()),
                state.describeRecords().get("unrestored"));

        var replacement = trade("test:b", 1);
        var next = plan(a2, replacement, b1);
        next.markObsoleteTradeSet("test:a");
        next.preflight();
        assertEquals(List.of(b1, c1, b2, a2), applier.checked);
        next.markObsoleteTradeSet("test:c");
        next.publish();

        assertEquals(List.of(b1, b2, a2), applier.applied);
        assertSame(replacement, applier.applied.getFirst());
        assertEquals(Set.of("test:a", "test:c"), applier.obsolete);
        assertEquals(Map.of("test:a", 1, "test:b", 1), state.committedSnapshot().countsByTradeSet());
        assertEquals(List.of(b2.key()), state.describeRecords().get("unrestored"));
        assertEquals(List.of(a1.key(), c1.key()), state.describeRecords().get("retired"));

        plan(a1).publish();
        assertEquals(List.of(c1.key()), state.describeRecords().get("retired"));
        assertEquals(List.of(b1, b2, a2, a1), applier.applied);
    }

    @Test
    void failedApplyDoesNotPublishThePreparedBatch() {
        var accepted = trade("test:a", 1);
        plan(accepted).publish();
        var records = state.describeRecords();
        var snapshot = state.committedSnapshot();
        var next = plan(trade("test:b", 1));
        next.markObsoleteTradeSet("test:a");
        applier.fail = true;

        assertThrows(IllegalStateException.class, next::publish);
        assertFalse(next.isPublished());
        assertSame(snapshot, state.committedSnapshot());
        assertEquals(records, state.describeRecords());
        assertEquals(List.of(accepted), state.effectiveDeclarations(plan()));
    }

    private VillagerTradeCandidatePlan plan(VillagerTradeDeclaration... declarations) {
        var plan = new VillagerTradeCandidatePlan(applier, state);
        for (var declaration : declarations) {
            plan.add(declaration);
        }
        return plan;
    }

    private static VillagerTradeDeclaration trade(String set, int count) {
        return new VillagerTradeDeclaration(set, "minecraft:emerald", count, null, 0,
                "minecraft:apple", 1, 1, 0, 0.05, null);
    }

    private static final class RecordingApplier implements VillagerTradeApplier {
        List<VillagerTradeDeclaration> checked;
        List<VillagerTradeDeclaration> applied;
        Set<String> obsolete;
        boolean fail;

        @Override public String adapterId() { return "test"; }
        @Override public boolean available() { return true; }
        @Override public VillagerTradeSetSnapshot committedSnapshot() { return VillagerTradeSetSnapshot.EMPTY; }

        @Override
        public void preflight(List<VillagerTradeDeclaration> declarations) {
            checked = declarations;
        }

        @Override
        public void apply(List<VillagerTradeDeclaration> declarations, Set<String> obsoleteTradeSets) {
            if (fail) {
                throw new IllegalStateException("Injected apply failure");
            }
            applied = declarations;
            obsolete = obsoleteTradeSets;
        }
    }
}
