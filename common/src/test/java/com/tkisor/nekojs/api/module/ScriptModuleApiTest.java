package com.tkisor.nekojs.api.module;

import com.tkisor.nekojs.api.module.ModuleApi.Definition;
import com.tkisor.nekojs.api.module.ModuleApi.Value;
import com.tkisor.nekojs.api.module.ModuleType.Member;
import com.tkisor.nekojs.api.module.ModuleType.Named;
import com.tkisor.nekojs.api.module.ModuleType.Shape;
import com.tkisor.nekojs.api.module.ModuleType.Signature;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static com.tkisor.nekojs.api.module.ModuleType.Primitive.*;
import static com.tkisor.nekojs.api.module.ScriptModule.Format.*;
import static org.junit.jupiter.api.Assertions.*;

class ScriptModuleApiTest {
    @Test
    void registrationsAndContractsAreIndependentSnapshots() {
        var builder = ScriptModule.builder("example:math").alias("math")
                .source("math.ts", "export const scale = 2").frontend("other:typescript")
                .requires("node:fs").declaration("example", "type scale = int");
        var module = builder.build();
        builder.alias("later").requires("node:path").source("new.ts", "").declaration("another", "new");

        assertEquals(List.of("example:math", "math"), module.specifiers());
        assertEquals("math.ts", module.filename());
        assertEquals("other:typescript", module.frontend());
        assertEquals(ES_MODULE, module.format());
        assertEquals(List.of("node:fs"), module.requires());
        assertEquals(Map.of("example", "type scale = int"), module.declarations());
        assertThrows(UnsupportedOperationException.class, () -> module.aliases().add("later"));
        assertThrows(UnsupportedOperationException.class, () -> module.declarations().clear());
        assertThrows(IllegalArgumentException.class, () -> builder.declaration("example", "update"));

        var labels = new ArrayList<>(module.aliases());
        var contract = new ModuleContract(module.id(), labels, module.filename(), module.frontend(),
                module.format(), module.api(), module.declarations());
        labels.clear();
        assertEquals(module.specifiers(), contract.specifiers());
        assertThrows(UnsupportedOperationException.class, () -> contract.aliases().clear());
    }

    @Test
    void invalidOrPrivatePublicationFailsAtTheBoundary() {
        for (var id : List.of("", ".", "..", "foo:", ":foo", "pkg:../up", "a//b", "./local",
                "pkg:./x", "a:more:b", "a:b/", "a\\b", "a?b", "mod:a#b", "space id", "bad\nid")) {
            assertThrows(IllegalArgumentException.class, () -> ScriptModule.builder(id), id);
        }
        assertThrows(IllegalArgumentException.class, () -> ScriptModule.builder("a").source("missing", "").build());
        assertThrows(IllegalArgumentException.class, () -> ScriptModule.builder("a").source("a.js", "")
                .alias("a").build());
        assertThrows(IllegalArgumentException.class, () -> ScriptModule.builder("a").source("a.js", "")
                .alias("b").alias("b").build());
        assertThrows(IllegalArgumentException.class, () -> ScriptModule.builder("a").source("a.js", "")
                .frontend(" ").build());
        assertThrows(IllegalArgumentException.class, () -> ScriptModule.builder("private")
                .source("view.tsx", "").format(RESOURCE).requires("another").build());
        for (var format : List.of(BOOTSTRAP, RESOURCE)) {
            var builder = ScriptModule.builder("hidden").source("hidden.js", "").format(format);
            assertFalse(builder.build().isPublic());
            assertThrows(IllegalArgumentException.class, () -> builder.alias("alias").build());
            assertThrows(IllegalArgumentException.class, () -> new ModuleContract("hidden", List.of(),
                    "hidden.js", "foo:js", format, ModuleApi.empty(), Map.of()));
        }
    }

