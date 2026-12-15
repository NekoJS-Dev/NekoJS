// TODO(fabric): the fabric side has no counterpart yet; drop this whole-file guard once the port lands
//? if neoforge {
//? if >=26 {
package com.tkisor.nekojs.bindings.event.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.tkisor.nekojs.api.ScriptType;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import com.tkisor.nekojs.TestGameDirs;
import com.tkisor.nekojs.platform.IModInfo;
import com.tkisor.nekojs.platform.IPlatform;
import com.tkisor.nekojs.platform.Platform;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// Tests [KeyBindEvents] without a running client. Cases that require unavailable vanilla
/// classes or event registration are skipped.
class KeyBindEventsTest {

    /** Probes whether the vanilla client key classes initialize in this JVM. */
    private static boolean vanillaKeyClassesAvailable() {
        try {
            return KeyMapping.Category.MISC != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /// Install the test platform before [KeyBindEvents] initializes and looks up the mod event bus.
    @BeforeAll
    static void initPlatformStub() {
        try {
            Platform.init(new IPlatform() {
                @Override
                public boolean isClient() {
                    return false;
                }

                @Override
                public boolean isDevelopment() {
                    return true;
                }

                @Override
                public String getMcVersion() {
                    return "test";
                }

                @Override
                public Path getGameDir() {
                    return TestGameDirs.unique("nekojs-kb-test");
                }

                @Override
                public String getLoaderId() {
                    return "test";
                }

                @Override
                public String getLoaderVersion() {
                    return "0";
                }

                @Override
                public Map<String, IModInfo> getMods() {
                    return Map.of();
                }

                @Override
                public IModInfo getInfo(String modID) {
                    return null;
                }
            });
        } catch (IllegalStateException alreadyInitialized) {
            // Another test already installed the platform.
        }
    }

    private static boolean groupInitializable() {
        try {
            Class.forName("com.tkisor.nekojs.bindings.event.client.KeyBindEvents", true,
                    KeyBindEventsTest.class.getClassLoader());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @Test
    void busesAreRegisteredUnderExpectedNames() {
        Assumptions.assumeTrue(groupInitializable(),
                "KeyBindEvents group registration needs an FML runtime");

        assertEquals("KeyBindEvents", KeyBindEvents.GROUP.name());
        for (String busName : new String[] {"pressed", "released", "tick", "register"}) {
            var holder = KeyBindEvents.GROUP.getBusHolder(busName);
            assertNotNull(holder, "missing bus '" + busName + "'");
            assertNotNull(holder.getBus(ScriptType.CLIENT), "bus '" + busName + "' must be client-visible");
        }
    }

    @Test
    void identifierParsingDefaultsToNekojsNamespace() {
        assumeTrue(vanillaKeyClassesAvailable(), "Identifier unavailable in bare JUnit");

        Identifier bare = KeyBindIds.parseIdentifier("my_key");
        assertEquals("nekojs", bare.getNamespace());
        assertEquals("my_key", bare.getPath());

        Identifier namespaced = KeyBindIds.parseIdentifier("mymod:my_key");
        assertEquals("mymod", namespaced.getNamespace());
        assertEquals("my_key", namespaced.getPath());
    }

    @Test
    void invalidIdentifiersFailWithActionableError() {
        assumeTrue(vanillaKeyClassesAvailable(), "Identifier unavailable in bare JUnit");

        assertEquals("invalid id 'bad id!': expected 'namespace:path' or 'path'",
                assertThrows(IllegalArgumentException.class, () -> KeyBindIds.parseIdentifier("bad id!"))
                        .getMessage());
        assertEquals("invalid id 'bad:id!': expected 'namespace:path' or 'path'",
                assertThrows(IllegalArgumentException.class, () -> KeyBindIds.parseIdentifier("bad:id!"))
                        .getMessage());
    }

    @Test
    void bindingNameDerivesTranslationKey() {
        assumeTrue(vanillaKeyClassesAvailable(), "Identifier unavailable in bare JUnit");

        assertEquals("key.mymod.my_key",
                KeyBindIds.bindingName(KeyBindIds.parseIdentifier("mymod:my_key")));
        assertEquals("key.nekojs.my_key",
                KeyBindIds.bindingName(KeyBindIds.parseIdentifier("my_key")));
    }

    @Test
    void keyParsingAcceptsVanillaNamesAndNull() {
        assumeTrue(vanillaKeyClassesAvailable(), "InputConstants unavailable in bare JUnit");

        InputConstants.Key g = KeyBindIds.parseKey("key.keyboard.g");
//? if >=26.3 {
/*        assertEquals(InputConstants.Type.KEYBOARD, g.getType());
*///?} else {
        assertEquals(InputConstants.Type.KEYSYM, g.getType());
//?}
        assertEquals(InputConstants.KEY_G, g.getValue());

        InputConstants.Key mouse = KeyBindIds.parseKey("key.mouse.left");
        assertEquals(InputConstants.Type.MOUSE, mouse.getType());
        assertEquals(InputConstants.MOUSE_BUTTON_LEFT, mouse.getValue());

        assertSame(InputConstants.UNKNOWN, KeyBindIds.parseKey(null));
        assertSame(InputConstants.UNKNOWN, KeyBindIds.parseKey("  "));

        assertEquals("unknown key 'g': expected a name like 'key.keyboard.g' or 'key.mouse.left'",
                assertThrows(IllegalArgumentException.class, () -> KeyBindIds.parseKey("g")).getMessage());
    }

    @Test
    void categoryResolutionMapsVanillaAndCustomSpellings() {
        assumeTrue(vanillaKeyClassesAvailable(), "KeyMapping.Category unavailable in bare JUnit");

        assertSame(KeyMapping.Category.MISC, KeyBindIds.resolveCategory(null));
        assertSame(KeyMapping.Category.MISC, KeyBindIds.resolveCategory("  "));
        assertSame(KeyMapping.Category.MOVEMENT, KeyBindIds.resolveCategory("key.categories.movement"));
        assertSame(KeyMapping.Category.MOVEMENT, KeyBindIds.resolveCategory("movement"));
        // legacy 1.21 spelling; 26.x has no UI category — degrades to misc
        assertSame(KeyMapping.Category.MISC, KeyBindIds.resolveCategory("key.categories.ui"));

        KeyMapping.Category custom = KeyBindIds.resolveCategory("mymod:my_keys");
        assertEquals(Identifier.fromNamespaceAndPath("mymod", "my_keys"), custom.id());
        // single cached instance per id so the controls screen groups headers correctly
        assertSame(custom, KeyBindIds.resolveCategory("mymod:my_keys"));
    }

    @Test
    void registerBindingIsIdempotentAndNamesTheMapping() {
        Assumptions.assumeTrue(groupInitializable(),
                "KeyBindEvents group registration needs an FML runtime");

        assumeTrue(vanillaKeyClassesAvailable(), "KeyMapping unavailable in bare JUnit");

        Identifier id = KeyBindIds.parseIdentifier("mymod:kbtest_once");
        KeyMapping first = KeyBindEvents.registerBinding(
                id, KeyBindIds.parseKey("key.keyboard.h"), KeyMapping.Category.GAMEPLAY);
        KeyMapping second = KeyBindEvents.registerBinding(
                id, KeyBindIds.parseKey("key.keyboard.j"), KeyMapping.Category.MISC);

        assertSame(first, second, "re-registering an id must return the existing mapping");
        assertEquals("key.mymod.kbtest_once", first.getName());
        assertEquals("key.keyboard.h", first.saveString());
        assertEquals(false, first.isDown());
    }

    @Test
    void eventObjectExposesDocumentedGetters() {
        KeyBindEvents.KeyBindEventJS pressed = new KeyBindEvents.KeyBindEventJS("mymod:my_key", null, true);
        assertEquals("mymod:my_key", pressed.getId());
        assertEquals(true, pressed.isDown());

        KeyBindEvents.KeyBindEventJS released = new KeyBindEvents.KeyBindEventJS("mymod:my_key", null, false);
        assertEquals(false, released.isDown());
        assertTrue(pressed.getKeyMapping() == null, "getter must pass the mapping through");
    }

    /// The event exposes the registered [KeyMapping] and the held state at creation.
    @Test
    void keyHandleHeldStateIsObservableThroughPublicMethods() {
        Assumptions.assumeTrue(groupInitializable(),
                "KeyBindEvents group registration needs an FML runtime");

        assumeTrue(vanillaKeyClassesAvailable(), "KeyMapping unavailable in bare JUnit");

        Identifier id = KeyBindIds.parseIdentifier("mymod:kbtest_handle_state");
        KeyMapping mapping = KeyBindEvents.registerBinding(
                id, KeyBindIds.parseKey("key.keyboard.o"), KeyMapping.Category.MISC);
        try {
            assertEquals(false, mapping.isDown());

            mapping.setDown(true);
            KeyBindEvents.KeyBindEventJS event =
                    new KeyBindEvents.KeyBindEventJS(id.toString(), mapping, mapping.isDown());
            assertSame(mapping, event.getKeyMapping(), "the event must pass the handle through");
            assertEquals(true, event.isDown());
        } finally {
            mapping.setDown(false);
        }
        assertEquals(false, mapping.isDown());
    }

    /// Real key presses require a running client, so this test covers only the initial click count.
    @Test
    void consumeClickWithNoClickSourceConsumesNothing() {
        Assumptions.assumeTrue(groupInitializable(),
                "KeyBindEvents group registration needs an FML runtime");

        assumeTrue(vanillaKeyClassesAvailable(), "KeyMapping unavailable in bare JUnit");

        Identifier id = KeyBindIds.parseIdentifier("mymod:kbtest_click_source");
        KeyMapping mapping = KeyBindEvents.registerBinding(
                id, KeyBindIds.parseKey("key.keyboard.p"), KeyMapping.Category.MISC);

        assertEquals(false, mapping.consumeClick(),
                "no click source in a headless JVM, so a fresh handle consumes nothing");
    }
}
//?}
//?}
