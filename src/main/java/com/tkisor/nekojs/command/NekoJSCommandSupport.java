package com.tkisor.nekojs.command;

import com.mojang.brigadier.CommandDispatcher;
//? if >=26.4 {
/*import static net.minecraft.commands.arguments.StringArgument.getString;
import static net.minecraft.commands.arguments.StringArgument.greedyString;
import static net.minecraft.commands.arguments.StringArgument.word;
*///?} else {
import static com.mojang.brigadier.arguments.StringArgumentType.getString;
import static com.mojang.brigadier.arguments.StringArgumentType.greedyString;
import static com.mojang.brigadier.arguments.StringArgumentType.word;
//?}
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.NekoScriptCatalog;
import com.tkisor.nekojs.api.catalog.NekoScriptCatalogSnapshot;
import com.tkisor.nekojs.api.plugin.NekoRuntimeAccess;
import com.tkisor.nekojs.api.recipe.IRecipeManagerExtension;
import com.tkisor.nekojs.bindings.event.StableCommandBridge;
import com.tkisor.nekojs.command.ReloadChatFeedback.PostReloadStage;
import com.tkisor.nekojs.core.ScriptLocator;
import com.tkisor.nekojs.core.error.NekoErrorUIHelper;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.NekoReloadException;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.lifecycle.RuntimeCommandResultFormatter;
import com.tkisor.nekojs.core.pack.PackActivationCoordinator;
import com.tkisor.nekojs.core.pack.PackScriptView;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import com.tkisor.nekojs.core.pack.sync.PackSyncTrustStore;
import com.tkisor.nekojs.network.ErrorSummaryDTO;
import com.tkisor.nekojs.network.PlayPacketDispatchers;
import com.tkisor.nekojs.network.ShowErrorListPacket;
import com.tkisor.nekojs.platform.Platform;
import com.tkisor.nekojs.probe.ProbeBackend;
import com.tkisor.nekojs.probe.ProbeBackendRegistry;
import com.tkisor.nekojs.probe.ProbeBackendSelector;
import com.tkisor.nekojs.probe.ProbeCoordinator;
import com.tkisor.nekojs.resource.RecipeReplayMonitor;
import com.tkisor.nekojs.resource.ScriptPackDataManager;
import com.tkisor.nekojs.stage.StageCommandsHelper;
import net.minecraft.commands.CommandSourceStack;
//? if >=26.4 {
/*import net.minecraft.commands.Commands;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.PermissionProviderCheck;
import net.minecraft.server.permissions.Permissions;
*///?}
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/// Shared `/nekojs` command tree construction and execution logic across all supported loaders and Minecraft versions.
///
/// This class stays loader-neutral and never statically references client-only classes so dedicated servers
/// can load it safely. Platform entrypoints supply the permission predicate, lazy runtime root supplier,
/// client-thread task executor, and read-only contained-fluid inspector.
public final class NekoJSCommandSupport {

    private static volatile Predicate<MinecraftServer> activePostServerReload = server -> true;

    private NekoJSCommandSupport() {}

    /// Runs the platform post-server-reload hook registered by the active loader's command entrypoint
    /// and returns whether postprocessing (including any hook-triggered reload) succeeded.
    public static boolean runPostServerReload(MinecraftServer server) {
        return activePostServerReload.test(server);
    }

    /// Registers the `/nekojs` command tree onto the given Brigadier dispatcher.
    public static void register(
            CommandDispatcher<CommandSourceStack> dispatcher,
            Predicate<CommandSourceStack> permissionCheck,
            Supplier<NekoRuntimeRoot> rootProvider,
            Consumer<Runnable> clientExecutor,
            Function<ItemStack, Fluid> containedFluid) {
        register(dispatcher, permissionCheck, rootProvider, clientExecutor, containedFluid, (Predicate<MinecraftServer>) server -> true);
    }

    /// Registers the `/nekojs` command tree onto the given Brigadier dispatcher with an optional
    /// follow-up hook run after a committed `/nekojs reload server` when script pack activation
    /// did not already trigger a full server resource reload.
    public static void register(
            CommandDispatcher<CommandSourceStack> dispatcher,
            Predicate<CommandSourceStack> permissionCheck,
            Supplier<NekoRuntimeRoot> rootProvider,
            Consumer<Runnable> clientExecutor,
            Function<ItemStack, Fluid> containedFluid,
            Consumer<MinecraftServer> postServerReload) {
        Objects.requireNonNull(postServerReload, "postServerReload");
        register(dispatcher, permissionCheck, rootProvider, clientExecutor, containedFluid, (Predicate<MinecraftServer>) server -> {
            postServerReload.accept(server);
            return true;
        });
    }

    /// Registers the `/nekojs` command tree onto the given Brigadier dispatcher with a follow-up hook
    /// that returns whether post-reload processing (and any hook-triggered reload) succeeded.
    public static void register(
            CommandDispatcher<CommandSourceStack> dispatcher,
            Predicate<CommandSourceStack> permissionCheck,
            Supplier<NekoRuntimeRoot> rootProvider,
            Consumer<Runnable> clientExecutor,
            Function<ItemStack, Fluid> containedFluid,
            Predicate<MinecraftServer> postServerReload) {
        Objects.requireNonNull(postServerReload, "postServerReload");
        activePostServerReload = postServerReload;
        dispatcher.register(InformationCommands.addTo(
                scriptCommands(dispatcher, rootProvider, clientExecutor, postServerReload)
//? if >=26.4 {
/*                        .requires(permissionCheck instanceof PermissionProviderCheck<CommandSourceStack> check
                                ? check
                                : Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
*///?} else {
                        .requires(permissionCheck)
//?}
                        .then(StageCommandsHelper.buildStagesLiteral()),
                containedFluid
        ));
    }

