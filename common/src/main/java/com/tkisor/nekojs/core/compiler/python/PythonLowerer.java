package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.module.ModuleNames;
import com.tkisor.nekojs.core.compiler.js.JsCode;
import com.tkisor.nekojs.core.compiler.python.PythonRuntime.Helper;
import com.tkisor.nekojs.core.compiler.python.PythonRuntime.Operation;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode.Param;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import static com.tkisor.nekojs.core.compiler.python.PythonRuntime.BUILTIN_EXCEPTIONS;

/// Lowers bound Python statements into JavaScript, anchored to the original physical lines.
final class PythonLowerer {

    private final PythonExpressions expressions;
    private int indent = 0;
    private int tempCounter = 0;
    private Set<String> locals = new LinkedHashSet<>();
    private final IdentityHashMap<Param, String> defaultValues = new IdentityHashMap<>();
    private final PythonRuntime runtime = new PythonRuntime();
    private final List<JsCode> output = new ArrayList<>();
    private final PythonOrigins origins;
    private boolean constructorBody;
    private final PythonModuleBindings bindings;
    private PythonNode.FunctionDef currentFunction;
    private String classBody;
    private String definingClass;
    private Object currentStatement;
    /// Sentinel pushed onto `loopLabels` for loops that do not have an `else` clause.
    private static final String NO_LOOP_LABEL = "";

    /// For each enclosing loop: the exit label (or `NO_LOOP_LABEL` if the loop has no else). Top = innermost.
    private Deque<String> loopLabels = new ArrayDeque<>();

    PythonLowerer(PythonModuleBindings bindings) {
        this.bindings = bindings;
        origins = bindings.origins;
        expressions = new PythonExpressions(this, runtime, origins, bindings);
    }

    JsCode lower(boolean modulesAllowed) {
        var module = bindings.module;
        if (!modulesAllowed) {
            for (var stmt : module.body()) {
                if (importsRuntimeValue(stmt) || !bindings.exports().isEmpty()
                        && !(stmt instanceof PythonNode.Import || stmt instanceof PythonNode.ImportFrom)) {
                    currentStatement = stmt;
                    throw err("Python imports and exports require ESM authoring");
                }
            }
        }
        // Only the initial import group may be instantiated before module execution.
        // Later imports must observe the preceding Python statements and side effects.
        int helpers = -1;
        String require = null;
        for (PythonNode stmt : module.body()) {
            if (stmt instanceof PythonNode.Import || stmt instanceof PythonNode.ImportFrom) {
                currentStatement = stmt;
                boolean late = helpers != -1;
                if (late && require == null && importsRuntimeValue(stmt)) {
                    require = availableName("__nekoRequire");
                    String create = availableName("__nekoCreateRequire");
                    line("import { createRequire as " + create + " } from 'node:module';");
                    line("const " + require + " = " + create + "(import.meta.filename);");
                }
                emitImport(stmt, late ? require : null);
                continue;
            }
            if (helpers == -1 && !(stmt == module.body().getFirst() && stmt instanceof PythonNode.ExprStmt e
                    && e.expr() instanceof PythonNode.StrLit)) helpers = output.size();
            emitStmt(stmt);
        }
        if (helpers == -1) helpers = output.size();
        currentStatement = null;
        // Emit the export block. Has no Python source line → no source-map entry. Skipped when
        // the module defines no names (e.g. a bare expression script stays plain JS, not ESM).
        if (!bindings.exports().isEmpty()) emitExportBlock();
        declareLocals(helpers);
        output.add(helpers, runtime.prelude());
        return new JsCode.Sequence(output);
    }

    // ---- statements ----

