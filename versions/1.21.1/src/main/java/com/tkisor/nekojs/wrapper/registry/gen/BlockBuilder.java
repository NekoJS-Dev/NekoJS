// 1.21.1 counterpart of the shared 26.x BlockBuilder.
package com.tkisor.nekojs.wrapper.registry.gen;

import com.tkisor.nekojs.platform.compat.McPlatformCompat;
import com.tkisor.nekojs.wrapper.registry.TaggableBuilder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import com.tkisor.nekojs.api.annotation.ScriptNullable;
import com.tkisor.nekojs.client.ClientBlockRenderTypes;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.material.MapColor;

/// Builds a block and, by default, a linked `BlockItem`. The item resolves
/// the block lazily during registration. See [#setItem(ItemBuilder)].
public class BlockBuilder extends RegistryObjectBuilder<Block> implements TaggableBuilder<BlockBuilder> {

    private float hardness = 1.5f;
    private float resistance = 1.5f;
    private int lightLevel = 0;
    private boolean requiresTool = false;
    /** Sound type name: wood/gravel/grass/metal/glass/wool/sand/snow/amethyst (default stone). */
    private String sound = "stone";
    /** Map color name (such as 'dirt'/'water'/'gold'/'color_red'). Default stone. */
    private String mapColor = "stone";
    /// Nonblank layers apply on the client during block construction: `cutout`,
    /// `cutout_mipped` (or `cutoutmipped`), `translucent`, or `solid` for any other name.
    private String renderType = null;

    private ItemBuilder item;
    private boolean itemDefinitionFrozen;

    public BlockBuilder(ResourceLocation id) {
        super(id);
        this.item = new ItemBuilder(id);
    }

    /// [TaggableBuilder]: block tags belong to the BLOCK registry.
    @Override
    public ResourceKey<? extends Registry<?>> getTagRegistry() {
        return Registries.BLOCK;
    }

    @Override
    public ResourceLocation getLocation() {
        return id;
    }

    // ---- Data properties: the explicit setter and the JavaBean property share one write point ----

    public float getHardness() {
        return hardness;
    }

    public void setHardness(float hardness) {
        this.hardness = hardness;
    }

    public float getResistance() {
        return resistance;
    }

    public void setResistance(float resistance) {
        this.resistance = resistance;
    }

    public int getLightLevel() {
        return lightLevel;
    }

    public void setLightLevel(int lightLevel) {
        if (lightLevel < 0 || lightLevel > 15) {
            throw new IllegalArgumentException("lightLevel must be in [0, 15] but got " + lightLevel);
        }
        this.lightLevel = lightLevel;
    }

    public boolean isRequiresTool() {
        return requiresTool;
    }

    public void setRequiresTool(boolean requiresTool) {
        this.requiresTool = requiresTool;
    }

    /** Sound type name, normalized to lower case. */
    public String getSound() {
        return sound;
    }

    public void setSound(String sound) {
        this.sound = sound == null ? "stone" : sound.toLowerCase();
    }

    /** Map color name, normalized to lower case. */
    public String getMapColor() {
        return mapColor;
    }

    public void setMapColor(String mapColor) {
        this.mapColor = mapColor == null ? "stone" : mapColor.toLowerCase();
    }

    /// Returns the requested client render layer. Blank or omitted names become `null`.
    @ScriptNullable
    public String getRenderType() {
        return renderType;
    }

    public void setRenderType(@ScriptNullable String renderType) {
        this.renderType = renderType == null || renderType.isBlank() ? null : renderType;
    }

    /// Returns the child builder, or `null` after [#noItem()].
    @ScriptNullable
    public ItemBuilder getItem() {
        return item;
    }

    /// Before collection freezes the item definition, scripts can assign `null`
    /// to suppress the linked item. Customize the existing builder through
    /// `b.item` or [#item(Consumer)] rather than replacing it.
    public void setItem(@ScriptNullable ItemBuilder item) {
        if (itemDefinitionFrozen) throw new IllegalStateException("[NEKO-4035] Block item definition is frozen after collection");
        if (item == this.item) {
            return;
        }
        if (item == null) {
            this.item = null;
            return;
        }
        throw new IllegalArgumentException(
                "item only accepts null on the script surface (suppress the BlockItem); configure it via "
                        + "b.item.xxx = ... or b.item(cb) instead");
    }

    /** Unbreakable (hardness -1, blast resistance 3600000). */
    public void unbreakable() {
        setHardness(-1.0f);
        setResistance(3600000.0f);
    }

