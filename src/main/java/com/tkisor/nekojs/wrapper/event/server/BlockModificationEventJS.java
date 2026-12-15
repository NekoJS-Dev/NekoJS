package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.api.annotation.ScriptInternalConstructor;
import com.tkisor.nekojs.api.data.ValueConversionException;
import com.tkisor.nekojs.core.modification.ModificationCandidatePlan;
import com.tkisor.nekojs.core.modification.ModificationDeclaration;
import com.tkisor.nekojs.js.type_adapter.ParseIds;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;

import java.util.function.Consumer;

/// Collects block property overrides on the server for application at commit.
/// This event does not synchronize properties to clients.
///
/// ```js
/// import { BlockEvents } from 'nekojs:event/versioned';
/// BlockEvents.modification(event => {
///   event.modify('minecraft:stone', block => { block.hardness = 2; });
/// });
/// ```
public class BlockModificationEventJS {

    private final ModificationCandidatePlan plan;
    private int declaredCount;

    /** @param plan target candidate plan created by {@code ModificationDomainOwner} */
    @ScriptInternalConstructor
    public BlockModificationEventJS(ModificationCandidatePlan plan) {
        this.plan = plan;
    }

    /// Records overrides from a [BlockModificationJS] view. Assigning `block.hardness = 2`
    /// and calling `block.setHardness(2)` are equivalent. An exception from the callback
    /// aborts the batch.
    ///
    /// @param blockId block ID, e.g. `'minecraft:stone'`; the namespace is optional
    /// @param modifier script function or Java [Consumer] that edits the property view
    @Doc("Records a runtime property modification declaration for one block.")
    @Param(name = "blockId", value = "block id like 'minecraft:stone' (the 'minecraft:' prefix is optional)")
    @Param(name = "modifier", value = "callback receiving a block property view; assign block.hardness / block.resistance / block.lightLevel / block.requiresTool / block.friction / block.jumpFactor")
    public void modify(String blockId, Consumer<BlockModificationJS> modifier) {
        Identifier id = parseBlockId(blockId);
        Block block = BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
        if (block == null) {
            throw new IllegalArgumentException("Unknown block: " + blockId);
        }
        if (modifier == null) {
            throw new IllegalArgumentException("Modifier must not be null");
        }
        BlockModificationJS view = new BlockModificationJS(block);
        modifier.accept(view);
        plan.add(new ModificationDeclaration("block", id.toString(), view.normalizedProperties(), null));
        declaredCount++;
    }

    /** Number of declarations recorded so far during this event. */
    @Doc("Number of declarations recorded so far during this event.")
    @Return("how many declarations this event has collected")
    public int getModifiedCount() {
        return declaredCount;
    }

    static Identifier parseBlockId(String blockId) {
        if (blockId == null || blockId.isBlank()) {
            throw new IllegalArgumentException("Block id must not be empty");
        }
        try {
            return ParseIds.parseItemOrBlockId(blockId);
        } catch (ValueConversionException e) {
            throw new IllegalArgumentException("Invalid block id: " + blockId, e);
        }
    }
}