    private void emitStmt(PythonNode node) {
        Object previous = currentStatement;
        currentStatement = node;
        switch (node) {
            case PythonNode.Module m -> throw err("nested module");
            case PythonNode.FunctionDef f -> emitFunction(f);
            case PythonNode.ClassDef c -> emitClass(c);
            case PythonNode.With w -> emitWith(w, 0);
            case PythonNode.Match m -> emitMatch(m);
            case PythonNode.Try t -> emitTry(t);
            case PythonNode.If i -> writeIf(i, true);
            case PythonNode.For f -> {
                String label = startLoop(f.elseBody());
                boolean simple = f.target() instanceof PythonNode.Name;
                String target = simple ? emitTarget(f.target()) : temporary();
                line("for (var " + target, " of " + op(Operation.ITER) + "(", emitExpr(f.iter()), ")) {");
                loopLabels.push(label);
                indent++;
                if (!simple) emitAssignTarget(f.target(), code(target));
                for (var stmt : f.body()) emitStmt(stmt);
                indent--;
                loopLabels.pop();
                syntheticLine("}");
                endLoop(f.elseBody());
            }
            case PythonNode.While w -> {
                String label = startLoop(w.elseBody());
                line("while (" + op(Operation.TRUTHY) + "(", emitExpr(w.cond()), ")) {");
                loopLabels.push(label);
                block(w.body());
                loopLabels.pop();
                syntheticLine("}");
                endLoop(w.elseBody());
            }
            case PythonNode.Return r -> {
                if (constructorBody && r.value() != null && !(r.value() instanceof PythonNode.NoneLit)) {
                    throw err("An __init__ method may only return None");
                }
                if (r.value() == null || (constructorBody && r.value() instanceof PythonNode.NoneLit)) {
                    line(constructorBody ? "return;" : "return null;");
                } else {
                    line("return ", emitExpr(r.value()), ";");
                }
            }
            case PythonNode.Raise r -> {
                if (r.exc() == null) {
                    runtime.need(Helper.HANDLERS);
                    line("throw __nekoReraise();");
                } else {
                    runtime.need(Helper.EXC);
                    line("throw __nekoException(", emitExpr(r.exc()),
                            r.from() == null ? "" : code(", ", emitExpr(r.from())), ");");
                }
            }
            case PythonNode.Assert a -> {
                Object thrown = a.msg() != null ? emitExpr(a.msg()) : "\"AssertionError\"";
                runtime.need(Helper.EXC);
                line("if (!(" + op(Operation.TRUTHY) + "(", emitExpr(a.cond()), "))) throw new AssertionError(", thrown, ");");
            }
            case PythonNode.Del d -> d.targets().forEach(this::delete);
            case PythonNode.Yield y -> {
                if (y.from()) line("yield* ", op(Operation.ITER), "(", emitExpr(y.value()), ");");
                else line("yield ", y.value() == null ? "null" : emitExpr(y.value()), ";");
            }
            case PythonNode.Break b -> {
                String f = loopLabels.peek();
                if (f == null) throw err("Python 'break' requires an enclosing loop");
                line(f.isEmpty() ? "break;" : "break " + f + ";");
            }
            case PythonNode.Continue c -> {
                if (loopLabels.isEmpty()) throw err("Python 'continue' requires an enclosing loop");
                line("continue;");
            }
            case PythonNode.Pass p -> { /* emit nothing */ }
            case PythonNode.Assign a -> emitAssign(a);
            case PythonNode.AugAssign a -> emitAugAssign(a);
            case PythonNode.ExprStmt e -> line(emitExpr(e.expr()), ";");
            case PythonNode.Import imp -> throw err(
                    "python 'import' is only supported at module top level");
            case PythonNode.ImportFrom imp -> throw err(
                    "python 'from ... import' is only supported at module top level");
            default -> throw err("unsupported statement: " + node.getClass().getSimpleName());
        }
        currentStatement = previous;
    }

    /// Put the else suite inside the break target. JavaScript can then apply a
    /// finally clause that overrides break without leaving a stale completion flag.
    private String startLoop(List<PythonNode> otherwise) {
        if (otherwise.isEmpty()) return NO_LOOP_LABEL;
        String label = availableName("__nekoLoop" + tempCounter++);
        syntheticLine(label + ": {");
        indent++;
        return label;
    }

    private void endLoop(List<PythonNode> otherwise) {
        if (otherwise.isEmpty()) return;
        for (var statement : otherwise) emitStmt(statement);
        indent--;
        syntheticLine("}");
    }

    /// Locals for lazy expressions live in the function which evaluates them. Even a yield
    /// in the middle of a comparison or conditional stays in the original generator.
    String temporary() {
        String name = availableName("__neko_py_t" + tempCounter++);
        locals.add(name);
        return name;
    }

    private String declarations() {
        return locals.isEmpty() ? "" : "var " + String.join(", ", locals) + ";";
    }

    private void declareLocals(int offset) {
        if (!locals.isEmpty()) output.add(offset, new JsCode.Synthetic(ind() + declarations() + "\n"));
    }

    private String jsName(String name) {
        return bindings.identifier(name);
    }

