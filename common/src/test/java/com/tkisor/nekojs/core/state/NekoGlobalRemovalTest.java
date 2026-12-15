package com.tkisor.nekojs.core.state;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

/// Guards against reintroducing the process-wide `NekoGlobal` class.
/// [Ticket10GlobalStateTest#sameTypeUsageUnchangedAndLegacyCrossTypeFallbackIsGone()]
/// covers isolation between script types.
class NekoGlobalRemovalTest {

    @Test
    void processWideNekoGlobalClassIsRemoved() {
        assertThrows(ClassNotFoundException.class,
                () -> Class.forName("com.tkisor.nekojs.bindings.static_access.NekoGlobal"),
                "the process-wide NekoGlobal static Map must stay deleted (ticket 10 deletion gate;"
                        + " single standard implementation lives in core.state)");
    }
}
