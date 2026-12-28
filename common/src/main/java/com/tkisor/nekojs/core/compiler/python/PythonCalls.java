package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.core.compiler.python.ast.PythonNode;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode.*;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/// Locates call sites which can use the module-private Python keyword protocol.
/// Method names alone are insufficient because imported JS and host objects can
/// expose unrelated methods with the same spelling.
final class PythonCalls {
    private final PythonModuleBindings bindings;
    private final Map<FunctionDef, ClassDef> owners = new IdentityHashMap<>();
    private final Map<Call, FunctionDef> targets = new IdentityHashMap<>();
    private final Set<FunctionDef> keywords = Collections.newSetFromMap(new IdentityHashMap<>());

    PythonCalls(PythonModuleBindings bindings) { this.bindings = bindings; }

    void method(ClassDef owner, FunctionDef function) { owners.put(function, owner); }

    void resolve(Call call) {
        FunctionDef target = null;
        if (call.func() instanceof Name name) {
            if (bindings.definition(name) instanceof FunctionDef fn && fn.decorators().isEmpty()) target = fn;
            if (bindings.definition(name) instanceof ClassDef cls) target = lookup(cls, "__init__");
            FunctionDef receiver = bindings.receiver(name);
            if (receiver != null && receiver.decorators().contains("classmethod")) {
                target = lookup(owners.get(receiver), "__init__");
            }
        } else if (call.func() instanceof Attribute member) {
            ClassDef owner = owner(member.obj());
            if (owner != null) target = lookup(owner, member.attr());
        }
        if (target != null && !target.decorators().contains("property")) {
            targets.put(call, target);
            keywords.add(target);
        }
    }

    boolean usesKeywords(FunctionDef function) {
        return keywords.contains(function) || function.params().stream().anyMatch(Param::kwDict);
    }

    void validate(Call call, Function<String, IllegalArgumentException> error) {
        FunctionDef function = targets.get(call);
        if (function == null) {
            throw error.apply("Python keyword arguments require a statically known local Python function or method");
        }
        if (function.params().stream().anyMatch(Param::kwDict)) return;
        boolean dropFirst = owners.containsKey(function) && !function.decorators().contains("staticmethod");
        int positional = 0;
        for (PythonNode argument : call.args()) {
            if (argument instanceof Kwarg keyword) {
                int index = -1;
                for (int i = dropFirst ? 1 : 0; i < function.params().size(); i++) {
                    Param param = function.params().get(i);
                    if (!param.starArg() && param.name().equals(keyword.name())) {
                        index = i - (dropFirst ? 1 : 0);
                        break;
                    }
                }
                if (index < 0) throw error.apply("Unknown keyword '" + keyword.name() + "' for " + function.name() + "()");
                if (index < positional) throw error.apply("Multiple values for argument '" + keyword.name() + "'");
            } else if (!(argument instanceof Starred)) positional++;
        }
    }

    ClassDef owner(PythonNode receiver) {
        if (receiver instanceof Name name) {
            if (bindings.receiver(name) != null) return owners.get(bindings.receiver(name));
            if (bindings.definition(name) instanceof ClassDef cls) return cls;
            if (bindings.definition(name) instanceof Assign a && a.targets().stream().anyMatch(target ->
                    target instanceof Name ref && name.id().equals(ref.id()))) receiver = a.value();
        }
        if (receiver instanceof Call construct && construct.func() instanceof Name name
                && bindings.definition(name) instanceof ClassDef cls) return cls;
        return null;
    }

    /// Bind only a positively identified Python method. Data, getters and
    /// host members must keep their original identities and access protocol.
    boolean bindsMethod(Attribute member) {
        ClassDef owner = owner(member.obj());
        if (owner == null) return false;
        FunctionDef method = lookup(owner, member.attr());
        if (method == null || method.name().equals("__init__")) return false;
        return method.decorators().isEmpty() || method.decorators().contains("classmethod");
    }

    private FunctionDef lookup(ClassDef owner, String method) {
        for (int depth = 0; depth < 64; depth++) {
            if (!owner.decorators().isEmpty()) return null;
            for (PythonNode item : owner.body()) {
                if (item instanceof FunctionDef fn && fn.name().equals(method)) return fn;
            }
            if (!(owner.base() instanceof Name name) || !(bindings.definition(name) instanceof ClassDef base)) break;
            owner = base;
        }
        return null;
    }
}
