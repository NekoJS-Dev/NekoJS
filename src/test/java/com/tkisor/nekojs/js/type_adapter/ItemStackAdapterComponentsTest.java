//? if neoforge {
package com.tkisor.nekojs.js.type_adapter;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.tkisor.nekojs.api.data.ValueConversionException;
import com.tkisor.nekojs.testfixture.RecipeFilterPlatformFixture;
import com.tkisor.nekojs.testfixture.NativeLoadingServicesTestFixture;
import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;
import graal.graalvm.polyglot.Context;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;

import static org.junit.jupiter.api.Assertions.*;

/// Exercises object conversion with native components in the isolated codec profile.
@Tag("native-recipe-probe")
class ItemStackAdapterComponentsTest {
    private static RecipeFilterPlatformFixture platformScope;

    @BeforeAll
    static void bootstrapNativeRegistries() {
        NativeLoadingServicesTestFixture.initialize();
        boolean metadata = VanillaRegistryProbe.registryMetadataAvailable();
        String failure = "Native item component metadata bootstrap failed: " + VanillaRegistryProbe.metadataFailure();
        if (NativeLoadingServicesTestFixture.requiresIsolatedRegistryMetadata()) assertTrue(metadata, failure);
        else Assumptions.assumeTrue(metadata, failure);
        platformScope = RecipeFilterPlatformFixture.open();
    }

    @AfterAll
    static void restoreOwnedPlatform() {
        if (platformScope != null) platformScope.close();
    }

    @Test
    void objectComponentsApplyBeforeCountWithoutMutatingTheBaseStack() {
        ItemStack base = new ItemStack(Items.STONE, 3);
        base.set(DataComponents.CUSTOM_NAME, Component.literal("Original"));
        try (Context context = Context.newBuilder("js").build()) {
            context.getBindings("js").putMember("base", base);
            ItemStack converted = new ItemStackAdapter().apply(context.eval("js", """
                    ({item:base,count:5,components:{
                      'minecraft:max_stack_size':16,
                      'minecraft:custom_name':'Patched'
                    }})
                    """));
            assertNotSame(base, converted);
            assertEquals(5, converted.getCount());
            assertEquals(16, converted.getMaxStackSize());
            assertEquals("Patched", converted.get(DataComponents.CUSTOM_NAME).getString());
            assertEquals(3, base.getCount());
            assertEquals("Original", base.get(DataComponents.CUSTOM_NAME).getString());
            assertEquals(64, base.getMaxStackSize());
        }
    }

    @Test
    void countTypeAndRangeChecksPreserveComponentErrorPriority() {
        ItemStackAdapter adapter = new ItemStackAdapter();
        try (Context context = Context.newBuilder("js").build()) {
            for (String count : List.of("null", "1.5", "2147483648", "'3'")) {
                ValueConversionException failure = assertThrows(ValueConversionException.class,
                        () -> adapter.apply(context.eval("js", "({item:'air', count:" + count + "})")), count);
                assertEquals("integer count", failure.expectedShape());
            }
            ValueConversionException patch = assertThrows(ValueConversionException.class,
                    () -> adapter.apply(context.eval("js", """
                            ({item:'stone', count:0, components:{'minecraft:max_stack_size':'invalid'}})
                            """)));
            assertTrue(patch.getMessage().contains("NEKO-4054"), patch.getMessage());
            assertEquals(3, adapter.apply(context.eval("js", "({item:'3x stone', components:null})")).getCount());
        }
    }

    @Test
    void positiveCountIsRequiredEvenForEmptyStacksAndMayExceedTheStackLimit() {
        ItemStackAdapter adapter = new ItemStackAdapter();
        try (Context context = Context.newBuilder("js").build()) {
            for (int count : new int[] {0, -1}) {
                ValueConversionException direct = assertThrows(ValueConversionException.class,
                        () -> ItemStackAdapter.withCount(ItemStack.EMPTY, count));
                ValueConversionException object = assertThrows(ValueConversionException.class,
                        () -> adapter.apply(context.eval("js", "({item:'air', count:" + count + "})")));
                assertEquals("positive integer count", direct.expectedShape());
                assertEquals(direct.getMessage(), object.getMessage());
            }
            assertSame(ItemStack.EMPTY, ItemStackAdapter.withCount(ItemStack.EMPTY, 1));
            assertEquals(Integer.MAX_VALUE, adapter.apply(context.eval("js",
                    "({item:'stone', count:2147483647})")).getCount());
        }
    }

    private static String canBreakPatch(String block) {
//? if >=26 {
        return """
                {"minecraft:can_break":[{"blocks":["%s"]}]}
                """.formatted(block);
//?} else {
/*        return """
                {"minecraft:can_break":{"predicates":[{"blocks":["%s"]}]}}
                """.formatted(block);
*///?}
    }

    @Test
    void objectComponentsDecodeNestedRegistryValuesThroughTheNativeCodec() {
        String patch = canBreakPatch("minecraft:stone");
        JsonElement patchJson = JsonParser.parseString(patch);
        var ops = ItemStackStringRegistries.current().createSerializationContext(JsonOps.INSTANCE);
        DataComponentPatch expected = DataComponentPatch.CODEC.parse(ops, patchJson).getOrThrow();
//? if >=26 {
        JsonElement canonical = JsonParser.parseString("""
                {"minecraft:can_break":{"blocks":"minecraft:stone"}}
                """);
//?} else {
/*        JsonElement canonical = JsonParser.parseString("""
                {"minecraft:can_break":{"predicates":[{"blocks":"minecraft:stone"}]}}
                """);
*///?}
        assertEquals(canonical, DataComponentPatch.CODEC.encodeStart(ops, expected).getOrThrow(),
                "The predicate must still select stone after native decoding");
        try (Context context = Context.newBuilder("js").build()) {
            ItemStack converted = new ItemStackAdapter().apply(context.eval("js",
                    "({id:'minecraft:stone',count:2,components:" + patch + "})"));
            assertEquals(2, converted.getCount());
            assertNotNull(converted.get(DataComponents.CAN_BREAK));
            assertEquals(canonical, DataComponentPatch.CODEC.encodeStart(ops, converted.getComponentsPatch()).getOrThrow());
            JsonElement encodedStack = ItemStack.CODEC.encodeStart(ops, converted).getOrThrow();
            ItemStack decoded = ItemStack.CODEC.parse(ops, encodedStack).getOrThrow();
            assertTrue(ItemStack.isSameItemSameComponents(converted, decoded));
            assertEquals(2, decoded.getCount());
        }
    }

