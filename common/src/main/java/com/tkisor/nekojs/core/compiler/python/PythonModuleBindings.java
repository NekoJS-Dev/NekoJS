package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.module.ModuleIndex;
import com.tkisor.nekojs.api.module.ModuleNames;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode.*;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

import static com.tkisor.nekojs.core.compiler.python.PythonRuntime.BUILTIN_EXCEPTIONS;

/// Resolve each read to a declaration before deciding whether to lower a Python builtin.
/// The scope of a comprehension excludes its first iterable. Defaults use the defining scope.
final class PythonModuleBindings {
    static final Set<String> JS_RESERVED_IDENTIFIERS = Set.of(
            "break", "case", "catch", "class", "const", "continue", "debugger", "default",
            "delete", "do", "else", "enum", "export", "extends", "false", "finally", "for",
            "function", "if", "import", "in", "instanceof", "new", "null", "return", "super",
            "switch", "this", "throw", "true", "try", "typeof", "var", "void", "while", "with",
            "yield", "let", "static", "implements", "interface", "package", "private", "protected",
            "public", "await", "async", "arguments", "eval", "undefined", "NaN", "Infinity",
            "constructor", "prototype", "Object", "Set", "Map", "Array", "Math", "String", "Number",
            "Boolean", "Symbol", "JSON", "BigInt", "Error", "Reflect", "parseInt", "console", "__kw", "__posCount", "__i");

    private record Binding(String module, String member, String specifier, int offset, PythonNode definition) {
        static Binding local(int offset, PythonNode definition) {
            return new Binding(null, null, null, offset, definition);
        }
    }

    private static final class Scope {
        final Scope outer;
        final Map<String, Binding> locals = new HashMap<>();

        Scope(Scope outer) { this.outer = outer; }

        Binding find(String key) {
            for (Scope current = this; current != null; current = current.outer) {
                Binding binding = current.locals.get(key);
                if (binding != null) return binding;
            }
            return null;
        }
    }

    private final Scope global = new Scope(null);
    private final ModuleIndex modules;
    final PythonNode.Module module;
    final PythonOrigins origins;
    private final Map<Binding, FunctionDef> receivers = new IdentityHashMap<>();
    private final Map<Name, Binding> references = new IdentityHashMap<>();
    private final Set<Spec> imports = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<String> userNames = new HashSet<>();
    private final Set<String> boundNames = new LinkedHashSet<>();
    private final Map<String, String> renames = new HashMap<>();
    final PythonCalls calls = new PythonCalls(this);
    private final List<Call> keywordCalls = new java.util.ArrayList<>();
    private final Set<String> exports = new LinkedHashSet<>();
    private boolean futureAnnotations;
    private int nesting;

    PythonModuleBindings(PythonNode.Module module, PythonOrigins origins, ModuleIndex modules) {
        this.module = module;
        this.origins = origins;
        this.modules = modules;
        boolean header = true;
        for (PythonNode stmt : module.body()) {
            int offset = origins.anchor(stmt);
            if (stmt == module.body().getFirst() && stmt instanceof ExprStmt e && e.expr() instanceof StrLit) continue;
            if (stmt instanceof ImportFrom from && "__future__".equals(from.module())) {
                if (!header) throw origins.error(offset, "future imports must appear at the beginning of the module");
                if (from.star()) throw origins.error(offset, "future imports require an explicit feature");
                for (Spec spec : from.specs()) {
                    if (!"annotations".equals(spec.name()) || spec.alias() != null) {
                        throw origins.error(origins.anchor(spec, offset), "only 'from __future__ import annotations' is supported");
                    }
                }
                futureAnnotations = true;
                continue;
            }
            header = false;
            if (stmt instanceof Import imp) {
                for (Spec spec : imp.specs()) addImport(spec, spec.name(), null, offset);
            } else if (stmt instanceof ImportFrom from) {
                if ("nekojs".equals(from.module())) {
                    for (Spec spec : from.specs()) {
                        if (spec.alias() != null) {
                            throw origins.error(origins.anchor(spec, offset),
                                    "editor-only nekojs imports cannot create runtime aliases");
                        }
                    }
                    continue;
                }
                if (from.star()) throw origins.error(offset, "python 'from X import *' is not supported");
                for (Spec spec : from.specs()) addImport(spec, from.module(), spec.name(), offset);
            } else {
                if (stmt instanceof FunctionDef f) exports.add(f.name());
                if (stmt instanceof ClassDef c) exports.add(c.name());
                if (stmt instanceof Assign a) a.targets().forEach(target -> targetNames(target, exports::add));
                collect(stmt, global, offset);
            }
        }
        resolve(module, global, -1);
        keywordCalls.forEach(calls::resolve);
        for (String name : boundNames) {
            if (name.startsWith("__neko") || JS_RESERVED_IDENTIFIERS.contains(name)
                    || global.locals.containsKey(name) && BUILTIN_EXCEPTIONS.contains(name)) {
                String replacement = availableName("__neko$" + name);
                userNames.add(replacement);
                renames.put(name, replacement);
            }
        }
    }

