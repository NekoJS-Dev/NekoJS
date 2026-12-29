package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.MappedWriter;
import com.tkisor.nekojs.core.compiler.ecma.EcmaScanner.Token;
import com.tkisor.nekojs.core.compiler.js.JsCode;

import java.util.ArrayList;
import java.util.List;

import static com.tkisor.nekojs.core.compiler.js.JsCode.*;

/// Lower public standard decorators in two phases. Expressions evaluate in the enclosing
/// lexical environment. A synthetic leading static block installs descriptors before fields run.
final class Decorators {
    private final EcmaParser p;
    private boolean used;
    private String helper;

    Decorators(EcmaParser parser) { p = parser; }

    record ListAt(int at, List<JsCode> expressions) {
        JsCode array() { return compose(at, "[", join(expressions, ", ", at), "]"); }
    }

    ListAt read() {
        var in = p.in;
        if (!p.typed || !in.is("@")) return null;
        int start = in.start();
        var expressions = new ArrayList<JsCode>();
        while (in.eat("@")) {
            int mark = p.tree.mark();
            int at = in.start();
            p.expr.decorator();
            expressions.add(p.tree.region(mark, at, in.pos()));
        }
        return new ListAt(start, expressions);
    }

    NekoCompileException unsupported(ListAt list) {
        var position = p.in.source.at(list.at);
        return p.in.source.error(list.at, "Unsupported decorator at " + (position.line() + 1)
                + ":" + (position.column() + 1) + ".");
    }

    void prelude(MappedWriter out) {
        if (!used) return;
        helper = p.names.allocate("__decorate");
        EcmaRuntime.DECORATORS.emit(p.scope, helper, out);
    }

    final class ClassPlan {
        private final List<JsCode> members = new ArrayList<>();
        private final ListAt annotations;
        private String context;
        private String base;
        private boolean instance;
        private JsCode heritage;

        ClassPlan(ListAt annotations) { this.annotations = annotations; }

        boolean active() { return annotations != null || !members.isEmpty(); }

        void heritage(int mark, int start, int end) {
            heritage = p.tree.region(mark, start, end);
            p.tree.replace(start, end, out -> {
                if (base == null) heritage.print(out);
                else out.anchored(base, start);
            });
        }

        int member(ListAt list, String name, String kind, boolean isStatic) {
            if (name == null) throw unsupported(list);
            if (!isStatic && !kind.equals("field") && !kind.equals("accessor")) instance = true;
            int index = members.size();
            members.add(compose(list.at, "[" + quote(name) + "," + quote(kind) + "," + isStatic + ",",
                    list.array(), "]"));
            return index;
        }

        void fieldValue(int index, int mark, int at, boolean initialized) {
            var value = p.tree.region(mark, at, p.in.pos());
            p.tree.replace(at, p.in.pos(), out -> {
                out.anchored((initialized ? "" : " = ") + context + ".value(this," + index + ",", at);
                if (initialized) value.print(out);
                else out.synthetic("void 0");
                out.synthetic(")");
            });
        }

        void afterField(int index, boolean isStatic) {
            int end = p.in.pos();
            p.tree.replace(end, end, out -> out.synthetic(";" + (isStatic ? "static " : "") + "#"
                    + p.names.allocate("__after") + " = " + context + ".after(this," + index + ");"));
        }

        void setup(MappedWriter out) {
            out.synthetic("static {" + context + ".prepare(this);}");
            if (instance) out.synthetic("#" + p.names.allocate("__before") + " = " + context + ".before(this);");
        }

        void emit(int start, int mark, int classAt, int classMark, Token id, boolean declaration,
                  boolean publish, boolean defaultExport) {
            used = true;
            int end = p.in.pos();
            var definition = p.tree.region(classMark, classAt, end);
            p.tree.discard(mark);
            p.tree.replace(start, end, out -> {
                context = p.names.allocate("__members");
                if (heritage != null) base = p.names.allocate("__base");
                String name = id == null ? null : id.text();
                if (declaration && name != null) {
                    out.anchored((publish && !defaultExport ? "export " : "") + "let " + name + " = ", classAt);
                } else if (defaultExport) out.anchored("export default ", classAt);
                out.anchored(helper + "(", start);
                if (annotations != null) annotations.array().print(out);
                else out.synthetic("[]");
                out.synthetic(", ");
                if (heritage == null) out.synthetic("null");
                else heritage.print(out);
                out.synthetic(", [");
                separated(members, out, start);
                out.synthetic("], (" + context + (base == null ? "" : "," + base) + ") => ");
                definition.print(out);
                out.synthetic(")");
                if (declaration) out.synthetic(";");
                if (defaultExport && name != null) out.anchored("export default " + name + ";", classAt);
            });
        }
    }
}