    /// Suppresses item registration via [#setItem(ItemBuilder)].
    public void noItem() {
        setItem(null);
    }

    /// Configures the builder from [#getItem()].
    ///
    /// @throws IllegalStateException if item registration was suppressed
    public void item(Consumer<ItemBuilder> consumer) {
        if (this.item == null) {
            throw new IllegalStateException("noItem() 已抑制 BlockItem 生成，不能再配置 item(cb)");
        }
        consumer.accept(this.item);
    }

    @Override
    void freezeDefinition() {
        itemDefinitionFrozen = true;
        if (item != null) item.freezeDefinition();
    }

    @Override
    public Block build() {

        BlockBehaviour.Properties props = BlockBehaviour.Properties.of()
                .mapColor(resolveMapColor(mapColor))
                .destroyTime(hardness)
                .explosionResistance(resistance)
                .sound(resolveSound(sound))
                .lightLevel(state -> lightLevel);

        if (requiresTool) {
            props.requiresCorrectToolForDrops();
        }

        Block block = new Block(props);
        if (renderType != null && !renderType.isBlank() && McPlatformCompat.get().isClientDist()) {
            ClientBlockRenderTypes.apply(block, renderType);
        }
        return block;
    }

    /// Queues the linked item for the `ITEM` pass after the block is registered.
    @Override
    public void handleAdditionalObjects(RegistryObjectBuilder.AdditionalObjectRegistry registry) {
        ItemBuilder itemBuilder = this.item;
        if (itemBuilder == null) {
            return;
        }
        registry.additional(Registries.ITEM, id,
                itemBuilder.blockItemSupplier(() -> new BlockItem(BlockBuilder.this.get(), itemBuilder.buildProperties())));
    }

    private static SoundType resolveSound(String name) {
        return switch (name == null ? "stone" : name.toLowerCase()) {
            case "wood" -> SoundType.WOOD;
            case "gravel" -> SoundType.GRAVEL;
            case "grass" -> SoundType.GRASS;
            case "metal" -> SoundType.METAL;
            case "glass" -> SoundType.GLASS;
            case "wool" -> SoundType.WOOL;
            case "sand" -> SoundType.SAND;
            case "snow" -> SoundType.SNOW;
            case "amethyst" -> SoundType.AMETHYST;
            default -> SoundType.STONE;
        };
    }

    /** Maps a common MapColor name to its constant. Falls back to STONE when nothing matches, keeping the default. */
    private static MapColor resolveMapColor(String name) {
        if (name == null) return MapColor.STONE;
        return switch (name.toLowerCase()) {
            case "none" -> MapColor.NONE;
            case "grass" -> MapColor.GRASS;
            case "sand" -> MapColor.SAND;
            case "wool" -> MapColor.WOOL;
            case "fire" -> MapColor.FIRE;
            case "ice" -> MapColor.ICE;
            case "metal" -> MapColor.METAL;
            case "plant" -> MapColor.PLANT;
            case "snow" -> MapColor.SNOW;
            case "clay" -> MapColor.CLAY;
            case "dirt" -> MapColor.DIRT;
            case "water" -> MapColor.WATER;
            case "wood" -> MapColor.WOOD;
            case "quartz" -> MapColor.QUARTZ;
            case "gold" -> MapColor.GOLD;
            case "diamond" -> MapColor.DIAMOND;
            case "lapis" -> MapColor.LAPIS;
            case "emerald" -> MapColor.EMERALD;
            case "podzol" -> MapColor.PODZOL;
            case "nether" -> MapColor.NETHER;
            case "orange" -> MapColor.COLOR_ORANGE;
            case "magenta" -> MapColor.COLOR_MAGENTA;
            case "light_blue" -> MapColor.COLOR_LIGHT_BLUE;
            case "yellow" -> MapColor.COLOR_YELLOW;
            case "light_green", "lime" -> MapColor.COLOR_LIGHT_GREEN;
            case "pink" -> MapColor.COLOR_PINK;
            case "gray", "grey" -> MapColor.COLOR_GRAY;
            case "light_gray", "light_grey" -> MapColor.COLOR_LIGHT_GRAY;
            case "cyan" -> MapColor.COLOR_CYAN;
            case "purple" -> MapColor.COLOR_PURPLE;
            case "blue" -> MapColor.COLOR_BLUE;
            case "brown" -> MapColor.COLOR_BROWN;
            case "green" -> MapColor.COLOR_GREEN;
            case "red" -> MapColor.COLOR_RED;
            case "black" -> MapColor.COLOR_BLACK;
            default -> MapColor.STONE;
        };
    }
}
