package com.tkisor.nekojs.js.type_adapter;

import com.tkisor.nekojs.api.data.JSTypeAdapterRegistry;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.data.ValueConversionException;
import com.tkisor.nekojs.testfixture.IsolatedNativeLoaderMetadata;
import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Value;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gameevent.GameEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("platform-gate")
class RegistryAdapterResolutionTest {
    @BeforeAll
    static void bootstrap() throws Exception {
        try (var metadata = IsolatedNativeLoaderMetadata.open()) {
            if (!VanillaRegistryProbe.registryMetadataAvailable()) {
                fail("Native registry fixtures require metadata", VanillaRegistryProbe.metadataFailure());
            }
        }
    }

    @Test
    void onlyVanillaAirBypassesRegistryLookup() {
        assertSame(ItemStack.EMPTY, ItemStackAdapter.stringToItemStack("air"));
        assertSame(ItemStack.EMPTY, ItemStackAdapter.stringToItemStack("3x minecraft:air"));
        for (String id : List.of("missing:air", "3x missing:air", "missing:dust")) {
            var failure = assertThrows(ValueConversionException.class, () -> ItemStackAdapter.stringToItemStack(id));
            assertEquals("registered item id", failure.expectedShape());
        }
        try (Context context = Context.newBuilder("js").build()) {
            var adapter = new ItemStackAdapter();
            assertThrows(ValueConversionException.class, () -> adapter.apply(context.asValue(NekoId.of("missing:air"))));
        }
    }

    @Test
    void unknownExplicitRegistryAliasesNeverSelectItems() {
        var adapter = new TagKeyAdapter();
        try (Context context = Context.newBuilder("js").build()) {
            assertEquals(Registries.ITEM, adapter.apply(Value.asValue("#demo:group")).registry());
            assertEquals(Registries.ITEM, adapter.apply(context.eval("js", "({tag:'demo:group'})")).registry());
            assertEquals(Registries.BLOCK, adapter.apply(Value.asValue("block|demo:group")).registry());
            assertEquals(Registries.ENTITY_TYPE, adapter.apply(context.eval("js", "({type:'entity',tag:'#demo:group'})")).registry());
            for (String input : List.of("'blok|demo:group'", "'minecraft:block|demo:group'",
                    "({type:'entity_type',tag:'demo:group'})", "({type:null,tag:'demo:group'})")) {
                var failure = assertThrows(ValueConversionException.class, () -> adapter.apply(context.eval("js", input)));
                assertTrue(failure.getMessage().contains("NEKO-4080"), failure.getMessage());
            }
        }
    }

    @Test
    void holderExampleResolvesInTheBuiltInRegistry() {
        var adapter = new HolderAdapter();
        assertTrue(adapter.syntaxDoc().orElseThrow().contains("minecraft:stick"));
        assertSame(Items.STICK, adapter.apply(Value.asValue("minecraft:stick")).value());
        var failure = assertThrows(ValueConversionException.class, () -> adapter.apply(Value.asValue("minecraft:sharpness")));
        assertTrue(failure.getMessage().contains("built-in registry"), failure.getMessage());
    }

    @Test
    void missingFieldsDoNotClaimATypeAndRegistryKeysResolveToValues() {
        for (List<Class<?>> sources : List.<List<Class<?>>>of(List.of(Unavailable.class, Available.class),
                List.of(Available.class, Unavailable.class), List.of(KeyOnly.class))) {
            var registry = new JSTypeAdapterRegistry.Impl();
            RegistryAutoAdapterScanner.installInto(registry, sources);
            assertEquals(1, registry.view().size(), sources.toString());
            var installed = assertInstanceOf(SimpleRegistryBasedAdapter.class, registry.view().iterator().next());
            assertSame(BuiltInRegistries.GAME_EVENT, installed.sourceRegistry());
            RegistryAutoAdapterScanner.installInto(registry, List.of(Available.class));
            assertEquals(1, registry.view().size());
        }
    }

    public static final class Unavailable {
        public static final Registry<GameEvent> EVENTS = null;
    }

    public static final class Available {
        public static final Registry<GameEvent> EVENTS = BuiltInRegistries.GAME_EVENT;
    }

    public static final class KeyOnly {
        public static final ResourceKey<Registry<GameEvent>> EVENTS = Registries.GAME_EVENT;
    }
}
