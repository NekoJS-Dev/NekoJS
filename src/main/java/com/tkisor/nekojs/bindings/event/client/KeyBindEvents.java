//? if neoforge {
//? if >=26 {
package com.tkisor.nekojs.bindings.event.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.NekoJSMod;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.api.event.DispatchKey;
import com.tkisor.nekojs.api.event.EventBus;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroup;
import graal.graalvm.polyglot.Value;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.common.NeoForge;

/// Client scripts import `KeyBindEvents` from `nekojs:event/versioned` to register and
/// observe key bindings on the client thread.
///
/// ```js
/// import { KeyBindEvents } from 'nekojs:event/versioned'
/// const mapping = KeyBindEvents.register('mymod:my_key', 'key.keyboard.g')
/// KeyBindEvents.pressed('mymod:my_key', event => console.log(event.id))
/// ```
///
/// Bare IDs use the `nekojs` namespace. Keys can also be mouse buttons such as
/// `key.mouse.left`. The optional third argument defaults to `key.categories.misc`.
/// Registering the same ID after a client script reload returns the existing [KeyMapping],
/// which scripts can also poll with `isDown()` or `consumeClick()`.
///
/// `pressed` and `released` report transitions; `tick` fires each client tick while the
/// key is held. Omit the full ID from a listener registration to observe all bindings.
public final class KeyBindEvents {

    /** Source group published as {@code KeyBindEvents} in the versioned event module. */
    public static final EventGroup GROUP = EventGroup.of("KeyBindEvents");

    /** Dispatch key of the trigger buses: the full binding id, e.g. {@code 'nekojs:my_key'}. */
    private static final DispatchKey<KeyBindEventJS, String> KEY_DISPATCH =
            DispatchKey.of(String.class, KeyBindEventJS::getId);

    /**
     * Fired when a registered binding transitions to down this tick (edge detection on
     * {@code KeyMapping.isDown()}). Fires on the client thread; only visible in client_scripts.
     */
    public static final EventBusJS<KeyBindEventJS, String> PRESSED =
            GROUP.client("pressed", KeyBindEventJS.class, KEY_DISPATCH, api -> api.versioned());

    /**
     * Fired when a registered binding transitions from down to up. Fires on the client thread;
     * only visible in client_scripts.
     */
    public static final EventBusJS<KeyBindEventJS, String> RELEASED =
            GROUP.client("released", KeyBindEventJS.class, KEY_DISPATCH, api -> api.versioned());

    /**
     * Fired once per client tick while a registered binding is held down (not fired for
     * released keys, mirroring KubeJS). Fires on the client thread; only visible in
     * client_scripts.
     */
    public static final EventBusJS<KeyBindEventJS, String> TICK =
            GROUP.client("tick", KeyBindEventJS.class, KEY_DISPATCH, api -> api.versioned());

    /**
     * Key binding registration entry (unconventional bus, same shape as
     * {@code ClientEvents.hudRender}): calling it registers a binding instead of a listener.
     * Form: {@code register(id, key[, category])}; returns the {@link KeyMapping} handle.
     */
    public static final RegisterBus REGISTER =
            GROUP.add("register", ScriptType.CLIENT, new RegisterBus(), api -> api.versioned());

    private static final class Binding {
        final Identifier id;
        final KeyMapping mapping;
        /// Stops installation retries after success or an error updating the options array.
        volatile boolean installed;
        /** Last observed isDown(); only mutated on the client tick thread. */
        boolean lastDown;

        Binding(Identifier id, KeyMapping mapping) {
            this.id = id;
            this.mapping = mapping;
        }
    }

    /** All bindings of this session, keyed by full id ({@code 'namespace:path'}). */
    private static final Map<String, Binding> BINDINGS = new ConcurrentHashMap<>();

    /// Holds the registration event until the first client tick clears it.
    private static volatile RegisterKeyMappingsEvent activeKeyMappingsEvent;
    private static volatile boolean gameBusSubscribed;
    private static volatile boolean modBusSubscribed;

