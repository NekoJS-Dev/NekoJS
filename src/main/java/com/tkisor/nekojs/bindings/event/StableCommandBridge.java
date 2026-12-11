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
import com.tkisor.nekojs.api.event.StableCommandContext;
import com.tkisor.nekojs.api.event.StableCommandRegistrar;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.ToIntFunction;

/// Bridges portable [StableCommandRegistrationEvent] registrations onto Brigadier dispatchers.
public final class StableCommandBridge {
    private static final Map<CommandDispatcher<?>, Map<String, Slot>> SLOTS = new WeakHashMap<>();
    private static final Set<Slot> SERVER_SLOTS = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<Slot> CLIENT_SLOTS = Collections.newSetFromMap(new WeakHashMap<>());

    private StableCommandBridge() {}

    /// Dynamic command slot read by Brigadier `requires` and `executes` lambdas so permission
    /// changes and script reloads take effect immediately without relying on Brigadier node merging.
    public static final class Slot {
        private volatile int permissionLevel;
        private volatile ToIntFunction<StableCommandContext> handler;
        private volatile boolean active;

        private Slot() {}

        void update(int permissionLevel, ToIntFunction<StableCommandContext> handler) {
            this.permissionLevel = permissionLevel;
            this.handler = Objects.requireNonNull(handler, "handler");
            this.active = true;
        }

        void deactivate() {
            this.active = false;
            this.handler = null;
        }

        /// Returns whether this slot is active for the current script generation.
        public boolean isActive() {
            return active;
        }

        /// Returns the current required Minecraft permission level.
        public int permissionLevel() {
            return permissionLevel;
        }

        /// Executes the active command handler, returning `0` if this slot has been deactivated.
        public int execute(StableCommandContext context) {
            ToIntFunction<StableCommandContext> current = handler;
            if (!active || current == null) {
                return 0;
            }
            return current.applyAsInt(context);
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
            Slot slot = client
                    ? acquireClientSlot(dispatcher, name, permissionLevel, handler)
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
    /// when an existing node's slot was updated in place.
    public static Slot acquireServerSlot(
            CommandDispatcher<?> dispatcher,
            String name,
            int permissionLevel,
            ToIntFunction<StableCommandContext> handler) {
        return acquireSlot(dispatcher, name, permissionLevel, handler, SERVER_SLOTS);
    }

    /// Acquires or updates the dynamic client [Slot] for `(dispatcher, name)`.
    /// Returns the newly created [Slot] when the caller must register a Brigadier node, or `null`
    /// when an existing node's slot was updated in place.
    public static Slot acquireClientSlot(
            CommandDispatcher<?> dispatcher,
            String name,
            int permissionLevel,
            ToIntFunction<StableCommandContext> handler) {
        return acquireSlot(dispatcher, name, permissionLevel, handler, CLIENT_SLOTS);
    }

    private static Slot acquireSlot(
            CommandDispatcher<?> dispatcher,
            String name,
            int permissionLevel,
            ToIntFunction<StableCommandContext> handler,
            Set<Slot> scopeSlots) {
        Objects.requireNonNull(dispatcher, "dispatcher");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(handler, "handler");
        synchronized (SLOTS) {
            Map<String, Slot> byName = SLOTS.computeIfAbsent(dispatcher, ignored -> new HashMap<>());
            Slot existing = byName.get(name);
            if (existing != null) {
                existing.update(permissionLevel, handler);
                scopeSlots.add(existing);
                return null;
            }
            Slot created = new Slot();
            created.update(permissionLevel, handler);
            byName.put(name, created);
            scopeSlots.add(created);
            return created;
        }
    }

    /// Deactivates every stable command slot bound to `dispatcher` before a new registration round.
    public static void deactivateDispatcher(CommandDispatcher<?> dispatcher) {
        if (dispatcher == null) {
            return;
        }
        synchronized (SLOTS) {
            Map<String, Slot> byName = SLOTS.get(dispatcher);
            if (byName != null) {
                byName.values().forEach(Slot::deactivate);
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