    @Test
    void explicitComponentRemovalAppliesToTheCopyOnly() {
        ItemStack base = new ItemStack(Items.STONE, 4);
        base.set(DataComponents.CUSTOM_NAME, Component.literal("Original"));
        var ops = ItemStackStringRegistries.current().createSerializationContext(JsonOps.INSTANCE);
        DataComponentPatch removal = DataComponentPatch.CODEC.parse(ops,
                JsonParser.parseString("{\"!minecraft:custom_name\":{}}")).getOrThrow();
        assertTrue(removal.split().removed().contains(DataComponents.CUSTOM_NAME));
        ItemStack expected = base.copy();
        expected.applyComponents(removal);
        try (Context context = Context.newBuilder("js").build()) {
            context.getBindings("js").putMember("base", base);
            ItemStack converted = new ItemStackAdapter().apply(context.eval("js", """
                    ({item:base,components:{'!minecraft:custom_name':{}}})
                    """));
            assertNotSame(base, converted);
            assertEquals(4, converted.getCount());
            assertFalse(converted.has(DataComponents.CUSTOM_NAME));
            assertTrue(base.has(DataComponents.CUSTOM_NAME));
            assertTrue(ItemStack.isSameItemSameComponents(expected, converted));
            // Native patch maps normalize removal of a component absent from the item prototype.
            assertEquals(DataComponentPatch.CODEC.encodeStart(ops, expected.getComponentsPatch()).getOrThrow(),
                    DataComponentPatch.CODEC.encodeStart(ops, converted.getComponentsPatch()).getOrThrow());
        }
    }

    @Test
    void nestedRegistryReferencesFollowTheNativeCodecAcceptanceContract() {
        String patch = canBreakPatch("nekojs:no_such_block");
        var ops = ItemStackStringRegistries.current().createSerializationContext(JsonOps.INSTANCE);
        try (Context context = Context.newBuilder("js").build()) {
//? if <26 {
/*            // 1.21.1 retries a malformed full predicate as a simple one, ignoring the wrapper.
            // Pin that native fallback separately from the invalid block lookup below.
            var fallback = DataComponentPatch.CODEC.parse(ops, JsonParser.parseString(patch)).getOrThrow();
            var emptyPredicate = JsonParser.parseString("""
                    {"minecraft:can_break":{"predicates":[{}]}}
                    """);
            assertEquals(emptyPredicate, DataComponentPatch.CODEC.encodeStart(ops, fallback).getOrThrow());
            ItemStack converted = new ItemStackAdapter().apply(context.eval("js",
                    "({id:'minecraft:stone',components:" + patch + "})"));
            assertNotNull(converted.get(DataComponents.CAN_BREAK));
            assertEquals(emptyPredicate, DataComponentPatch.CODEC.encodeStart(ops, converted.getComponentsPatch()).getOrThrow());
            patch = """
                    {"minecraft:can_break":{"blocks":["nekojs:no_such_block"]}}
                    """;
*///?}
            var nativeError = DataComponentPatch.CODEC.parse(ops, JsonParser.parseString(patch))
                    .error().orElseThrow(() -> new AssertionError("An unknown block must fail native lookup"));
            assertTrue(nativeError.message().contains("nekojs:no_such_block"), nativeError.message());
            var input = context.eval("js", "({id:'minecraft:stone',components:" + patch + "})");
            var failure = assertThrows(ValueConversionException.class, () -> new ItemStackAdapter().apply(input));
            assertTrue(failure.getMessage().contains("NEKO-4054"), failure.getMessage());
            assertEquals(nativeError.message(), assertInstanceOf(IllegalStateException.class, failure.getCause()).getMessage());
        }
    }

    @Test
    void invalidObjectComponentValuesFailInsteadOfBeingIgnored() {
        try (Context context = Context.newBuilder("js").build()) {
            for (String components : List.of(
                    "{'minecraft:max_stack_size':'not-an-integer'}",
                    "{'nekojs:no_such_component':1}",
                    "{'minecraft:container':[{slot:'not-an-integer',item:{id:'minecraft:stone'}}]}")) {
                var ops = ItemStackStringRegistries.current().createSerializationContext(JsonOps.INSTANCE);
                JsonElement nativeInput = JsonParser.parseString(components.replace('\'', '"'));
                assertTrue(DataComponentPatch.CODEC.parse(ops, nativeInput).error().isPresent(),
                        "The native codec must independently reject this negative fixture: " + components);
                ValueConversionException failure = assertThrows(ValueConversionException.class,
                        () -> new ItemStackAdapter().apply(context.eval("js",
                                "({id:'minecraft:stone',components:" + components + "})")), components);
                assertNotNull(failure.getCause(), "Native codec failure must be retained as the conversion cause");
                assertTrue(failure.getMessage().contains("NEKO-4054"), failure.getMessage());
            }
        }
    }
}
//?}
