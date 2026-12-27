//? if >=26 {
package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.testfixture.IsolatedNativeLoaderMetadata;
import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.component.Consumable;
import net.minecraft.world.item.component.Consumables;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Tag("platform-gate")
class ItemComponentPreservationTest {
    @BeforeAll
    static void bootstrap() throws Exception {
        try (var metadata = IsolatedNativeLoaderMetadata.open()) {
            if (!VanillaRegistryProbe.registryMetadataAvailable()) {
                fail("Item components require initialized registries", VanillaRegistryProbe.metadataFailure());
            }
        }
    }

    @Test
    void replacingBaseAttackValuesPreservesBonusesWithOtherSlotsOrIds() {
        var baseDamage = new AttributeModifier(Item.BASE_ATTACK_DAMAGE_ID, 3, AttributeModifier.Operation.ADD_VALUE);
        var baseSpeed = new AttributeModifier(Item.BASE_ATTACK_SPEED_ID, -2, AttributeModifier.Operation.ADD_VALUE);
        var offDamage = new AttributeModifier(Identifier.parse("test:off_damage"), 0.3, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        var offSpeed = new AttributeModifier(Identifier.parse("test:off_speed"), 0.5, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        var bonus = new AttributeModifier(Identifier.parse("test:bonus"), 1, AttributeModifier.Operation.ADD_VALUE);
        var initial = ItemAttributeModifiers.builder()
                .add(Attributes.ATTACK_DAMAGE, baseDamage, EquipmentSlotGroup.MAINHAND, ItemAttributeModifiers.Display.hidden())
                .add(Attributes.ATTACK_SPEED, baseSpeed, EquipmentSlotGroup.MAINHAND)
                .add(Attributes.ATTACK_DAMAGE, offDamage, EquipmentSlotGroup.OFFHAND)
                .add(Attributes.ATTACK_SPEED, offSpeed, EquipmentSlotGroup.OFFHAND)
                .add(Attributes.ATTACK_DAMAGE, bonus, EquipmentSlotGroup.MAINHAND)
                .add(Attributes.ATTACK_SPEED, baseSpeed, EquipmentSlotGroup.OFFHAND)
                .build();
        var base = DataComponentMap.builder().set(DataComponents.ATTRIBUTE_MODIFIERS, initial).build();

        for (boolean damage : List.of(true, false)) {
            var mod = new ItemModificationJS();
            if (damage) mod.setAttackDamage(7);
            else mod.setAttackSpeed(2);
            var edited = apply(mod, base).get(DataComponents.ATTRIBUTE_MODIFIERS).modifiers();
            var target = initial.modifiers().get(damage ? 0 : 1);
            assertEquals(initial.modifiers().size(), edited.size());
            for (var entry : initial.modifiers()) {
                if (!entry.equals(target)) assertTrue(edited.contains(entry), entry.toString());
            }
            var replacement = edited.stream()
                    .filter(e -> e.slot() == target.slot() && e.matches(target.attribute(), target.modifier().id()))
                    .findFirst().orElseThrow();
            assertEquals(damage ? 7.0 : 2.0, replacement.modifier().amount());
            assertEquals(target.display(), replacement.display());
        }
    }

    @Test
    void onlyAnExplicitDurationReplacesHoneyBottleConsumption() {
        var honey = Consumables.HONEY_BOTTLE;
        var base = DataComponentMap.builder().set(DataComponents.CONSUMABLE, honey).build();
        var mod = new ItemModificationJS();
        mod.setFood(Map.of("nutrition", 6));
        assertSame(honey, apply(mod, base).get(DataComponents.CONSUMABLE));
        assertFalse(honey.onConsumeEffects().isEmpty());

        mod.setFood(Map.of("nutrition", 6, "eatSeconds", 3));
        var result = apply(mod, base).get(DataComponents.CONSUMABLE);
        assertEquals(Consumable.builder().consumeSeconds(3).build(), result);
        assertNotEquals(honey.animation(), result.animation());
        assertNotEquals(honey.sound(), result.sound());
        assertTrue(result.onConsumeEffects().isEmpty());
    }

    @Test
    void invalidOptionsListTheAcceptedKeysInDeclarationOrder() {
        var mod = new ItemModificationJS();
        var food = assertThrows(IllegalArgumentException.class,
                () -> mod.setFood(Map.of("flavor", "apple")));
        assertEquals("Unknown food option 'flavor': expected one of nutrition, saturation, canAlwaysEat, eatSeconds",
                food.getMessage());

        var tool = assertThrows(IllegalArgumentException.class,
                () -> mod.setTool(Map.of("tier", "iron", "miningSpeed", 6)));
        assertEquals("Unknown tool option 'tier': expected one of miningSpeed, damagePerBlock, canDestroyBlocksInCreative",
                tool.getMessage());
    }

    private static DataComponentMap apply(ItemModificationJS mod, DataComponentMap base) {
        var builder = DataComponentMap.builder().addAll(base);
        new ModificationDomainOwner().applyItemProperties(builder, base, mod.normalizedProperties());
        return builder.build();
    }
}
//?}
