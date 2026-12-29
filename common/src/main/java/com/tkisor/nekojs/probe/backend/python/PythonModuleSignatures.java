package com.tkisor.nekojs.probe.backend.python;

import com.tkisor.nekojs.api.module.ModuleType;
import com.tkisor.nekojs.api.module.ModuleType.Parameter;
import com.tkisor.nekojs.api.module.ModuleType.Signature;

import java.util.ArrayList;
import java.util.List;

/// Adapt generic TypeScript-style calls to Python inference. An omitted trailing argument
/// cannot bind a result type variable. Emit a separate overload for that call form.
final class PythonModuleSignatures {
    private PythonModuleSignatures() {}

    static List<Signature> overloads(List<Signature> signatures) {
        var result = new ArrayList<Signature>();
        for (Signature signature : signatures) {
            var params = signature.parameters();
            if (!params.isEmpty() && params.getLast().optional()
                    && params.getLast().type() instanceof ModuleType.Named variable
                    && signature.typeParameters().contains(variable.name()) && inferable(signature, variable.name())) {
                var prefix = params.subList(0, params.size() - 1);
                result.add(new Signature(signature.typeParameters(), prefix, signature.returns()));
                var required = params.stream().map(p -> new Parameter(p.name(), p.type(), false, p.variadic())).toList();
                result.add(new Signature(signature.typeParameters(), required, signature.returns()));
            } else result.add(signature);
        }
        return result.stream().distinct().toList();
    }

    /// TypeVars that only occur once, or only in a return type, cannot be solved by a caller.
    static boolean inferable(Signature signature, String name) {
        int occurrences = signature.parameters().stream().mapToInt(p -> uses(p.type(), name)).sum();
        return occurrences > 0 && (occurrences > 1 || uses(signature.returns(), name) > 0);
    }

    private static int uses(ModuleType type, String name) {
        return switch (type) {
            case ModuleType.Named named -> name.equals(named.name()) ? 1 : uses(named.arguments(), name);
            case ModuleType.Array array -> uses(array.element(), name);
            case ModuleType.Tuple tuple -> uses(tuple.items(), name)
                    + (tuple.rest() == null ? 0 : uses(tuple.rest(), name));
            case ModuleType.Union union -> uses(union.members(), name);
            case ModuleType.Intersection intersection -> uses(intersection.members(), name);
            case ModuleType.Function fn -> signatures(fn.signatures(), name);
            case ModuleType.Constructor ctor -> signatures(ctor.signatures(), name);
            case ModuleType.Shape shape -> shape.members().stream().mapToInt(m -> uses(m.type(), name)).sum()
                    + signatures(shape.calls(), name) + signatures(shape.constructors(), name);
            default -> 0;
        };
    }

    private static int uses(List<ModuleType> items, String name) {
        return items.stream().mapToInt(type -> uses(type, name)).sum();
    }

    private static int signatures(List<Signature> calls, String name) {
        int occurrences = 0;
        for (var call : calls) {
            if (call.typeParameters().contains(name)) continue;
            for (var param : call.parameters()) occurrences += uses(param.type(), name);
            occurrences += uses(call.returns(), name);
        }
        return occurrences;
    }
}
