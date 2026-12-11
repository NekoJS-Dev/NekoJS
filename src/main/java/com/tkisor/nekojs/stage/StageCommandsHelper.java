package com.tkisor.nekojs.stage;

//? if >=26.4 {
/*import static net.minecraft.commands.arguments.BooleanArgument.bool;
import static net.minecraft.commands.arguments.BooleanArgument.getBool;
import static net.minecraft.commands.arguments.LongArgument.getLong;
import static net.minecraft.commands.arguments.LongArgument.longArg;
import static net.minecraft.commands.arguments.StringArgument.getString;
import static net.minecraft.commands.arguments.StringArgument.greedyString;
import static net.minecraft.commands.arguments.StringArgument.string;
*///?} else {
import static com.mojang.brigadier.arguments.BoolArgumentType.bool;
import static com.mojang.brigadier.arguments.BoolArgumentType.getBool;
import static com.mojang.brigadier.arguments.LongArgumentType.getLong;
import static com.mojang.brigadier.arguments.LongArgumentType.longArg;
import static com.mojang.brigadier.arguments.StringArgumentType.getString;
import static com.mojang.brigadier.arguments.StringArgumentType.greedyString;
import static com.mojang.brigadier.arguments.StringArgumentType.string;
//?}
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.inject.PlayerExtension;
import com.tkisor.nekojs.api.stage.StageHandle;
import com.tkisor.nekojs.api.stage.StageNotifyOptions;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.BlockGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.ContainerGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.DimensionGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.EffectGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.EnchantGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.EntityGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.ItemGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.LootGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.RecipeGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.RegionGate;
import com.tkisor.nekojs.api.stage.gate.StageGateKind;
import com.tkisor.nekojs.core.stage.StageStore;
import com.tkisor.nekojs.core.stage.gate.CompiledStageGateSnapshot;
import com.tkisor.nekojs.core.stage.gate.InlineRecipeStageRegistry;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
//? if >=26.4 {
/*import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
*///?} else {
import net.minecraft.commands.SharedSuggestionProvider;
//?}
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import com.tkisor.nekojs.api.stage.StageDefinition;
import org.jetbrains.annotations.Nullable;

/**
 * Shared Brigadier command builder for the {@code /nekojs stages} subcommand tree across
 * all supported versions and loaders.
 */
public final class StageCommandsHelper {

    private static final SuggestionProvider<CommandSourceStack> KNOWN_STAGES_SUGGESTIONS =
//? if >=26.4 {
/*            SuggestionProviders.serverOnly((server, context, builder) -> suggestKnownStages(builder));
*///?} else {
            (context, builder) -> suggestKnownStages(builder);
//?}

    private static final SuggestionProvider<CommandSourceStack> RULE_IDS_SUGGESTIONS =
//? if >=26.4 {
/*            SuggestionProviders.serverOnly((server, context, builder) -> suggestRuleIds(builder));
*///?} else {
            (context, builder) -> suggestRuleIds(builder);
//?}

    private StageCommandsHelper() {
    }

    /** Builds the {@code stages} Brigadier command subtree for attachment under {@code /nekojs}. */
    public static LiteralArgumentBuilder<CommandSourceStack> buildStagesLiteral() {
        return literal("stages")
                .then(buildAddNode())
                .then(buildRemoveNode())
                .then(buildClearNode())
                .then(buildListNode())
                .then(buildTimerNode())
                .then(buildServerNode())
                .then(buildHandNode())
                .then(buildInspectNode());
    }

    @FunctionalInterface
    private interface StageFlagExecutor {
        int run(CommandContext<CommandSourceStack> ctx, String stage, boolean silent) throws CommandSyntaxException;
    }

