//? if fabric {
/*package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/// Verifies `FabricCorePlugin` declares `CORE_PRIORITY` matching `NekoJSCorePlugin`.
class FabricCorePluginPriorityTest {

    @Test
    void fabricCorePluginDeclaresCorePriority() {
        RegisterNekoJSPlugin annotation = FabricCorePlugin.class.getAnnotation(RegisterNekoJSPlugin.class);
        assertNotNull(annotation, "FabricCorePlugin must be annotated with @RegisterNekoJSPlugin");
        assertEquals(NekoJSPlugin.CORE_PRIORITY, annotation.priority(),
                "FabricCorePlugin priority must match NekoJSPlugin.CORE_PRIORITY");
    }
}
*///?}