    @Test
    void importPathsAreReversibleAndDistinctOnCaseInsensitiveFilesystems() {
        assertEquals("nekojs.modules.node.fs.promises", ModuleNames.pythonPath("node:fs/promises"));
        var paths = new HashSet<String>();
        for (String id : List.of("node:fs", "fs", "node:fs/promises", "node:FS", "node:f.s", "node:f-s",
                "node:f_s", "node:class", "node:con", "node:aux", "node:9", "node:_x39", "_bare:fs",
                "@scope/package", "example:math", "example/math", "nekojs/jsx-runtime")) {
            String path = ModuleNames.pythonPath(id);
            assertTrue(paths.add(path.toLowerCase(Locale.ROOT)), id);
            assertTrue(path.matches("nekojs\\.modules(?:\\.[_a-z][_a-z0-9]*)+"), path);
            assertEquals(id, ModuleNames.fromPythonPath(path).orElseThrow());
        }
        for (String invalid : List.of("node.fs", "nekojs.modules.node", "nekojs.modules.node.",
                "nekojs.modules..a", "nekojs.modules.node.class", "nekojs.modules.node.con",
                "nekojs.modules.node._x", "nekojs.modules.node._xgg", "nekojs.modules.node._x6673",
                "nekojs.modules.node._x2e2e")) {
            assertTrue(ModuleNames.fromPythonPath(invalid).isEmpty(), invalid);
        }
    }

    @Test
    void explicitOverridesKeepSiblingsAndSeparateTypeAndValueNamespaces() {
        var values = new ArrayList<>(List.of(new Value("Point", UNKNOWN), new Value("version", INT)));
        var inferred = new ModuleApi(values, List.of(new Definition("Point", OBJECT)));
        values.clear();
        var explicit = new ModuleApi(List.of(new Value("Point", STRING), new Value("extra", BOOLEAN)), List.of());
        var merged = inferred.overlay(explicit);
        assertEquals(List.of(new Value("Point", STRING), new Value("version", INT), new Value("extra", BOOLEAN)),
                merged.values());
        assertEquals(inferred.types(), merged.types());
        assertEquals(UNKNOWN, inferred.values().getFirst().type());
        assertSame(merged, merged.overlay(ModuleApi.empty()));
        assertThrows(IllegalArgumentException.class, () -> new ModuleApi(merged.values().reversed(),
                List.of(new Definition("Duplicate", NUMBER), new Definition("Duplicate", INT))));
        assertThrows(IllegalArgumentException.class, () -> new ModuleApi(
                List.of(new Value("x", INT), new Value("x", BOOLEAN)), List.of()));
    }

    @Test
    void commonJsRefinementsKeepCallsAndRespectAnExplicitDefault() {
        var signature = new Signature(List.of(), STRING);
        var callable = new Shape(List.of(new Member("version", UNKNOWN)), List.of(signature), List.of());
        var inferred = new ModuleApi(List.of(new Value("default", callable), new Value("version", UNKNOWN)), List.of());
        var fields = new ModuleApi(List.of(new Value("version", INT), new Value("flag", BOOLEAN)), List.of());
        var result = inferred.overlay(fields, COMMON_JS);
        var root = assertInstanceOf(ModuleType.Refined.class, result.values().getFirst().type());
        assertSame(callable, root.original());
        assertEquals(List.of(signature), root.view().calls());
        assertEquals(List.of(new Member("version", INT), new Member("flag", BOOLEAN)), root.view().members());
        assertSame(callable, inferred.overlay(fields, ES_MODULE).values().getFirst().type());
        var explicit = new ModuleApi(List.of(new Value("default", STRING), new Value("flag", BOOLEAN)), List.of());
        assertEquals(STRING, inferred.overlay(explicit, COMMON_JS).values().getFirst().type());
    }