    /// Defaults belong to the definition site. The same signature protocol is used
    /// for local calls, callbacks, generators and methods selected by an override.
    private String signature(String name, List<Param> params, boolean generator) {
        if (generator) runtime.need(Helper.GENERATOR);
        runtime.need(Helper.CALLS);
        var names = new ArrayList<String>();
        var defaults = new ArrayList<String>();
        boolean star = false, keywords = false;
        for (var param : params) {
            if (param.starArg()) star = true;
            else if (param.kwDict()) keywords = true;
            else {
                names.add(PythonExpressions.string(param.name()));
                if (param.defaultValue() != null) defaults.add(defaultValues.get(param));
            }
        }
        return "__nekoFunction(" + PythonExpressions.string(name) + ", [" + String.join(", ", names)
                + "], [" + String.join(", ", defaults) + "], " + star + ", " + keywords + ", " + (generator ? "__nekoGenerator" : "null") + ", ";
    }

    private void emitFunction(PythonNode.FunctionDef function) {
        boolean method = classBody != null;
        String kind = "method";
        if (method) {
            var decorators = function.decorators();
            if (decorators.size() > 1) throw err("Combining method decorators is unsupported");
            if (!decorators.isEmpty()) {
                kind = decorators.getFirst();
                if (!Set.of("classmethod", "staticmethod", "property").contains(kind)) {
                    throw err("Unsupported Python method decorator @" + kind);
                }
                if (kind.equals("property") && (function.params().size() != 1 || function.isGenerator())) {
                    throw err("A property getter must take exactly one receiver");
                }
            }
        }
        var decorators = method ? List.<String>of() : prepareDecorators(function.decorators());
        prepareDefaults(function.params(), this::capture);
        String name = function.name();
        String target = method ? "__nekoDefine(" + classBody + ", " + PythonExpressions.string(name) + ", "
                + PythonExpressions.string(kind) + ", " : "var " + jsName(name) + " = ";
        line(target, signature(name, function.params(), function.isGenerator()), function.isGenerator() ? "function*(" : "function(",
                emitParams(function.params()), ") {");
        var owner = definingClass;
        var enclosing = classBody;
        definingClass = classBody;
        classBody = null;
        emitFunctionBody(function, method && name.equals("__init__"));
        definingClass = owner;
        classBody = enclosing;
        syntheticLine(method ? "}));" : "});");
        applyDecorators(jsName(name), decorators);
    }

    String superMember(String key) {
        if (definingClass == null || currentFunction == null || currentFunction.params().isEmpty()) {
            throw err("super() requires an enclosing method and a receiver");
        }
        return "__nekoSuper(" + definingClass + ", " + jsName(currentFunction.params().getFirst().name())
                + ", " + PythonExpressions.string(key) + ")";
    }

    private boolean importsRuntimeValue(PythonNode stmt) {
        return stmt instanceof PythonNode.Import imp && imp.specs().stream().anyMatch(bindings::emits)
                || stmt instanceof PythonNode.ImportFrom from && from.specs().stream().anyMatch(bindings::emits);
    }

    private void emitImport(PythonNode stmt, String require) {
        if (stmt instanceof PythonNode.Import imp) {
            for (var spec : imp.specs()) {
                if (!bindings.emits(spec)) continue;
                if (require == null) line(esmNamespaceImport(spec));
                else line("var " + namespaceName(spec) + " = " + require + "(" + moduleSpecifier(spec.name()) + ");");
            }
        } else if (stmt instanceof PythonNode.ImportFrom from) {
            var specs = from.specs().stream().filter(bindings::emits).toList();
            if (specs.isEmpty()) return;
            if (require == null) {
                // Link by name so missing exports still fail during linking. Python
                // binds the value once, whereas an ESM imported name remains live.
                line(esmNamedImport(from.module(), specs));
                for (var spec : specs) line("var " + namespaceName(spec) + " = " + importName(spec) + ";");
            } else {
                var source = capture(require + "(" + moduleSpecifier(from.module()) + ")");
                runtime.need(Helper.EXC);
                for (var spec : specs) {
                    String key = PythonExpressions.string(spec.name());
                    line("if (!(" + key + " in Object(" + source + "))) throw new ImportError('Missing import ' + " + key + ");");
                    line("var " + namespaceName(spec) + " = " + source + "[" + key + "];");
                }
            }
        }
    }

    private String namespaceName(PythonNode.Spec s) {
        String local = s.alias() != null ? s.alias() : s.name().substring(s.name().lastIndexOf('.') + 1);
        return jsName(local);
    }

    private String esmNamespaceImport(PythonNode.Spec s) {
        return "import * as " + namespaceName(s) + " from " + moduleSpecifier(s.name()) + ";";
    }

