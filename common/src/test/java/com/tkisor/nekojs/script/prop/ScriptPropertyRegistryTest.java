package com.tkisor.nekojs.script.prop;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Verifies that script property slot ordinals are owned by [ScriptPropertyRegistry] rather than
/// mutable state on [ScriptProperty].
class ScriptPropertyRegistryTest {

    @Test
    void unregisteredPropertyThrowsInsteadOfHittingSlotZero() {
        ScriptProperty<String> registered = new ScriptProperty<>("registered", "default", s -> s);
        ScriptProperty<String> unregistered = new ScriptProperty<>("unregistered", "default", s -> s);

        ScriptPropertyRegistry.Impl registry = new ScriptPropertyRegistry.Impl();
        registry.register(registered);
        registry.freeze();

        ScriptProperties props = new ScriptProperties(registry);
        props.put(registered, "slot-zero-value");

        IllegalArgumentException getError = assertThrows(IllegalArgumentException.class,
                () -> props.get(unregistered),
                "reading an unregistered property must throw instead of reading slot 0");
        assertTrue(getError.getMessage().contains("unregistered"), getError.getMessage());

        assertThrows(IllegalArgumentException.class,
                () -> props.getOrDefault(unregistered),
                "getOrDefault for an unregistered property must fail fast");
        assertThrows(IllegalArgumentException.class,
                () -> props.put(unregistered, "overwrite"),
                "writing an unregistered property must throw instead of overwriting slot 0");
        assertEquals("slot-zero-value", props.getOrDefault(registered),
                "slot 0 value must remain untouched");
    }

    @Test
    void independentRegistriesWithDifferentOrdersDoNotInterfere() {
        ScriptProperty<Integer> alpha = new ScriptProperty<>("alpha", 0, Integer::valueOf);
        ScriptProperty<String> beta = new ScriptProperty<>("beta", "", s -> s);

        ScriptPropertyRegistry.Impl firstRegistry = new ScriptPropertyRegistry.Impl();
        firstRegistry.register(alpha);
        firstRegistry.register(beta);
        firstRegistry.freeze();

        ScriptPropertyRegistry.Impl secondRegistry = new ScriptPropertyRegistry.Impl();
        secondRegistry.register(beta);
        secondRegistry.register(alpha);
        secondRegistry.freeze();

        assertEquals(0, firstRegistry.ordinalOf(alpha));
        assertEquals(1, firstRegistry.ordinalOf(beta));
        assertEquals(0, secondRegistry.ordinalOf(beta));
        assertEquals(1, secondRegistry.ordinalOf(alpha));

        ScriptProperties firstProps = new ScriptProperties(firstRegistry);
        firstProps.put(alpha, 10);
        firstProps.put(beta, "first");

        ScriptProperties secondProps = new ScriptProperties(secondRegistry);
        secondProps.put(alpha, 20);
        secondProps.put(beta, "second");

        assertEquals(10, firstProps.getOrDefault(alpha));
        assertEquals("first", firstProps.getOrDefault(beta));
        assertEquals(20, secondProps.getOrDefault(alpha));
        assertEquals("second", secondProps.getOrDefault(beta));
        assertEquals(Map.of(alpha, 10, beta, "first"),
                firstProps.stream().collect(LinkedHashMap::new, (m, e) -> m.put(e.getKey(), e.getValue()), Map::putAll));
        assertEquals(Map.of(beta, "second", alpha, 20),
                secondProps.stream().collect(LinkedHashMap::new, (m, e) -> m.put(e.getKey(), e.getValue()), Map::putAll));
    }

    @Test
    void customRegistryImplementationUsesDefaultOrdinalOf() {
        ScriptProperty<String> customProp = new ScriptProperty<>("custom", "none", s -> s);
        ScriptProperty<String> absentProp = new ScriptProperty<>("absent", "none", s -> s);
        Map<String, ScriptProperty<?>> entries = new LinkedHashMap<>();
        entries.put(customProp.name, customProp);

        ScriptPropertyRegistry customRegistry = new ScriptPropertyRegistry() {
            @Override
            public void register(ScriptProperty<?> property) {
                entries.put(property.name, property);
            }

            @Override
            public Map<String, ScriptProperty<?>> view() {
                return Collections.unmodifiableMap(entries);
            }
        };

        assertEquals(0, customRegistry.ordinalOf(customProp));
        assertEquals(-1, customRegistry.ordinalOf(absentProp));
    }
}