    /// Build the script subtree using Brigadier alone. Platform permissions and stage
    /// arguments depend on game registries and are attached at registration.
    static LiteralArgumentBuilder<CommandSourceStack> scriptCommands(
            CommandDispatcher<CommandSourceStack> dispatcher, Supplier<NekoRuntimeRoot> rootProvider,
            Consumer<Runnable> clientExecutor, Predicate<MinecraftServer> postServerReload) {
        return literal("nekojs")
                .executes(context -> sendRootUsage(context.getSource(), dispatcher))
                .then(reloadCommand(rootProvider, clientExecutor, postServerReload))
                .then(literal("test")
                        .executes(context -> runTests(context.getSource(), rootProvider.get())))
                .then(literal("error")
                        .executes(context -> showErrorStatus(context.getSource(), rootProvider.get())))
                .then(literal("view_all_errors")
                        .executes(context -> viewAllErrors(context.getSource(), rootProvider.get())))
                .then(packsCommand(rootProvider, clientExecutor))
                .then(literal("trust")
                        .then(argument("address", AddressArgument.address())
                                .executes(context -> setServerTrust(context.getSource(),
                                        AddressArgument.getAddress(context, "address"), true))))
                .then(literal("untrust")
                        .then(argument("address", AddressArgument.address())
                                .executes(context -> setServerTrust(context.getSource(),
                                        AddressArgument.getAddress(context, "address"), false))))
                .then(probeCommand(rootProvider));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> literal(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    private static <T> RequiredArgumentBuilder<CommandSourceStack, T> argument(String name, ArgumentType<T> type) {
        return RequiredArgumentBuilder.argument(name, type);
    }

    /// Bare `/nekojs`: list the registered subtree instead of Brigadier's "Unknown or incomplete command".
    private static int sendRootUsage(CommandSourceStack source, CommandDispatcher<CommandSourceStack> dispatcher) {
        String subtree = dispatcher.getRoot().getChild("nekojs").getChildren().stream()
                .map(CommandNode::getName)
                .collect(Collectors.joining("|"));
        source.sendSuccess(() -> Component.translatable("nekojs.command.usage", Component.literal(subtree)), false);
        return 1;
    }

    // ------------------------------------------------------------------
    //  error / view_all_errors
    // ------------------------------------------------------------------

    private static int showErrorStatus(CommandSourceStack source, NekoRuntimeRoot root) {
        if (root == null) {
            source.sendFailure(Component.literal("NekoJS runtime is not available."));
            return 0;
        }
        NekoRuntimeRoot.ErrorSnapshot errors = root.errors();
        if (errors.count() > 0) {
            source.sendFailure(NekoErrorUIHelper.getErrorComponent(errors.count()));
        } else {
            source.sendSuccess(() -> Component.translatable("nekojs.command.error.healthy"), false);
        }
        return 1;
    }

    private static int viewAllErrors(CommandSourceStack source, NekoRuntimeRoot root) {
        if (root == null) {
            source.sendFailure(Component.literal("NekoJS runtime is not available."));
            return 0;
        }
        NekoRuntimeRoot.ErrorSnapshot snapshot = root.errors();
        if (source.getEntity() instanceof ServerPlayer player) {
            PlayPacketDispatchers.get().sendToPlayer(player, new ShowErrorListPacket(errorSnapshot(snapshot)));
            return 1;
        }
        var errors = snapshot.errors();
        if (errors.isEmpty()) {
            source.sendSuccess(() -> Component.translatable("nekojs.command.error.none"), false);
            return 1;
        }
        source.sendFailure(NekoErrorUIHelper.getErrorComponent(snapshot.count()));
        for (var err : errors) {
            source.sendSystemMessage(Component.literal("[" + err.getErrorId() + "] "
                    + err.getDisplayPath() + ":" + err.getLineNumber() + " - "
                    + err.getErrorMessage() + " (x" + err.getOccurrenceCount() + ")"));
        }
        return 1;
    }

    // ------------------------------------------------------------------
    //  trust / packs
    // ------------------------------------------------------------------

    /// Only the client process owns the receiving player's trust store.
    private static int setServerTrust(CommandSourceStack source, String address, boolean trusted) {
        if (!Platform.isClient()) {
            source.sendFailure(Component.translatable("nekojs.command.trust.client_only"));
            return 0;
        }
        String endpoint;
        try {
            endpoint = PackSyncTrustStore.normalizeAddress(address);
        } catch (IllegalArgumentException invalid) {
            source.sendFailure(Component.translatable("nekojs.command.trust.invalid", address));
            return 0;
        }
        var store = PackSyncTrustStore.get();
        if (!(trusted ? store.trustServer(endpoint) : store.untrustServer(endpoint))) {
            source.sendFailure(Component.translatable("nekojs.command.trust.save_failed", endpoint));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable(
                trusted ? "nekojs.command.trust.saved" : "nekojs.command.trust.removed", endpoint), false);
        return 1;
    }

    /// Lists discovered pack intent and saves source-qualified enablement requests.
    /// Runtime changes require a type reload; STARTUP changes require a restart.
    private static LiteralArgumentBuilder<CommandSourceStack> packsCommand(
            Supplier<NekoRuntimeRoot> rootProvider, Consumer<Runnable> clientExecutor) {
        var packs = literal("packs")
                .executes(context -> {
                    listPacks(context.getSource());
                    return 1;
                })
                .then(literal("enable")
                        .then(argument("id", greedyString())
                                .executes(context -> togglePack(context.getSource(), getString(context, "id"), true))))
                .then(literal("disable")
                        .then(argument("id", greedyString())
                                .executes(context -> togglePack(context.getSource(), getString(context, "id"), false))));
        var status = literal("status");
        var plan = literal("plan");
        for (ScriptType type : ScriptType.all()) {
            status.then(literal(type.name)
                    .executes(context -> showPackExecution(context.getSource(), rootProvider.get(), type, false)));
            plan.then(literal(type.name)
                    .executes(context -> showPackExecution(context.getSource(), rootProvider.get(), type, true)));
        }
        var reload = literal("reload");
        var create = literal("create");
        for (ScriptType type : ScriptType.all()) {
            create.then(literal(type.name).then(argument("id", greedyString())
                    .executes(context -> reportPackTool(context.getSource(), rootProvider.get(), "create",
                            getString(context, "id"), type, null, null))));
            if (type == ScriptType.STARTUP) {
                continue;
            }
            reload.then(literal(type.name).then(argument("id", greedyString())
                    .executes(context -> reloadPackCommand(context.getSource(), rootProvider.get(), type,
                            getString(context, "id"), clientExecutor))));
        }
        packs.then(reload).then(create);
        for (String action : List.of("validate", "archive")) {
            packs.then(literal(action).then(argument("id", greedyString())
                    .executes(context -> reportPackTool(context.getSource(), rootProvider.get(), action,
                            getString(context, "id"), null, null, null))));
        }
        var jar = literal("jar");
        for (String loader : List.of("neoforge", "fabric")) {
            var target = literal(loader);
            List<String> versions = loader.equals("neoforge")
                    ? List.of("1.21.1", "26.1.2", "26.2", "26.3", "26.4")
                    : List.of("26.1.2", "26.2", "26.3", "26.4");
            for (String minecraft : versions) {
                target.then(literal(minecraft).then(argument("id", greedyString())
                        .executes(context -> reportPackTool(context.getSource(), rootProvider.get(), "jar",
                                getString(context, "id"), null, loader, minecraft))));
            }
            jar.then(target);
        }
        packs.then(jar);
        return packs.then(status).then(plan);
    }

    private static int reportPackTool(CommandSourceStack source, NekoRuntimeRoot root, String action,
                                      String selector, ScriptType type, String loader, String minecraft) {
        if (root == null) {
            source.sendFailure(Component.translatable("nekojs.command.packs.tool_failed", action, selector, "runtime unavailable"));
            return 0;
        }
        var result = root.packTool(action, selector, type, loader, minecraft);
        if (!result.success()) {
            source.sendFailure(Component.translatable("nekojs.command.packs.tool_failed", action, selector, result.detail()));
            return 0;
        }
        source.sendSystemMessage(Component.translatable("nekojs.command.packs.tool_success", action, result.selector(),
                result.output() == null ? result.detail() : result.output().toString()));
        return 1;
    }

    private static int reloadPackCommand(CommandSourceStack source, NekoRuntimeRoot root, ScriptType type,
                                         String selector, Consumer<Runnable> clientExecutor) {
        if (!canReloadHere(source, type)) {
            return 0;
        }
        if (root == null || !root.hasScriptType(type)) {
            source.sendFailure(Component.translatable("nekojs.command.packs.type_unavailable", type.name));
            return 0;
        }
        // Retiring a pack closes its command scopes. A type-wide reset would also
        // deactivate surviving packs and slots already rebound to the new activation.
        if (type == ScriptType.CLIENT) {
            clientExecutor.accept(() -> {
                var result = root.reloadPack(type, selector);
                source.getServer().execute(() -> reportPackReload(source, result, true));
            });
            return 1;
        }
        IRecipeManagerExtension.ReplayObservation replay = type == ScriptType.SERVER
                ? RecipeReplayMonitor.observe(source.getServer()::getRecipeManager) : () -> true;
        var result = root.reloadPack(type, selector);
        return reportPackReload(source, result, !result.success() || result.affected().isEmpty() || replay.succeeded());
    }

    private static int reportPackReload(CommandSourceStack source, PackActivationCoordinator.Result result,
                                        boolean replaySucceeded) {
        if (!result.success()) {
            source.sendFailure(Component.translatableWithFallback("nekojs.command.packs.reload_failed",
                    "Package replacement rejected: %s", result.failure()));
            return 0;
        }
        if (replaySucceeded) {
            source.sendSystemMessage(Component.translatableWithFallback("nekojs.command.packs.reload_success",
                    "Package replacement committed for %s. Affected packages: %s", result.type().name, result.affected().size()));
        } else {
            source.sendFailure(ReloadChatFeedback.packReplayFailure());
        }
        result.affected().forEach((selector, reason) ->
                source.sendSystemMessage(Component.translatableWithFallback("nekojs.command.packs.affected",
                        "%s included: %s", selector, reason)));
        result.waiting().forEach((selector, reason) ->
                source.sendSystemMessage(Component.translatableWithFallback("nekojs.command.packs.blocked",
                        "Pack %s is blocked: %s", selector, reason)));
        result.cleanupFailures().forEach(failure ->
                source.sendFailure(Component.translatableWithFallback("nekojs.command.packs.cleanup_failed",
                        "Replacement committed, but resource release failed: %s", failure)));
        return replaySucceeded ? 1 : 0;
    }

    private static int showPackExecution(CommandSourceStack source, NekoRuntimeRoot root, ScriptType type, boolean plan) {
        if (root == null || !root.hasScriptType(type)) {
            source.sendFailure(Component.translatable("nekojs.command.packs.type_unavailable", type.name));
            return 0;
        }
        if (!plan) {
            for (var activation : root.packActivations(type)) {
                source.sendSystemMessage(Component.translatable(
                        "nekojs.command.packs.activation",
                        activation.selector(),
                        activation.activation(),
                        activation.version(),
                        Component.translatable("nekojs.command.packs.activation_" + activation.status().toLowerCase(Locale.ROOT)),
                        activation.reason() == null ? "" : activation.reason()));
            }
        }
        List<PackScriptView> entries;
        if (plan) {
            var view = root.packExecutionPlan(type);
            entries = view.entries();
            source.sendSystemMessage(Component.translatable("nekojs.command.packs.plan_header", type.name, entries.size()));
            view.blockedPacks().forEach((selector, reason) -> source.sendSystemMessage(
                    Component.translatable("nekojs.command.packs.blocked", selector, reason)));
            if (!view.orderWarning().isEmpty()) {
                source.sendSystemMessage(Component.translatable("nekojs.command.packs.order_warning", view.orderWarning()));
            }
        } else {
            var view = root.packRuntimeView(type);
            entries = view.entries();
            source.sendSystemMessage(Component.translatable("nekojs.command.packs.status_header", type.name,
                    view.generation(), entries.size(), Component.translatable(view.activeFailed()
                            ? "nekojs.command.packs.isolated" : "nekojs.command.packs.not_isolated")));
        }
        for (var entry : entries) {
            String outcomeKey = switch (entry.status()) {
                case READY -> "nekojs.command.packs.ready";
                case EXECUTED -> "nekojs.command.packs.executed";
                case SKIPPED -> "nekojs.command.packs.skipped";
                case FAILED -> "nekojs.command.packs.failed";
            };
            var reason = switch (entry.reason()) {
                case "disabled" -> Component.translatable("nekojs.command.packs.reason_disabled");
                case "mod_unavailable" -> Component.translatable("nekojs.command.packs.reason_mod");
                default -> Component.literal(entry.reason());
            };
            source.sendSystemMessage(Component.translatable("nekojs.command.packs.execution_entry", entry.scriptId(),
                    entry.selector(), entry.version(), Component.translatable(outcomeKey), reason, entry.source().toString()));
        }
        return 1;
    }

    private static void listPacks(CommandSourceStack source) {
        var registry = ScriptPackRegistry.get();
        registry.refreshLocalPacks();
        var all = registry.allPacks();
        if (all.isEmpty()) {
            source.sendSystemMessage(Component.translatable("nekojs.command.packs.empty"));
            return;
        }
        source.sendSystemMessage(Component.translatable("nekojs.command.packs.header", all.size()));
        for (var pack : all) {
            var intent = Component.translatable(pack.scope() == ScriptPackScope.SERVER_CACHE
                    ? "nekojs.command.packs.remote"
                    : pack.enabled() ? "nekojs.command.packs.enabled" : "nekojs.command.packs.disabled");
            source.sendSystemMessage(Component.translatable("nekojs.command.packs.entry",
                    pack.selector(), pack.version(), pack.name(), intent, pack.root().toString()));
        }
    }

    private static int togglePack(CommandSourceStack source, String id, boolean enabled) {
        var result = ScriptPackRegistry.get().setEnabled(id, enabled);
        if (!result.succeeded()) {
            String key = switch (result.status()) {
                case NOT_FOUND -> "nekojs.command.packs.not_found";
                case AMBIGUOUS -> "nekojs.command.packs.ambiguous";
                case READ_ONLY -> "nekojs.command.packs.read_only";
                case SAVE_FAILED -> "nekojs.command.packs.save_failed";
                case SAVED -> "nekojs.command.packs.saved";
            };
            source.sendFailure(Component.translatable(key, result.selector(), String.join(", ", result.matches())));
            return 0;
        }
        source.sendSystemMessage(Component.translatable("nekojs.command.packs.saved", result.selector(),
                Component.translatable(enabled ? "nekojs.command.packs.enabled" : "nekojs.command.packs.disabled")));
        return 1;
    }

    // ------------------------------------------------------------------
    //  reload / test
    // ------------------------------------------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> reloadCommand(
            Supplier<NekoRuntimeRoot> rootProvider,
            Consumer<Runnable> clientExecutor,
            Predicate<MinecraftServer> postServerReload) {
        LiteralArgumentBuilder<CommandSourceStack> reload = literal("reload")
                .executes(context -> reloadType(context.getSource(), ScriptType.SERVER, rootProvider.get(),
                        clientExecutor, postServerReload));
        for (ScriptType type : ScriptType.all()) {
            addReloadType(reload, type, rootProvider, clientExecutor, postServerReload);
        }
        return reload;
    }

    private static void addReloadType(LiteralArgumentBuilder<CommandSourceStack> reload, ScriptType type,
                                      Supplier<NekoRuntimeRoot> rootProvider, Consumer<Runnable> clientExecutor,
                                      Predicate<MinecraftServer> postServerReload) {
        reload.then(literal(type.name)
                .executes(context -> reloadType(context.getSource(), type, rootProvider.get(),
                        clientExecutor, postServerReload))
                .then(argument("file", greedyString())
                        .suggests(serverSuggestions((context, builder) -> suggestReloadFiles(type, builder)))
                        .executes(context -> reloadFile(context.getSource(), type,
                                getString(context, "file"), rootProvider.get(), clientExecutor))));
    }

    @FunctionalInterface
    private interface SuggestionGenerator {
        CompletableFuture<Suggestions> getSuggestions(CommandContext<?> context, SuggestionsBuilder builder)
                throws CommandSyntaxException;
    }

    private static SuggestionProvider<CommandSourceStack> serverSuggestions(SuggestionGenerator generator) {
//? if >=26.4 {
/*        return SuggestionProviders.serverOnly((server, context, builder) -> generator.getSuggestions(context, builder));
*///?} else {
        return generator::getSuggestions;
//?}
    }

    private static CompletableFuture<Suggestions> suggestReloadFiles(ScriptType type, SuggestionsBuilder builder) {
        String prefix = "nekojs reload " + type.name + " ";
        String input = builder.getInput();
        int commandStart = input.startsWith("/") ? 1 : 0;
        int fileStart = input.startsWith(prefix, commandStart) ? commandStart + prefix.length() : builder.getStart();
        String fileInput = input.substring(Math.min(fileStart, input.length())).replace('\\', '/');
        SuggestionsBuilder pathBuilder = builder.createOffset(fileStart);
        for (String suggestion : ScriptLocator.suggestScriptFiles(type, fileInput)) {
            pathBuilder.suggest(suggestion);
        }
        return pathBuilder.buildFuture();
    }

    private static int reloadType(CommandSourceStack source, ScriptType type, NekoRuntimeRoot root,
                                  Consumer<Runnable> clientExecutor,
                                  Predicate<MinecraftServer> postServerReload) {
        if (!canReloadHere(source, type)) {
            return 0;
        }
        if (root == null) {
            source.sendFailure(Component.literal("NekoJS runtime is not available."));
            return 0;
        }
        if (type == ScriptType.TEST) {
            return runTests(source, root);
        }
        try {
            if (type == ScriptType.CLIENT) {
                return scheduleClientReload(source, type, root, null, clientExecutor);
            }
            IRecipeManagerExtension.ReplayObservation replay = type == ScriptType.SERVER
                    ? RecipeReplayMonitor.observe(source.getServer()::getRecipeManager) : () -> false;
            NekoRuntimeRoot.ReloadResult reloadResult = root.reload(type);
            boolean recipeBroadcast = false;
            if (type == ScriptType.SERVER && reloadResult.success()) {
                StableCommandBridge.deactivateServer();
                boolean postReloadSucceeded = true;
                try {
                    recipeBroadcast = replay.succeeded();
                    // SERVER domain plans are committed with the generation before platform follow-up.
                    MinecraftServer server = source.getServer();
                    var packs = ScriptPackRegistry.get().allPacks();
                    var selection = ScriptPackDataManager.activateForServerChecked(server, packs);
                    if (!selection.success()) {
                        return reportPostReloadFailure(source, root, reloadResult, PostReloadStage.PACK_SELECTION, null);
                    }
                    boolean dataPacksReloaded = selection.reloadRequired();
                    if (!dataPacksReloaded) {
                        postReloadSucceeded = postServerReload.test(server);
                    } else {
                        // Native resource completion can hide a rejected candidate or a failing afterRecipes hook.
                        var resourceReplay = RecipeReplayMonitor.observe(server::getRecipeManager);
                        postReloadSucceeded = ScriptPackDataManager.reloadServerResources(server);
                        if (postReloadSucceeded && !resourceReplay.succeeded()) {
                            recipeBroadcast = false;
                        }
                    }
                } catch (Exception postReloadFailure) {
                    return reportPostReloadFailure(source, root, reloadResult,
                            PostReloadStage.PROCESSING, postReloadFailure);
                }
                if (!recipeBroadcast) {
                    return reportPostReloadFailure(source, root, reloadResult, PostReloadStage.RECIPE_REPLAY, null);
                }
                if (!postReloadSucceeded) {
                    return reportPostReloadFailure(source, root, reloadResult, PostReloadStage.PROCESSING, null);
                }
                reloadResult = ReloadChatFeedback.afterResourceReload(reloadResult, root.packRuntimeView(type).generation());
            }
            // Recipe reload has its own broadcast; report the committed generation as well.
            if (recipeBroadcast && source.getEntity() instanceof ServerPlayer && reloadResult.cleanupFailures().isEmpty()) {
                refreshOpenErrorDashboard(source, root.errors());
                source.sendSystemMessage(Component.literal(
                        RuntimeCommandResultFormatter.reloadResult(reloadResult, root.isActiveFailed(type))));
                return 1;
            }
            return reportReloadResult(source, root, reloadResult);
        } catch (NekoReloadException e) {
            return reportReloadFailure(source, root, type, "Reloading " + type.name + " scripts failed", e);
        } catch (Exception e) {
            return reportFatalFailure(source, "Reloading " + type.name + " scripts failed fatally",
                    "Reloading NekoJS " + type.name + " scripts failed fatally.", e);
        }
    }

    private static int runTests(CommandSourceStack source, NekoRuntimeRoot root) {
        if (!canReloadHere(source, ScriptType.TEST)) {
            return 0;
        }
        if (root == null) {
            source.sendFailure(Component.literal("NekoJS runtime is not available."));
            return 0;
        }
        try {
            NekoRuntimeRoot.TestRunResult result = root.runTests();
            Component message = Component.translatable(RuntimeCommandResultFormatter.testResultKey(result),
                    RuntimeCommandResultFormatter.testResultArguments(result));
            if (!RuntimeCommandResultFormatter.testExecutionSucceeded(result)) {
                source.sendFailure(message);
                return 0;
            }
            sendReloadResult(source, root, message);
            return 1;
        } catch (NekoReloadException e) {
            return reportReloadFailure(source, root, ScriptType.TEST, "Running test scripts failed", e);
        } catch (Exception e) {
            return reportFatalFailure(source, "Running test scripts failed fatally",
                    "Running NekoJS test scripts failed fatally.", e);
        }
    }

    private static int scheduleClientReload(CommandSourceStack source, ScriptType type,
                                            NekoRuntimeRoot root, String filePath,
                                            Consumer<Runnable> clientExecutor) {
        source.sendSystemMessage(Component.literal(filePath == null
                ? "NekoJS CLIENT reload scheduled on the client thread."
                : "NekoJS CLIENT script " + filePath + " reload scheduled on the client thread."));
        clientExecutor.accept(() -> {
            try {
                NekoRuntimeRoot.ReloadResult result = filePath == null
                        ? root.reload(type)
                        : root.reloadFile(type, Path.of(filePath),
                                scriptId -> StableCommandBridge.deactivateScript(type, scriptId));
                if (filePath == null && result.success()) {
                    StableCommandBridge.deactivateClient();
                }
                source.getServer().execute(() -> reportReloadResult(source, root, result));
            } catch (NekoReloadException e) {
                source.getServer().execute(() -> reportReloadFailure(
                        source, root, type, "Reloading " + type.name + " scripts failed", e));
            } catch (Exception e) {
                source.getServer().execute(() -> reportFatalFailure(
                        source, "Reloading " + type.name + " scripts failed fatally",
                        "Reloading NekoJS " + type.name + " scripts failed fatally.", e));
            }
        });
        return 1;
    }

    private static int reportReloadFailure(CommandSourceStack source, NekoRuntimeRoot root,
                                           ScriptType type, String logMessage, NekoReloadException e) {
        NekoJS.LOGGER.error(logMessage, e);
        boolean isolated = root.isActiveFailed(type);
        source.sendFailure(source.getEntity() instanceof ServerPlayer
                ? ReloadChatFeedback.failure(e.report(), isolated)
                : Component.literal(RuntimeCommandResultFormatter.reloadFailure(e.report(), isolated)));
        return 0;
    }

    private static int reportFatalFailure(CommandSourceStack source, String logMessage,
                                          String userMessage, Exception e) {
        NekoJS.LOGGER.error(logMessage, e);
        source.sendFailure(Component.literal(userMessage));
        return 0;
    }

    private static int reportPostReloadFailure(CommandSourceStack source, NekoRuntimeRoot root,
                                               NekoRuntimeRoot.ReloadResult result,
                                               PostReloadStage stage, Exception failure) {
        result = ReloadChatFeedback.afterResourceReload(result, root.packRuntimeView(result.type()).generation());
        refreshOpenErrorDashboard(source, root.errors());
        if (failure != null) {
            NekoJS.LOGGER.warn("[NEKO-1022] SERVER generation {} committed but {} failed",
                    result.generation(), stage.description, failure);
        }
        source.sendFailure(source.getEntity() instanceof ServerPlayer
                ? ReloadChatFeedback.postFailure(result, stage)
                : Component.literal(RuntimeCommandResultFormatter.postReloadFailure(result, stage.description, failure)));
        return 0;
    }

    private static int reportReloadResult(CommandSourceStack source, NekoRuntimeRoot root,
                                          NekoRuntimeRoot.ReloadResult result) {
        String message = RuntimeCommandResultFormatter.reloadResult(
                result, root.isActiveFailed(result.type()));
        if (!result.success()) {
            source.sendFailure(Component.literal(message));
            return 0;
        }
        if (!result.cleanupFailures().isEmpty()) {
            refreshOpenErrorDashboard(source, root.errors());
            source.sendSystemMessage(source.getEntity() instanceof ServerPlayer
                    ? ReloadChatFeedback.cleanupWarning(result) : Component.literal(message));
            return 1;
        }
        sendReloadResult(source, root, message);
        return 1;
    }

    private static int reloadFile(CommandSourceStack source, ScriptType type, String filePath,
                                  NekoRuntimeRoot root, Consumer<Runnable> clientExecutor) {
        if (!canReloadHere(source, type)) {
            return 0;
        }
        if (root == null) {
            source.sendFailure(Component.literal("NekoJS runtime is not available."));
            return 0;
        }
        if (type == ScriptType.CLIENT) {
            return scheduleClientReload(source, type, root, filePath, clientExecutor);
        }
        source.sendSystemMessage(Component.literal("Reloading NekoJS " + type.name + " script " + filePath + "..."));
        try {
            NekoRuntimeRoot.ReloadResult result = root.reloadFile(type, Path.of(filePath),
                    scriptId -> StableCommandBridge.deactivateScript(type, scriptId));
            return reportReloadResult(source, root, result);
        } catch (NekoReloadException e) {
            return reportReloadFailure(source, root, type,
                    "Reloading " + type.name + " script file " + filePath + " failed", e);
        } catch (Exception e) {
            return reportFatalFailure(source,
                    "Reloading " + type.name + " script file " + filePath + " failed fatally",
                    "Reloading NekoJS " + type.name + " script file failed fatally.", e);
        }
    }

    private static boolean canReloadHere(CommandSourceStack source, ScriptType type) {
        if (source.getServer() == null) {
            source.sendFailure(Component.literal("NekoJS lifecycle commands require a server command source."));
            return false;
        }
        if (type == ScriptType.STARTUP) {
            source.sendFailure(Component.literal(
                    "STARTUP scripts cannot be reloaded from a runtime command; restart the game/loader."));
            return false;
        }
        if (type == ScriptType.CLIENT && !Platform.isClient()) {
            source.sendFailure(Component.literal("Client script reload is only available in an integrated client runtime."));
            return false;
        }
        return true;
    }

    private static List<ErrorSummaryDTO> errorSnapshot(NekoRuntimeRoot.ErrorSnapshot snapshot) {
        // Keeps the current packet shape and maps each frozen diagnostic record exactly once.
        return snapshot.errors().stream()
                .map(err -> err.diagnostic().toErrorSummary(
                        err.getOccurrenceCount(),
                        err.getDisplayPath(),
                        err.getErrorMessage(),
                        err.getFullDetailText()
                )).toList();
    }

    private static void refreshOpenErrorDashboard(CommandSourceStack source, NekoRuntimeRoot.ErrorSnapshot snapshot) {
        if (source.getEntity() instanceof ServerPlayer player) {
            PlayPacketDispatchers.get().sendToPlayer(player, new ShowErrorListPacket(errorSnapshot(snapshot), false));
        }
    }

    private static void sendReloadResult(CommandSourceStack source, NekoRuntimeRoot root, String successMessage) {
        sendReloadResult(source, root, Component.literal(successMessage));
    }

    private static void sendReloadResult(CommandSourceStack source, NekoRuntimeRoot root, Component successMessage) {
        NekoRuntimeRoot.ErrorSnapshot errors = root.errors();
        refreshOpenErrorDashboard(source, errors);
        int count = errors.count();
        if (count > 0) {
            // Fold the remaining error count into the same clickable message so no separate warning line is appended.
            // Player-run SERVER reloads report separately through the RecipeManagerMixin broadcast.
            MutableComponent message = successMessage.copy().append(" (" + count + " error(s) remain)")
                    .withStyle(style -> style
//? if >=26 {
                            .withHoverEvent(new HoverEvent.ShowText(Component.translatable("nekojs.error.tracker.hover_hint")))
                            .withClickEvent(new ClickEvent.RunCommand("/nekojs view_all_errors"))
//?} else {
                            /*.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.translatable("nekojs.error.tracker.hover_hint")))
                            .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/nekojs view_all_errors"))
*///?}
                    );
            source.sendSuccess(() -> message, false);
        } else {
            source.sendSuccess(() -> successMessage.copy().append(" - no errors."), false);
        }
    }

    // ------------------------------------------------------------------
    //  probe
    // ------------------------------------------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> probeCommand(Supplier<NekoRuntimeRoot> rootProvider) {
        LiteralArgumentBuilder<CommandSourceStack> probe = literal("probe")
                .executes(context -> runSelectedProbe(context.getSource(), rootProvider,
                        backends -> ProbeCoordinator.select(backends, null, null)));
        probe.then(literal("all")
                .executes(context -> runSelectedProbe(context.getSource(), rootProvider, ProbeCoordinator::selectAll)));
        probe.then(literal("list")
                .executes(context -> listProbeBackends(context.getSource())));
        probe.then(literal("reload")
                .executes(context -> reloadProbeConfig(context.getSource())));
        // reset_config: deletes backend-managed editor configs (jsconfig/pyrightconfig/snippets) while keeping
        // shared .vscode/settings.json and user content, rebuilds factory defaults, and immediately runs probe.
        probe.then(literal("reset_config")
                .executes(context -> runSelectedProbe(context.getSource(), rootProvider,
                        backends -> ProbeCoordinator.select(backends, null, null).withEditorReset())));
        probe.then(literal("enable")
                .executes(context -> enableProbe(context.getSource())));
        probe.then(literal("disable")
                .executes(context -> disableProbe(context.getSource())));
        probe.then(argument("language", word())
                .suggests(serverSuggestions((context, builder) -> suggestProbeLanguages(builder)))
                .executes(context -> {
                    String language = getString(context, "language");
                    return runSelectedProbe(context.getSource(), rootProvider,
                            backends -> ProbeCoordinator.select(backends, language, null));
                })
                .then(argument("name", word())
                        .suggests(serverSuggestions((context, builder) -> suggestProbeBackendNames(
                                getString(context, "language"), builder)))
                        .executes(context -> {
                            String language = getString(context, "language");
                            String name = getString(context, "name");
                            return runSelectedProbe(context.getSource(), rootProvider,
                                    backends -> ProbeCoordinator.select(backends, language, name));
                        })));
        return probe;
    }

