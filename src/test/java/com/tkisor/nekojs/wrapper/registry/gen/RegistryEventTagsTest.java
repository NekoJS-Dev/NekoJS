package com.tkisor.nekojs.wrapper.registry.gen;
//~ mc_legacy_api

import com.tkisor.nekojs.core.NekoSharedHostAccess;
import com.tkisor.nekojs.wrapper.event.server.TagEventJS;
import com.tkisor.nekojs.wrapper.registry.BuilderTags;
import graal.graalvm.polyglot.Context;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagLoader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RegistryEventTagsTest {
    private final RegistryRepository repository = new RegistryRepository();

    @BeforeEach
    @AfterEach
    void resetTags() {
        BuilderTags.clear();
    }

    private Context context() {
        var collector = new RegistryTypesPoint.RegistryTypesCollector();
        collector.registerType(Registries.ITEM, "basic", ItemBuilder.class, ItemBuilder::new);
        collector.setDefault(Registries.ITEM, "basic");
        var types = new RegistryTypesPoint.RegistryTypes(collector.byRegistry, collector.defaults, collector.builderClasses);
        var event = new RegistryEventJS(repository, "tag-test", Registries.ITEM, types);
        var context = Context.newBuilder("js").allowHostAccess(new NekoSharedHostAccess(List.of()).get()).build();
        context.getBindings("js").putMember("event", event);
        return context;
    }

    @Test
    void rejectedDefinitionsLeaveNoTagsOnSuccessiveLoads() {
        try (var context = context()) {
            context.eval("js", "event.create('audit:tool', b => b.tag('audit:good'))");
            assertThrows(RuntimeException.class, () -> context.eval("js",
                    "event.create('audit:tool', b => b.tag('audit:good', 'audit:unwanted'))"));
            assertThrows(RuntimeException.class, () -> context.eval("js", """
                    event.create('audit:new', b => {
                      b.tag('audit:failed')
                      throw new Error('abort registration')
                    })
                    """));
        }
        assertOnlyRegistration("audit:tool", "audit:good");
    }

    @Test
    void successfulNestedRegistrationSurvivesFailureOfItsCaller() {
        try (var context = context()) {
            assertThrows(RuntimeException.class, () -> context.eval("js", """
                    event.create('audit:outer', outer => {
                      outer.tag('audit:before')
                      event.create('audit:inner', inner => inner.tag('audit:nested'))
                      outer.tag('audit:after')
                      throw new Error('abort outer registration')
                    })
                    """));
        }
        assertOnlyRegistration("audit:inner", "audit:nested");
    }

    private void assertOnlyRegistration(String item, String tag) {
        var itemId = Identifier.parse(item);
        var tagId = Identifier.parse(tag);
        assertEquals(List.of(itemId), repository.drain(Registries.ITEM).stream().map(e -> e.builder().id).toList());
        for (int load = 0; load < 2; load++) {
            Map<Identifier, List<TagLoader.EntryWithSource>> entries = new HashMap<>();
            new TagEventJS(Identifier.parse("minecraft:item"), entries).apply();
            assertEquals(Set.of(tagId), entries.keySet());
            assertEquals(List.of(itemId), entries.get(tagId).stream().map(e -> e.entry().id).toList());
        }
    }
}
