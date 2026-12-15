package com.tkisor.nekojs.probe.events;

import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroup;

/// Register listeners for `/nekojs probe` in `server_scripts` only.
public interface ProbeEvents {
    EventGroup GROUP = EventGroup.of("ProbeEvents");

    /// Edits type declarations before rendering. [ProbeModifyTypeEventJS#forClass(String)]
    /// returns a [ClassEditor] or `null` if the probe did not collect that class.
    ///
    /// ```js
    /// import { ProbeEvents } from "nekojs:event/versioned";
    /// ProbeEvents.modifyType(event => {
    ///     event.forClass("net.minecraft.world.entity.player.Player")
    ///          ?.changeParamType("addItem", 0, "net.minecraft.world.item.ItemStack");
    /// });
    /// ```
    EventBusJS<ProbeModifyTypeEventJS, Void> MODIFY_TYPE =
            GROUP.server("modifyType", ProbeModifyTypeEventJS.class);

    /// Replaces references to a fully qualified Java class name with a custom type
    /// throughout the generated TypeScript and Python declarations.
    EventBusJS<ProbeAssignTypeEventJS, Void> ASSIGN_TYPE =
            GROUP.server("assignType", ProbeAssignTypeEventJS.class);

    /**
     * Registers extra global declarations (name plus type). Each backend renders them in its own language
     * (TS -> {@code @manual/globals.d.ts}, Python -> {@code nekojs/__init__.pyi}).
     */
    EventBusJS<ProbeAddGlobalEventJS, Void> ADD_GLOBAL =
            GROUP.server("addGlobal", ProbeAddGlobalEventJS.class);

    /**
     * Registers editor snippets (VSCode {@code .code-snippets}). Only the TS backend consumes them today; they are
     * merged into {@code nekojs/.vscode/nekojs.code-snippets}.
     */
    EventBusJS<ProbeSnippetEventJS, Void> SNIPPETS =
            GROUP.server("snippets", ProbeSnippetEventJS.class);
}