    private static int runSelectedProbe(CommandSourceStack source,
                                        Supplier<NekoRuntimeRoot> rootProvider,
                                        Function<ProbeBackendSelector, ProbeCoordinator.Request> requestBuilder) {
        NekoRuntimeRoot root = rootProvider.get();
        if (root == null) {
            source.sendFailure(Component.literal("NekoJS runtime is not available."));
            return 0;
        }
        return runProbe(source, root, requestBuilder.apply(root.probeBackends()));
    }

    private static int runProbe(CommandSourceStack source, NekoRuntimeRoot root, ProbeCoordinator.Request request) {
        String problem = request.problem();
        if (problem != null) {
            source.sendFailure(Component.literal(problem));
            return 0;
        }
        List<ProbeBackend> backends = request.backends();
        if (backends.isEmpty()) {
            source.sendFailure(Component.literal("No probe backend matched. Use /nekojs probe list."));
            return 0;
        }
        String names = backends.stream()
                .map(b -> b.languageId() + ":" + b.name())
                .collect(Collectors.joining(", "));
        source.sendSystemMessage(Component.literal("Generating probe (" + names + ")..."));

        final NekoScriptCatalogSnapshot snapshot;
        try {
            snapshot = NekoScriptCatalog.snapshot(NekoRuntimeAccess.get());
        } catch (Exception e) {
            NekoJS.LOGGER.error("Probe generation failed", e);
            source.sendFailure(Component.literal("Probe generation failed: " + e.getMessage()));
            return 0;
        }

        MinecraftServer server = source.getServer();
        if (server == null) {
            try {
                return reportProbeResults(source, ProbeCoordinator.run(snapshot, request)) ? 1 : 0;
            } catch (Exception e) {
                NekoJS.LOGGER.error("Probe generation failed", e);
                source.sendFailure(Component.literal("Probe generation failed: " + e.getMessage()));
                return 0;
            }
        }

        ProbeCoordinator.runAsync(snapshot, request, server::execute,
                        () -> !server.isStopped() && !root.globalState().isClosed())
                .whenComplete((results, error) -> server.execute(() -> {
                    if (!server.isSameThread() || server.isStopped() || root.globalState().isClosed()) return;
                    if (error != null) {
                        Throwable cause = error instanceof CompletionException ce && ce.getCause() != null
                                ? ce.getCause() : error;
                        NekoJS.LOGGER.error("Probe generation failed", cause);
                        source.sendFailure(Component.literal("Probe generation failed: " + cause.getMessage()));
                        return;
                    }
                    reportProbeResults(source, results);
                }));
        return 1;
    }

