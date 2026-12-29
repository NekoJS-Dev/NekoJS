package com.tkisor.nekojs.api.module;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/// Public values and type declarations extracted without executing guest code.
/// Separate namespaces allow a class or enum to provide both a value and a type.
public record ModuleApi(List<Value> values, List<Definition> types,
                        List<Reexport> reexports, List<TypeImport> typeImports,
                        List<AuthoredType> augmentations) {
    private static final ModuleApi EMPTY = new ModuleApi(List.of(), List.of());

    public ModuleApi {
        values = List.copyOf(values);
        types = List.copyOf(types);
        reexports = List.copyOf(reexports);
        typeImports = List.copyOf(typeImports);
        augmentations = List.copyOf(augmentations);
        checkUnique(typeImports, TypeImport::local);
        checkUnique(values, Value::name);
        checkUnique(types, Definition::name);
    }

    public ModuleApi(List<Value> values, List<Definition> types) {
        this(values, types, List.of(), List.of());
    }

    public ModuleApi(List<Value> values, List<Definition> types, List<Reexport> reexports) {
        this(values, types, reexports, List.of());
    }

    public ModuleApi(List<Value> values, List<Definition> types, List<Reexport> reexports,
                     List<TypeImport> typeImports) {
        this(values, types, reexports, typeImports, List.of());
    }

    /// Retain only imported names used by public type expressions. A module that merely
    /// calls a helper should not publish the helper or require its editor declarations.
    public static ModuleApi inferred(List<Value> values, List<Definition> types, List<Reexport> reexports,
                                     Map<String, TypeImport> scope) {
        return inferred(values, types, reexports, scope, List.of(), Set.of());
    }

    /// Include dependencies of declarations preserved in their author's language.
    public static ModuleApi inferred(List<Value> values, List<Definition> types, List<Reexport> reexports,
                                     Map<String, TypeImport> scope, List<AuthoredType> augmentations,
                                     Set<String> authoredReferences) {
        if (scope.isEmpty()) return new ModuleApi(values, types, reexports, List.of(), augmentations);
        var names = new HashSet<>(authoredReferences);
        Consumer<ModuleType> collect = type -> {
            if (type instanceof ModuleType.Named ref) names.add(ref.name());
        };
        for (var value : values) ModuleType.visit(value.type(), collect);
        for (var type : types) ModuleType.visit(type.type(), collect);
        for (var type : types) names.remove(type.name());
        var imports = scope.values().stream().filter(item -> names.contains(item.local())).toList();
        return new ModuleApi(values, types, reexports, imports, augmentations);
    }

    public static ModuleApi empty() {
        return EMPTY;
    }

    public boolean isEmpty() {
        return values.isEmpty() && types.isEmpty() && reexports.isEmpty() && augmentations.isEmpty();
    }

    /// Collect public instance members in declaration order. Later declarations override
    /// inherited members. Follow each named definition once, even for recursive types.
    public static List<ModuleType.Member> members(ModuleType type, Map<String, Definition> definitions) {
        return shape(type, definitions, List.of()).members();
    }

    private static ModuleType.Shape shape(ModuleType type, Map<String, Definition> definitions, List<Value> overrides) {
        var members = new LinkedHashMap<String, ModuleType.Member>();
        var calls = new ArrayList<ModuleType.Signature>();
        var constructors = new ArrayList<ModuleType.Signature>();
        var seen = new HashSet<String>();
        var pending = new ArrayDeque<ModuleType>();
        pending.push(type);
        while (!pending.isEmpty()) {
            ModuleType target = pending.pop();
            if (target instanceof ModuleType.Named name && seen.add(name.name())) {
                var definition = definitions.get(name.name());
                if (definition != null) pending.push(ModuleTypeBindings.apply(definition, name.arguments()));
            } else if (target instanceof ModuleType.Intersection group) {
                group.members().reversed().forEach(pending::push);
            } else if (target instanceof ModuleType.Function function) {
                calls.addAll(function.signatures());
            } else if (target instanceof ModuleType.Constructor constructor) {
                constructors.addAll(constructor.signatures());
            } else if (target instanceof ModuleType.Refined refined) {
                pending.push(refined.view());
            } else if (target instanceof ModuleType.Shape shape) {
                calls.addAll(shape.calls());
                constructors.addAll(shape.constructors());
                for (var field : shape.members()) {
                    if (!field.isStatic()) members.put(field.name(), field);
                }
            }
        }
        for (var field : overrides) members.put(field.name(), new ModuleType.Member(field.name(), field.type()));
        return new ModuleType.Shape(List.copyOf(members.values()), calls, constructors);
    }

    /// An explicit declaration can refine a dynamic export without replacing its siblings.
    public ModuleApi overlay(ModuleApi overrides) {
        if (overrides.isEmpty()) return this;
        if (isEmpty()) return overrides;
        var links = new ArrayList<>(reexports);
        links.addAll(overrides.reexports);
        var additions = new ArrayList<>(augmentations);
        additions.addAll(overrides.augmentations);
        return new ModuleApi(merge(values, overrides.values, Value::name),
                merge(types, overrides.types, Definition::name), links,
                merge(typeImports, overrides.typeImports, TypeImport::local), additions);
    }

    /// CommonJS named exports also appear on the object returned by require and default import.
    /// An explicit default describes the whole object and takes precedence over this projection.
    public ModuleApi overlay(ModuleApi overrides, ScriptModule.Format format) {
        var merged = overlay(overrides);
        if (format != ScriptModule.Format.COMMON_JS || overrides.values.isEmpty()
                || overrides.values.stream().anyMatch(value -> value.name().equals("default"))) return merged;
        for (var value : values) {
            if (!value.name().equals("default")) continue;
            var definitions = new LinkedHashMap<String, Definition>();
            for (var type : merged.types) definitions.put(type.name(), type);
            var view = shape(value.type(), definitions, overrides.values);
            var root = new Value("default", new ModuleType.Refined(value.type(), view), value.documentation());
            return new ModuleApi(merge(merged.values, List.of(root), Value::name),
                    merged.types, merged.reexports, merged.typeImports, merged.augmentations);
        }
        return merged;
    }

    private static <T> void checkUnique(List<T> entries, Function<T, String> name) {
        var keys = new HashSet<String>();
        for (T entry : entries) {
            String key = name.apply(entry);
            if (!keys.add(key)) throw new IllegalArgumentException("Duplicate module declaration: " + key);
        }
    }

    private static <T> List<T> merge(List<T> inferred, List<T> explicit, Function<T, String> name) {
        var result = new LinkedHashMap<String, T>();
        inferred.forEach(item -> result.put(name.apply(item), item));
        explicit.forEach(item -> result.put(name.apply(item), item));
        return List.copyOf(result.values());
    }

    /// A local name used in an exported signature. Importing a type does not export it.
    public record TypeImport(String specifier, String imported, String local) {
        public TypeImport {
            ModuleNames.requireSpecifier(specifier);
            ModuleNames.requireName(imported);
            ModuleNames.requireName(local);
        }
    }

    /// A public reference to another module. The two names are the source and target names.
    /// An imported "*" selects the namespace. If exported under the same spelling, it
    /// selects all non-default exports. The index resolves these after collecting all sources.
    public record Reexport(String specifier, String imported, String exported, boolean typeOnly) {
        public Reexport {
            ModuleNames.requireName(specifier);
            ModuleNames.requireName(imported);
            ModuleNames.requireName(exported);
            if (exported.equals("*") && !imported.equals("*")) {
                throw new IllegalArgumentException("Only a wildcard can forward all exports");
            }
        }
    }

    public record Value(String name, ModuleType type, String documentation) {
        public Value {
            ModuleNames.requireName(name);
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(documentation, "documentation");
        }

        public Value(String name, ModuleType type) {
            this(name, type, "");
        }
    }

    /// Original syntax for a public type or ambient augmentation. A backend for the source language may
    /// preserve constructs such as conditional types, without imposing their syntax on others.
    public record AuthoredType(String language, String source) {
        public AuthoredType {
            ModuleNames.requireName(language);
            if (source == null || source.isBlank()) throw new IllegalArgumentException("Missing type source");
        }
    }

    public record Definition(String name, List<String> typeParameters, ModuleType type, String documentation,
                             AuthoredType authored) {
        public Definition {
            ModuleNames.requireName(name);
            typeParameters = List.copyOf(typeParameters);
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(documentation, "documentation");
        }

        public Definition(String name, List<String> typeParameters, ModuleType type, String documentation) {
            this(name, typeParameters, type, documentation, null);
        }

        public Definition(String name, ModuleType type) {
            this(name, List.of(), type, "");
        }
    }
}
