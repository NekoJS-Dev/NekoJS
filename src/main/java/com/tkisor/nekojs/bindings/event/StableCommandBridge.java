package com.tkisor.nekojs.bindings.event;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
//? if >=26.4 {
/*import static net.minecraft.commands.arguments.StringArgument.getString;
import static net.minecraft.commands.arguments.StringArgument.greedyString;
*///?} else {
import static com.mojang.brigadier.arguments.StringArgumentType.getString;
import static com.mojang.brigadier.arguments.StringArgumentType.greedyString;
//?}
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.StableCommandContext;
import com.tkisor.nekojs.api.event.StableCommandRegistrar;
import com.tkisor.nekojs.script.ScriptContextRegistry;
import com.tkisor.nekojs.script.ScriptManager;
import com.tkisor.nekojs.script.ScriptOwner;
import com.tkisor.nekojs.script.ScriptScope;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.ToIntFunction;

/// Bridges portable [StableCommandRegistrationEvent] registrations onto Brigadier dispatchers.
public final class StableCommandBridge {
    // Brigadier owns the slots. A handler can refer back to the dispatcher through its guest Context.
    private static final Map<CommandDispatcher<?>, Map<SlotKey, WeakReference<Slot>>> SLOTS = new WeakHashMap<>();
    private static final Set<Slot> SERVER_SLOTS = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<Slot> CLIENT_SLOTS = Collections.newSetFromMap(new WeakHashMap<>());

    private StableCommandBridge() {}

    private record SlotKey(ScriptType type, String name) {}

    private record Binding(ScriptOwner owner, ToIntFunction<StableCommandContext> handler) {
        boolean isActive() {
            return owner == null || (owner.isActive() && !ScriptManager.isContextDead(owner.context()));
        }
    }

    /// Dynamic command slot read by Brigadier `requires` and `executes` lambdas so permission
    /// changes and script reloads take effect immediately without relying on Brigadier node merging.
    public static final class Slot {
        private volatile int permissionLevel;
        private volatile Binding binding;
        private ScriptScope.Registration cleanup;
        private long revision;

        private Slot() {}

        // All mutations run under SLOTS. A close action may already be queued when we detach it.
        private void update(int permissionLevel, Binding next, WeakReference<Slot> reference) {
            deactivate();
            this.permissionLevel = permissionLevel;
            binding = next;
            long expected = ++revision;
            if (next.owner != null) {
                cleanup = next.owner.scope().onClose(() -> expire(reference, expected));
            }
        }

        private static void expire(WeakReference<Slot> reference, long expected) {
            synchronized (SLOTS) {
                Slot slot = reference.get();
                if (slot != null && slot.revision == expected) slot.deactivate();
            }
        }

        private void deactivate() {
            binding = null;
            if (cleanup != null) {
                cleanup.detach();
                cleanup = null;
            }
        }

        /// Returns whether this slot is active for the current script generation.
        public boolean isActive() {
            Binding current = binding;
            return current != null && current.isActive();
        }

        /// Returns the current required Minecraft permission level.
        public int permissionLevel() {
            return permissionLevel;
        }

        /// Executes the active command handler, returning `0` if this slot has been deactivated.
        public int execute(StableCommandContext context) {
            Binding current = binding;
            if (current == null) return 0;
            if (current.owner == null) return current.handler.applyAsInt(context);
            return current.owner.invokeInt(() -> current.handler.applyAsInt(context));
        }
    }

    /// Creates a [StableCommandRegistrar] targeting a server `CommandSourceStack` Brigadier dispatcher.
    public static StableCommandRegistrar serverRegistrar(CommandDispatcher<CommandSourceStack> dispatcher) {
        return registrar(dispatcher, false);
    }

    /// Creates a [StableCommandRegistrar] targeting a client `CommandSourceStack` Brigadier dispatcher.
    public static StableCommandRegistrar clientRegistrar(CommandDispatcher<CommandSourceStack> dispatcher) {
        return registrar(dispatcher, true);
    }

    private static StableCommandRegistrar registrar(CommandDispatcher<CommandSourceStack> dispatcher, boolean client) {
        Objects.requireNonNull(dispatcher, "dispatcher");
        return (name, permissionLevel, handler) -> {
            Slot slot = client ? acquireClientSlot(dispatcher, name, permissionLevel, handler)
                    : acquireServerSlot(dispatcher, name, permissionLevel, handler);
            if (slot == null) {
                return;
            }
            LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal(name)
//? if >=26.4 {
/*                    .requires(Commands.hasPermission(new SlotPermissionCheck(slot)))
*///?} else {
                    .requires(source -> slot.isActive() && hasPermission(source, slot.permissionLevel()))
//?}
                    .executes(ctx -> slot.execute(new SourceStackContext(ctx.getSource(), "")))
                    .then(Commands.argument("args", greedyString())
                            .executes(ctx -> slot.execute(new SourceStackContext(
                                    ctx.getSource(),
                                    getString(ctx, "args")))));
            dispatcher.register(root);
        };
    }

    /// Returns a greedy-string argument compatible with the current Minecraft version's command API.
    public static ArgumentType<String> greedyStringArgument() {
        return greedyString();
    }

    /// Reads a string argument value from the given Brigadier command context.
    public static String getStringArgument(CommandContext<?> context, String name) {
        return getString(context, name);
    }

    /// Acquires or updates the dynamic server [Slot] for `(dispatcher, name)`.
    /// Returns the newly created [Slot] when the caller must register a Brigadier node, or `null`
    /// when the slot was updated in place or the calling script is inactive or in the wrong domain.
    public static Slot acquireServerSlot(
            CommandDispatcher<?> dispatcher,
            String name,
            int permissionLevel,
            ToIntFunction<StableCommandContext> handler) {
        return acquireSlot(dispatcher, name, permissionLevel, handler, ScriptType.SERVER);
    }