    static {
        install();
    }

    private KeyBindEvents() {}

    /// Subscribes to registration and client ticks independently. Registering a binding
    /// retries any subscription that was unavailable during initialization.
    public static void install() {
        if (!gameBusSubscribed) {
            try {
                NeoForge.EVENT_BUS.addListener(KeyBindEvents::onClientTickPost);
                gameBusSubscribed = true;
            } catch (RuntimeException | LinkageError t) {
                NekoJS.LOGGER.warn("KeyBindEvents: failed to subscribe ClientTickEvent.Post", t);
            }
        }
        if (!modBusSubscribed) {
            IEventBus modEventBus = modEventBusOrNull();
            if (modEventBus != null) {
                try {
                    modEventBus.addListener(KeyBindEvents::onRegisterKeyMappings);
                    modBusSubscribed = true;
                } catch (RuntimeException | LinkageError t) {
                    NekoJS.LOGGER.warn("KeyBindEvents: failed to subscribe RegisterKeyMappingsEvent", t);
                }
            }
        }
    }

    private static IEventBus modEventBusOrNull() {
        try {
            return NekoJSMod.modEventBus;
        } catch (RuntimeException | LinkageError t) {
            // NekoJSMod failed to initialize (e.g. bare JUnit): treat as unavailable
            return null;
        }
    }

