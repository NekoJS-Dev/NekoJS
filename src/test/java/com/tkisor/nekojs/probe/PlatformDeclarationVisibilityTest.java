package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.bindings.static_access.VillagerTradesJS;
import com.tkisor.nekojs.mixin.RecipeManagerMixin;
import com.tkisor.nekojs.probe.backend.typescript.AdapterAliasGenerator;
import com.tkisor.nekojs.probe.backend.typescript.IndexFileGenerator;
import com.tkisor.nekojs.probe.ir.TypeReflector;
import com.tkisor.nekojs.probe.ir.TypeScriptClassRenderer;
import com.tkisor.nekojs.probe.types.TypeAliasRegistry;
import com.tkisor.nekojs.stage.CandidateRecipeReplay;
import com.tkisor.nekojs.wrapper.event.server.BlockModificationEventJS;
import com.tkisor.nekojs.wrapper.event.server.ItemModificationEventJS;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PlatformDeclarationVisibilityTest {
    @Test
    void internalReplayMethodsAreHiddenOnBothContractAndMixin() {
        var renderer = new TypeScriptClassRenderer(new TypeAliasRegistry());
        for (var type : List.of(CandidateRecipeReplay.class, RecipeManagerMixin.class)) {
            var declaration = new TypeReflector().reflect(type);
            assertTrue(declaration.memberOmissions.isEmpty(), declaration.memberOmissions::toString);
            var rendered = renderer.render(declaration);
            if (type == RecipeManagerMixin.class) {
                assertTrue(rendered.contains("nekojs$applyScripts("), rendered);
            }
            for (var method : CandidateRecipeReplay.class.getDeclaredMethods()) {
                assertFalse(rendered.contains(method.getName()), rendered);
            }
        }
    }

    @Test
    void modificationAndTradeMethodsKeepTheirPublicContracts() {
        var renderer = new TypeScriptClassRenderer(new TypeAliasRegistry());
        var reflector = new TypeReflector();
        for (var type : List.of(BlockModificationEventJS.class, ItemModificationEventJS.class)) {
            var rendered = renderer.render(reflector.reflect(type));
            assertTrue(rendered.contains("modify("), rendered);
            assertFalse(rendered.contains("constructor("), rendered);
        }
        var trades = renderer.render(reflector.reflect(VillagerTradesJS.class));
        assertTrue(trades.contains("query(): $VillagerTradeQuery;"), trades);
        assertTrue(trades.contains("describe(): string;"), trades);
    }

    @Test
    void platformSignaturesCannotImportExcludedTypesEvenWhenScannedDirectly() {
        var aliases = new TypeAliasRegistry();
        var generator = new IndexFileGenerator(new TypeScriptClassRenderer(aliases), new AdapterAliasGenerator(aliases));
        var config = ProbeConfig.defaultConfig();
        for (var type : List.of(CandidateRecipeReplay.Prepared.class, CandidateRecipeReplay.class,
                RecipeManagerMixin.class, BlockModificationEventJS.class, ItemModificationEventJS.class,
                VillagerTradesJS.class)) {
            var declaration = new TypeReflector().reflect(type);
            assertTrue(declaration.memberOmissions.isEmpty(), declaration.memberOmissions::toString);
            generator.predeclareClass(type.getName(), declaration, Set.of());
            var excluded = generator.referencedClasses(type.getName()).stream().filter(config::isExcluded).toList();
            assertEquals(List.of(), excluded, type.getName());
        }
    }
}