    private static boolean reportProbeResults(CommandSourceStack source, List<ProbeBackend.GenerateResult> results) {
        boolean allOk = true;
        int totalFiles = 0;
        long maxMs = 0;
        for (ProbeBackend.GenerateResult r : results) {
            if (r.success()) {
                totalFiles += r.filesGenerated();
                maxMs = Math.max(maxMs, r.durationMs());
                for (String w : r.warnings()) {
                    source.sendSystemMessage(Component.literal("  warning: " + w));
                }
            } else {
                allOk = false;
                source.sendFailure(Component.literal("  backend failed: " + r.message()));
            }
        }
        if (allOk) {
            final int tf = totalFiles;
            final long ms = maxMs;
            source.sendSuccess(() -> Component.literal(
                    "Probe generated: " + tf + " files in " + ms + "ms"), false);
            // Display output directories relative to the game directory so users can find generated files quickly.
            String dirs = results.stream()
                    .map(ProbeBackend.GenerateResult::outputDir)
                    .filter(Objects::nonNull)
                    .map(d -> {
                        try {
                            return NekoJSPaths.get().gameDir().relativize(d).toString();
                        } catch (IllegalArgumentException e) {
                            return d.toString();
                        }
                    })
                    .distinct()
                    .collect(Collectors.joining(", "));
            if (!dirs.isEmpty()) {
                source.sendSystemMessage(Component.literal("  Output: " + dirs));
            }
        }
        return allOk;
    }