    private static String importName(PythonNode.Spec spec) {
        return "__nekoImport$" + (spec.alias() == null ? spec.name() : spec.alias());
    }

    /// Builds the ESM named import for `from m[.sub] import a [as x], b`.
    private String esmNamedImport(String module, List<PythonNode.Spec> specs) {
        StringBuilder sb = new StringBuilder("import { ");
        for (int i = 0; i < specs.size(); i++) {
            if (i > 0) sb.append(", ");
            PythonNode.Spec s = specs.get(i);
            sb.append(s.name()).append(" as ").append(importName(s));
        }
        return sb.append(" } from ").append(moduleSpecifier(module)).append(';').toString();
    }

    /// Probe's module namespace and the runtime share a reversible specifier mapping.
    /// Other dotted imports resolve to sibling files and packages.
    private static String moduleSpecifier(String dotted) {
        return ModuleNames.fromPythonPath(dotted)
                .map(PythonExpressions::string)
                .orElseGet(() -> "'./" + dotted.replace('.', '/') + "'");
    }

    private void emitExportBlock() {
        StringBuilder sb = new StringBuilder("export { ");
        int i = 0;
        for (String n : bindings.exports()) {
            if (i++ > 0) sb.append(", ");
            String local = jsName(n);
            sb.append(local);
            if (!local.equals(n)) sb.append(" as ").append(n);
        }
        syntheticLine(sb.append(" };").toString());
    }

    /// Read dotted references before evaluating defaults or the class base.
    private List<String> prepareDecorators(List<String> names) {
        return names.stream().map(this::dottedName).map(this::capture).toList();
    }

    private void applyDecorators(String name, List<String> decorators) {
        for (int i = decorators.size() - 1; i >= 0; i--) {
            line(name + " = " + decorators.get(i) + "(" + name + ");");
        }
    }

    private String dottedName(String dotted) {
        int dot = dotted.indexOf('.');
        return dot < 0 ? jsName(dotted) : jsName(dotted.substring(0, dot)) + dotted.substring(dot);
    }

    private String availableName(String base) {
        return bindings.availableName(base);
    }

    private String capture(Object expression) {
        String name = availableName("__neko_py_t" + tempCounter++);
        line("const " + name + " = ", expression, ";");
        return name;
    }

    /// Ordinary assignment evaluates its right side before even the first target.
    private void emitAssign(PythonNode.Assign assignment) {
        if (assignment.value() == null) {
            if (assignment.targets().getFirst() instanceof PythonNode.Name n) namedLocal(n.id());
            return;
        }
        JsCode value = emitExpr(assignment.value());
        PythonNode first = assignment.targets().getFirst();
        if (assignment.targets().size() > 1 || first instanceof PythonNode.Index || first instanceof PythonNode.Attribute) {
            value = code(capture(value));
        }
        for (PythonNode target : assignment.targets()) emitAssignTarget(target, value);
    }

    private void emitAssignTarget(PythonNode target, JsCode value) {
        switch (target) {
            case PythonNode.Name n -> {
                if (classBody == null) line("var " + jsName(n.id()) + " = ", value, ";");
                else line("__nekoDefine(", classBody, ", ", PythonExpressions.string(n.id()), ", \"field\", ", value, ");");
            }
            case PythonNode.TupleLit t -> emitUnpack(t.elements(), value);
            case PythonNode.ListLit l -> emitUnpack(l.elements(), value);
            default -> store(assignmentSlot(target), value);
        }
    }

    /// Snapshot and validate each unpacking level before writing its targets left to right.
    private void emitUnpack(List<PythonNode> targets, JsCode value) {
        runtime.need(Helper.UNPACK);
        int star = -1;
        for (int i = 0; i < targets.size(); i++) {
            if (targets.get(i) instanceof PythonNode.Starred expanded) {
                if (star >= 0) throw err("multiple starred targets in assignment");
                star = i;
                targets = new ArrayList<>(targets);
                targets.set(i, expanded.value());
            }
        }
        JsCode values = code("__nekoUnpack(", value, ", " + targets.size()
                + (star < 0 ? "" : ", " + star) + ")");
        if (targets.stream().allMatch(PythonNode.Name.class::isInstance)) {
            line("var " + emitTarget(new PythonNode.TupleLit(targets)) + " = ", values, ";");
            return;
        }
        String items = capture(values);
        for (int i = 0; i < targets.size(); i++) {
            emitAssignTarget(targets.get(i), code(items + "[" + i + "]"));
        }
    }

