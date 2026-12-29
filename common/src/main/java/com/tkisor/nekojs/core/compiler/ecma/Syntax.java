package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.core.compiler.js.JsCode;
import com.tkisor.nekojs.core.compiler.js.JsCode.Child;
import com.tkisor.nekojs.core.compiler.js.JsCode.Region;
import com.tkisor.nekojs.core.compiler.js.JsCode.Span;
import com.tkisor.nekojs.core.types.TypeRef;

import java.util.ArrayList;
import java.util.List;

/// Parsed JS stays as source slices. Only nodes which need lowering have a printable child.
/// Closing a production moves its children under that node, without slicing or rescanning text.
final class Syntax {
    private final List<Child> children = new ArrayList<>();

    int mark() { return children.size(); }

    void discard(int mark) { children.subList(mark, children.size()).clear(); }

    Region region(int mark, int start, int end) {
        Region region = new Region(new Span(start, end), children.subList(mark, children.size()));
        discard(mark);
        return region;
    }

    void replace(int start, int end, JsCode value) {
        if (!children.isEmpty() && children.getLast().span().end() > start) {
            throw new IllegalStateException("[NEKO-1033] Overlapping compiler nodes at " + start);
        }
        children.add(new Child(new Span(start, end), value));
    }

    void erase(int start, int end) {
        if (start != end) replace(start, end, out -> out.erase(start, end));
    }

    void insert(int at, String text) { replace(at, at, new JsCode.Text(text, at)); }

    sealed interface Value permits Unknown, Scalar, Constant, Fields, Elements, Reference, Member, Invocation,
            FunctionValue, Typed, Constructed, ExportProperty, TypeOf, Guard, Spread {
        int at();
    }
    record Unknown(int at) implements Value {}
    record Spread(int at) implements Value {}
    record Scalar(int at, Object value) implements Value {}
    record Constant(int at, Object value) implements Value {}
    record Property(String name, Value value) {}
    record Fields(int at, List<Property> entries) implements Value {
        Fields { entries = List.copyOf(entries); }
    }
    record Elements(int at, List<Value> items) implements Value {
        Elements { items = List.copyOf(items); }
    }
    record Reference(int at, Scope scope, String name) implements Value {}
    record TypeOf(int at, Reference target) implements Value {}
    record Guard(int at, Reference target, String kind, boolean positive) implements Value {}
    record Member(int at, Reference receiver, String name, int property, int directEnd) implements Value {}
    record FunctionValue(int at, Scope.Signature signature) implements Value {}
    record Invocation(int at, Value target) implements Value {}
    record Typed(int at, Scope scope, TypeRef type, Value directReturn) implements Value {
        Typed(int at, Scope scope, TypeRef type) {
            this(at, scope, type, null);
        }
    }
    record Constructed(int at, Scope owner, String name, List<TypeRef.Callable> constructors) implements Value {
        Constructed { constructors = List.copyOf(constructors); }
    }
    record ExportProperty(int at, Reference receiver, String name) implements Value {}
}
