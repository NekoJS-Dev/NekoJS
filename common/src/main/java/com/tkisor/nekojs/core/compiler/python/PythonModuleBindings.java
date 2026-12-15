package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.core.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/// Static imports occupy a module-wide ESM binding. Local parameters and assignments
/// shadow that binding only inside their own function.
final class PythonModuleBindings {
    private record Binding(String module, String member, int line) {}

    private final Map<PythonNode, Integer> lines;
    private final Map<String, Binding> bindings = new HashMap<>();
    private final Set<PythonNode.Spec> imports = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<PythonNode.Name> locals = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean futureAnnotations;

    PythonModuleBindings(PythonNode.Module module, Map<PythonNode, Integer> lines) {
        this.lines = lines;
        boolean header = true;
        for (PythonNode stmt : module.body()) {
            int line = lines.getOrDefault(stmt, -1);
            if (stmt == module.body().getFirst() && stmt instanceof PythonNode.ExprStmt e
                    && e.expr() instanceof PythonNode.StrLit) continue;
            if (stmt instanceof PythonNode.ImportFrom from && "__future__".equals(from.module())) {
                if (!header) throw error(line, "future imports must appear at the beginning of the module");
                if (from.star()) throw error(line, "future imports require an explicit feature");
                for (var spec : from.specs()) {
                    if (!"annotations".equals(spec.name()) || spec.alias() != null) {
                        throw error(line, "only 'from __future__ import annotations' is supported");
                    }
                }
                futureAnnotations = true;
                continue;
            }
            header = false;
            if (stmt instanceof PythonNode.Import imp) {
                for (var spec : imp.specs()) addImport(spec, spec.name(), null, line);
            } else if (stmt instanceof PythonNode.ImportFrom from) {
                if ("nekojs".equals(from.module())) continue;
                if (from.star()) throw error(line, "python 'from X import *' is not supported");
                for (var spec : from.specs()) addImport(spec, from.module(), spec.name(), line);
            } else {
                collectWrites(stmt, name -> bind(name, new Binding(null, null, line)));
            }
        }
        resolve(module, Set.of(), -1);
    }

    boolean emits(PythonNode.Spec spec) {
        return imports.contains(spec);
    }

    boolean declares(String name) {
        return bindings.containsKey(name);
    }

    boolean isBound(PythonNode.Name ref) {
        return declares(ref.id()) || locals.contains(ref);
    }

    boolean isNamespace(PythonNode receiver) {
        if (!(receiver instanceof PythonNode.Name name) || locals.contains(name)) return false;
        Binding binding = bindings.get(name.id());
        return binding != null && binding.module() != null && binding.member() == null;
    }

    private void addImport(PythonNode.Spec spec, String module, String member, int line) {
        String local = spec.alias() != null ? spec.alias() : spec.name().substring(spec.name().lastIndexOf('.') + 1);
        if (bind(local, new Binding(module, member, line))) imports.add(spec);
    }

    private boolean bind(String local, Binding next) {
        Binding first = bindings.putIfAbsent(local, next);
        if (first == null) return true;
        if (first.module() == null && next.module() == null) return false;
        if (next.module() != null && next.module().equals(first.module())
                && Objects.equals(next.member(), first.member())) return false;
        throw error(next.line(), "import binding '" + local + "' conflicts with line " + first.line() + "; use an explicit alias");
    }

    private void resolve(PythonNode node, Set<String> scope, int parentLine) {
        int line = lines.getOrDefault(node, parentLine);
        if (node instanceof PythonNode.Name ref) {
            if (scope.contains(ref.id())) locals.add(ref);
            if (futureAnnotations && "annotations".equals(ref.id()) && !isBound(ref)) {
                throw error(line, "future annotations is a compile-only directive, not a value");
            }
        } else if (node instanceof PythonNode.FunctionDef f) {
            resolveFunction(f.params(), f.body(), scope, line);
        } else if (node instanceof PythonNode.Lambda l) {
            resolveFunction(l.params(), List.of(l.body()), scope, line);
        } else {
            PythonEmitter.forEachChild(node, child -> resolve(child, scope, line));
        }
    }

    private void resolveFunction(List<PythonNode.Param> params, List<PythonNode> body, Set<String> outer, int line) {
        Set<String> scope = new HashSet<>(outer);
        for (var param : params) {
            if (param.defaultValue() != null) resolve(param.defaultValue(), outer, line);
            scope.add(param.name());
        }
        for (var stmt : body) collectWrites(stmt, scope::add);
        for (var stmt : body) resolve(stmt, scope, line);
    }

    private static void collectWrites(PythonNode node, Consumer<String> bind) {
        switch (node) {
            case PythonNode.FunctionDef f -> { bind.accept(f.name()); return; }
            case PythonNode.ClassDef c -> { bind.accept(c.name()); return; }
            case PythonNode.Lambda ignored -> { return; }
            case PythonNode.Assign a -> a.targets().forEach(target -> bindTarget(target, bind));
            case PythonNode.AugAssign a -> bindTarget(a.target(), bind);
            case PythonNode.For f -> bindTarget(f.target(), bind);
            case PythonNode.With w -> w.items().forEach(item -> bindTarget(item.target(), bind));
            case PythonNode.Walrus w -> bind.accept(w.name());
            default -> {}
        }
        PythonEmitter.forEachChild(node, child -> collectWrites(child, bind));
    }

    private static void bindTarget(PythonNode target, Consumer<String> bind) {
        if (target instanceof PythonNode.Name n) bind.accept(n.id());
        else if (target instanceof PythonNode.TupleLit tuple) tuple.elements().forEach(t -> bindTarget(t, bind));
    }

    private static IllegalArgumentException error(int line, String message) {
        return line > 0 ? new NekoCompileException(message + " (python source line " + line + ")", line, 1)
                : new IllegalArgumentException(message);
    }
}
