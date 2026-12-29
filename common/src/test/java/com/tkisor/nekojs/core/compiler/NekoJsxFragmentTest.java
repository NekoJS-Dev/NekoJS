package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NekoJsxFragmentTest {

    @Test
    void lowersEmptyAndNestedClassicFragments() {
        String empty = EcmaDialect.JSX.compile(Path.of("empty.jsx"),
            "globalThis.result = <></>", CompileOptions.DEFAULT).code();
        String nested = EcmaDialect.JSX.compile(Path.of("nested.jsx"),
            "globalThis.result = <><>inner</><span/></>", CompileOptions.DEFAULT).code();
        String runtime = "globalThis.__nekoJsxFactory = (type, props, ...children) => ({ type, children });\n"
            + "globalThis.__nekoJsxFragment = (...children) => children;\n";

        try (CompilerExecutionAssertions.Evaluation evaluation =
                 CompilerExecutionAssertions.eval(runtime + empty + "; JSON.stringify(globalThis.result)")) {
            assertEquals("[]", evaluation.value().asString());
        }
        try (CompilerExecutionAssertions.Evaluation evaluation =
                 CompilerExecutionAssertions.eval(runtime + nested + "; JSON.stringify(globalThis.result)")) {
            assertEquals("[[\"inner\"],{\"type\":\"span\",\"children\":[]}]", evaluation.value().asString());
        }
    }

    @Test
    void lowersFragmentInsideExpressionChild() {
        String out = EcmaDialect.JSX.compile(Path.of("expression.jsx"),
            "globalThis.result = <div>{true && <>value</>}</div>", CompileOptions.DEFAULT).code();
        String runtime = "globalThis.__nekoJsxFactory = (type, props, ...children) => ({ type, children });\n"
            + "globalThis.__nekoJsxFragment = (...children) => children;\n";

        try (CompilerExecutionAssertions.Evaluation evaluation =
                 CompilerExecutionAssertions.eval(runtime + out + "; JSON.stringify(globalThis.result)")) {
            assertEquals("{\"type\":\"div\",\"children\":[[\"value\"]]}", evaluation.value().asString());
        }
    }

    @Test
    void rejectsElementClosingTagForFragment() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> EcmaDialect.JSX.compile(Path.of("mismatch.jsx"), "const value = <>x</div>", CompileOptions.DEFAULT));

        assertTrue(error.getMessage().contains("expected '</>'"), error.getMessage());
    }
}
