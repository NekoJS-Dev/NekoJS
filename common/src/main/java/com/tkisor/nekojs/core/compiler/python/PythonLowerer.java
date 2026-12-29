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
import java.util.Map;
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
    private final Map<PythonNode.FunctionDef, String> receiverClosures = new IdentityHashMap<>();
    private Object currentStatement;
    /// Sentinel pushed onto `loopFlags` for loops that do not have an `else` clause.
    private static final String NO_LOOP_FLAG = "";

    /// The variable bound to the current exception in each enclosing except clause (top = innermost).
    private Deque<String> errStack = new ArrayDeque<>();
    /// For each enclosing loop: the else-flag var name (or `NO_LOOP_FLAG` if the loop has no else). Top = innermost.
    private Deque<String> loopFlags = new ArrayDeque<>();

    PythonLowerer(PythonModuleBindings bindings) {
        this.bindings = bindings;
        origins = bindings.origins;
        expressions = new PythonExpressions(this, runtime, origins, bindings);
    }

    JsCode lower(boolean modulesAllowed) {
        var module = bindings.module;
        if (!modulesAllowed) {
            for (var stmt : module.body()) {
                if (stmt instanceof PythonNode.Import imp && imp.specs().stream().anyMatch(bindings::emits)
                        || stmt instanceof PythonNode.ImportFrom from && from.specs().stream().anyMatch(bindings::emits)
                        || !bindings.exports().isEmpty() && (stmt instanceof PythonNode.FunctionDef
                        || stmt instanceof PythonNode.Assign || stmt instanceof PythonNode.ClassDef)) {
                    currentStatement = stmt;
                    throw err("Python imports and exports require ESM authoring");
                }
            }
        }
        // ESM import declarations must precede all other statements; emit them first, each
        // mapped back to its Python source line. Module specifiers are relative to this file
        // (foo → ./foo, a.b.c → ./a/b/c); NekoModuleResolver probes .py / .js / index.* automatically.
        for (PythonNode stmt : module.body()) {
            if (stmt instanceof PythonNode.Import imp) {
                for (var spec : imp.specs()) {
                    if (!bindings.emits(spec)) continue;
                    currentStatement = stmt;
                    line(esmNamespaceImport(spec));
                }
            } else if (stmt instanceof PythonNode.ImportFrom from) {
                var specs = from.specs().stream().filter(bindings::emits).toList();
                if (specs.isEmpty()) continue;
                currentStatement = stmt;
                line(esmNamedImport(from.module(), specs));
            }
        }
        currentStatement = null;
        // Lowering requests helpers as it visits each operation. Fill their slot only once
        // the module is complete, so helper detection never needs a second AST traversal.
        int helpers = output.size();
        for (PythonNode stmt : module.body()) {
            if (stmt instanceof PythonNode.Import || stmt instanceof PythonNode.ImportFrom) continue;
            emitStmt(stmt);
        }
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
            case PythonNode.FunctionDef f -> {
                var decorators = prepareDecorators(f.decorators());
                prepareDefaults(f.params(), this::capture);
                if (bindings.calls.usesKeywords(f)) {
                    // Decode the keyword carrier only for functions that can receive one.
                    line("function" + (f.isGenerator() ? "* " : " ") + jsName(f.name()) + "() {");
                    emitKwPrologue(f.params(), false);
                    emitFunctionBody(f, false);
                    syntheticLine("}");
                } else {
                    line("function" + (f.isGenerator() ? "* " : " ") + jsName(f.name()) + "(" + emitParams(f.params()) + ") {");
                    emitFunctionBody(f, false);
                    syntheticLine("}");
                }
                applyDecorators(jsName(f.name()), decorators);
            }
            case PythonNode.ClassDef c -> emitClass(c);
            case PythonNode.With w -> emitWith(w, 0);
            case PythonNode.Match m -> emitMatch(m);
            case PythonNode.Try t -> {
                boolean hasElse = !t.elseBody().isEmpty();
                boolean hasFinally = !t.finallyBody().isEmpty();
                // else runs only if the try body raised nothing, so track success with a flag; it must
                // also run BEFORE finally and outside the except handlers (an else-body exception is not
                // caught by the same excepts). When both else and finally are present, wrap so finally
                // still runs after the else.
                String elseFlag = hasElse ? ("__nekoOk" + (tempCounter++)) : null;
                if (hasElse) line("var " + elseFlag + " = true;");
                boolean outerWrap = hasElse && hasFinally;
                if (outerWrap) { line("try {"); indent++; }
                line("try {");
                block(t.body());
                List<PythonNode.ExceptClause> excepts = t.excepts();
                if (!excepts.isEmpty()) {
                    boolean typed = excepts.size() > 1 || !excepts.get(0).types().isEmpty();
                    if (!typed) {
                        // bare single except → plain catch (no type check)
                        PythonNode.ExceptClause only = excepts.get(0);
                        String bound = only.name() != null ? jsName(only.name()) : "__nekoErr";
                        line("} catch (" + bound + ") {");
                        if (elseFlag != null) line(elseFlag + " = false;");
                        errStack.push(bound);
                        block(only.body());
                        errStack.pop();
                    } else {
                        // typed excepts → one catch + instanceof chain; unmatched errors rethrow.
                        line("} catch (__nekoErr) {");
                        indent++;
                        if (elseFlag != null) line(elseFlag + " = false;");
                        errStack.push("__nekoErr");
                        boolean isFirst = true;
                        boolean hasBare = false;
                        for (PythonNode.ExceptClause c : excepts) {
                            if (c.types().isEmpty()) {   // bare except — parser enforces it is last
                                hasBare = true;
                                line(isFirst ? "if (true) {" : "} else {");
                            } else {
                                line(isFirst ? "if (" : "} else if (",
                                        expressions.exceptions(c.types(), "__nekoErr"), ") {");
                            }
                            indent++;
                            if (c.name() != null) {
                                line("var " + jsName(c.name()) + " = __nekoErr;");
                            }
                            block(c.body());
                            indent--;
                            isFirst = false;
                        }
                        if (hasBare) {
                            syntheticLine("}");
                        } else {
                            line("} else {");
                            indent++;
                            line("throw __nekoErr;");
                            indent--;
                            syntheticLine("}");
                        }
                        indent--;
                        errStack.pop();
                    }
                }
                if (hasFinally && !outerWrap) {
                    line("} finally {");
                    block(t.finallyBody());
                }
                syntheticLine("}");
                if (hasElse) {
                    line("if (" + elseFlag + ") {");
                    block(t.elseBody());
                    syntheticLine("}");
                }
                if (outerWrap) {
                    indent--;
                    line("} finally {");
                    indent++;
                    block(t.finallyBody());
                    indent--;
                    syntheticLine("}");
                }
            }
            case PythonNode.If i -> writeIf(i, true);
            case PythonNode.For f -> {
                String flag = f.elseBody().isEmpty() ? null : ("__nekoBrk" + (tempCounter++));
                if (flag != null) line("var " + flag + " = true;");   // stays true unless the body `break`s
                boolean simple = f.target() instanceof PythonNode.Name;
                String target = simple ? emitTarget(f.target()) : temporary();
                line("for (var " + target, " of " + op(Operation.ITER) + "(", emitExpr(f.iter()), ", true)) {");
                loopFlags.push(flag != null ? flag : NO_LOOP_FLAG);
                indent++;
                if (!simple) emitAssignTarget(f.target(), code(target));
                for (var stmt : f.body()) emitStmt(stmt);
                indent--;
                loopFlags.pop();
                syntheticLine("}");
                if (flag != null) {
                    line("if (" + flag + ") {");
                    block(f.elseBody());
                    syntheticLine("}");
                }
            }
            case PythonNode.While w -> {
                String flag = w.elseBody().isEmpty() ? null : ("__nekoBrk" + (tempCounter++));
                if (flag != null) line("var " + flag + " = true;");
                line("while (" + op(Operation.TRUTHY) + "(", emitExpr(w.cond()), ")) {");
                loopFlags.push(flag != null ? flag : NO_LOOP_FLAG);
                block(w.body());
                loopFlags.pop();
                syntheticLine("}");
                if (flag != null) {
                    line("if (" + flag + ") {");
                    block(w.elseBody());
                    syntheticLine("}");
                }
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
                    if (errStack.isEmpty()) {
                        throw err("python bare 'raise' is only valid inside an except clause");
                    }
                    line("throw " + errStack.peek() + ";");   // re-raise the current exception
                } else if (r.exc() instanceof PythonNode.Name rn && bindings.isConstructor(rn)) {
                    // raise Cls == raise Cls() (Python semantics): a bare class name (built-in exception, user class, or
                    // exception class alias) must be instantiated before throwing; throwing the class object itself makes
                    // `except Cls` fail its instanceof test, and the exception escapes uncaught.
                    if (!bindings.isBound(rn)) runtime.need(Helper.EXC);
                    line("throw new " + reference(rn) + "();");
                } else if (r.exc() instanceof PythonNode.Attribute attr && bindings.isConstructor(attr)) {
                    line("throw new ", emitExpr(attr), "();");
                } else {
                    // raise ValueError('x') -> throw new ValueError("x") (the built-in exception classes come from the prelude)
                    line("throw ", emitExpr(r.exc()), ";");
                }
            }
            case PythonNode.Assert a -> {
                Object thrown = a.msg() != null ? emitExpr(a.msg()) : "\"AssertionError\"";
                runtime.need(Helper.EXC);
                line("if (!(" + op(Operation.TRUTHY) + "(", emitExpr(a.cond()), "))) throw new AssertionError(", thrown, ");");
            }
            case PythonNode.Del d -> {
                for (PythonNode t : d.targets()) {
                    if (t instanceof PythonNode.Name n) {
                        // `delete x;` is a syntax error in ESM strict mode and JS cannot unbind a var, which is what Python's
                        // del x means, so it is a compile error; only del d[k] / del obj.attr are supported.
                        throw err("python 'del " + n.id()
                                + "' is not supported (JS cannot unbind a name; use del d[key] / del obj.attr)");
                    }
                    if (t instanceof PythonNode.Index ix) {
                        if (ix.index() instanceof PythonNode.Slice) throw err("Slice deletion is unsupported");
                        line(op(Operation.DELETE) + "(", emitExpr(ix.obj()), ", ", emitExpr(ix.index()), ");");
                    } else if (t instanceof PythonNode.Attribute) line("delete ", emitExpr(t), ";");
                    else throw err("Invalid deletion target");
                }
            }
            case PythonNode.Yield y -> {
                if (y.from()) line("yield* ", op(Operation.ITER), "(", emitExpr(y.value()), ");");
                else line("yield ", y.value() == null ? "" : emitExpr(y.value()), ";");
            }
            case PythonNode.Break b -> {
                String f = loopFlags.peek();
                if (f == null) throw err("Python 'break' requires an enclosing loop");
                if (!f.isEmpty()) line(f + " = false;");   // mark the nearest loop as broken (skips its else)
                line("break;");
            }
            case PythonNode.Continue c -> {
                if (loopFlags.isEmpty()) throw err("Python 'continue' requires an enclosing loop");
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

    /// Bind ordinary and rest arguments only after distinguishing the private keyword carrier.
    /// Methods receive the instance or class directly from JavaScript.
    private void emitKwPrologue(List<Param> params, boolean skipFirst) {
        runtime.need(Helper.KEYWORDS);
        List<Param> positional = new ArrayList<>();
        Param starParam = null;
        Param kwParam = null;
        for (Param p : params) {
            if (p.kwDict()) kwParam = p;
            else if (p.starArg()) starParam = p;
            else positional.add(p);
        }
        int start = skipFirst ? 1 : 0;
        line("var __nekoLast = arguments.length > 0 ? arguments[arguments.length - 1] : undefined;");
        line("var __nekoHasKw = (typeof __nekoLast === \"object\" && __nekoLast !== null && __nekoLast[__nekoKw] === true);");
        line("var __kw = __nekoHasKw ? __nekoLast : {};");
        line("var __posCount = arguments.length - (__nekoHasKw ? 1 : 0);");
        for (int i = start; i < positional.size(); i++) {
            Param p = positional.get(i);
            String def = defaultValues.getOrDefault(p, "undefined");
            String supplied = "Object.hasOwn(__kw, " + PythonExpressions.string(p.name()) + ")";
            line("if (__posCount > " + (i - start) + " && " + supplied
                    + ") throw new TypeError(" + PythonExpressions.string("multiple values for argument '" + p.name() + "'") + ");");
            if (p.defaultValue() == null) {
                line("if (__posCount <= " + (i - start) + " && !" + supplied
                        + ") throw new TypeError(" + PythonExpressions.string("missing required argument '" + p.name() + "'") + ");");
            }
            String pick = "(__posCount > " + (i - start) + ") ? arguments[" + (i - start) + "]"
                    + " : (" + supplied + " ? __kw[" + PythonExpressions.string(p.name()) + "] : " + def + ")";
            line("var " + jsName(p.name()) + " = " + pick + ";");
        }
        if (starParam == null) {
            line("if (__posCount > " + (positional.size() - start) + ") throw new TypeError('too many positional arguments');");
        } else {
            line("var " + jsName(starParam.name()) + " = [];");
            line("for (var __i = " + (positional.size() - start) + "; __i < __posCount; __i++) "
                    + jsName(starParam.name()) + ".push(arguments[__i]);");
        }
        StringBuilder excl = new StringBuilder("true");
        for (int i = start; i < positional.size(); i++) excl.append(" && __nekoK !== ").append(PythonExpressions.string(positional.get(i).name()));
        if (kwParam == null) {
            line("for (const __nekoK of Object.keys(__kw)) { if (" + excl
                    + ") throw new TypeError('unknown keyword: ' + __nekoK); }");
        } else {
            line("var " + jsName(kwParam.name()) + " = {};");
            line("for (const __nekoK of Object.keys(__kw)) { if (" + excl + ") Object.defineProperty("
                    + jsName(kwParam.name()) + ", __nekoK, { value: __kw[__nekoK], enumerable: true,"
                    + " writable: true, configurable: true }); }");
        }
    }

    /// Builds the ESM import for one `import m[.sub][ as alias]` spec. Dots map to path
    /// separators (`a.b.c` → `./a/b/c`); the local binding is the alias or the leaf
    /// segment, so `import utils` exposes a namespace accessed as `utils.x`.
    private String esmNamespaceImport(PythonNode.Spec s) {
        String local = s.alias() != null ? s.alias() : lastSegment(s.name());
        return "import * as " + jsName(local) + " from " + moduleSpecifier(s.name()) + ";";
    }

    /// Builds the ESM named import for `from m[.sub] import a [as x], b`.
    private String esmNamedImport(String module, List<PythonNode.Spec> specs) {
        StringBuilder sb = new StringBuilder("import { ");
        for (int i = 0; i < specs.size(); i++) {
            if (i > 0) sb.append(", ");
            PythonNode.Spec s = specs.get(i);
            String imported = s.name();
            String local = jsName(s.alias() != null ? s.alias() : imported);
            sb.append(imported);
            if (!imported.equals(local)) sb.append(" as ").append(local);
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
        JsCode value = emitExpr(assignment.value());
        PythonNode first = assignment.targets().getFirst();
        if (assignment.targets().size() > 1 || first instanceof PythonNode.Index || first instanceof PythonNode.Attribute) {
            value = code(capture(value));
        }
        for (PythonNode target : assignment.targets()) emitAssignTarget(target, value);
    }

    private void emitAssignTarget(PythonNode target, JsCode value) {
        switch (target) {
            case PythonNode.Name n -> line("var " + jsName(n.id()) + " = ", value, ";");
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
                String receiver = attr.obj() instanceof PythonNode.Name n && bindings.receiver(n) == currentFunction
                        && currentFunction != null ? "this" : capture(emitExpr(attr.obj()));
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
        JsCode value = emitExpr(assignment.value());
        String operation = assignment.op();
        String binary = operation.substring(0, operation.length() - 1);
        if (PythonExpressions.BITWISE_AND_DIFFERENCE.contains(binary)) {
            store(slot, code(op(Operation.BITS), "(", previous, ", ", value, ", ",
                    PythonExpressions.string(binary), ", true)"));
            return;
        }
        String helper = switch (operation) {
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
        var decorators = prepareDecorators(c.decorators());
        JsCode header = code("class " + jsName(c.name()));
        if (c.base() != null) {
            JsCode base = emitExpr(c.base());
            boolean hasDefaults = c.body().stream().anyMatch(member -> member instanceof PythonNode.FunctionDef method
                    && method.params().stream().anyMatch(p -> p.defaultValue() != null));
            header = code(header, " extends ", hasDefaults ? capture(base) : base);
        }
        // Method defaults belong to the class definition, before any instance is created.
        for (PythonNode member : c.body()) {
            if (member instanceof PythonNode.FunctionDef method) {
                currentStatement = member;
                prepareDefaults(method.params(), this::capture);
            }
        }
        currentStatement = c;
        line(header, " {");
        indent++;
        for (PythonNode member : c.body()) {
            currentStatement = member;
            if (member instanceof PythonNode.FunctionDef m) emitMethod(m);
            else if (member instanceof PythonNode.Assign a) emitClassField(a);
            else if (member instanceof PythonNode.ExprStmt e && e.expr() instanceof PythonNode.StrLit doc)
                emitClassDocstring(doc);
            else emitStmt(member);
        }
        currentStatement = c;
        indent--;
        syntheticLine("}");
        applyDecorators(jsName(c.name()), decorators);
    }

    /// Emits a class-body assignment as an instance field, accessible through `self`
    /// rather than the class. Only a single name is supported as the assignment target.
    private void emitClassField(PythonNode.Assign a) {
        if (a.targets().size() != 1 || !(a.targets().get(0) instanceof PythonNode.Name n)) {
            throw err(
                    "python class-body assignments support only a single name target");
        }
        // Computed property names preserve reserved identifiers without renaming the field.
        String fieldName = PythonModuleBindings.JS_RESERVED_IDENTIFIERS.contains(n.id())
                ? "[" + PythonExpressions.string(n.id()) + "]"
                : n.id();
        line(fieldName + " = ", emitExpr(a.value()), ";");
    }

    /// A class docstring becomes a source-mapped comment because JavaScript class bodies cannot contain bare strings.
    private void emitClassDocstring(PythonNode.StrLit doc) {
        line("// docstring: " + doc.value().replace('\n', ' ').replace('\r', ' ')
                .replace('\u2028', ' ').replace('\u2029', ' '));
    }

    private void emitMethod(PythonNode.FunctionDef m) {
        List<String> decos = m.decorators();
        boolean isStatic = decos.contains("staticmethod");
        boolean isClass = decos.contains("classmethod");
        boolean isProp = decos.contains("property");
        for (String d : decos) {
            if (!d.equals("staticmethod") && !d.equals("classmethod") && !d.equals("property")) {
                throw err(
                        "python method decorators other than @staticmethod/@classmethod/@property are not supported (got @" + d + ")");
            }
        }
        if (decos.size() > 1) throw err("Combining method decorators is unsupported");
        if (isProp && (m.params().size() != 1 || m.isGenerator())) {
            throw err("A property getter must take exactly one receiver");
        }
        String star = m.isGenerator() ? "*" : "";   // generator method: *name(...)
        String name = jsMethodName(m.name());
        // Reserved method names are legal as raw property names (e.g. `new() {}`), EXCEPT
        // `constructor` and `prototype`: raw forms have special JS class-body meanings. Emit
        // computed names for those two so they remain normal callable methods.
        if ("constructor".equals(m.name()) || "prototype".equals(m.name())) {
            name = "[" + PythonExpressions.string(name) + "]";
        }
        String prefix = isProp ? "get " : (isStatic || isClass) ? "static " : "";
        String params = isStatic ? emitParams(m.params()) : dropFirstParam(m.params());
        if (bindings.calls.usesKeywords(m)) {
            line(prefix + star + name + "() {");
            emitKwPrologue(m.params(), !isStatic);   // instance/class/property drop the leading self/cls
        } else {
            line(prefix + star + name + "(" + params + ") {");
        }
        emitFunctionBody(m, name.equals("constructor") && prefix.isEmpty());
        syntheticLine("}");
    }

    /// Drops the leading self/cls parameter of an instance method.
    private String dropFirstParam(List<Param> params) {
        if (params.isEmpty()) return "";
        return emitParams(params.subList(1, params.size()));
    }

    static String jsMethodName(String name) {
        return switch (name) {
            case "__init__" -> "constructor";
            case "__str__" -> "toString";
            default -> name;   // snake_case etc. preserved (valid JS method names)
        };
    }

    private static String lastSegment(String dotted) {
        int idx = dotted.lastIndexOf('.');
        return idx < 0 ? dotted : dotted.substring(idx + 1);
    }

    /// Enter before opening the cleanup region. Failure to enter an inner
    /// context unwinds only the contexts which were successfully acquired.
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
        String entered = "typeof " + enter + " === \"function\" ? Reflect.apply(" + enter + ", " + ctx + ", []) : " + ctx;
        String value = item.target() == null ? null : capture(entered);
        if (value == null) line(entered, ";");
        line("try {");
        indent++;
        if (item.target() != null) emitAssignTarget(item.target(), code(value));
        emitWith(w, idx + 1);
        indent--;
        line("} finally {");
        indent++;
        line("if (typeof " + exit + " === \"function\") Reflect.apply(" + exit + ", " + ctx + ", []);");
        indent--;
        syntheticLine("}");
    }

    /// A guard sees tentative bindings in a nested block. Committing them only
    /// on success keeps later cases independent, even when the guard yields.
    private void emitMatch(PythonNode.Match match) {
        String subject = capture(emitExpr(match.subject()));
        String matched = temporary();
        line(matched + " = false;");
        for (var branch : match.cases()) {
            currentStatement = branch;
            var pattern = new PythonPatterns(this::temporary, PythonExpressions::patternLiteral, this::dottedName, this::err, runtime);
            String test = pattern.test(branch.pattern(), subject);
            var captures = pattern.captures();
            line("if (!" + matched + " && " + test + ") {");
            indent++;
            if (branch.guard() != null) {
                syntheticLine("{");
                indent++;
                captures.forEach((name, slot) -> line("let " + jsName(name) + " = " + slot + ";"));
                line(matched + " = " + op(Operation.TRUTHY) + "(", emitExpr(branch.guard()), ");");
                indent--;
                syntheticLine("}");
                line("if (" + matched + ") {");
                indent++;
            } else {
                line(matched + " = true;");
            }
            captures.forEach((name, slot) -> line("var " + jsName(name) + " = " + slot + ";"));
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
            // These single-value operations are first-class callbacks as well.
            return switch (name.id()) {
                case "len" -> op(Operation.LEN);
                case "str" -> op(Operation.PY_STR);
                case "bool" -> op(Operation.TRUTHY);
                case "int" -> op(Operation.INT);
                case "sum" -> op(Operation.SUM);
                case "round" -> op(Operation.ROUND);
                case "float" -> "Number";
                case "abs" -> "Math.abs";
                case "chr" -> "String.fromCodePoint";
                default -> name.id();
            };
        }
        var method = bindings.receiver(name);
        if (method == null) return bindings.reference(name);
        if (method == currentFunction) return "this";
        return receiverClosures.computeIfAbsent(method, key ->
                availableName("__nekoReceiver" + tempCounter++)) + "()";
    }

    JsCode lambda(PythonNode.Lambda lambda) {
        if (lambda.params().stream().anyMatch(Param::kwDict)) {
            throw expressions.error("Python **kwargs is unsupported in a lambda (use def)");
        }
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
        JsCode body = locals.isEmpty() ? expressions.js("(", expression, ")")
                : expressions.js("{ ", declarations(), " return ", expression, "; }");
        locals = outerLocals;
        JsCode function = expressions.js("((", emitParams(lambda.params()), ") => ", body, ")");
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
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < params.size(); i++) {
            if (i > 0) sb.append(", ");
            Param p = params.get(i);
            if (p.starArg()) sb.append("...");
            sb.append(jsName(p.name()));
            if (p.defaultValue() != null) sb.append(" = ").append(defaultValues.get(p));
        }
        return sb.toString();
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
        var outerLoops = loopFlags;
        var outerErrors = errStack;
        currentFunction = function;
        loopFlags = new ArrayDeque<>();
        errStack = new ArrayDeque<>();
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
            String receiver = receiverClosures.remove(function);
            if (receiver != null) {
                // A derived constructor may create the closure before calling super().
                output.add(beginning, new JsCode.Synthetic(ind() + "const " + receiver + " = () => this;\n"));
            }
            locals = outerLocals;
            currentFunction = outerFunction;
            loopFlags = outerLoops;
            errStack = outerErrors;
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
