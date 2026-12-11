package com.tkisor.nekojs.wrapper.registry.gen;

import com.tkisor.nekojs.api.annotation.ScriptNullable;
import com.tkisor.nekojs.wrapper.registry.TaggableBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.fluids.BaseFlowingFluid;

import java.util.List;

/// Fluid builder for NeoForge 26.4: registers a unified [BaseFlowingFluid] along with optional
/// [LiquidBlock] and [BucketItem] side objects.
public class FluidBuilder extends RegistryObjectBuilder<Fluid> implements TaggableBuilder<FluidBuilder> {

    private String displayName = null;
    private int density = 1000;
    private int temperature = 300;
    private int viscosity = 1000;
    private int lightLevel = 0;
    private boolean canConvertToSource = false;

    private int slopeFindDistance = BaseFlowingFluid.DEFAULT_SLOPE_FIND_DISTANCE;
    private int levelDecreasePerBlock = BaseFlowingFluid.DEFAULT_DROP_OFF;
    private float explosionResistance = 100.0F;
    private int tickRate = BaseFlowingFluid.DEFAULT_TICK_DELAY;

    private boolean bucket = true;
    private boolean block = true;

    private record AdditionalBuilders(RegistryObjectBuilder<LiquidBlock> liquidBlock,
                                      RegistryObjectBuilder<BucketItem> bucketItem) {}

    private AdditionalBuilders additionalBuilders;

    public FluidBuilder(Identifier id) {
        super(id);
    }

    private AdditionalBuilders additionalBuilders() {
        if (additionalBuilders != null) return additionalBuilders;
        RegistryObjectBuilder<LiquidBlock> liquidBlock = new RegistryObjectBuilder<>(id) {
            @Override
            public LiquidBlock build() {
                return FluidBuilder.this.createLiquidBlock();
            }
        };
        RegistryObjectBuilder<BucketItem> bucketItem = new RegistryObjectBuilder<>(getBucketId()) {
            @Override
            public BucketItem build() {
                return FluidBuilder.this.createBucketItem();
            }
        };
        additionalBuilders = new AdditionalBuilders(liquidBlock, bucketItem);
        return additionalBuilders;
    }

    @Override
    public ResourceKey<? extends Registry<?>> getTagRegistry() {
        return Registries.FLUID;
    }

    @Override
    public Identifier getLocation() {
        return id;
    }

    @Override
    public List<Identifier> getTagTargets() {
        return List.of(id);
    }

    @ScriptNullable
    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(@ScriptNullable String displayName) {
        this.displayName = displayName == null || displayName.isBlank() ? null : displayName;
    }

    public int getDensity() {
        return density;
    }

    public void setDensity(int density) {
        this.density = density;
    }

    public int getTemperature() {
        return temperature;
    }

    public void setTemperature(int temperature) {
        this.temperature = temperature;
    }

    public int getViscosity() {
        return viscosity;
    }

    public void setViscosity(int viscosity) {
        this.viscosity = viscosity;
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

    public boolean isCanConvertToSource() {
        return canConvertToSource;
    }

    public void setCanConvertToSource(boolean canConvertToSource) {
        this.canConvertToSource = canConvertToSource;
    }

    public int getSlopeFindDistance() {
        return slopeFindDistance;
    }

    public void setSlopeFindDistance(int slopeFindDistance) {
        if (slopeFindDistance < 0) {
            throw new IllegalArgumentException("slopeFindDistance must be >= 0 but got " + slopeFindDistance);
        }
        this.slopeFindDistance = slopeFindDistance;
    }

    public int getLevelDecreasePerBlock() {
        return levelDecreasePerBlock;
    }

    public void setLevelDecreasePerBlock(int levelDecreasePerBlock) {
        if (levelDecreasePerBlock < 0) {
            throw new IllegalArgumentException("levelDecreasePerBlock must be >= 0 but got " + levelDecreasePerBlock);
        }
        this.levelDecreasePerBlock = levelDecreasePerBlock;
    }

    public float getExplosionResistance() {
        return explosionResistance;
    }

    public void setExplosionResistance(float explosionResistance) {
        this.explosionResistance = explosionResistance;
    }

    public int getTickRate() {
        return tickRate;
    }

    public void setTickRate(int tickRate) {
        if (tickRate < 1) {
            throw new IllegalArgumentException("tickRate must be >= 1 but got " + tickRate);
        }
        this.tickRate = tickRate;
    }

    public boolean isBucket() {
        return bucket;
    }

    public void setBucket(boolean bucket) {
        this.bucket = bucket;
    }

    public boolean isBlock() {
        return block;
    }

    public void setBlock(boolean block) {
        this.block = block;
    }

    /// Suppresses automatic registration of the bucket item (`<id>_bucket`).
    public void noBucket() {
        setBucket(false);
    }

    /// Suppresses automatic registration of the liquid block.
    public void noBlock() {
        setBlock(false);
    }

    /// Returns the unified fluid id registered in 26.4 (no separate `flowing_<id>` entry exists).
    public Identifier getFlowingId() {
        return id;
    }

    /// Bucket item id: `<path>_bucket`.
    public Identifier getBucketId() {
        return Identifier.fromNamespaceAndPath(id.getNamespace(), id.getPath() + "_bucket");
    }

    @Override
    public Fluid build() {
        AdditionalBuilders builders = additionalBuilders();
        Fluid.Properties props = Fluid.Properties.of()
                .explosionResistance(explosionResistance)
                .lightEmission(lightLevel);
        if (displayName != null && !displayName.isBlank()) {
            props.descriptionId(displayName);
        }
        if (bucket) {
            props.bucketItem(ResourceKey.create(Registries.ITEM, getBucketId()));
        }
        boolean convertToSource = this.canConvertToSource;
        int slope = this.slopeFindDistance;
        int dropOff = this.levelDecreasePerBlock;
        int delay = this.tickRate;
        return new BaseFlowingFluid(props, block ? builders.liquidBlock::get : null) {
            @Override
            protected boolean canConvertToSource(ServerLevel level) {
                return convertToSource;
            }

            @Override
            protected int getSlopeFindDistance(LevelReader worldIn) {
                return slope;
            }

            @Override
            protected int getDropOff(LevelReader worldIn) {
                return dropOff;
            }

            @Override
            public int getTickDelay(LevelReader level) {
                return delay;
            }
        };
    }

    @Override
    public void handleAdditionalObjects(RegistryObjectBuilder.AdditionalObjectRegistry registry) {
        AdditionalBuilders builders = additionalBuilders();
        if (block) {
            registry.additional(Registries.BLOCK, builders.liquidBlock.id, builders.liquidBlock);
        }
        if (bucket) {
            registry.additional(Registries.ITEM, builders.bucketItem.id, builders.bucketItem);
        }
    }

    private LiquidBlock createLiquidBlock() {
        BlockBehaviour.Properties props = BlockBehaviour.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id))
                .noCollision()
                .strength(100.0F)
                .noLootTable();
        return new LiquidBlock((FlowingFluid) get(), props);
    }

    private BucketItem createBucketItem() {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, getBucketId());
        Item.Properties props = new Item.Properties().setId(key).stacksTo(1);
        return new BucketItem(get(), props);
    }
}