    @FunctionalInterface
    private interface StageTicksExecutor {
        int run(CommandContext<CommandSourceStack> ctx, String stage, long ticks, boolean silent)
                throws CommandSyntaxException;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildAddNode() {
        return literal("add")
                .then(argument("targets", EntityArgument.players())
                        .then(stageFlagNode((ctx, stage, silent) -> executePlayerAdd(
                                ctx.getSource(), EntityArgument.getPlayers(ctx, "targets"), stage, silent
                        ))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildRemoveNode() {
        return literal("remove")
                .then(argument("targets", EntityArgument.players())
                        .then(stageFlagNode((ctx, stage, silent) -> executePlayerRemove(
                                ctx.getSource(), EntityArgument.getPlayers(ctx, "targets"), stage, silent
                        ))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildClearNode() {
        return literal("clear")
                .then(argument("targets", EntityArgument.players())
                        .executes(ctx -> executePlayerClear(
                                ctx.getSource(),
                                EntityArgument.getPlayers(ctx, "targets")
                        )));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildListNode() {
        return literal("list")
                .executes(ctx -> executePlayerList(ctx.getSource(), List.of(ctx.getSource().getPlayerOrException())))
                .then(argument("targets", EntityArgument.players())
                        .executes(ctx -> executePlayerList(
                                ctx.getSource(),
                                EntityArgument.getPlayers(ctx, "targets")
                        )));
    }

    private enum TimerOperation {
        SET("set"),
        ADD("add"),
        RESET("reset");

        private final String literal;

        TimerOperation(String literal) {
            this.literal = literal;
        }

        String literal() {
            return literal;
        }
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildTimerNode() {
        return literal("timer")
                .then(buildTimerOperation(TimerOperation.SET, false))
                .then(buildTimerOperation(TimerOperation.ADD, false))
                .then(buildTimerOperation(TimerOperation.RESET, false))
                .then(argument("targets", EntityArgument.players())
                        .then(stageTicksBranch("stage", (ctx, stage, ticks, silent) -> executePlayerTimer(
                                ctx.getSource(), EntityArgument.getPlayers(ctx, "targets"),
                                stage, TimerOperation.SET, ticks, silent
                        ))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildTimerOperation(
            TimerOperation operation,
            boolean serverOnly
    ) {
        LiteralArgumentBuilder<CommandSourceStack> command = literal(operation.literal());
        if (serverOnly) {
            return command.then(serverTimerTarget(operation, "stage"));
        }
        command.then(literal("--server").then(serverTimerTarget(operation, "serverStage")));
        if (operation == TimerOperation.RESET) {
            command.then(argument("targets", EntityArgument.players())
                    .then(argument("stage", string())
                            .suggests(KNOWN_STAGES_SUGGESTIONS)
                            .executes(ctx -> executePlayerTimer(
                                    ctx.getSource(), EntityArgument.getPlayers(ctx, "targets"),
                                    getString(ctx, "stage"), operation, 0L, false
                            ))));
            return command;
        }
        command.then(argument("targets", EntityArgument.players())
                .then(stageTicksBranch("stage", (ctx, stage, ticks, silent) -> executePlayerTimer(
                        ctx.getSource(), EntityArgument.getPlayers(ctx, "targets"), stage, operation, ticks, silent
                ))));
        return command;
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> serverTimerTarget(
            TimerOperation operation,
            String stageArg
    ) {
        if (operation == TimerOperation.RESET) {
            return argument(stageArg, string())
                    .suggests(KNOWN_STAGES_SUGGESTIONS)
                    .executes(ctx -> executeServerTimer(
                            ctx.getSource(), getString(ctx, stageArg), operation, 0L, false
                    ));
        }
        return stageTicksBranch(stageArg, (ctx, stage, ticks, silent) -> executeServerTimer(
                ctx.getSource(), stage, operation, ticks, silent
        ));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildServerNode() {
        return literal("server")
                .then(literal("add")
                        .then(stageFlagNode((ctx, stage, silent) -> executeServerAdd(ctx.getSource(), stage, silent))))
                .then(literal("remove")
                        .then(stageFlagNode((ctx, stage, silent) -> executeServerRemove(ctx.getSource(), stage, silent))))
                .then(literal("clear")
                        .executes(ctx -> executeServerClear(ctx.getSource())))
                .then(literal("list")
                        .executes(ctx -> executeServerList(ctx.getSource())))
                .then(literal("timer")
                        .then(buildTimerOperation(TimerOperation.SET, true))
                        .then(buildTimerOperation(TimerOperation.ADD, true))
                        .then(buildTimerOperation(TimerOperation.RESET, true))
                        .then(stageTicksBranch("stage", (ctx, stage, ticks, silent) -> executeServerTimer(
                                ctx.getSource(), stage, TimerOperation.SET, ticks, silent
                        ))));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> stageFlagNode(StageFlagExecutor executor) {
        return argument("stage", string())
                .suggests(KNOWN_STAGES_SUGGESTIONS)
                .executes(ctx -> executor.run(ctx, getString(ctx, "stage"), false))
                .then(argument("silent", bool())
                        .executes(ctx -> executor.run(ctx, getString(ctx, "stage"), getBool(ctx, "silent"))));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> stageTicksBranch(
            String stageArg,
            StageTicksExecutor executor
    ) {
        return argument(stageArg, string())
                .suggests(KNOWN_STAGES_SUGGESTIONS)
                .then(argument("ticks", longArg(1L))
                        .executes(ctx -> executor.run(ctx, getString(ctx, stageArg), getLong(ctx, "ticks"), false))
                        .then(argument("silent", bool())
                                .executes(ctx -> executor.run(
                                        ctx, getString(ctx, stageArg), getLong(ctx, "ticks"), getBool(ctx, "silent")
                                ))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildHandNode() {
        return literal("hand")
                .executes(ctx -> executeHand(ctx.getSource()));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildInspectNode() {
        return literal("inspect")
                .executes(ctx -> executeInspectSummary(ctx.getSource()))
                .then(argument("ruleId", greedyString())
                        .suggests(RULE_IDS_SUGGESTIONS)
                        .executes(ctx -> executeInspectRule(
                                ctx.getSource(),
                                getString(ctx, "ruleId")
                        )));
    }

    // ---- Player stage executors ----

    private static int executePlayerAdd(
            CommandSourceStack source,
            Collection<ServerPlayer> targets,
            String rawStage,
            boolean silent
    ) {
        String stage = validateStage(source, rawStage);
        if (stage == null) {
            return 0;
        }
        StageNotifyOptions options = StageNotifyOptions.silent(silent);
        return forEachPlayerStage(
                source, targets,
                handle -> handle.add(stage, options),
                updated -> Component.literal("Granted stage '" + stage + "' to " + updated + "/" + targets.size() + " player(s).")
                        .withStyle(ChatFormatting.GREEN)
        );
    }

    private static int executePlayerRemove(
            CommandSourceStack source,
            Collection<ServerPlayer> targets,
            String rawStage,
            boolean silent
    ) {
        String stage = validateStage(source, rawStage);
        if (stage == null) {
            return 0;
        }
        StageNotifyOptions options = StageNotifyOptions.silent(silent);
        return forEachPlayerStage(
                source, targets,
                handle -> handle.remove(stage, options),
                updated -> Component.literal("Removed stage '" + stage + "' from " + updated + "/" + targets.size() + " player(s).")
                        .withStyle(ChatFormatting.YELLOW)
        );
    }

    private static int executePlayerClear(CommandSourceStack source, Collection<ServerPlayer> targets) {
        return forEachPlayerStage(
                source, targets,
                StageHandle::clear,
                updated -> Component.literal("Cleared stages for " + updated + "/" + targets.size() + " player(s).")
                        .withStyle(ChatFormatting.YELLOW)
        );
    }

    private static int executePlayerList(CommandSourceStack source, Collection<ServerPlayer> targets) {
        int count = 0;
        for (ServerPlayer target : targets) {
            String name = target.getScoreboardName();
            count += sendStageList(
                    source,
                    ((PlayerExtension) target).neko$getStages(),
                    "Player " + name + " has no active stages.",
                    "Stages for " + name
            );
        }
        return count;
    }

    private static int executePlayerTimer(
            CommandSourceStack source,
            Collection<ServerPlayer> targets,
            String rawStage,
            TimerOperation operation,
            long ticks,
            boolean silent
    ) {
        String stage = validateStage(source, rawStage);
        if (stage == null) {
            return 0;
        }
        StageNotifyOptions options = StageNotifyOptions.silent(silent);
        return forEachPlayerStage(
                source, targets,
                handle -> applyTimerOperation(handle, stage, operation, ticks, options),
                updated -> Component.literal("Applied timer " + operation.literal() + " for stage '" + stage + "' to "
                        + updated + "/" + targets.size() + " player(s).")
                        .withStyle(updated > 0 ? ChatFormatting.GREEN : ChatFormatting.GRAY)
        );
    }

    // ---- Server stage executors ----

    private static int executeServerAdd(CommandSourceStack source, String rawStage, boolean silent) {
        String stage = validateStage(source, rawStage);
        if (stage == null) {
            return 0;
        }
        boolean changed = StageDomainOwner.activeStore().serverHandle().add(stage, StageNotifyOptions.silent(silent));
        source.sendSuccess(
                () -> Component.literal(changed
                        ? "Granted server stage '" + stage + "'."
                        : "Server already has stage '" + stage + "'.")
                        .withStyle(changed ? ChatFormatting.GREEN : ChatFormatting.GRAY),
                true
        );
        return 1;
    }

    private static int executeServerRemove(CommandSourceStack source, String rawStage, boolean silent) {
        String stage = validateStage(source, rawStage);
        if (stage == null) {
            return 0;
        }
        boolean changed = StageDomainOwner.activeStore().serverHandle().remove(stage, StageNotifyOptions.silent(silent));
        source.sendSuccess(
                () -> Component.literal(changed
                        ? "Removed server stage '" + stage + "'."
                        : "Server did not have stage '" + stage + "'.")
                        .withStyle(changed ? ChatFormatting.YELLOW : ChatFormatting.GRAY),
                true
        );
        return 1;
    }

    private static int executeServerClear(CommandSourceStack source) {
        boolean changed = StageDomainOwner.activeStore().serverHandle().clear();
        source.sendSuccess(
                () -> Component.literal(changed
                        ? "Cleared all server stages."
                        : "Server had no active stages to clear.")
                        .withStyle(changed ? ChatFormatting.YELLOW : ChatFormatting.GRAY),
                true
        );
        return 1;
    }

    private static int executeServerList(CommandSourceStack source) {
        return sendStageList(
                source,
                StageDomainOwner.activeStore().serverHandle(),
                "Server has no active stages.",
                "Active server stages"
        );
    }

    private static int executeServerTimer(
            CommandSourceStack source,
            String rawStage,
            TimerOperation operation,
            long ticks,
            boolean silent
    ) {
        String stage = validateStage(source, rawStage);
        if (stage == null) {
            return 0;
        }
        boolean changed = applyTimerOperation(
                StageDomainOwner.activeStore().serverHandle(), stage, operation, ticks,
                StageNotifyOptions.silent(silent)
        );
        source.sendSuccess(
                () -> Component.literal(changed
                        ? "Applied timer " + operation.literal() + " to server stage '" + stage + "'."
                        : "Server stage '" + stage + "' was unchanged.")
                        .withStyle(changed ? ChatFormatting.GREEN : ChatFormatting.GRAY),
                true
        );
        return 1;
    }

    private static @Nullable String validateStage(CommandSourceStack source, String rawStage) {
        try {
            return StageStore.validateStageName(rawStage);
        } catch (IllegalArgumentException invalid) {
            source.sendFailure(Component.literal(invalid.getMessage()));
            return null;
        }
    }

    private static int forEachPlayerStage(
            CommandSourceStack source,
            Collection<ServerPlayer> targets,
            Predicate<StageHandle> operation,
            IntFunction<Component> summary
    ) {
        int changed = 0;
        for (ServerPlayer target : targets) {
            if (operation.test(((PlayerExtension) target).neko$getStages())) {
                changed++;
            }
        }
        final int updated = changed;
        source.sendSuccess(() -> summary.apply(updated), true);
        return Math.max(1, updated);
    }

    private static int sendStageList(
            CommandSourceStack source,
            StageHandle handle,
            String emptyMessage,
            String headerPrefix
    ) {
        List<String> stages = handle.getAll();
        if (stages.isEmpty()) {
            source.sendSystemMessage(Component.literal(emptyMessage).withStyle(ChatFormatting.GRAY));
            return 0;
        }
        source.sendSystemMessage(
                Component.literal(headerPrefix + " (" + stages.size() + "):").withStyle(ChatFormatting.GOLD)
        );
        for (String stage : stages) {
            source.sendSystemMessage(formatStageEntry(stage, handle));
        }
        return stages.size();
    }

    private static boolean applyTimerOperation(
            StageHandle handle,
            String stage,
            TimerOperation operation,
            long ticks,
            StageNotifyOptions options
    ) {
        return switch (operation) {
            case SET -> handle.grantTemporary(stage, ticks, options);
            case ADD -> {
                long remaining = handle.remainingTicks(stage);
                if (remaining < 0L || Long.MAX_VALUE - remaining < ticks) {
                    yield false;
                }
                yield handle.grantTemporary(stage, remaining + ticks, options);
            }
            case RESET -> {
                StageDefinition definition = StageDomainOwner.activeStore().definition(stage);
                if (definition == null || !definition.temporary() || definition.defaultTicks() <= 0L
                        || (handle.has(stage) && !handle.isTemporary(stage))) {
                    yield false;
                }
                yield handle.grantTemporary(stage, definition.defaultTicks(), options);
            }
        };
    }

    // ---- Hand & gate inspection executors ----

    private static int executeHand(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty()) {
            source.sendFailure(Component.literal("Main hand is empty."));
            return 0;
        }

        NekoId id = Objects.requireNonNull(MinecraftStageRegistryAccess.itemId(stack));

        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        StageGateEnforcer.StageViews views = StageGateEnforcer.viewsFor(player);
        List<ItemGate> rules = snapshot.matchingItemRules(id);
        List<String> requiredStages = snapshot.requiredStagesForItem(id);
        ItemGate winningLocked = snapshot.lockedItemRule(id, views.player(), views.server());
        boolean unlocked = winningLocked == null;

        source.sendSystemMessage(
                Component.literal("Held item: ")
                        .withStyle(ChatFormatting.GOLD)
                        .append(Component.literal(id.toString()).withStyle(ChatFormatting.AQUA))
                        .append(Component.literal(unlocked ? " [UNLOCKED]" : " [LOCKED]")
                                .withStyle(unlocked ? ChatFormatting.GREEN : ChatFormatting.RED))
        );

        if (!requiredStages.isEmpty()) {
            source.sendSystemMessage(
                    Component.literal("  Required stage(s): ")
                            .withStyle(ChatFormatting.GRAY)
                            .append(Component.literal(String.join(", ", requiredStages)).withStyle(ChatFormatting.WHITE))
            );
        }

        if (rules.isEmpty()) {
            source.sendSystemMessage(
                    Component.literal("  No matching ItemGate declarations.").withStyle(ChatFormatting.GRAY)
            );
            return 1;
        }

        source.sendSystemMessage(
                Component.literal("  Matching ItemGate rules (" + rules.size() + "):").withStyle(ChatFormatting.YELLOW)
        );
        for (ItemGate rule : rules) {
            boolean ruleUnlocked = rule.scope().evaluate(
                    views.player().has(rule.stage()),
                    views.server().has(rule.stage())
            );
            MutableComponent line = Component.literal("  - " + rule.id())
                    .withStyle(ChatFormatting.WHITE)
                    .append(Component.literal(" [priority=" + rule.priority()
                            + ", stage=" + rule.stage()
                            + ", scope=" + rule.scope().id() + "] ")
                            .withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(ruleUnlocked ? "UNLOCKED" : "LOCKED")
                            .withStyle(ruleUnlocked ? ChatFormatting.GREEN : ChatFormatting.RED));
            source.sendSystemMessage(line);
        }
        return rules.size();
    }

    private static int executeInspectSummary(CommandSourceStack source) {
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        StageStore store = StageDomainOwner.activeStore();
        List<StageGateDeclaration> all = snapshot.allDeclarations();

        Map<StageGateKind, Integer> counts = new EnumMap<>(StageGateKind.class);
        for (StageGateDeclaration decl : all) {
            counts.merge(decl.kind(), 1, Integer::sum);
        }

        source.sendSystemMessage(
                Component.literal("Active Stage Gate Snapshot Summary:")
                        .withStyle(ChatFormatting.GOLD)
        );
        source.sendSystemMessage(
                Component.literal("  Customized stages: " + store.definitions().size()
                        + " | Declarative gates: " + all.size()
                        + " | Inline recipes: " + snapshot.inlineRecipes().size()
                        + " | Whitelisted containers: " + snapshot.whitelistedContainers().size())
                        .withStyle(ChatFormatting.WHITE)
        );
        for (StageGateKind kind : StageGateKind.values()) {
            int count = counts.getOrDefault(kind, 0);
            if (count > 0) {
                source.sendSystemMessage(
                        Component.literal("  - " + kind.name() + ": " + count).withStyle(ChatFormatting.AQUA)
                );
            }
        }
        return all.size() + snapshot.inlineRecipes().size();
    }

    private static int executeInspectRule(CommandSourceStack source, String rawRuleId) {
        NekoId ruleId;
        try {
            ruleId = NekoId.of(rawRuleId.trim());
        } catch (IllegalArgumentException invalid) {
            source.sendFailure(Component.literal("Invalid rule identifier '" + rawRuleId + "': " + invalid.getMessage()));
            return 0;
        }

        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        StageGateDeclaration decl = snapshot.findDeclaration(ruleId);
        if (decl == null) {
            InlineRecipeStageRegistry.InlineEntry inline = snapshot.inlineRecipes().get(ruleId);
            if (inline != null) {
                source.sendSystemMessage(
                        Component.literal("Inline Recipe Gate: " + inline.recipeId())
                                .withStyle(ChatFormatting.GOLD)
                );
                source.sendSystemMessage(
                        Component.literal("  stage=" + inline.stage() + ", scope=" + inline.scope().id() + ", priority=0")
                                .withStyle(ChatFormatting.WHITE)
                );
                return 1;
            }
            source.sendFailure(Component.literal("No stage gate declaration found for id: " + ruleId));
            return 0;
        }

        source.sendSystemMessage(
                Component.literal("Stage Gate [" + decl.kind() + "] " + decl.id())
                        .withStyle(ChatFormatting.GOLD)
        );
        source.sendSystemMessage(
                Component.literal("  stage=" + decl.stage()
                        + ", scope=" + decl.scope().id()
                        + ", priority=" + decl.priority()
                        + (decl.lockedMessage().isEmpty() ? "" : ", lockedMessage=\"" + decl.lockedMessage() + "\""))
                        .withStyle(ChatFormatting.WHITE)
        );
        source.sendSystemMessage(
                Component.literal("  " + describeDeclarationTargets(decl)).withStyle(ChatFormatting.GRAY)
        );
        return 1;
    }

    private static String describeDeclarationTargets(StageGateDeclaration decl) {
        return switch (decl) {
            case ItemGate g -> "items=" + g.items()
                    + ", tags=" + g.tags()
                    + ", namespaces=" + g.namespaces()
                    + ", allowInventory=" + g.allowInventoryStorage()
                    + ", allowContainer=" + g.allowContainerStorage()
                    + ", allowEquip=" + g.allowEquip()
                    + ", allowUse=" + g.allowUse()
                    + ", allowAttack=" + g.allowAttack()
                    + ", showInViewer=" + g.showInViewer()
                    + (g.lockedName().isEmpty() ? "" : ", lockedName=\"" + g.lockedName() + "\"");
            case BlockGate g -> "blocks=" + g.blocks()
                    + ", tags=" + g.tags()
                    + ", namespaces=" + g.namespaces()
                    + ", allowBreak=" + g.allowBreak()
                    + ", allowPlace=" + g.allowPlace()
                    + ", allowInteract=" + g.allowInteract()
                    + ", allowToolModify=" + g.allowToolModify()
                    + (g.minAge() == null ? "" : ", minAge=" + g.minAge());
            case RecipeGate g -> "recipeIds=" + g.recipeIds()
                    + ", outputItems=" + g.outputItems()
                    + ", outputTags=" + g.outputTags()
                    + ", recipeTypes=" + g.recipeTypes()
                    + ", namespaces=" + g.namespaces()
                    + ", showInViewer=" + g.showInViewer();
            case ContainerGate g -> "menus=" + g.menus();
            case DimensionGate g -> "dimensions=" + g.dimensions();
            case RegionGate g -> "shapes=" + g.shapes().size()
                    + ", allowEnter=" + g.allowEnter()
                    + ", allowBreak=" + g.allowBreak()
                    + ", allowPlace=" + g.allowPlace()
                    + ", allowInteract=" + g.allowInteract();
            case EntityGate g -> "entityTypes=" + g.entityTypes()
                    + ", tags=" + g.tags()
                    + ", namespaces=" + g.namespaces()
                    + ", allowAttack=" + g.allowAttack()
                    + ", allowInteract=" + g.allowInteract()
                    + ", allowMount=" + g.allowMount();
            case EffectGate g -> "effects=" + g.effects();
            case EnchantGate g -> "enchants=" + g.enchants() + ", minLevel=" + g.minLevel();
            case LootGate g -> "items=" + g.items()
                    + ", tags=" + g.tags()
                    + ", fromLootTables=" + g.fromLootTables()
                    + ", fromEntities=" + g.fromEntities()
                    + (g.replacementItem() == null ? "" : ", replacementItem=" + g.replacementItem());
        };
    }

    private static Component formatStageEntry(String stage, StageHandle handle) {
        long remaining = handle.remainingTicks(stage);
        MutableComponent line = Component.literal("  - " + stage).withStyle(ChatFormatting.GREEN);
        if (remaining > 0L) {
            line.append(Component.literal(" (temporary: " + remaining + " ticks)").withStyle(ChatFormatting.AQUA));
        }
        return line;
    }

    private static CompletableFuture<Suggestions> suggestKnownStages(
            SuggestionsBuilder builder
    ) {
        Set<String> known = new LinkedHashSet<>();
        StageStore store = StageDomainOwner.activeStore();
        known.addAll(store.definitions().keySet());
        known.addAll(store.serverHandle().getAll());
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        for (StageGateDeclaration decl : snapshot.allDeclarations()) {
            known.add(decl.stage());
        }
        for (InlineRecipeStageRegistry.InlineEntry inline : snapshot.inlineRecipes().values()) {
            known.add(inline.stage());
        }
//? if >=26.4 {
        /*return SuggestionContext.suggest(known, builder);
*///?} else {
        return SharedSuggestionProvider.suggest(known, builder);
//?}
    }

    private static CompletableFuture<Suggestions> suggestRuleIds(
            SuggestionsBuilder builder
    ) {
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        Set<String> ids = new LinkedHashSet<>();
        for (StageGateDeclaration decl : snapshot.allDeclarations()) {
            ids.add(decl.id().toString());
        }
        for (NekoId inlineId : snapshot.inlineRecipes().keySet()) {
            ids.add(inlineId.toString());
        }
//? if >=26.4 {
        /*return SuggestionContext.suggest(ids, builder);
*///?} else {
        return SharedSuggestionProvider.suggest(ids, builder);
//?}
    }
}
