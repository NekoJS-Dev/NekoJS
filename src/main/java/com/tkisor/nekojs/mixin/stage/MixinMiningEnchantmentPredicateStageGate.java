package com.tkisor.nekojs.mixin.stage;

import com.tkisor.nekojs.stage.StageEnchantmentUse;
//? if >=26 {
import net.minecraft.core.component.predicates.EnchantmentsPredicate;
//?} else {
/*import net.minecraft.advancements.critereon.ItemEnchantmentsPredicate;
*///?}
import net.minecraft.world.item.enchantment.ItemEnchantments;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

//? if >=26 {
@Mixin(EnchantmentsPredicate.class)
//?} else {
/*@Mixin(ItemEnchantmentsPredicate.class)
*///?}
public abstract class MixinMiningEnchantmentPredicateStageGate {
    @ModifyVariable(
//? if >=26 {
            method = "matches(Lnet/minecraft/world/item/enchantment/ItemEnchantments;)Z",
//?} else {
            /*method = "matches(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/enchantment/ItemEnchantments;)Z",
*///?}
            at = @At("HEAD"), argsOnly = true
    )
    private ItemEnchantments nekojs$filterMiningEnchantments(ItemEnchantments enchantments) {
        return StageEnchantmentUse.miningEnchantments(enchantments);
    }
}