    private static int listProbeBackends(CommandSourceStack source) {
        var entries = ProbeBackendRegistry.get().registrars();
        if (entries.isEmpty()) {
            source.sendSystemMessage(Component.literal("No probe backends registered."));
        } else {
            source.sendSystemMessage(Component.literal("Registered probe backends:"));
            for (String e : entries) {
                source.sendSystemMessage(Component.literal("  - " + e));
            }
        }
        return 1;
    }

    private static int reloadProbeConfig(CommandSourceStack source) {
        ProbeCoordinator.reloadConfig();
        source.sendSuccess(() -> Component.literal("Probe config (probe.toml) reloaded."), false);
        return 1;
    }

    /// `/nekojs probe enable`: enables probe at runtime and persists the toggle via `ProbeCoordinator.setEnabled`.
    private static int enableProbe(CommandSourceStack source) {
        ProbeCoordinator.setEnabled(true);
        source.sendSuccess(() -> Component.literal("Probe enabled."), false);
        return 1;
    }

    /// `/nekojs probe disable`: disables probe at runtime.
    private static int disableProbe(CommandSourceStack source) {
        ProbeCoordinator.setEnabled(false);
        source.sendSuccess(() -> Component.literal("Probe disabled."), false);
        return 1;
    }

    private static CompletableFuture<Suggestions> suggestProbeLanguages(SuggestionsBuilder builder) {
        for (String lang : ProbeBackendSelector.languageSuggestions()) {
            builder.suggest(lang);
        }
        return builder.buildFuture();
    }

    private static CompletableFuture<Suggestions> suggestProbeBackendNames(String languageId, SuggestionsBuilder builder) {
        if (languageId != null && !languageId.isBlank()) {
            for (ProbeBackend b : ProbeBackendSelector.nameSuggestions(languageId)) {
                builder.suggest(b.name());
            }
        }
        return builder.buildFuture();
    }
}
