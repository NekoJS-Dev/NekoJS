package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.core.compiler.MappedWriter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/// Emit only the helpers selected by syntax. The generated bindings are local to each module.
enum EcmaRuntime {
    DECORATORS("decorators"),
    RESOURCES("resources");

    private final String expression;

    EcmaRuntime(String unit) {
        String path = "/nekojs/compiler/ecma/" + unit + ".js";
        try (var input = EcmaRuntime.class.getResourceAsStream(path)) {
            if (input == null) throw new IllegalStateException("Missing ECMAScript runtime unit " + path);
            expression = new String(input.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n").strip();
        } catch (IOException error) {
            throw new IllegalStateException("Cannot read ECMAScript runtime unit " + path, error);
        }
    }

    void emit(Scope root, String name, MappedWriter out) {
        String intrinsics = root.resolve("globalThis") == null ? "globalThis"
                : "{Object,Symbol,TypeError,Error,Reflect,Promise}";
        out.synthetic("\n;const " + name + " = " + expression + "(" + intrinsics + ");\n");
    }
}
