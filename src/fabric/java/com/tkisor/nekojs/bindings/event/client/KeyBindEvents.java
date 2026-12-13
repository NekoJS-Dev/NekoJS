package com.tkisor.nekojs.bindings.event.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.api.event.EventBus;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.event.DispatchKey;
import graal.graalvm.polyglot.Value;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Arrays;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.Minecraft;

/// Polls Fabric key bindings at the end of each client tick. Client scripts receive
/// `pressed` and `released` on transitions and `tick` while the key is held.
public final class KeyBindEvents {

    public static final EventGroup GROUP = EventGroup.of("KeyBindEvents");

    private static final DispatchKey<KeyBindEventJS, String> KEY_DISPATCH =
            DispatchKey.of(String.class, KeyBindEventJS::getId);

    public static final EventBusJS<KeyBindEventJS, String> PRESSED =
            GROUP.client("pressed", KeyBindEventJS.class, KEY_DISPATCH, api -> api.versioned());

    public static final EventBusJS<KeyBindEventJS, String> RELEASED =
            GROUP.client("released", KeyBindEventJS.class, KEY_DISPATCH, api -> api.versioned());

    public static final EventBusJS<KeyBindEventJS, String> TICK =
            GROUP.client("tick", KeyBindEventJS.class, KEY_DISPATCH, api -> api.versioned());

    /// `KeyBindEvents.register(id[, key[, category]])` returns the binding's `KeyMapping`.
    public static final RegisterBus REGISTER =
            GROUP.add("register", ScriptType.CLIENT, new RegisterBus(), api -> api.versioned());

    private static final class Binding {
        final Identifier id;
        final KeyMapping mapping;
        boolean lastDown;

        Binding(Identifier id, KeyMapping mapping) {
            this.id = id;
            this.mapping = mapping;
        }
    }

    private static final Map<String, Binding> BINDINGS = new ConcurrentHashMap<>();

    private KeyBindEvents() {}

    /// Installs the polling callback during client initialization.
    public static void register() {
        ClientTickEvents.END_CLIENT_TICK
                .register(client -> dispatchStateTransitions());
    }

    /// Reuses the first mapping for an ID across client script reloads.
    static KeyMapping registerBinding(Identifier id, InputConstants.Key key, KeyMapping.Category category) {
        String fullId = id.toString();
        Binding existing = BINDINGS.get(fullId);
        if (existing != null) {
            return existing.mapping;
        }
        installCategory(category);
        KeyMapping mapping = new KeyMapping(KeyBindIds.bindingName(id), key.getType(), key.getValue(), category);
        BINDINGS.put(fullId, new Binding(id, mapping));
        installIntoGame(mapping, id);
        return mapping;
    }

    /// Uses Fabric's registration helper before client options exist. After initialization,
    /// appends to the live key mappings instead. A failed installation leaves the binding
    /// available to scripts but may hide it from the controls screen.
    private static void installIntoGame(KeyMapping mapping, Identifier id) {
        try {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null || minecraft.options == null) {
                KeyMappingHelper.registerKeyMapping(mapping);
                return;
            }
            KeyMapping[] current = minecraft.options.keyMappings;
            KeyMapping[] grown = Arrays.copyOf(current, current.length + 1);
            grown[current.length] = mapping;
            minecraft.options.keyMappings = grown;
        } catch (RuntimeException | LinkageError t) {
            NekoJS.LOGGER.error(
                    "KeyBindEvents: failed to install '{}'; it stays script-pollable"
                            + " but will not appear in the controls screen", id, t);
        }
    }

    /// Attempts to register each category ID once.
    @SuppressWarnings("deprecation")
    private static void installCategory(KeyMapping.Category category) {
        if (!KeyBindIds.INSTALLED_CATEGORIES.add(category.id())) {
            return;
        }
        try {
            KeyMapping.Category.register(category.id());
        } catch (IllegalArgumentException alreadyRegistered) {
            // A category with an equal value is already registered, so there is nothing to do.
        } catch (RuntimeException | LinkageError t) {
            NekoJS.LOGGER.warn("KeyBindEvents: failed to register key category '{}'", category.id(), t);
        }
    }

    private static void dispatchStateTransitions() {
        if (BINDINGS.isEmpty()) {
            return;
        }
        boolean transitions = PRESSED.hasListeners() || RELEASED.hasListeners();
        boolean whileDown = TICK.hasListeners();
        if (!transitions && !whileDown) {
            return;
        }
        for (Binding binding : BINDINGS.values()) {
            boolean down = binding.mapping.isDown();
            if (transitions) {
                if (down && !binding.lastDown) {
                    PRESSED.post(new KeyBindEventJS(binding.id.toString(), binding.mapping, true));
                } else if (!down && binding.lastDown) {
                    RELEASED.post(new KeyBindEventJS(binding.id.toString(), binding.mapping, false));
                }
            }
            if (whileDown && down) {
                TICK.post(new KeyBindEventJS(binding.id.toString(), binding.mapping, true));
            }
            binding.lastDown = down;
        }
    }

    /// Registers a key mapping instead of attaching a listener.
    public static final class RegisterBus extends EventBusJS<Object, Void> {

        RegisterBus() {
            super(EventBus.create(Object.class));
        }

        @Override
        public Object execute(Value... args) {
            if (args.length < 1 || args.length > 3) {
                throw new IllegalArgumentException("register requires (id, key[, category])");
            }
            if (!args[0].isString() || args[0].asString().isBlank()) {
                throw new IllegalArgumentException("binding id must be a non-blank string like 'mymod:my_key'");
            }
            Identifier id = KeyBindIds.parseIdentifier(args[0].asString());
            InputConstants.Key key = KeyBindIds.parseKey(optionalString(args, 1, "key"));
            KeyMapping.Category category = KeyBindIds.resolveCategory(optionalString(args, 2, "category"));
            return registerBinding(id, key, category);
        }

        private static String optionalString(Value[] args, int index, String what) {
            if (index >= args.length) {
                return null;
            }
            Value value = args[index];
            if (value.isNull()) {
                return null;
            }
            if (!value.isString()) {
                throw new IllegalArgumentException(what + " must be a string (or null)");
            }
            return value.asString();
        }
    }

    @Doc("Key binding trigger event (KeyBindEvents.pressed / released / tick).")
    @Doc("Fires on the client thread; only visible in client_scripts.")
    public static final class KeyBindEventJS {

        private final String id;
        private final KeyMapping keyMapping;
        private final boolean down;

        KeyBindEventJS(String id, KeyMapping keyMapping, boolean down) {
            this.id = id;
            this.keyMapping = keyMapping;
            this.down = down;
        }

        @Doc("Gets the full binding id, e.g. 'mymod:my_key'.")
        @Return("the binding id; also the dispatch key of these buses")
        public String getId() {
            return id;
        }

        @Doc("Gets the underlying vanilla KeyMapping handle.")
        @Return("the KeyMapping; poll isDown()/consumeClick() or read getName() from it")
        public KeyMapping getKeyMapping() {
            return keyMapping;
        }

        @Doc("Gets whether the binding is currently down.")
        @Return("true while held; pressed/released posts reflect the transition direction")
        public boolean isDown() {
            return down;
        }
    }
}