    private static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        activeKeyMappingsEvent = event;
        flushPending();
    }

    private static void onClientTickPost(ClientTickEvent.Post event) {
        activeKeyMappingsEvent = null;
        flushPending();
        dispatchStateTransitions();
    }

    /** Tries to hand every not-yet-installed binding to the game. */
    private static void flushPending() {
        for (Binding binding : BINDINGS.values()) {
            if (!binding.installed) {
                installIntoGame(binding);
            }
        }
    }

    /// Tries the cached registration event, then client options. If options are not yet
    /// available, the binding stays pending until the registration event or a client tick.
    private static void installIntoGame(Binding binding) {
        RegisterKeyMappingsEvent active = activeKeyMappingsEvent;
        if (active != null) {
            try {
                installCustomCategories(active);
                active.register(binding.mapping);
                binding.installed = true;
                return;
            } catch (RuntimeException | LinkageError t) {
                NekoJS.LOGGER.error(
                        "KeyBindEvents: RegisterKeyMappingsEvent.register failed for '{}'; falling back",
                        binding.id, t);
            }
        }
        appendToOptions(binding);
    }

    private static void appendToOptions(Binding binding) {
        Options options = clientOptions();
        if (options == null) {
            return;
        }
        try {
            installCustomCategories(null);
            KeyMapping[] current = options.keyMappings;
            KeyMapping[] grown = Arrays.copyOf(current, current.length + 1);
            grown[current.length] = binding.mapping;
            options.keyMappings = grown;
            binding.installed = true;
        } catch (RuntimeException | LinkageError t) {
            // Leave the mapping available for polling without repeating the error on every tick.
            binding.installed = true;
            NekoJS.LOGGER.error(
                    "KeyBindEvents: failed to append '{}' to options.keyMappings; it stays script-pollable"
                            + " but will not appear in the controls screen",
                    binding.id, t);
        }
    }

    /// Uses the deprecated category API only when no registration event is available.
    @SuppressWarnings("deprecation")
    private static void installCustomCategories(RegisterKeyMappingsEvent event) {
        for (KeyMapping.Category category : KeyBindIds.CUSTOM_CATEGORIES.values()) {
            if (!KeyBindIds.INSTALLED_CATEGORIES.add(category.id())) {
                continue;
            }
            try {
                if (event != null) {
                    event.registerCategory(category);
                } else {
                    KeyMapping.Category.register(category.id());
                }
            } catch (IllegalArgumentException alreadyRegistered) {
                // a value-equal category is already known to the game — nothing to do
            } catch (RuntimeException | LinkageError t) {
                NekoJS.LOGGER.warn("KeyBindEvents: failed to register key category '{}'", category.id(), t);
            }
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

    private static Options clientOptions() {
        try {
            Minecraft minecraft = Minecraft.getInstance();
            return minecraft == null ? null : minecraft.options;
        } catch (RuntimeException | LinkageError t) {
            // dedicated server / bare JVM: KeyBindEvents is client-only, this is unreachable there
            return null;
        }
    }

    /**
     * Registers (or looks up) a binding. Idempotent per full id: the second call returns the
     * existing {@link KeyMapping} unchanged, so CLIENT script reloads do not duplicate entries.
     */
    static KeyMapping registerBinding(Identifier id, InputConstants.Key key, KeyMapping.Category category) {
        install();
        String fullId = id.toString();
        Binding existing = BINDINGS.get(fullId);
        if (existing != null) {
            return existing.mapping;
        }
        KeyMapping mapping = new KeyMapping(bindingName(id), key.getType(), key.getValue(), category);
        Binding binding = new Binding(id, mapping);
        BINDINGS.put(fullId, binding);
        installIntoGame(binding);
        return mapping;
    }

    /** Translation name of a binding: {@code 'key.<namespace>.<path>'}. */
    static String bindingName(Identifier id) {
        return KeyBindIds.bindingName(id);
    }

    /** See {@link KeyBindIds#parseIdentifier}. */
    static Identifier parseIdentifier(String raw) {
        return KeyBindIds.parseIdentifier(raw);
    }

    /** See {@link KeyBindIds#parseKey}. */
    static InputConstants.Key parseKey(String keyName) {
        return KeyBindIds.parseKey(keyName);
    }

    /** See {@link KeyBindIds#resolveCategory}. */
    static KeyMapping.Category resolveCategory(String category) {
        return KeyBindIds.resolveCategory(category);
    }

    /**
     * The {@code KeyBindEvents.register(...)} entry point: an {@link EventBusJS} subclass whose
     * {@code execute} registers a binding instead of a listener (the underlying bus is only a
     * placeholder, see {@code RenderRegistrationBusJS}).
     */
    public static final class RegisterBus extends EventBusJS<Object, Void> {

        RegisterBus() {
            super(EventBus.create(Object.class));
        }

        /**
         * Script forms: {@code register(id, key)} / {@code register(id, key, category)}.
         * Returns the {@link KeyMapping} handle. Fires on the client thread; only visible in
         * client_scripts.
         */
        @Override
        public Object execute(Value... args) {
            if (args.length < 1 || args.length > 3) {
                throw new IllegalArgumentException("register requires (id, key[, category])");
            }
            if (!args[0].isString() || args[0].asString().isBlank()) {
                throw new IllegalArgumentException("binding id must be a non-blank string like 'mymod:my_key'");
            }
            Identifier id = parseIdentifier(args[0].asString());
            InputConstants.Key key = parseKey(optionalString(args, 1, "key"));
            KeyMapping.Category category = resolveCategory(optionalString(args, 2, "category"));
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

    /** Event object posted to {@code pressed} / {@code released} / {@code tick}. */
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

        /** Full binding id ({@code 'namespace:path'}), also the dispatch key. */
        @Doc("Gets the full binding id, e.g. 'mymod:my_key'.")
        @Return("the binding id; also the dispatch key of these buses")
        public String getId() {
            return id;
        }

        /** The underlying {@link KeyMapping} ({@code isDown()} / {@code consumeClick()} / {@code getName()}). */
        @Doc("Gets the underlying vanilla KeyMapping handle.")
        @Return("the KeyMapping; poll isDown()/consumeClick() or read getName() from it")
        public KeyMapping getKeyMapping() {
            return keyMapping;
        }

        /** Whether the binding is down at the time of the post ({@code true} for tick posts). */
        @Doc("Gets whether the binding is currently down.")
        @Return("true while held; pressed/released posts reflect the transition direction")
        public boolean isDown() {
            return down;
        }
    }
}
//?}
//?}