    @Test
    void indexResolvesAliasesAndOnlyRequiresNewForUnambiguousConstructors() {
        var point = new Named("Point");
        var make = new Signature(List.of(), point);
        var api = new ModuleApi(List.of(
                new Value("Point", new ModuleType.Constructor(point, List.of(make))),
                new Value("Factory", new Named("Alias")),
                new Value("Dual", new Shape(List.of(), List.of(make), List.of(make))),
                new Value("recursive", new Named("A"))), List.of(
                new Definition("Alias", new Named("RealFactory")),
                new Definition("RealFactory", new Shape(List.of(), List.of(), List.of(make))),
                new Definition("A", new Named("B")), new Definition("B", new Named("A"))));
        var contract = new ModuleContract("geo:point", List.of("point"), "point.ts",
                "example:ts", ES_MODULE, api, Map.of());
        var index = ModuleIndex.of(List.of(contract));
        assertSame(contract, index.resolve("point").orElseThrow());
        assertSame(index.find("geo:point", "Point").orElseThrow(), index.find("point", "Point").orElseThrow());
        assertTrue(index.isConstructor("geo:point", "Point"));
        assertTrue(index.isConstructor("point", "Factory"));
        assertFalse(index.isConstructor("point", "Dual"));
        assertFalse(index.isConstructor("point", "recursive"));
        assertFalse(index.isConstructor("point", "missing"));
        assertFalse(ModuleIndex.empty().isConstructor("point", "Point"));
        assertThrows(IllegalArgumentException.class, () -> ModuleIndex.of(List.of(contract, contract)));
    }

    @Test
    void wildcardLinksExcludeDefaultsPreserveAliasesAndRemoveAmbiguousNames() {
        var a = contract("lib:a", new ModuleApi(List.of(new Value("x", STRING), new Value("y", INT),
                new Value("common", BOOLEAN), new Value("default", INT)), List.of()));
        var b = contract("lib:b", new ModuleApi(List.of(new Value("x", INT), new Value("y", NUMBER)), List.of()));
        var source = new ModuleApi.Reexport("lib:a", "*", "*", false);
        var relay = contract("lib:relay", new ModuleApi(List.of(), List.of(), List.of(source)));
        var facade = contract("lib:facade", new ModuleApi(List.of(), List.of(), List.of(source,
                new ModuleApi.Reexport("lib:relay", "*", "*", false),
                new ModuleApi.Reexport("lib:b", "*", "*", false),
                new ModuleApi.Reexport("lib:b", "y", "y", false))));
        var index = ModuleIndex.of(List.of(facade, relay, b, a));
        assertEquals(2, index.reexports("lib:facade").size());
        assertEquals(NUMBER, index.find("lib:facade", "y").orElseThrow());
        assertEquals(BOOLEAN, index.find("lib:facade", "common").orElseThrow());
        assertTrue(index.find("lib:facade", "x").isEmpty());
        assertTrue(index.find("lib:facade", "default").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> ModuleIndex.of(List.of(relay)));
        assertThrows(IllegalArgumentException.class, () -> ModuleIndex.of(List.of(contract("lib:a", relay.api()))));
    }

    private static ModuleContract contract(String name, ModuleApi api) {
        return new ModuleContract(name, List.of(), "module.ts", "nekojs:typescript", ES_MODULE, api, Map.of());
    }

    @Test
    void visitorPreservesIdentityAndHandlesCyclicPluginTypes() {
        class Extension implements ModuleType {
            @Override
            public void forEachChild(Consumer<? super ModuleType> sink) {
                sink.accept(this);
                sink.accept(INT);
            }
        }
        var shared = new Named("Box", List.of(new Extension()));
        var separate = new Named("Box", shared.arguments());
        var make = new Signature(List.of(new ModuleType.Parameter("value", shared, false, false)), STRING);
        var shape = new Shape(List.of(new Member("value", shared), new Member("other", separate)),
                List.of(make), List.of(make));
        var seen = new ArrayList<ModuleType>();
        ModuleType.visit(shape, seen::add);
        assertSame(shape, seen.getFirst());
        assertEquals(6, seen.size());
        assertTrue(seen.containsAll(List.of(INT, STRING)));
        assertEquals(1, seen.stream().filter(type -> type == shared).count());
        assertEquals(1, seen.stream().filter(type -> type == separate).count());
        assertThrows(IllegalArgumentException.class, () -> new ModuleType.Literal(new AtomicInteger(2)));
        assertThrows(IllegalArgumentException.class, () -> new ModuleType.Literal(Double.NaN));
    }
}
