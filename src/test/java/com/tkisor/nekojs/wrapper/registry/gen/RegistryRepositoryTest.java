package com.tkisor.nekojs.wrapper.registry.gen;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class RegistryRepositoryTest {
    private static final Supplier<Object> LAZY = () -> fail("Collection must not invoke a derived supplier");

    @Test
    void derivedEntriesAreOrderedAndUniqueWithinEachRegistry() {
        var repository = new RegistryRepository();
        var first = Identifier.parse("test:b");
        var second = Identifier.parse("test:a");
        repository.addAdditional(Registries.ITEM, first, LAZY, first);
        var snapshot = repository.undeliveredAdditional().get(Registries.ITEM);
        repository.addAdditional(Registries.ITEM, second, LAZY, second);
        repository.addAdditional(Registries.BLOCK, first, LAZY, first);
        var duplicate = assertThrows(IllegalStateException.class,
                () -> repository.addAdditional(Registries.ITEM, first, Object::new, second));
        assertTrue(duplicate.getMessage().contains("collides with another additional object"));

        var items = repository.drainAdditional(Registries.ITEM);
        assertEquals(List.of(first, second), items.stream().map(RegistryRepository.Additional::id).toList());
        assertEquals(List.of(items.getFirst()), snapshot);
        assertSame(LAZY, items.getFirst().supplier());
        assertThrows(UnsupportedOperationException.class, snapshot::clear);
        assertThrows(UnsupportedOperationException.class, items::clear);
        assertTrue(repository.drainAdditional(Registries.ITEM).isEmpty());
        assertEquals(first, repository.drainAdditional(Registries.BLOCK).getFirst().id());
        assertTrue(repository.isEmpty());
    }

    @Test
    void mainAndDerivedCollisionsRejectOnlyTheSecondEntryInEitherOrder() {
        var id = Identifier.parse("test:tool");
        for (boolean derivedFirst : List.of(true, false)) {
            var repository = new RegistryRepository();
            var main = new RegistryObjectBuilder<Object>(id) {
                @Override public Object build() { return fail("Collection must not build the main object"); }
            };
            Runnable addMain = () -> repository.add(Registries.ITEM, main);
            Runnable addDerived = () -> repository.addAdditional(Registries.ITEM, id, LAZY, id);
            (derivedFirst ? addDerived : addMain).run();
            var failure = assertThrows(IllegalStateException.class, (derivedFirst ? addMain : addDerived)::run);
            assertTrue(failure.getMessage().contains("[NEKO-4075] Duplicate registration 'test:tool' in registry 'minecraft:item'"));
            assertEquals(derivedFirst, repository.undrained().isEmpty());
            assertEquals(!derivedFirst, repository.undeliveredAdditional().isEmpty());
            repository.add(Registries.BLOCK, main);
            assertSame(main, repository.drain(Registries.BLOCK).getFirst().builder());
            assertEquals(derivedFirst ? 0 : 1, repository.drain(Registries.ITEM).size());
            assertEquals(derivedFirst ? 1 : 0, repository.drainAdditional(Registries.ITEM).size());
            assertTrue(repository.isEmpty());
        }
    }

    @Test
    void invalidAndConflictingIdsDoNotPublishDerivedEntries() {
        var repository = new RegistryRepository();
        var id = Identifier.parse("test:item");
        assertThrows(NullPointerException.class,
                () -> repository.addAdditional(Registries.ITEM, null, LAZY, id));
        assertTrue(repository.isEmpty());
        repository.add(Registries.ITEM, new RegistryObjectBuilder<Object>(id) {
            @Override public Object build() { return fail("Collection must not invoke the main builder"); }
        });
        var duplicate = assertThrows(IllegalStateException.class,
                () -> repository.addAdditional(Registries.ITEM, id, LAZY, id));
        assertTrue(duplicate.getMessage().contains("collides with a main entry"));
        assertTrue(repository.undeliveredAdditional().isEmpty());
    }
}