    /// Acquires or updates the dynamic client [Slot] for `(dispatcher, name)`.
    /// Returns the newly created [Slot] when the caller must register a Brigadier node, or `null`
    /// when the slot was updated in place or the calling script is inactive or in the wrong domain.
    public static Slot acquireClientSlot(
            CommandDispatcher<?> dispatcher,
            String name,
            int permissionLevel,
            ToIntFunction<StableCommandContext> handler) {
        return acquireSlot(dispatcher, name, permissionLevel, handler, ScriptType.CLIENT);
    }

    private static Slot acquireSlot(
            CommandDispatcher<?> dispatcher,
            String name,
            int permissionLevel,
            ToIntFunction<StableCommandContext> handler,
            ScriptType scriptType) {
        Objects.requireNonNull(dispatcher, "dispatcher");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(handler, "handler");
        var context = ScriptContextRegistry.currentContext();
        if (context != null && ScriptContextRegistry.scriptTypeOf(context) != scriptType) return null;
        var next = new Binding(context == null ? null : ScriptOwner.capture(scriptType, context), handler);
        if (!next.isActive()) return null;
        synchronized (SLOTS) {
            var byName = SLOTS.computeIfAbsent(dispatcher, ignored -> new HashMap<>());
            SlotKey key = new SlotKey(scriptType, name);
            var reference = byName.get(key);
            Slot slot = reference == null ? null : reference.get();
            boolean created = slot == null;
            if (created) {
                slot = new Slot();
                reference = new WeakReference<>(slot);
                byName.put(key, reference);
                (scriptType == ScriptType.CLIENT ? CLIENT_SLOTS : SERVER_SLOTS).add(slot);
            }
            slot.update(permissionLevel, next, reference);
            return created ? slot : null;
        }
    }

    /// Deactivates every stable command slot bound to `dispatcher` before a new registration round.
    public static void deactivateDispatcher(CommandDispatcher<?> dispatcher) {
        if (dispatcher == null) {
            return;
        }
        synchronized (SLOTS) {
            var byName = SLOTS.get(dispatcher);
            if (byName != null) {
                byName.values().forEach(reference -> {
                    Slot slot = reference.get();
                    if (slot != null) slot.deactivate();
                });
            }
        }
    }

    /// Deactivates all live server-scoped stable command slots across active dispatchers.
    public static void deactivateServer() {
        synchronized (SLOTS) {
            SERVER_SLOTS.forEach(Slot::deactivate);
        }
    }

    /// Deactivates all live client-scoped stable command slots across active and copied dispatchers.
    public static void deactivateClient() {
        synchronized (SLOTS) {
            CLIENT_SLOTS.forEach(Slot::deactivate);
        }
    }

    /// Deactivates stable commands owned by one script entry without affecting other entries or domains.
    public static void deactivateScript(ScriptType scriptType, String scriptId) {
        if (scriptType == null || scriptId == null) {
            return;
        }
        Set<Slot> slots = scriptType == ScriptType.CLIENT ? CLIENT_SLOTS
                : scriptType == ScriptType.SERVER ? SERVER_SLOTS : Set.of();
        synchronized (SLOTS) {
            slots.forEach(slot -> {
                Binding current = slot.binding;
                if (current != null && current.owner != null && scriptId.equals(current.owner.scriptId())) {
                    slot.deactivate();
                }
            });
        }
    }

    /// Checks whether `source` satisfies the requested Minecraft permission level.
    public static boolean hasPermission(CommandSourceStack source, int level) {
        if (level <= 0) return true;
        if (source == null) return false;
//? if >=26 {
        return hasPermission(source.permissions(), level);
//?} else {
        /*return source.hasPermission(level);*/
//?}
    }

//? if >=26 {
    /// Checks whether a 26.x `PermissionSet` satisfies the requested Minecraft permission level.
    public static boolean hasPermission(net.minecraft.server.permissions.PermissionSet permissions, int level) {
        if (level <= 0) return true;
        if (permissions == null) return false;
        return switch (level) {
            case 1 -> permissions.hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_MODERATOR);
            case 2 -> permissions.hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);
            case 3 -> permissions.hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_ADMIN);
            case 4 -> permissions.hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_OWNER);
            default -> false;
        };
    }
//?}

//? if >=26.4 {
/*    private record SlotPermissionCheck(Slot slot) implements net.minecraft.server.permissions.PermissionCheck {
        @Override
        public boolean check(net.minecraft.server.permissions.PermissionSet permissions) {
            return slot.isActive() && hasPermission(permissions, slot.permissionLevel());
        }

        @Override
        public com.mojang.serialization.MapCodec<? extends net.minecraft.server.permissions.PermissionCheck> codec() {
            throw new UnsupportedOperationException("NekoJS dynamic command permission checks are not serializable");
        }
    }
*///?}

    private record SourceStackContext(CommandSourceStack source, String args) implements StableCommandContext {
        @Override
        public String sourceName() {
            String name = source == null ? null : source.getTextName();
            return name == null ? "" : name;
        }

        @Override
        public boolean isPlayer() {
            return source != null && source.getEntity() instanceof Player;
        }

        @Override
        public boolean hasPermission(int level) {
            return StableCommandBridge.hasPermission(source, level);
        }

        @Override
        public void reply(String message) {
            if (source != null) {
                source.sendSuccess(() -> Component.literal(Objects.requireNonNullElse(message, "")), false);
            }
        }

        @Override
        public void fail(String message) {
            if (source != null) {
                source.sendFailure(Component.literal(Objects.requireNonNullElse(message, "")));
            }
        }
    }
}