    /// A comprehension's target bindings belong in its generator, including
    /// unpacking checks and any expressions used to compute an assignment slot.
    JsCode comprehensionAssignment(PythonNode target, String item, int depth) {
        int start = output.size();
        int parent = indent;
        try {
            indent = depth;
            emitAssignTarget(target, code(item));
            return new JsCode.Sequence(output.subList(start, output.size()));
        } finally {
            output.subList(start, output.size()).clear();
            indent = parent;
        }
    }

    /// Object and key expressions are captured once. The read precedes the RHS on a
    /// compound assignment, while an ordinary assignment has already evaluated its RHS.
    private record Slot(String receiver, String key) {
        String read() {
            return key == null ? receiver : "__nekoGetItem(" + receiver + ", " + key + ")";
        }
    }

    private void store(Slot slot, JsCode value) {
        if (slot.key() == null) line(slot.receiver(), " = ", value, ";");
        else line("__nekoSetItem(", slot.receiver(), ", ", slot.key(), ", ", value, ");");
    }

    private Slot assignmentSlot(PythonNode target) {
        return switch (target) {
            case PythonNode.Name n -> new Slot(jsName(n.id()), null);
            case PythonNode.Attribute attr -> {
                String receiver = capture(emitExpr(attr.obj()));
                yield new Slot(receiver + "." + attr.attr(), null);
            }
            case PythonNode.Index ix -> {
                if (ix.index() instanceof PythonNode.Slice) throw err("python slice assignment is not supported");
                runtime.need(Helper.STORE);
                yield new Slot(capture(emitExpr(ix.obj())), capture(emitExpr(ix.index())));
            }
            default -> throw err("invalid Python assignment target: " + target.getClass().getSimpleName());
        };
    }

    private void emitAugAssign(PythonNode.AugAssign assignment) {
        Slot slot = assignmentSlot(assignment.target());
        if (slot.key() != null) runtime.need(Helper.ITEM);
        String previous = slot.read();
        if (assignment.target() instanceof PythonNode.Name name && bindings.checked(name)) {
            namedLocal(name.id());
            previous = reference(name);
        }
        JsCode value = emitExpr(assignment.value());
        String operation = assignment.op();
        String binary = operation.substring(0, operation.length() - 1);
        if (PythonExpressions.BITWISE_AND_DIFFERENCE.contains(binary)) {
            store(slot, code(op(Operation.BITS), "(", previous, ", ", value, ", ",
                    PythonExpressions.string(binary), ", true)"));
            return;
        }
        String helper = switch (operation) {
            case "**=" -> op(Operation.POWER);
            case "//=" -> op(Operation.FLOOR_DIV);
            case "/=" -> op(Operation.DIV);
            case "%=" -> op(Operation.MOD);
            case "*=" -> op(Operation.MUL);
            case "+=" -> op(Operation.IADD);
            case "|=" -> op(Operation.UNION);
            case "@=" -> throw err("python matmul '@=' is not supported");
            default -> null;
        };
        if (helper != null) {
            store(slot, code(helper, "(", previous, ", ", value, operation.equals("|=") || operation.equals("*=") ? ", true)" : ")"));
        } else if (slot.key() == null) {
            line(previous + " " + operation + " ", value, ";");
        } else {
            store(slot, code(previous + " " + binary + " ", value));
        }
    }

    private String op(Operation operation) {
        return runtime.reference(operation);
    }

    private void emitClass(PythonNode.ClassDef c) {
        runtime.need(Helper.CLASSES);
        var decorators = prepareDecorators(c.decorators());
        String name = jsName(c.name());
        var outer = classBody;
        classBody = availableName("__nekoClass" + tempCounter++);
        line("var " + name + " = __nekoClass(class " + name,
                c.base() == null ? "" : code(" extends ", emitExpr(c.base())), " {}, (", classBody, ") => {");
        indent++;
        for (PythonNode item : c.body()) {
            currentStatement = item;
            if (item instanceof PythonNode.ExprStmt e && e.expr() instanceof PythonNode.StrLit doc) emitClassDocstring(doc);
            else emitStmt(item);
        }
        currentStatement = c;
        indent--;
        syntheticLine("});");
        classBody = outer;
        applyDecorators(name, decorators);
    }

    /// A class docstring becomes a source-mapped comment because JavaScript class bodies cannot contain bare strings.
    private void emitClassDocstring(PythonNode.StrLit doc) {
        line("// docstring: " + doc.value().replace('\n', ' ').replace('\r', ' ')
                .replace('\u2028', ' ').replace('\u2029', ' '));
    }

