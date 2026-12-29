package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.core.compiler.MappedWriter;
import com.tkisor.nekojs.core.compiler.js.JsCode;
import com.tkisor.nekojs.core.compiler.js.NameAllocator;

/// Keep automatic accessor storage at the original field position. Only the
/// getter evaluates a computed key. The setter uses that already evaluated key.
final class AutoAccessor implements JsCode {
    private final int start;
    private final JsCode key;
    private final JsCode initializer;
    private final boolean computed;
    private final String modifier;
    private final String receiver;
    private String storage;
    private String savedKey;

    AutoAccessor(int start, JsCode key, JsCode initializer, boolean computed, boolean isStatic, String owner) {
        this.start = start;
        this.key = key;
        this.initializer = initializer;
        this.computed = computed;
        this.modifier = isStatic ? "static " : "";
        this.receiver = isStatic && owner != null ? owner : "this";
    }

    /// Allocate only after all user identifiers and private fields have been seen.
    void prepare(NameAllocator names, MappedWriter out) {
        storage = "#" + names.allocate("__accessor");
        if (computed) {
            savedKey = names.allocate("__accessorKey");
            out.synthetic("\nlet " + savedKey + ";\n");
        }
    }

    @Override public void print(MappedWriter out) {
        out.anchored(modifier + storage, start);
        initializer.print(out);
        out.anchored("; " + modifier + "get ", start);
        if (computed) out.synthetic("[" + savedKey + " = (");
        key.print(out);
        if (computed) out.synthetic(")]");
        out.anchored("() { return " + receiver + "." + storage + "; } " + modifier + "set ", start);
        if (computed) out.synthetic("[" + savedKey + "]");
        else key.print(out);
        String value = receiver.equals("value") ? "input" : "value";
        out.anchored("(" + value + ") { " + receiver + "." + storage + " = " + value + "; }", start);
    }
}
