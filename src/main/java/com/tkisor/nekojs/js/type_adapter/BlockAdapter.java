// 26.x implementation; this file must not contain version guards again. The 1.21.1
// implementation is the same-named file under versions/1.21.1/src, so keep it in sync when
// this file's behavior changes.
package com.tkisor.nekojs.js.type_adapter;

import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.api.data.AbstractJSTypeAdapter;
import com.tkisor.nekojs.api.data.NekoId;
import java.util.List;
import static com.tkisor.nekojs.api.AdapterInputShape.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import com.tkisor.nekojs.api.data.ValueConversionException;

public class BlockAdapter extends AbstractJSTypeAdapter<Block> {

    @Override
    public Class<Block> getTargetClass() {
        return Block.class;
    }

    @Override
    public List<AdapterInputShape> inputShapes() {
        return List.of(
                self(),
                registry("Block"),
                host(Item.class),
                host(ItemStack.class),
                host(NekoId.class));
    }

    @Override
    protected Block defaultValue() {
        return Blocks.AIR;
    }

    @Override
    protected Block fromString(String s) {
        return blockFromId(ParseIds.parseItemOrBlockId(s));
    }

    @Override
    protected Block fromHostObject(Object host) {
        if (host instanceof Block block) return block;
        if (host instanceof Item item) return Block.byItem(item);
        if (host instanceof ItemStack stack) return Block.byItem(stack.getItem());
        if (host instanceof NekoId id) {
            return blockFromId(Identifier.fromNamespaceAndPath(id.namespace(), id.path()));
        }
        return null; // Not recognized
    }

    private Block blockFromId(Identifier id) {
        return BuiltInRegistries.BLOCK.getOptional(id)
            .orElseThrow(() -> new ValueConversionException(
                Block.class, "registered block id", id, "block not found: " + id));
    }
}
