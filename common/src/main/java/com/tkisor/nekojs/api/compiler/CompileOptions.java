package com.tkisor.nekojs.api.compiler;

import com.tkisor.nekojs.api.module.ModuleIndex;

import java.util.Objects;

/// Immutable policy captured by the module owner. Built-in sources never acquire user checks.
public record CompileOptions(JsxRuntime jsxRuntime, boolean modulesAllowed, Purpose purpose, boolean checkTypes,
                             ModuleIndex modules) {
    public enum JsxRuntime { CLASSIC, AUTOMATIC }
    public enum Purpose { USER_MODULE, SCRIPT_MODULE, BUILTIN_UI, MIXIN_DECLARATION }

    public static final CompileOptions DEFAULT = new CompileOptions(JsxRuntime.CLASSIC, true, Purpose.USER_MODULE, false);
    public static final CompileOptions AUTOMATIC_JSX = new CompileOptions(JsxRuntime.AUTOMATIC, true, Purpose.USER_MODULE, false);

    public CompileOptions(JsxRuntime jsxRuntime, boolean modulesAllowed, Purpose purpose, boolean checkTypes) {
        this(jsxRuntime, modulesAllowed, purpose, checkTypes, ModuleIndex.empty());
    }

    public CompileOptions {
        Objects.requireNonNull(jsxRuntime);
        Objects.requireNonNull(purpose);
        Objects.requireNonNull(modules);
        if (purpose != Purpose.USER_MODULE && checkTypes) {
            throw new IllegalArgumentException("Local type checks apply only to user modules");
        }
    }

    /// Binds the owning runtime's frozen public contracts after frontend description has finished.
    public CompileOptions withModules(ModuleIndex modules) {
        return new CompileOptions(jsxRuntime, modulesAllowed, purpose, checkTypes, modules);
    }

    public static CompileOptions builtin(Purpose purpose) {
        return new CompileOptions(purpose == Purpose.BUILTIN_UI ? JsxRuntime.AUTOMATIC : JsxRuntime.CLASSIC,
                true, purpose, false);
    }
}
