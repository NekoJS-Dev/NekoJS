package com.tkisor.nekojs.api.module;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/// Substitute the arguments of an inherited generic type without expanding named references.
/// Method-local variables may shadow an enclosing type parameter with the same name.
final class ModuleTypeBindings {
    private final Map<String, ModuleType> arguments;

    private ModuleTypeBindings(Map<String, ModuleType> arguments) {
        this.arguments = arguments;
    }

    static ModuleType apply(ModuleApi.Definition definition, List<ModuleType> arguments) {
        int count = Math.min(definition.typeParameters().size(), arguments.size());
        if (count == 0) return definition.type();
        var variables = new HashMap<String, ModuleType>();
        for (int i = 0; i < count; i++) variables.put(definition.typeParameters().get(i), arguments.get(i));
        return new ModuleTypeBindings(variables).bind(definition.type());
    }

    private ModuleType bind(ModuleType type) {
        return switch (type) {
            case ModuleType.Named named -> named.arguments().isEmpty()
                    ? arguments.getOrDefault(named.name(), named) : named(named);
            case ModuleType.Array array -> new ModuleType.Array(bind(array.element()));
            case ModuleType.Tuple tuple -> new ModuleType.Tuple(bind(tuple.items()), tuple.required(),
                    tuple.rest() == null ? null : bind(tuple.rest()));
            case ModuleType.Union union -> new ModuleType.Union(bind(union.members()));
            case ModuleType.Intersection intersection -> new ModuleType.Intersection(bind(intersection.members()));
            case ModuleType.Function function -> new ModuleType.Function(signatures(function.signatures()));
            case ModuleType.Constructor constructor -> new ModuleType.Constructor(
                    named(constructor.instance()), signatures(constructor.signatures()));
            case ModuleType.Refined refined -> new ModuleType.Refined(bind(refined.original()),
                    (ModuleType.Shape) bind(refined.view()));
            case ModuleType.Shape shape -> new ModuleType.Shape(shape.members().stream().map(field ->
                    new ModuleType.Member(field.name(), bind(field.type()), field.optional(), field.readonly(),
                            field.isStatic())).toList(), signatures(shape.calls()), signatures(shape.constructors()));
            default -> type;
        };
    }

    private ModuleType.Named named(ModuleType.Named type) {
        return new ModuleType.Named(type.name(), bind(type.arguments()));
    }

    private List<ModuleType> bind(List<ModuleType> types) {
        return types.stream().map(this::bind).toList();
    }

    private List<ModuleType.Signature> signatures(List<ModuleType.Signature> signatures) {
        return signatures.stream().map(this::signature).toList();
    }

    private ModuleType.Signature signature(ModuleType.Signature signature) {
        ModuleTypeBindings scope = this;
        if (signature.typeParameters().stream().anyMatch(arguments::containsKey)) {
            var variables = new HashMap<>(arguments);
            signature.typeParameters().forEach(variables::remove);
            scope = new ModuleTypeBindings(variables);
        }
        return new ModuleType.Signature(signature.typeParameters(), signature.parameters().stream()
                .map(scope::parameter).toList(), scope.bind(signature.returns()));
    }

    private ModuleType.Parameter parameter(ModuleType.Parameter parameter) {
        return new ModuleType.Parameter(parameter.name(), bind(parameter.type()), parameter.optional(), parameter.variadic());
    }
}
