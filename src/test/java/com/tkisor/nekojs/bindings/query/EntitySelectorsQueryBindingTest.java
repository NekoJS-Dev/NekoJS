package com.tkisor.nekojs.bindings.query;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.BindingCatalogEntry;
import com.tkisor.nekojs.probe.backend.typescript.BindingDeclarationGenerator;
import com.tkisor.nekojs.util.selector.EntitySelectorBuilderJS;
import com.tkisor.nekojs.util.selector.EntitySelectorsJS;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import java.lang.reflect.InvocationTargetException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks selector declarations, input errors and preset scope without a running game.
/// Registry-backed filters and query execution require the server fixture.
class EntitySelectorsQueryBindingTest {

    private static final String GOLDEN = "/golden/query/entityselectors-binding.d.txt";

    @Test
    void declarationGenerationIsByteStableAndMatchesGolden() throws IOException {
        // Match the instance binding registered by EntitySelectorsPlugin.
        BindingCatalogEntry entry =
                BindingCatalogEntry.of("EntitySelectors", ScriptType.SERVER, EntitySelectorsJS.class, false);
        BindingDeclarationGenerator generator = new BindingDeclarationGenerator();

        String first = generator.generate(List.of(entry), ScriptType.SERVER);
        String second = generator.generate(List.of(entry), ScriptType.SERVER);
        assertEquals(first, second, "repeated declaration generation must be byte-stable");

        assertEquals(normalize(readGolden()), normalize(first),
                "EntitySelectors binding declaration changed. 确认是刻意变更后，更新 " + GOLDEN
                        + " 并在 REPORT golden 差异小节留记录");
    }

    @Test
    void findNullLevelErrorCarriesDomainAndEntry() {
        EntitySelectorsJS selectors = new EntitySelectorsJS();

        IllegalArgumentException error =
                assertThrows(IllegalArgumentException.class, () -> selectors.find(null, null));
        assertEquals("EntitySelectors.find: level must not be null", error.getMessage());
    }

    @Test
    void createNullConfigErrorCarriesDomainAndEntry() {
        EntitySelectorsJS selectors = new EntitySelectorsJS();

        IllegalArgumentException error =
                assertThrows(IllegalArgumentException.class, () -> selectors.create(null));
        assertEquals("EntitySelectors.create: config must not be null", error.getMessage());
    }

    /// The facade declares public, zero-argument presets that return the shared builder.
    @Test
    void factoryPresetsAreDeclared() throws Exception {
        for (String preset : List.of("allPlayers", "allEntities", "nearestPlayer",
                "nearestEntity", "randomPlayer", "randomEntity")) {
            Method method = EntitySelectorsJS.class.getMethod(preset);
            assertEquals(EntitySelectorsJS.class, method.getDeclaringClass(),
                    "preset '" + preset + "' must be declared on the EntitySelectors facade itself");
            assertEquals(EntitySelectorBuilderJS.class, method.getReturnType(),
                    "preset '" + preset + "' must return the shared builder");
            assertEquals(0, method.getParameterCount(),
                    "preset '" + preset + "' is a zero-arg instance method (script-side preset)");
            assertTrue(Modifier.isPublic(method.getModifiers()),
                    "preset '" + preset + "' must be public to be visible to scripts");
        }
    }

    /// Checks the initial scope of the default builder and the three entity presets before filtering.
    @Test
    void scopeBitIsOwnedByBasePresetsOnly() throws Exception {
        assertFalse(includesEntitiesOf(new EntitySelectorBuilderJS()),
                "builder()/create(cfg) base is the player scope (includesEntities=false, @a semantics)");
        assertTrue(includesEntitiesOf(EntitySelectorBuilderJS.allEntities()),
                "allEntities() base is the entity scope (includesEntities=true, @e semantics)");
        assertTrue(includesEntitiesOf(EntitySelectorBuilderJS.nearestEntity()),
                "nearestEntity() base is the entity scope");
        assertTrue(includesEntitiesOf(EntitySelectorBuilderJS.randomEntity()),
                "randomEntity() base is the entity scope");
    }

    /// An undeclared tag still yields a key with the requested ID.
    @Test
    void unknownEntityTypeTagIsSilentlyAccepted() throws Exception {
        Method resolve = EntitySelectorsJS.class.getDeclaredMethod("resolveEntityTypeTag", String.class);
        resolve.setAccessible(true);
        Object unknown = resolve.invoke(null, "nekojs:no_such_tag");

        assertNotNull(unknown, "unknown tag must NOT throw (characterized silent no-op)");
        assertEquals("nekojs:no_such_tag", tagIdOf(unknown),
                "unknown tag is still materialized as a TagKey under its own id (no declaration check)");
    }

    /// A null tag ID must raise `IllegalArgumentException` naming `EntitySelectors.typeTag`.
    @Test
    void typeTagNullErrorCarriesDomainAndEntry() throws Exception {
        Method resolve = EntitySelectorsJS.class.getDeclaredMethod("resolveEntityTypeTag", String.class);
        resolve.setAccessible(true);
        InvocationTargetException thrown = assertThrows(
                InvocationTargetException.class, () -> resolve.invoke(null, (Object) null));

        assertTrue(thrown.getCause() instanceof IllegalArgumentException,
                "null tag must be a labeled IllegalArgumentException, not a bare NPE; got "
                        + thrown.getCause());
        assertEquals("EntitySelectors.typeTag: tag must not be null", thrown.getCause().getMessage());
    }

    // ---- helpers ----

    private static boolean includesEntitiesOf(EntitySelectorBuilderJS builder) throws Exception {
        Field field = EntitySelectorBuilderJS.class.getDeclaredField("includesEntities");
        field.setAccessible(true);
        return (boolean) field.get(builder);
    }

    private static String tagIdOf(Object tagKey) throws Exception {
        Object location = tagKey.getClass().getMethod("location").invoke(tagKey);
        return String.valueOf(location.getClass().getMethod("toString").invoke(location));
    }

    private static String normalize(String value) {
        return value.lines().map(String::trim)
                .filter(line -> !line.isEmpty() && !line.startsWith("//"))
                .collect(Collectors.joining("\n"));
    }

    private static String readGolden() throws IOException {
        try (InputStream stream = EntitySelectorsQueryBindingTest.class.getResourceAsStream(GOLDEN)) {
            if (stream == null) {
                throw new IllegalStateException("缺少 golden 资源 " + GOLDEN);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
