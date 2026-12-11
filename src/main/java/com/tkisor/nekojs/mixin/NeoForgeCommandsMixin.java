package com.tkisor.nekojs.mixin;

import net.minecraft.commands.Commands;
import org.spongepowered.asm.mixin.Mixin;
//? if >=26.4 {
/*import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.brigadier.CommandDispatcher;
import com.tkisor.nekojs.bindings.event.CommandEventThread;
import com.tkisor.nekojs.bindings.event.NeoForgeCommandRegistration;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.ParseBox;
import net.minecraft.commands.SuggestionBox;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;
*///?}

/// NeoForge 26.4 hooks on `Commands`:
/// 1. Captures each `Commands` instance's own dispatcher and allows rebuilding `suggestionBox` /
///    `parseBox` after installed script commands are registered.
/// 2. Tracks the active `CommandSourceStack` during `Commands.performCommand` because NeoForge 26.4
///    `CommandEvent` no longer carries the command source.
@Mixin(Commands.class)
public abstract class NeoForgeCommandsMixin
//? if >=26.4 {
/*        implements NeoForgeCommandRegistration.CommandBoxHandle
*///?}
{
//? if >=26.4 {
/*    @Shadow
    @Final
    @Mutable
    private SuggestionBox suggestionBox;

    @Shadow
    @Final
    @Mutable
    private ParseBox parseBox;

    @Unique
    private CommandDispatcher<CommandSourceStack> nekojs$dispatcher;

    @Inject(method = "<init>(Ljava/util/function/Consumer;)V", at = @At("TAIL"))
    private void nekojs$captureDispatcher(
            Consumer<CommandDispatcher<CommandSourceStack>> commandRegistration,
            CallbackInfo ci,
            @Local CommandDispatcher<CommandSourceStack> dispatcher) {
        this.nekojs$dispatcher = dispatcher;
    }

    @Override
    public CommandDispatcher<CommandSourceStack> nekojs$dispatcher() {
        return this.nekojs$dispatcher;
    }

    @Override
    public void nekojs$rebuildCommandBoxes() {
        if (this.nekojs$dispatcher == null) {
            return;
        }
        this.suggestionBox = SuggestionBox.fromFullTree(this.nekojs$dispatcher);
        this.parseBox = ParseBox.fromFullTree(this.nekojs$dispatcher);
    }

    @WrapMethod(method = "performCommand(Lnet/minecraft/commands/CommandSourceStack;Lnet/minecraft/commands/ParseBox$Result;Ljava/lang/String;)V")
    private static void nekojs$trackCommandSource(
            CommandSourceStack executionContext,
            ParseBox.Result command,
            String commandString,
            Operation<Void> original) {
        CommandEventThread.runWithSource(executionContext, () -> original.call(executionContext, command, commandString));
    }
*///?}
}
