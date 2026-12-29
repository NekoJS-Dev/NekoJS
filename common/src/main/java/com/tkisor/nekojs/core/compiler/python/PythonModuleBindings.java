package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.module.ModuleIndex;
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
import java.util.Optional;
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
            "constructor", "prototype", "Object", "Set", "Map", "WeakMap", "Array", "Math", "String", "Number",
            "Boolean", "Symbol", "JSON", "BigInt", "ArrayBuffer", "DataView", "globalThis", "ReferenceError", "Error", "Reflect", "parseInt", "Proxy", "console", "__kw", "__posCount", "__i");

    private record Binding(String module, String member, String specifier, int offset, PythonNode definition) {
        static Binding local(int offset, PythonNode definition) {
            return new Binding(null, null, null, offset, definition);
        }
    }

    private static final class Scope {
        final Scope outer;
        boolean comprehension;
        boolean classBody;

        Scope enclosing() {
            return classBody ? outer : this;
        }
        int conditionalDepth;
        int initializer = Integer.MIN_VALUE;
        final Set<String> globals = new HashSet<>();
        final Set<String> nonlocals = new HashSet<>();
        final Set<String> used = new HashSet<>();
        final Set<String> uncertain = new HashSet<>();
        final Map<String, Binding> locals = new HashMap<>();

        Scope(Scope outer) { this.outer = outer; }

        Binding find(String key) {
            for (Scope current = this; current != null; current = current.outer) {
                if (current.globals.contains(key)) {
                    while (current.outer != null) current = current.outer;
                }
                Binding binding = current.locals.get(key);
                if (binding != null) return binding;
            }
            return null;
        }
    }

    private final Scope global = new Scope(null);
    private final Map<FunctionDef, Scope> functions = new IdentityHashMap<>();
    private final Set<String> moduleCells = new LinkedHashSet<>();
    private final Set<String> newGlobals = new LinkedHashSet<>();

    Set<String> moduleCells() { return moduleCells; }
    Set<String> newGlobals() { return newGlobals; }

    boolean outerWrite(FunctionDef function, String name) {
        var scope = functions.get(function);
        return scope != null && (scope.globals.contains(name) || scope.nonlocals.contains(name));
    }

    String target(FunctionDef function, String name) {
        var scope = functions.get(function);
        return scope != null && scope.globals.contains(name) ? "__nekoGlobals." + name : identifier(name);
    }
    private final ModuleIndex modules;

    Optional<String> specifier(String dotted) {
        return PythonImports.specifier(dotted, modules);
    }
    final PythonNode.Module module;
    final PythonOrigins origins;
    private final Set<Name> classReads = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Name> checkedReads = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Name> globalReads = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<Name, Binding> references = new IdentityHashMap<>();
    private final Set<Spec> imports = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<String> userNames = new HashSet<>();
    private final Set<String> boundNames = new LinkedHashSet<>();
    private final Map<String, String> renames = new HashMap<>();
    private final Set<String> exports = new LinkedHashSet<>();
    private boolean futureAnnotations;
    private int nesting;

    PythonModuleBindings(PythonNode.Module module, PythonOrigins origins, ModuleIndex modules) {
        this.module = module;
        this.origins = origins;
        this.modules = modules;
        boolean header = true;
        boolean executed = false;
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
                for (Spec spec : imp.specs()) addImport(spec, spec.name(), null, offset, false);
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
                for (Spec spec : from.specs()) addImport(spec, from.module(), spec.name(), offset, executed);
            } else {
                executed = true;
                collect(stmt, global, offset);
            }
        }
        resolve(module, global, -1);
        for (String name : boundNames) {
            if (name.startsWith("__neko") || JS_RESERVED_IDENTIFIERS.contains(name)
                    || BUILTIN_EXCEPTIONS.contains(name)) {
                String replacement = availableName("__neko$" + name);
                userNames.add(replacement);
                renames.put(name, replacement);
            }
        }
    }

    Set<String> exports() { return exports; }
    boolean emits(Spec spec) { return imports.contains(spec); }
    boolean classRead(Name ref) { return classReads.contains(ref); }
    boolean checked(Name ref) { return checkedReads.contains(ref); }
    boolean global(Name ref) { return globalReads.contains(ref); }
    boolean hasLexicalBinding(Name ref) { return references.containsKey(ref); }
    boolean isBound(Name ref) { return classRead(ref) || hasLexicalBinding(ref); }
    String identifier(String name) { return renames.getOrDefault(name, name); }
    String reference(Name name) {
        if (global(name) && moduleCells.contains(name.id())) return "__nekoGlobals." + name.id();
        return isBound(name) ? identifier(name.id()) : name.id();
    }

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

    boolean external(Name ref) {
        var binding = references.get(ref);
        return binding == null || binding.module() != null;
    }

    /// Follow lexical aliases and only add `new` for a resolved constructor. An imported class
    /// can appear as a named binding or as an attribute of a module namespace.
    boolean isConstructor(PythonNode callee) {
        String property = null;
        for (int depth = 0; depth < 32; depth++) {
            if (callee instanceof Name name && classRead(name)) return false;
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
            if (property == null && binding.definition() instanceof ClassDef) return true;
            if (!(binding.definition() instanceof Assign a) || a.targets().stream()
                    .noneMatch(t -> t instanceof Name name && name.id().equals(ref.id()))) break;
            callee = a.value();
        }
        return false;
    }

    private void addImport(Spec spec, String module, String member, int offset, boolean refresh) {
        String local = spec.alias() != null ? spec.alias() : spec.name().substring(spec.name().lastIndexOf('.') + 1);
        String specifier = specifier(module).orElse(null);
        // The first static import establishes the binding. A later from-import
        // must read the current member again after intervening Python statements.
        var next = new Binding(module, member, specifier, origins.anchor(spec, offset), null);
        if (bind(global, local, next) || refresh) imports.add(spec);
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
        Consumer<String> declare = name -> {
            if (scope.nonlocals.contains(name) || scope.globals.contains(name)) return;
            boolean first = bind(scope, name, Binding.local(offset, node));
            if (scope == global && (node instanceof Assign a && a.value() != null
                    || node instanceof FunctionDef || node instanceof ClassDef)) exports.add(name);
            if (node instanceof Try || node instanceof Del || first && (
                    scope.conditionalDepth != 0 || node instanceof Assign a && a.value() == null
                    || node instanceof For || node instanceof Match || node instanceof With
                    || node instanceof Walrus || node instanceof AugAssign)) {
                scope.uncertain.add(name);
            }
        };
        switch (node) {
            case ScopeDirective directive -> {
                for (String name : directive.names()) {
                    if (scope == global && directive.global()) continue;
                    if (scope == global || scope.classBody) throw origins.error(offset, "scope declaration requires a function");
                    if (scope.locals.containsKey(name)) throw origins.error(offset, "scope declaration follows binding of '" + name + "'");
                    if (directive.global()) {
                        if (scope.nonlocals.contains(name)) throw origins.error(offset, "name declared both global and nonlocal");
                        scope.globals.add(name);
                        moduleCells.add(name);
                        if (global.locals.get(name) == null) {
                            bind(global, name, Binding.local(offset, null));
                            newGlobals.add(name);
                            exports.add(name);
                        }
                        global.uncertain.add(name);
                    } else {
                        if (scope.globals.contains(name)) throw origins.error(offset, "name declared both global and nonlocal");
                        Binding enclosing = scope.outer.find(name);
                        if (enclosing == null || enclosing == global.locals.get(name)) {
                            throw origins.error(offset, "no binding for nonlocal '" + name + "'");
                        }
                        scope.nonlocals.add(name);
                    }
                }
                return;
            }
            case Import imp -> {
                for (Spec spec : imp.specs()) addLocalImport(scope, spec, spec.name(), null, offset);
                return;
            }
            case ImportFrom from -> {
                if (from.star() || from.module().equals("__future__"))
                    throw origins.error(offset, "invalid nested import");
                for (Spec spec : from.specs()) addLocalImport(scope, spec, from.module(), spec.name(), offset);
                return;
            }
            case FunctionDef f -> {
                declare.accept(f.name());
                for (var decorator : f.decorators()) collect(decorator, scope, offset);
                collectDefaults(f.params(), scope, offset);
                return;
            }
            case ClassDef c -> {
                declare.accept(c.name());
                for (var decorator : c.decorators()) collect(decorator, scope, offset);
                for (var base : c.bases()) collect(base, scope, offset);
                return;
            }
            case Lambda lambda -> {
                collectDefaults(lambda.params(), scope, offset);
                return;
            }
            case Assign a -> a.targets().forEach(t -> targetNames(t, declare));
            case AugAssign a -> targetNames(a.target(), declare);
            case Del d -> d.targets().forEach(t -> targetNames(t, declare));
            case For f -> targetNames(f.target(), declare);
            case With w -> w.items().forEach(item -> targetNames(item.target(), declare));
            case Walrus w -> declare.accept(w.name());
            case Try t -> t.excepts().forEach(e -> { if (e.name() != null) declare.accept(e.name()); });
            case Match m -> m.cases().forEach(c -> patternNames(c.pattern(), declare));
            default -> {}
        }
        boolean conditional = node instanceof If || node instanceof While || node instanceof For
                || node instanceof Try || node instanceof Match || node instanceof With;
        if (conditional) scope.conditionalDepth++;
        try {
            PythonWalker.forEachChild(node, child -> collect(child, scope, offset));
        } finally {
            if (conditional) scope.conditionalDepth--;
        }
    }

    private void collectDefaults(List<Param> params, Scope scope, int offset) {
        for (Param param : params) {
            if (param.defaultValue() != null) collect(param.defaultValue(), scope, offset);
        }
    }

    private static void targetNames(PythonNode target, Consumer<String> declare) {
        if (target instanceof Name n) declare.accept(n.id());
        else if (target instanceof TupleLit tuple) tuple.elements().forEach(t -> targetNames(t, declare));
        else if (target instanceof ListLit list) list.elements().forEach(t -> targetNames(t, declare));
        else if (target instanceof Starred star) targetNames(star.value(), declare);
    }

    static void patternNames(Pattern pattern, Consumer<String> declare) {
        switch (pattern) {
            case AsPat as -> {
                patternNames(as.inner(), declare);
                declare.accept(as.name());
            }
            case CapturePat c -> { if (!c.name().equals("_")) declare.accept(c.name()); }
            case SequencePat s -> {
                if (s.starName() != null && !s.starName().equals("_")) declare.accept(s.starName());
                s.elements().forEach(p -> patternNames(p, declare));
            }
            case MappingPat m -> {
                m.values().forEach(value -> patternNames(value, declare));
                if (m.restName() != null) declare.accept(m.restName());
            }
            case ClassPat c -> {
                c.positional().forEach(p -> patternNames(p, declare));
                c.keyword().values().forEach(p -> patternNames(p, declare));
            }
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
            case ScopeDirective directive -> {
                for (String name : directive.names()) {
                    if (scope.used.contains(name)) throw origins.error(offset, "scope declaration follows use of '" + name + "'");
                }
            }
            case Name ref -> {
                scope.used.add(ref.id());
                userNames.add(ref.id());
                if (scope.classBody && scope.locals.containsKey(ref.id())) {
                    // Class suites use a live namespace. Method bodies and comprehensions skip it.
                    classReads.add(ref);
                }
                Binding binding = scope.enclosing().find(ref.id());
                if (binding != null) {
                    references.put(ref, binding);
                    if (global.find(ref.id()) == binding) globalReads.add(ref);
                    Scope owner = scope;
                    while (owner.locals.get(ref.id()) != binding) owner = owner.outer;
                    if (owner.uncertain.contains(ref.id()) || offset < binding.offset()
                            || owner.initializer == binding.offset()) checkedReads.add(ref);
                }
                else if (futureAnnotations && "annotations".equals(ref.id())) {
                    throw origins.error(offset, "future annotations is a compile-only directive, not a value");
                }
            }
            case Assign a -> {
                int previous = scope.initializer;
                scope.initializer = offset;
                try {
                    PythonWalker.forEachChild(a, child -> resolve(child, scope, offset));
                } finally {
                    scope.initializer = previous;
                }
            }
            case FunctionDef f -> {
                for (var decorator : f.decorators()) resolve(decorator, scope, offset);
                functions.put(f, function(f.params(), f.body(), scope, offset));
            }
            case ClassDef c -> {
                for (var decorator : c.decorators()) resolve(decorator, scope, offset);
                for (var base : c.bases()) resolve(base, scope, offset);
                var suite = new Scope(scope.enclosing());
                suite.classBody = true;
                for (var item : c.body()) collect(item, suite, offset);
                for (var item : c.body()) resolve(item, suite, offset);
            }
            case Walrus w -> {
                for (Scope current = scope; current != null && current.comprehension; current = current.outer) {
                    if (current.locals.containsKey(w.name())) {
                        throw origins.error(offset, "assignment expression cannot rebind iteration variable '" + w.name() + "'");
                    }
                }
                resolve(w.value(), scope, offset);
            }
            case Lambda lambda -> function(lambda.params(), List.of(lambda.body()), scope, offset);
            case Yield y -> {
                if (scope.comprehension) throw origins.error(offset, "yield is not allowed in a comprehension");
                if (y.value() != null) resolve(y.value(), scope, offset);
            }
            case ListComp c -> comprehension(c.clauses(), scope, offset, c.element());
            case SetComp c -> comprehension(c.clauses(), scope, offset, c.element());
            case GenExp c -> comprehension(c.clauses(), scope, offset, c.element());
            case DictComp c -> comprehension(c.clauses(), scope, offset, c.key(), c.value());
            default -> PythonWalker.forEachChild(node, child -> resolve(child, scope, offset));
        }
    }

    private void addLocalImport(Scope scope, Spec spec, String module, String member, int offset) {
        String local = spec.alias() != null ? spec.alias() : spec.name().substring(spec.name().lastIndexOf('.') + 1);
        bind(scope, local, new Binding(module, member, specifier(module).orElse(null), offset, null));
        imports.add(spec);
    }

    private Scope function(List<Param> params, List<PythonNode> body, Scope outer, int offset) {
        Scope scope = new Scope(outer.enclosing());
        for (Param param : params) {
            if (param.defaultValue() != null) resolve(param.defaultValue(), outer, offset);
            if (!bind(scope, param.name(), Binding.local(offset, null))) {
                throw origins.error(offset, "duplicate parameter '" + param.name() + "'");
            }
        }
        for (var stmt : body) collect(stmt, scope, offset);
        for (var stmt : body) resolve(stmt, scope, offset);
        return scope;
    }

    private void comprehension(List<CompClause> clauses, Scope outer, int offset, PythonNode... items) {
        Scope scope = new Scope(outer.enclosing());
        scope.comprehension = true;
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
