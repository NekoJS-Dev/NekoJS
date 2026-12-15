//? if neoforge {
package com.tkisor.nekojs.bindings.query;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.BindingCatalogEntry;
import com.tkisor.nekojs.bindings.static_access.DataMapJS;
import com.tkisor.nekojs.probe.backend.typescript.BindingDeclarationGenerator;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import java.lang.reflect.Modifier;
import net.minecraft.world.item.ItemStack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks read-only NeoForge data map queries and their TypeScript declarations.
/// Testing hits, misses and conversions requires loaded registries and datapacks.
class DataMapQueryBindingTest {

    private static final String GOLDEN = "/golden/query/datamap-binding.d.txt";

    @Test
    void declarationGenerationIsByteStableAndMatchesGolden() throws IOException {
        // These queries are instance methods, so the catalog must expose an instance binding.
        BindingCatalogEntry entry =
                BindingCatalogEntry.of("DataMap", ScriptType.SERVER, DataMapJS.class, false);
        BindingDeclarationGenerator generator = new BindingDeclarationGenerator();

        String first = generator.generate(List.of(entry), ScriptType.SERVER);
        String second = generator.generate(List.of(entry), ScriptType.SERVER);
        assertEquals(first, second, "repeated declaration generation must be byte-stable");

        assertEquals(normalize(readGolden()), normalize(first),
                "DataMap binding declaration changed. 确认是刻意变更后，更新 " + GOLDEN
                        + " 并在 REPORT golden 差异小节留记录");
    }

    @Test
    void querySurfaceIsReadOnlyAndPortable() {
        List<String> publicMethods = List.of(DataMapJS.class.getDeclaredMethods()).stream()
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .map(Method::getName)
                .sorted()
                .collect(Collectors.toList());
        assertEquals(List.of("compostable", "furnaceFuel"), publicMethods,
                "query binding must expose read-only query methods only (no mutation, no registry view)");

        assertEquals(Integer.class, returnTypeOf("furnaceFuel"),
                "furnaceFuel returns an immutable snapshot value (burn ticks)");
        assertEquals(Float.class, returnTypeOf("compostable"),
                "compostable returns an immutable snapshot value (chance)");

        try {
            // The portable query returns JSON text rather than a live registry value.
            Class<?> registryView = Class.forName("com.tkisor.nekojs.api.facade.RegistryView");
            assertEquals(String.class,
                    registryView.getMethod("dataMapValue", String.class, String.class).getReturnType(),
                    "portable data map query must return a JSON string, not a live registry object");
        } catch (ClassNotFoundException | NoSuchMethodException error) {
            throw new AssertionError("RegistryView dataMap query surface missing", error);
        }
    }

    /// A direct Java call rejects a `null` stack. The script adapter converts
    /// `null` to `ItemStack.EMPTY`, so the query returns `null` for missing data.
    @Test
    void nullStackErrorCarriesDomainAndEntryWithoutFixHints() {
        DataMapJS dataMap = new DataMapJS();

        IllegalArgumentException fuelError =
                assertThrows(IllegalArgumentException.class, () -> dataMap.furnaceFuel(null));
        assertTrue(fuelError.getMessage().startsWith("DataMap.furnaceFuel:"),
                "error must carry domain + entry: " + fuelError.getMessage());
        assertTrue(fuelError.getMessage().contains("null"));

        IllegalArgumentException compostError =
                assertThrows(IllegalArgumentException.class, () -> dataMap.compostable(null));
        assertTrue(compostError.getMessage().startsWith("DataMap.compostable:"),
                "error must carry domain + entry: " + compostError.getMessage());
    }

    private static Class<?> returnTypeOf(String method) {
        try {
            return DataMapJS.class.getMethod(method, ItemStack.class)
                    .getReturnType();
        } catch (NoSuchMethodException error) {
            throw new AssertionError("missing query method " + method, error);
        }
    }

    private static String normalize(String value) {
        return value.lines().map(String::trim)
                .filter(line -> !line.isEmpty() && !line.startsWith("//"))
                .collect(Collectors.joining("\n"));
    }

    private static String readGolden() throws IOException {
        try (InputStream stream = DataMapQueryBindingTest.class.getResourceAsStream(GOLDEN)) {
            if (stream == null) {
                throw new IllegalStateException("缺少 golden 资源 " + GOLDEN);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
//?}
