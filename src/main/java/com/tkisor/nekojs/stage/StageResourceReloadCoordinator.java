package com.tkisor.nekojs.stage;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.pack.PackActivationCoordinator;
import net.minecraft.core.RegistryAccess;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ReloadableServerResources;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.crafting.RecipeManager;
import org.jetbrains.annotations.Nullable;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/// Coordinates native resource-reload attempts with transactional NekoJS server script and stage
/// candidate preparation, activation, and abort cleanup.
final class StageResourceReloadCoordinator {

    record IncomingResources(RecipeManager recipes, RegistryAccess registries) {
    }

    private static final class ResourceAttempt {
        final ResourceManager source;
        final ReloadableServerResources incoming;
        final Executor apply;
        final RegistryAccess registries;
        @Nullable PackActivationCoordinator.PreparedReload pending;
        boolean rejected;

        ResourceAttempt(
                ResourceManager source,
                ReloadableServerResources incoming,
                Executor apply,
                RegistryAccess registries
        ) {
            this.source = source;
            this.incoming = incoming;
            this.apply = apply;
            this.registries = registries;
        }
    }

    private @Nullable NekoRuntimeRoot reloadRoot;
    private final Map<ResourceManager, ResourceAttempt> resourceAttempts = new IdentityHashMap<>();
    private final Map<ReloadableServerResources, ResourceAttempt> incomingAttempts = new IdentityHashMap<>();
    private final ThreadLocal<IncomingResources> incomingResources = new ThreadLocal<>();

    void bindReloadRoot(NekoRuntimeRoot root) {
        this.reloadRoot = root;
    }

    @Nullable NekoRuntimeRoot reloadRoot() {
        return this.reloadRoot;
    }

    @Nullable IncomingResources currentIncomingResources() {
        return this.incomingResources.get();
    }

    synchronized void trackResourceAttempt(
            ResourceManager source,
            ReloadableServerResources incoming,
            Executor apply,
            RegistryAccess registries
    ) {
        var attempt = new ResourceAttempt(source, incoming, apply, registries);
        this.resourceAttempts.put(source, attempt);
        this.incomingAttempts.put(incoming, attempt);
    }

    void dispatchResourceScripts(
            ReloadableServerResources incoming,
            Consumer<PackActivationCoordinator.PreparedReload> dispatch
    ) {
        ResourceAttempt attempt;
        synchronized (this) {
            attempt = this.incomingAttempts.get(incoming);
        }
        Runnable action = () -> {
            try {
                PackActivationCoordinator.PreparedReload pending = prepareResourceScripts(incoming);
                if (pending != null && !pending.prepared()) {
                    NekoJS.LOGGER.error(
                            "[NEKO-4071] Native reload could not prepare a script candidate: {}",
                            pending.commit().failure()
                    );
                    rejectResourceScripts(incoming);
                    return;
                }
                dispatch.accept(pending);
            } catch (Exception failure) {
                rejectResourceScripts(incoming);
                NekoJS.LOGGER.error(
                        "[NEKO-4071] Native reload script candidate rejected during resource preparation",
                        failure
                );
            }
        };
        if (attempt != null && attempt.apply instanceof MinecraftServer server && !server.isSameThread()) {
            server.submit(action).join();
        } else {
            action.run();
        }
    }

    void abortResourceLoad(ResourceManager source) {
        ResourceAttempt attempt;
        synchronized (this) {
            attempt = this.resourceAttempts.get(source);
        }
        if (attempt != null) {
            abortResourceBinding(attempt.incoming);
        }
    }

    void abortResourceBinding(ReloadableServerResources incoming) {
        ResourceAttempt attempt = takeResourceAttempt(incoming);
        if (attempt != null && attempt.pending != null) {
            attempt.pending.close();
        }
    }

    boolean finishResourceScripts(
            ReloadableServerResources incoming,
            RecipeManager manager,
            @Nullable MinecraftServer server,
            Consumer<RecipeManager> restoreAcceptedRecipes
    ) {
        ResourceAttempt attempt = takeResourceAttempt(incoming);
        NekoRuntimeRoot root = this.reloadRoot;
        if (root == null) {
            return false;
        }
        if (server == null ? attempt == null : !server.isSameThread() || server.getRecipeManager() != manager) {
            if (attempt != null && attempt.pending != null) {
                attempt.pending.close();
            }
            return true;
        }
        if (attempt != null && attempt.rejected) {
            restoreAcceptedRecipes.accept(manager);
            return true;
        }
        try (var pending = attempt != null && attempt.pending != null ? attempt.pending
                : root.prepareServerResourceScripts()) {
            this.incomingResources.set(new IncomingResources(manager,
                    attempt != null ? attempt.registries : server.registryAccess()));
            try {
                var result = root.commitServerResourceScripts(pending);
                if (result.success()) {
                    return true;
                }
                NekoJS.LOGGER.error(
                        "[NEKO-4071] Native resources were installed but the NekoJS script and Stage candidate was rejected: {}",
                        result.failure()
                );
            } finally {
                this.incomingResources.remove();
            }
        } catch (Exception failure) {
            NekoJS.LOGGER.error(
                    "[NEKO-4071] Native resources were installed but NekoJS could not activate the Stage candidate",
                    failure
            );
        }
        restoreAcceptedRecipes.accept(manager);
        return true;
    }

    void closeResourceAttempts() {
        List<ReloadableServerResources> resources;
        synchronized (this) {
            resources = List.copyOf(this.incomingAttempts.keySet());
        }
        resources.forEach(this::abortResourceBinding);
    }

    private @Nullable PackActivationCoordinator.PreparedReload prepareResourceScripts(
            ReloadableServerResources incoming
    ) {
        ResourceAttempt attempt;
        synchronized (this) {
            attempt = this.incomingAttempts.get(incoming);
        }
        if (attempt == null || this.reloadRoot == null) {
            return null;
        }
        PackActivationCoordinator.PreparedReload pending = this.reloadRoot.prepareServerResourceScripts();
        synchronized (this) {
            if (this.incomingAttempts.get(incoming) == attempt && attempt.pending == null && !attempt.rejected) {
                attempt.pending = pending;
                return pending;
            }
        }
        pending.close();
        return null;
    }

    private void rejectResourceScripts(ReloadableServerResources incoming) {
        PackActivationCoordinator.PreparedReload pending;
        synchronized (this) {
            var attempt = this.incomingAttempts.get(incoming);
            if (attempt == null) {
                return;
            }
            attempt.rejected = true;
            pending = attempt.pending;
            attempt.pending = null;
        }
        if (pending != null) {
            pending.close();
        }
    }

    private synchronized @Nullable ResourceAttempt takeResourceAttempt(ReloadableServerResources incoming) {
        ResourceAttempt attempt = this.incomingAttempts.remove(incoming);
        if (attempt != null) {
            this.resourceAttempts.remove(attempt.source, attempt);
        }
        return attempt;
    }
}