    private void delete(PythonNode target) {
        switch (target) {
            case PythonNode.ListLit list -> list.elements().forEach(this::delete);
            case PythonNode.TupleLit tuple -> tuple.elements().forEach(this::delete);
            case PythonNode.Name name -> {
                if (bindings.external(name)) throw err("Cannot delete an imported binding");
                runtime.need(Helper.EXC);
                String local = namedLocal(name.id());
                line("__nekoRead(", local, ", ", PythonExpressions.string(name.id()), ", ",
                        Boolean.toString(!bindings.global(name)), ");");
                line(local, " = undefined;");
            }
            case PythonNode.Index ix -> {
                if (ix.index() instanceof PythonNode.Slice) throw err("Slice deletion is unsupported");
                line(op(Operation.DELETE) + "(", emitExpr(ix.obj()), ", ", emitExpr(ix.index()), ");");
            }
            case PythonNode.Attribute member -> {
                runtime.need(Helper.ATTRIBUTES);
                line("__nekoDelAttr(", emitExpr(member.obj()), ", ", PythonExpressions.string(member.attr()), ");");
            }
            default -> throw err("Invalid deletion target");
        }
    }

    private void emitTry(PythonNode.Try statement) {
        runtime.need(Helper.HANDLERS);
        if (statement.finallyBody().isEmpty()) {
            emitProtected(statement);
            return;
        }
        String pending = temporary();
        syntheticLine(pending + " = false;");
        line("try {");
        indent++;
        emitProtected(statement);
        indent--;
        line("} catch (__nekoPending) {");
        syntheticLine("  __nekoHandled.push(__nekoPending);");
        syntheticLine("  " + pending + " = true;");
        syntheticLine("  throw __nekoPending;");
        line("} finally {");
        indent++;
        syntheticLine("try {");
        block(statement.finallyBody());
        syntheticLine("} finally { if (" + pending + ") __nekoHandled.pop(); }");
        indent--;
        syntheticLine("}");
    }

    private void emitProtected(PythonNode.Try statement) {
        if (statement.excepts().isEmpty()) {
            block(statement.body());
            return;
        }
        String success = statement.elseBody().isEmpty() ? null : temporary();
        if (success != null) syntheticLine(success + " = false;");
        line("try {");
        block(statement.body());
        if (success != null) syntheticLine(success + " = true;");
        line("} catch (__nekoErr) {");
        indent++;
        syntheticLine("__nekoHandled.push(__nekoErr);");
        syntheticLine("try {");
        indent++;
        boolean first = true;
        for (var clause : statement.excepts()) {
            line(first ? "if (" : "} else if (", clause.types().isEmpty()
                    ? "true" : expressions.exceptions(clause.types(), "__nekoErr"), ") {");
            indent++;
            if (clause.name() != null) {
                String name = jsName(clause.name());
                line("var " + name + " = __nekoErr;");
                syntheticLine("try {");
                block(clause.body());
                syntheticLine("} finally { " + name + " = undefined; }");
            } else {
                for (var item : clause.body()) emitStmt(item);
            }
            indent--;
            first = false;
        }
        syntheticLine("} else { throw __nekoErr; }");
        indent--;
        syntheticLine("} finally { __nekoHandled.pop(); }");
        indent--;
        syntheticLine("}");
        if (success != null) {
            line("if (" + success + ") {");
            block(statement.elseBody());
            syntheticLine("}");
        }
    }

    private void emitWith(PythonNode.With w, int idx) {
        if (idx == w.items().size()) {
            for (PythonNode s : w.body()) emitStmt(s);   // body sits inside the innermost try { }
            return;
        }
        PythonNode.WithItem item = w.items().get(idx);
        String ctx = capture(emitExpr(item.context()));
        // Imported managers may use getters. Snapshot both hooks once before entry and
        // preserve the receiver even if the body replaces the methods.
        String enter = capture(ctx + "?.__enter__");
        String exit = capture(ctx + "?.__exit__");
        runtime.need(Helper.HANDLERS);
        line("if (typeof " + enter + " !== 'function' || typeof " + exit
                + " !== 'function') throw new TypeError('expected a context manager');");
        String value = capture("Reflect.apply(" + enter + ", " + ctx + ", [])");
        String clean = temporary();
        line(clean + " = true;");
        line("try {");
        indent++;
        if (item.target() != null) emitAssignTarget(item.target(), code(value));
        emitWith(w, idx + 1);
        indent--;
        line("} catch (__nekoErr) {");
        indent++;
        line(clean + " = false;");
        syntheticLine("__nekoHandled.push(__nekoErr);");
        syntheticLine("try {");
        line("  if (!" + op(Operation.TRUTHY) + "(Reflect.apply(" + exit + ", " + ctx
                + ", [__nekoErr?.constructor, __nekoErr, null]))) throw __nekoErr;");
        syntheticLine("} finally { __nekoHandled.pop(); }");
        indent--;
        line("} finally {");
        indent++;
        line("if (" + clean + ") Reflect.apply(" + exit + ", " + ctx + ", [null, null, null]);");
        indent--;
        syntheticLine("}");
    }

