package com.tkisor.nekojs.core.compiler;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/// Lexical value origins shared by the global and callback validators. This contains
/// only syntax nodes. Host classes and schema membership are resolved for each run.
final class PreflightBindings {
    private final Map<ValNode.Identifier, ValNode> origins = new IdentityHashMap<>();

    PreflightBindings(ValNode.Block root) {
        visitBody(root.stmts(), new Scope(null, true));
    }

    /// An unbound identifier represents a potential host name. A declared local
    /// with an unknown value deliberately has no origin.
    ValNode origin(ValNode.Identifier id) {
        return origins.getOrDefault(id, id);
    }

    String hostName(ValNode.Identifier id) {
        return origin(id) instanceof ValNode.Identifier root ? root.name() : null;
    }

    private static final class Scope {
        private final Scope parent;
        private final Scope function;
        private final Map<String, ValNode> values = new HashMap<>();

        Scope(Scope parent, boolean function) {
            this.parent = parent;
            this.function = function ? this : parent.function;
        }

        Scope find(String name) {
            for (Scope current = this; current != null; current = current.parent) {
                if (current.values.containsKey(name)) return current;
            }
            return null;
        }

        Scope owner(ValNode.VarDecl declaration) {
            return declaration.kind() == ValNode.DeclarationKind.VAR ? function : this;
        }
    }

    private void function(Scope parent, String name, List<String> params, List<ValNode> body) {
        Scope child = new Scope(parent, true);
        if (name != null && !name.isEmpty()) child.values.put(name, null);
        for (String param : params) child.values.put(param, null);
        visitBody(body, child);
    }

    private void visitBody(List<ValNode> body, Scope scope) {
        for (ValNode node : body) {
            if (node instanceof ValNode.VarDecl decl) {
                scope.owner(decl).values.putIfAbsent(decl.name(), null);
            } else if (node instanceof ValNode.FuncDecl fn && !fn.name().isEmpty()) {
                scope.values.put(fn.name(), null);
            } else if (node instanceof ValNode.ImportBinding binding) {
                var host = binding.module().startsWith("nekojs:event/") ?
                        new ValNode.Identifier(binding.imported(), binding.start(), binding.end()) : null;
                scope.values.put(binding.name(), host);
            }
        }
        for (ValNode node : body) visit(node, scope);
    }

    private ValNode value(ValNode expression) {
        return switch (expression) {
            case ValNode.Identifier id -> origin(id);
            case ValNode.CallExpr call -> call;
            case ValNode.MemberAccess member -> member;
            case null, default -> null;
        };
    }

    private void visit(ValNode node, Scope scope) {
        if (node == null) return;
        switch (node) {
            case ValNode.Identifier id -> {
                Scope owner = scope.find(id.name());
                if (owner != null) origins.put(id, owner.values.get(id.name()));
            }
            case ValNode.VarDecl decl -> {
                visit(decl.init(), scope);
                if (decl.init() != null) scope.owner(decl).values.put(decl.name(), value(decl.init()));
            }
            case ValNode.Assignment assignment -> {
                visit(assignment.value(), scope);
                Scope owner = scope.find(assignment.name());
                // A nested function may never run. Keep its effects local to the function.
                if (owner == null || owner.function != scope.function) owner = scope.function;
                owner.values.put(assignment.name(), value(assignment.value()));
            }
            case ValNode.Block block -> visitBody(block.stmts(), new Scope(scope, false));
            case ValNode.FuncDecl fn -> function(scope, fn.name(), fn.params(), fn.body());
            case ValNode.ArrowFunc fn -> function(scope, null, fn.params(), fn.body());
            case ValNode.ObjectMethod method -> function(scope, null, method.params(), method.body().stmts());
            default -> node.forEachChild(child -> visit(child, scope));
        }
    }
}
