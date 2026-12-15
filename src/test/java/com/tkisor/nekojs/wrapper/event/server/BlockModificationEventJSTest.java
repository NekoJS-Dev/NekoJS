//? if neoforge {
package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.core.lifecycle.CandidateDomainCollector;
import com.tkisor.nekojs.core.modification.ModificationCandidatePlan;
import com.tkisor.nekojs.core.state.CandidateStatePlan;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;

import static org.junit.jupiter.api.Assertions.assertTrue;

/// Exercises `BlockEvents.modification` through its Java entry point when vanilla registries
/// are available. Each test owns a separate [ModificationDomainOwner] and closes it to
/// restore the captured block baselines.
class BlockModificationEventJSTest {

    private ModificationDomainOwner owner;

    @BeforeEach
    void requireVanillaRegistriesAndOwner() {
        Assumptions.assumeTrue(VanillaRegistryProbe.available(),
                "vanilla registries unavailable in this JVM (no FML loader?)");
        owner = new ModificationDomainOwner();
    }

    @AfterEach
    void restoreAllBlocks() {
        if (owner != null) {
            owner.close();
        }
    }

//? if >=26 {
    @Test
    void candidateCollectionBeforeServerBindingStaysInert() {
        CandidateStatePlan[] captured = new CandidateStatePlan[1];

        owner.collect(new CandidateDomainCollector.Handle() {
            @Override
            public graal.graalvm.polyglot.Context candidateContext() {
                return null;
            }

            @Override
            public com.tkisor.nekojs.api.ScriptType scriptType() {
                return ScriptType.SERVER;
            }

            @Override
            public java.util.List<EventBusJS.PendingListener> listenersOf(EventBusJS<?, ?> bus) {
                return java.util.List.of();
            }

            @Override
            public void execute(EventBusJS.PendingListener listener, Object event) {
                throw new AssertionError("unbound server collection must not dispatch modification listeners");
            }

            @Override
            public void registerPlan(CandidateStatePlan plan) {
                captured[0] = plan;
            }
        });

        assertTrue(captured[0] instanceof ModificationCandidatePlan);
        assertTrue(((ModificationCandidatePlan) captured[0]).isEmpty());
    }
//?}
}
//?}