    /// Pattern failure discards scratch values. A successful match binds names before
    /// evaluating its guard, so closures and subsequent cases observe those writes.
    private void emitMatch(PythonNode.Match match) {
        String subject = capture(emitExpr(match.subject()));
        String matched = temporary();
        line(matched + " = false;");
        for (var branch : match.cases()) {
            currentStatement = branch;
            var pattern = new PythonPatterns(this::temporary, this::reference, this::err, runtime);
            String test = pattern.test(branch.pattern(), subject);
            var captures = pattern.captures();
            line("if (!" + matched + " && " + test + ") {");
            indent++;
            captures.forEach((name, slot) -> line("var " + jsName(name) + " = " + slot + ";"));
            if (branch.guard() != null) {
                line(matched + " = " + op(Operation.TRUTHY) + "(", emitExpr(branch.guard()), ");");
                line("if (" + matched + ") {");
                indent++;
            } else {
                line(matched + " = true;");
            }
            for (var statement : branch.body()) emitStmt(statement);
            if (branch.guard() != null) {
                indent--;
                syntheticLine("}");
            }
            indent--;
            syntheticLine("}");
        }
    }

    private void writeIf(PythonNode.If branch, boolean first) {
        currentStatement = branch;
        line(first ? "if (" : "} else if (", op(Operation.TRUTHY), "(", emitExpr(branch.cond()), ")) {");
        block(branch.thenBody());
        var fallback = branch.elseBody();
        if (fallback.size() == 1 && fallback.getFirst() instanceof PythonNode.If nested) {
            writeIf(nested, false);
            return;
        }
        if (!fallback.isEmpty()) {
            syntheticLine("} else {");
            block(fallback);
        }
        syntheticLine("}");
    }

    private JsCode emitExpr(PythonNode node) {
        return expressions.lower(node);
    }

    String namedLocal(String name) {
        String local = jsName(name);
        locals.add(local);
        return local;
    }

    String reference(PythonNode.Name name) {
        if (!bindings.isBound(name)) {
            if (BUILTIN_EXCEPTIONS.contains(name.id())) runtime.need(Helper.EXC);
            if (PythonExpressions.BUILTIN_TYPES.contains(name.id())) return builtinType(name.id());
            // Builtins can also be passed as callbacks or held in a container.
            return switch (name.id()) {
                case "len" -> op(Operation.LEN);
                case "sum" -> op(Operation.SUM);
                case "min" -> op(Operation.MIN);
                case "max" -> op(Operation.MAX);
                case "sorted" -> op(Operation.SORT);
                case "next" -> op(Operation.NEXT);
                case "enumerate" -> op(Operation.ENUMERATE);
                case "map" -> op(Operation.MAP);
                case "filter" -> op(Operation.FILTER);
                case "zip" -> op(Operation.ZIP);
                case "repr" -> op(Operation.REPR);
                case "pow" -> op(Operation.POWER);
                case "divmod" -> op(Operation.DIVMOD);
                case "round" -> op(Operation.ROUND);
                case "abs" -> "Math.abs";
                case "chr" -> "String.fromCodePoint";
                default -> name.id();
            };
        }
        String value = bindings.reference(name);
        if (!bindings.checked(name)) return value;
        runtime.need(Helper.EXC);
        return "__nekoRead(" + value + ", " + PythonExpressions.string(name.id()) + ", " + !bindings.global(name) + ")";
    }

