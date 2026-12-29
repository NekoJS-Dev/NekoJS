package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.core.compiler.MappedWriter;
import com.tkisor.nekojs.core.compiler.js.JsCode;

/// A disposal stack belongs to a lexical statement list. The generated try/finally keeps
/// return, break, yield, await, this and super in their original function.
final class ResourceManagement {
    static final class Block {
        private String stack;
        private String defaultName;
        private boolean defaultExport;
        private boolean async;
        private boolean loop;
        private String iteration;
        private final StringBuilder exports = new StringBuilder();

        void export(String name) { exports.append("export let ").append(name).append(";\n"); }

        JsCode defaultAssignment(int at) {
            defaultExport = true;
            return out -> out.anchored(defaultName + " = ", at);
        }
    }

    private final EcmaParser p;
    private final EcmaScanner in;
    private boolean used;
    private String helper;

    ResourceManagement(EcmaParser parser) {
        p = parser;
        in = p.in;
    }

    boolean starts() {
        int cursor = in.pos();
        try {
            if (in.eat("await") && in.peek().newline()) return false;
            if (!in.is("using")) return false;
            var name = in.next();
            return name.name() && !name.newline() && !name.is("in") && !name.is("instanceof");
        } finally { in.reset(cursor); }
    }

    void declare(int start, int depth) {
        if (p.scope.listDepth != depth) throw in.error("A using declaration requires a block or module scope");
        acquire(start, false);
        p.endStatement();
    }

    void loop(int start, int mark) {
        p.scope.beginList(-1, start, mark);
        acquire(in.start(), true);
    }

    void loopBody() {
        if (p.scope.resources != null && p.scope.resources.iteration != null) {
            // A for-of header owns a new disposable value for every iteration.
            p.scope.beginList(-1, in.pos(), p.tree.mark());
        }
    }

    private void acquire(int start, boolean loop) {
        var scope = p.scope;
        boolean async = in.eat("await");
        if (async && !scope.functionScope().async) {
            throw in.source.error(start, "An await using declaration requires an async function or ES module");
        }
        if (async && scope.functionScope().parent == null) p.moduleAt(start);
        in.require("using");
        used = true;
        if (scope.resources == null) {
            scope.resources = new Block();
            // Top-level imports and exports already emitted must stay outside the try block.
            if (scope.parent == null) scope.beginList(scope.listDepth, start, p.tree.mark());
        }
        var block = scope.resources;
        block.loop = loop;
        block.async |= async;
        scope.runtime = true;
        p.tree.replace(start, in.pos(), new JsCode.Text("const", start));
        boolean first = true;
        do {
            var name = in.name();
            var symbol = p.bind(name.text());
            if (symbol.declared) throw in.source.error(name.start(), "Duplicate resource binding " + name.text());
            symbol.declared = true;
            if (loop && first && in.is("of")) {
                block.iteration = name.text();
                return;
            }
            first = false;
            var type = p.annotation();
            symbol.annotate(scope, type);
            in.require("=");
            int mark = p.tree.mark();
            int at = in.start();
            var value = p.expr.assignment(loop);
            p.expect(type, value);
            if (p.api != null) p.api.value(scope, name, value, start, false, false, false);
            var expression = p.tree.region(mark, at, in.pos());
            p.tree.replace(at, in.pos(), out -> {
                out.anchored(block.stack + ".add(", at);
                expression.print(out);
                out.synthetic(async ? ", true)" : ")");
            });
        } while (in.eat(","));
        if (loop && !in.is(";")) throw in.error("Expected a using initializer or a for-of binding");
    }

    void finish(int end) {
        Scope scope = p.scope;
        var block = scope.resources;
        if (block == null) return;
        var body = p.tree.region(scope.listMark, scope.listStart, end);
        p.tree.replace(scope.listStart, end, out -> {
            block.stack = p.names.allocate("__resources");
            if (block.defaultExport) {
                block.defaultName = p.names.allocate("__result");
                block.exports.append("let ").append(block.defaultName).append("; export { ")
                        .append(block.defaultName).append(" as default };\n");
            }
            String error = p.names.allocate("__caught");
            if (block.loop) out.synthetic("{");
            out.synthetic(";" + block.exports + "const " + block.stack + " = " + helper + "(); try {\n");
            if (block.iteration != null) {
                out.synthetic(block.stack + ".add(" + block.iteration + ", " + block.async + ");\n");
            }
            body.print(out);
            out.synthetic("\n} catch (" + error + ") { " + block.stack + ".fail(" + error + "); } finally { "
                    + (block.async ? "await " : "") + block.stack + ".close(); }\n");
            if (block.loop) out.synthetic("}");
        });
    }

    void prelude(MappedWriter out) {
        if (!used) return;
        helper = p.names.allocate("__resourceScope");
        EcmaRuntime.RESOURCES.emit(p.scope, helper, out);
    }
}
