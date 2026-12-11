package com.tkisor.nekojs.fabric.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.brigadier.CommandDispatcher;
import com.tkisor.nekojs.fabric.event.FabricCommandEventBindings;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.ParseBox;
import net.minecraft.commands.SuggestionBox;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/// Fabric 26.4 hook for `CommandEvents.command` on static `Commands.performCommand` and per-instance
/// command box refresh so script commands registered after `Commands` construction enter both
/// `parseBox` and `suggestionBox`.
@Mixin(Commands.class)
public abstract class MixinCommandsPerform implements FabricCommandEventBindings.CommandBoxHandle {

    @Shadow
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

    @Inject(method = "performCommand(Lnet/minecraft/commands/CommandSourceStack;Lnet/minecraft/commands/ParseBox$Result;Ljava/lang/String;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/profiling/Profiler;get()Lnet/minecraft/util/profiling/ProfilerFiller;", ordinal = 0),
            cancellable = true, require = 1, allow = 1)
    private static void nekojs$onPerformCommand(
            CommandSourceStack source, ParseBox.Result parseResults, String command, CallbackInfo ci) {
        if (FabricCommandEventBindings.postCommand(source, parseResults, command)) {
            ci.cancel();
        }
    }
}