    String builtinType(String name) {
        runtime.need(Helper.TYPES);
        String implementation = switch (name) {
            case "str" -> op(Operation.PY_STR);
            case "bool" -> op(Operation.TRUTHY);
            case "int" -> op(Operation.INT);
            case "float" -> op(Operation.FLOAT);
            case "dict" -> op(Operation.DICT);
            case "range" -> op(Operation.RANGE);
            case "list" -> "(x = []) => Array.from(" + op(Operation.ITER) + "(x))";
            case "tuple" -> "(x = []) => __nekoTuple(Array.from(" + op(Operation.ITER) + "(x)))";
            case "set", "frozenset" -> {
                runtime.need(Helper.SET);
                String value = "new __nekoSet(" + op(Operation.ITER) + "(x))";
                yield "(x = []) => " + (name.equals("set") ? value : "Object.freeze(" + value + ")");
            }
            default -> throw new IllegalArgumentException("Unknown Python type " + name);
        };
        return "__nekoType(" + PythonExpressions.string(name) + ", " + implementation + ")";
    }

    JsCode lambda(PythonNode.Lambda lambda) {
        List<String> names = new ArrayList<>();
        List<JsCode> defaults = new ArrayList<>();
        prepareDefaults(lambda.params(), expression -> {
            String name = availableName("__neko_py_t" + tempCounter++);
            names.add(name);
            defaults.add(expression);
            return name;
        });
        var outerLocals = locals;
        locals = new LinkedHashSet<>();
        JsCode expression = emitExpr(lambda.body());
        JsCode function = expressions.js(signature("<lambda>", lambda.params(), lambda.generator()),
                lambda.generator() ? "function*(" : "function(", emitParams(lambda.params()),
                ") { ", declarations(), " return ", expression, "; })");
        locals = outerLocals;
        return names.isEmpty() ? function : expressions.js("((", String.join(", ", names), ") => ", function,
                ")(", expressions.join(defaults, ", "), ")");
    }

    /// Python evaluates defaults left to right in the defining scope. Immutable literal
    /// primitives can stay inline, but names, calls and containers need a stable binding.
    private void prepareDefaults(List<Param> params, Function<JsCode, String> bind) {
        for (Param param : params) {
            PythonNode value = param.defaultValue();
            if (value == null) continue;
            String literal = PythonExpressions.literal(value);
            defaultValues.put(param, literal == null ? bind.apply(emitExpr(value)) : literal);
        }
    }

    private String emitParams(List<Param> params) {
        return String.join(", ", params.stream().map(param -> jsName(param.name())).toList());
    }

    /// A target pattern (for-of / comprehension param): name or `[a, b]` destructuring.
    String emitTarget(PythonNode target) {
        return switch (target) {
            case PythonNode.Name n -> jsName(n.id());
            case PythonNode.TupleLit t -> {
                StringBuilder sb = new StringBuilder("[");
                for (int i = 0; i < t.elements().size(); i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(emitTarget(t.elements().get(i)));
                }
                yield sb.append("]").toString();
            }
            default -> throw err("Expected a name or tuple target");
        };
    }

    // ---- indent / block helpers ----

    /// A Python fallthrough returns None. A JavaScript constructor must not return null.
    private void emitFunctionBody(PythonNode.FunctionDef function, boolean constructor) {
        var body = function.body();
        var outerFunction = currentFunction;
        var outerLoops = loopLabels;
        currentFunction = function;
        loopLabels = new ArrayDeque<>();
        boolean outerConstructor = constructorBody;
        var outerLocals = locals;
        locals = new LinkedHashSet<>();
        int beginning = output.size();
        constructorBody = constructor;
        indent++;
        try {
            for (PythonNode statement : body) emitStmt(statement);
            if (!constructor && (body.isEmpty()
                    || !(body.getLast() instanceof PythonNode.Return || body.getLast() instanceof PythonNode.Raise))) {
                syntheticLine("return null;");
            }
        } finally {
            declareLocals(beginning);
            locals = outerLocals;
            currentFunction = outerFunction;
            loopLabels = outerLoops;
            indent--;
            constructorBody = outerConstructor;
        }
    }

    private void block(List<PythonNode> stmts) {
        indent++;
        for (PythonNode s : stmts) emitStmt(s);
        indent--;
    }

    private JsCode code(Object... parts) {
        return JsCode.compose(origins.anchor(currentStatement), parts);
    }

    private void line(Object... parts) {
        output.add(code(ind(), code(parts), "\n"));
    }

    private void syntheticLine(String text) {
        output.add(new JsCode.Synthetic(ind() + text + "\n"));
    }

    private IllegalArgumentException err(String message) {
        return error(-1, message);
    }

    IllegalArgumentException error(int offset, String message) {
        return origins.error(offset < 0 ? origins.anchor(currentStatement) : offset, message);
    }

    private String ind() {
        return "  ".repeat(indent);
    }
}