    Set<String> exports() { return exports; }
    boolean emits(Spec spec) { return imports.contains(spec); }
    boolean isBound(Name ref) { return references.containsKey(ref); }
    String identifier(String name) { return renames.getOrDefault(name, name); }
    String reference(Name name) { return isBound(name) ? identifier(name.id()) : name.id(); }

    String availableName(String base) {
        String name = base;
        for (int i = 1; userNames.contains(name); i++) name = base + "_" + i;
        return name;
    }

    boolean isNamespace(PythonNode receiver) {
        Binding binding = receiver instanceof Name ref ? references.get(ref) : null;
        return binding != null && binding.module() != null && binding.member() == null;
    }

    PythonNode definition(Name ref) {
        Binding binding = references.get(ref);
        return binding == null ? null : binding.definition();
    }

    FunctionDef receiver(Name ref) { return receivers.get(references.get(ref)); }

    /// Follow lexical aliases and only add `new` for a resolved constructor. An imported class
    /// can appear as a named binding or as an attribute of a module namespace.
    boolean isConstructor(PythonNode callee) {
        String property = null;
        for (int depth = 0; depth < 32; depth++) {
            if (callee instanceof Attribute attr && property == null) {
                property = attr.attr();
                callee = attr.obj();
            }
            if (!(callee instanceof Name ref)) return false;
            Binding binding = references.get(ref);
            if (binding == null) return property == null && BUILTIN_EXCEPTIONS.contains(ref.id());
            if (binding.specifier() != null) {
                if (binding.member() == null) {
                    return property != null && modules.isConstructor(binding.specifier(), property);
                }
                return property == null && modules.isConstructor(binding.specifier(), binding.member());
            }
            if (property == null) {
                FunctionDef method = receivers.get(binding);
                if (method != null) return method.decorators().contains("classmethod");
                if (binding.definition() instanceof ClassDef) return true;
            }
            if (!(binding.definition() instanceof Assign a) || a.targets().stream()
                    .noneMatch(t -> t instanceof Name name && name.id().equals(ref.id()))) break;
            callee = a.value();
        }
        return false;
    }

    private void addImport(Spec spec, String module, String member, int offset) {
        String local = spec.alias() != null ? spec.alias() : spec.name().substring(spec.name().lastIndexOf('.') + 1);
        String specifier = ModuleNames.fromPythonPath(module).orElse(null);
        if (bind(global, local, new Binding(module, member, specifier, origins.anchor(spec, offset), null))) imports.add(spec);
    }

    private boolean bind(Scope scope, String name, Binding next) {
        userNames.add(name);
        boundNames.add(name);
        Binding first = scope.locals.putIfAbsent(name, next);
        if (first == null) return true;
        if (first.module() == null && next.module() == null) {
            if (first.definition() != next.definition()) scope.locals.put(name, Binding.local(first.offset(), null));
            return false;
        }
        if (next.module() != null && next.module().equals(first.module()) && Objects.equals(next.member(), first.member())) return false;
        throw origins.error(next.offset(), "import binding '" + name + "' conflicts with line "
                + origins.line(first.offset()) + "; use an explicit alias");
    }

    private void collect(PythonNode node, Scope scope, int parentOffset) {
        if (++nesting > 160) throw origins.error(parentOffset, "syntax nesting limit exceeded");
        try {
            collectBindings(node, scope, origins.anchor(node, parentOffset));
        } finally { nesting--; }
    }

    private void collectBindings(PythonNode node, Scope scope, int offset) {
        Consumer<String> declare = name -> bind(scope, name, Binding.local(offset, node));
        switch (node) {
            case FunctionDef f -> { declare.accept(f.name()); return; }
            case ClassDef c -> { declare.accept(c.name()); return; }
            case Lambda ignored -> { return; }
            case Assign a -> a.targets().forEach(t -> targetNames(t, declare));
            case AugAssign a -> targetNames(a.target(), declare);
            case For f -> targetNames(f.target(), declare);
            case With w -> w.items().forEach(item -> targetNames(item.target(), declare));
            case Walrus w -> declare.accept(w.name());
            case Try t -> t.excepts().forEach(e -> { if (e.name() != null) declare.accept(e.name()); });
            case Match m -> m.cases().forEach(c -> patternNames(c.pattern(), declare));
            default -> {}
        }
        PythonWalker.forEachChild(node, child -> collect(child, scope, offset));
    }

