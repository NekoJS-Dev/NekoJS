package com.tkisor.nekojs.wrapper.registry;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.ai.attributes.Attribute;

/**
 * Entity attribute supplier builder: sets the common attributes in a fluent style, then {@code build()}.
 */
@Doc("Builder for a mob's attribute supplier, covering the common vanilla attributes.")
@Doc("Every setter defaults to the vanilla mob baseline (health 20, speed 0.25, and so on).")
public class EntityAttributeBuilderJS {
    private final Map<Holder<Attribute>, Double>
            configured = new LinkedHashMap<>();

    /** Max health (default 20). */
    @Doc("Sets the max health.")
    @Param(name = "value", value = "max health in half-hearts; vanilla baseline is 20")
    @Return("this, for chaining")
    public EntityAttributeBuilderJS maxHealth(double value) {
        configured.put(Attributes.MAX_HEALTH, value);
        return this;
    }

    /** Movement speed (default 0.25). */
    @Doc("Sets the movement speed.")
    @Param(name = "value", value = "movement speed; vanilla mob baseline is 0.25")
    @Return("this, for chaining")
    public EntityAttributeBuilderJS movementSpeed(double value) {
        configured.put(Attributes.MOVEMENT_SPEED, value);
        return this;
    }

    /** Follow/perception range (default 16). */
    @Doc("Sets the follow range.")
    @Param(name = "value", value = "follow range in blocks; vanilla baseline is 16")
    @Return("this, for chaining")
    public EntityAttributeBuilderJS followRange(double value) {
        configured.put(Attributes.FOLLOW_RANGE, value);
        return this;
    }

    /** Melee attack damage (default 2). */
    @Doc("Sets the attack damage.")
    @Param(name = "value", value = "melee attack damage; vanilla baseline is 2")
    @Return("this, for chaining")
    public EntityAttributeBuilderJS attackDamage(double value) {
        configured.put(Attributes.ATTACK_DAMAGE, value);
        return this;
    }

    /** Armor value (default 0). */
    @Doc("Sets the armor value.")
    @Param(name = "value", value = "armor points; vanilla baseline is 0")
    @Return("this, for chaining")
    public EntityAttributeBuilderJS armor(double value) {
        configured.put(Attributes.ARMOR, value);
        return this;
    }

    /** Armor toughness (default 0). */
    @Doc("Sets the armor toughness.")
    @Param(name = "value", value = "armor toughness; vanilla baseline is 0")
    @Return("this, for chaining")
    public EntityAttributeBuilderJS armorToughness(double value) {
        configured.put(Attributes.ARMOR_TOUGHNESS, value);
        return this;
    }

    /** Knockback resistance (0-1, default 0). */
    @Doc("Sets the knockback resistance.")
    @Param(name = "value", value = "knockback resistance between 0 and 1; vanilla baseline is 0")
    @Return("this, for chaining")
    public EntityAttributeBuilderJS knockbackResistance(double value) {
        configured.put(Attributes.KNOCKBACK_RESISTANCE, value);
        return this;
    }

    /** Builds the attribute supplier ({@link Mob#createMobAttributes()} baseline plus every configured attribute). */
    @Doc("Builds the attribute supplier from all configured values.")
    @Return("an AttributeSupplier based on the vanilla mob baseline with this builder's values applied")
    public AttributeSupplier build() {
        return applyConfigured(Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0)
                .add(Attributes.MOVEMENT_SPEED, 0.25)
                .add(Attributes.FOLLOW_RANGE, 16.0)
                .add(Attributes.ATTACK_DAMAGE, 2.0)
                .add(Attributes.ARMOR, 0.0)
                .add(Attributes.ARMOR_TOUGHNESS, 0.0)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.0));
    }

    /** Builds only explicit overrides, without changing an existing entity's defaults. */
    public AttributeSupplier buildOverrides() {
        return applyConfigured(AttributeSupplier.builder());
    }

    private AttributeSupplier applyConfigured(AttributeSupplier.Builder builder) {
        configured.forEach(builder::add);
        return builder.build();
    }
}
