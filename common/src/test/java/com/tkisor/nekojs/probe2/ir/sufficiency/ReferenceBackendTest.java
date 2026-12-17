package com.tkisor.nekojs.probe2.ir.sufficiency;

import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.api.ScriptInputShapeProvider;
import com.tkisor.nekojs.api.annotation.ScriptInput;
import com.tkisor.nekojs.api.annotation.ScriptNullable;
import com.tkisor.nekojs.api.annotation.ScriptOutput;
import com.tkisor.nekojs.probe2.impl.ReferenceBackend;
import com.tkisor.nekojs.probe2.ir.gen.IrGen;
import com.tkisor.nekojs.probe2.ir.gen.IrGenerationResult;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Proves the IR is enough for a backend that knows nothing about Java reflection.
///
/// The interesting assertion is the last one: if rendering ever prints `<unsupported>`, the IR grew
/// a shape this stranger cannot express, which is exactly the defect this oracle exists to catch.
class ReferenceBackendTest {

    public static final class Shape implements ScriptInputShapeProvider {
        @Override
        public AdapterInputShape inputShape() {
            return AdapterInputShape.string();
        }
    }

    public static class Base {
        public String baseMethod() {
            return "b";
        }

        public String shadowed(String value) {
            return value;
        }
    }

    public static class Widget<T extends Number> extends Base {
        public static final int LIMIT = 3;

        public String name;

        public String getName() {
            return name;
        }

        public void setName(String value) {
            name = value;
        }

        @ScriptNullable
        public String maybe() {
            return null;
        }

        @ScriptOutput("$Special")
        public String special() {
            return "";
        }

        public String consume(@ScriptInput(Shape.class) String raw) {
            return raw;
        }

        public <A> A generic(A value) {
            return value;
        }

        public String join(String... values) {
            return "";
        }

        /// Declaring this overload makes the parent's `String` version hidden in most languages,
        /// so it is re-emitted with its origin recorded.
        public String shadowed(int value) {
            return String.valueOf(value);
        }
    }

    public enum Kind {
        FIRST,
        SECOND
    }

    private static String render() {
        IrGenerationResult result = IrGen.generate(List.of(Widget.class, Base.class, Kind.class));
        assertTrue(result.isClean(), () -> result.diagnostics().toString());
        return ReferenceBackend.render(result.root());
    }

    @Test
    void rendersDeclarationsUsingOnlyTheDeclaredApi() {
        String rendered = render();

        assertTrue(rendered.contains("ReferenceBackendTest$Widget<T extends (java.lang.Number)>"), rendered);
        assertTrue(rendered.contains("extends " + Base.class.getName()), rendered);
        assertTrue(rendered.contains("fn shadowed(value: java.lang.String) : java.lang.String inherited from "
            + Base.class.getName()), "a re-emitted inherited overload reports where it came from: " + rendered);
        assertTrue(rendered.contains("fn shadowed(value: int) : java.lang.String"),
            "the declared overload stays local: " + rendered);
        assertTrue(rendered.contains("field LIMIT: int static final"), rendered);
        assertTrue(rendered.contains("get name from field name readable writable"), rendered);
        assertTrue(rendered.contains("set name from field name readable writable"), rendered);
        assertTrue(rendered.contains("fn baseMethod() : java.lang.String"),
            "an ordinary inherited method stays on the declaration that owns it: " + rendered);
    }

    @Test
    void rendersEveryTypeShapeWithoutFallingBack() {
        String rendered = render();

        assertTrue(rendered.contains("(java.lang.String | null)"),
            "@ScriptNullable widens the return into a union: " + rendered);
        assertTrue(rendered.contains("values: ...java.lang.String[]"),
            "the declared type is the array and the flag carries the `...`: " + rendered);
        assertTrue(rendered.contains("fn generic(value: A) : A"),
            "a method type variable renders by symbol: " + rendered);
        assertTrue(rendered.contains("constant"), "enum constants are marked: " + rendered);
        assertFalse(rendered.contains("<unsupported"),
            "a shape the IR can produce that this backend cannot express means the IR is incomplete or undocumented:\n"
                + rendered);
    }

    @Test
    void rendersBackendScopedHintsSeparatelyFromTheDeclaredType() {
        String rendered = render();

        assertTrue(rendered.contains("fn special() : java.lang.String when typescript -> $Special"),
            "a backend-scoped override leaves the neutral type intact: " + rendered);
        assertTrue(rendered.contains("accepts StringValue"),
            "@ScriptInput lands on the parameter as data: " + rendered);
        assertFalse(rendered.contains("$Special") && rendered.contains("fn special() : $Special"),
            "the override must not replace the neutral type in place");
    }
}