    private static void targetNames(PythonNode target, Consumer<String> declare) {
        if (target instanceof Name n) declare.accept(n.id());
        else if (target instanceof TupleLit tuple) tuple.elements().forEach(t -> targetNames(t, declare));
        else if (target instanceof ListLit list) list.elements().forEach(t -> targetNames(t, declare));
        else if (target instanceof Starred star) targetNames(star.value(), declare);
    }

    static void patternNames(Pattern pattern, Consumer<String> declare) {
        switch (pattern) {
            case CapturePat c -> { if (!c.name().equals("_")) declare.accept(c.name()); }
            case SequencePat s -> {
                if (s.starName() != null && !s.starName().equals("_")) declare.accept(s.starName());
                s.elements().forEach(p -> patternNames(p, declare));
            }
            case MappingPat m -> {
                m.valueNames().stream().filter(name -> !name.equals("_")).forEach(declare);
                if (m.restName() != null) declare.accept(m.restName());
            }
            case ClassPat c -> c.keyword().values().forEach(p -> patternNames(p, declare));
            case OrPat or -> patternNames(or.alts().getFirst(), declare);
            case LiteralPat ignored -> {}
        }
    }

    private void resolve(PythonNode node, Scope scope, int parentOffset) {
        if (++nesting > 160) throw origins.error(parentOffset, "syntax nesting limit exceeded");
        try {
            resolveReferences(node, scope, origins.anchor(node, parentOffset));
        } finally { nesting--; }
    }

    private void resolveReferences(PythonNode node, Scope scope, int offset) {
        switch (node) {
            case Name ref -> {
                userNames.add(ref.id());
                Binding binding = scope.find(ref.id());
                if (binding != null) references.put(ref, binding);
                else if (futureAnnotations && "annotations".equals(ref.id())) {
                    throw origins.error(offset, "future annotations is a compile-only directive, not a value");
                }
            }
            case FunctionDef f -> {
                f.decorators().forEach(this::reserveDecorator);
                function(f.params(), f.body(), scope, offset, null);
            }
            case ClassDef c -> {
                c.decorators().forEach(this::reserveDecorator);
                if (c.base() != null) resolve(c.base(), scope, offset);
                for (PythonNode item : c.body()) {
                    if (item instanceof FunctionDef method) {
                        calls.method(c, method);
                        function(method.params(), method.body(), scope, origins.anchor(item, offset),
                                method.decorators().contains("staticmethod") ? null : method);
                    } else {
                        resolve(item, scope, offset);
                    }
                }
            }
            case Call call -> {
                if (call.args().stream().anyMatch(arg -> arg instanceof Kwarg || arg instanceof Starred s && s.dictSpread())) {
                    keywordCalls.add(call);
                }
                PythonWalker.forEachChild(node, child -> resolve(child, scope, offset));
            }
            case Lambda lambda -> function(lambda.params(), List.of(lambda.body()), scope, offset, null);
            case ListComp c -> comprehension(c.clauses(), scope, offset, c.element());
            case SetComp c -> comprehension(c.clauses(), scope, offset, c.element());
            case GenExp c -> comprehension(c.clauses(), scope, offset, c.element());
            case DictComp c -> comprehension(c.clauses(), scope, offset, c.key(), c.value());
            default -> PythonWalker.forEachChild(node, child -> resolve(child, scope, offset));
        }
    }

    private void reserveDecorator(String name) {
        int dot = name.indexOf('.');
        userNames.add(dot < 0 ? name : name.substring(0, dot));
    }

    private void function(List<Param> params, List<PythonNode> body, Scope outer, int offset, FunctionDef method) {
        Scope scope = new Scope(outer);
        for (Param param : params) {
            if (param.defaultValue() != null) resolve(param.defaultValue(), outer, offset);
            if (!bind(scope, param.name(), Binding.local(offset, null))) {
                throw origins.error(offset, "duplicate parameter '" + param.name() + "'");
            }
        }
        for (var stmt : body) collect(stmt, scope, offset);
        if (method != null && !params.isEmpty()) receivers.put(scope.find(params.getFirst().name()), method);
        for (var stmt : body) resolve(stmt, scope, offset);
    }

    private void comprehension(List<CompClause> clauses, Scope outer, int offset, PythonNode... items) {
        Scope scope = new Scope(outer);
        for (CompClause clause : clauses) {
            if (clause instanceof ForComp loop) {
                targetNames(loop.target(), name -> bind(scope, name, Binding.local(offset, null)));
            }
        }
        for (CompClause clause : clauses) {
            if (clause instanceof ForComp loop) {
                resolve(loop.iter(), clause == clauses.getFirst() ? outer : scope, offset);
                resolve(loop.target(), scope, offset);
            } else if (clause instanceof IfComp guard) resolve(guard.cond(), scope, offset);
        }
        for (PythonNode item : items) resolve(item, scope, offset);
    }
}
