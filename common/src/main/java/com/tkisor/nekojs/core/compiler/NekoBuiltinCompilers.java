package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

/// Built-in [IScriptCompiler] and [NekoScriptLanguage] singletons for JavaScript, TypeScript, JSX, and TSX.
public final class NekoBuiltinCompilers {
    private static final Set<String> JAVASCRIPT_EXTENSIONS = Set.of(".js", ".mjs", ".cjs");
    private static final Set<String> TYPESCRIPT_EXTENSIONS = Set.of(".ts");
    private static final Set<String> JSX_EXTENSIONS = Set.of(".jsx");
    private static final Set<String> TSX_EXTENSIONS = Set.of(".tsx");

    /// Passthrough compiler for native JavaScript files (`.js`, `.mjs`, `.cjs`).
    public static final IScriptCompiler JAVASCRIPT = new IScriptCompiler() {
        @Override
        public boolean canCompile(String extension) {
            return extension != null && !extension.isBlank() && ScriptCompilerRegistry.isNativeScriptExtension(extension);
        }

        @Override
        public String compile(Path file, String sourceCode) {
            return sourceCode == null ? "" : sourceCode;
        }

        @Override
        public ScriptCompileResult compileDetailed(Path file, String sourceCode) {
            return ScriptCompileResult.codeOnly(sourceCode == null ? "" : sourceCode);
        }
    };

    /// Built-in TypeScript type-erasure compiler (`.ts`).
    public static final IScriptCompiler TYPESCRIPT = new IScriptCompiler() {
        @Override
        public boolean canCompile(String extension) {
            return matchesExtension(extension, ".ts");
        }

        @Override
        public String compile(Path file, String sourceCode) {
            return NekoTypeScriptCompiler.eraseTypescript(file, sourceCode);
        }

        @Override
        public ScriptCompileResult compileDetailed(Path file, String sourceCode) {
            NekoTypeScriptCompiler.TypeScriptTransformResult result =
                    NekoTypeScriptCompiler.eraseDetailed(file, sourceCode);
            return new ScriptCompileResult(result.code(), result.sourceMap());
        }
    };

    /// Built-in JSX compiler (`.jsx`) supporting both classic and automatic runtimes.
    public static final JsxRuntimeAwareCompiler JSX = new JsxRuntimeAwareCompiler() {
        @Override
        public boolean canCompile(String extension) {
            return matchesExtension(extension, ".jsx");
        }

        @Override
        public String compile(Path file, String sourceCode) {
            return NekoJsxCompiler.compileJsx(file, sourceCode, false).code();
        }

        @Override
        public ScriptCompileResult compileDetailed(Path file, String sourceCode) {
            return NekoJsxCompiler.compileJsx(file, sourceCode, false);
        }

        @Override
        public ScriptCompileResult compileDetailed(Path file, String sourceCode, boolean jsxAutomaticRuntime) {
            return NekoJsxCompiler.compileJsx(file, sourceCode, jsxAutomaticRuntime);
        }
    };

    /// Built-in TSX compiler (`.tsx`) combining JSX lowering and TypeScript erasure.
    public static final JsxRuntimeAwareCompiler TSX = new JsxRuntimeAwareCompiler() {
        @Override
        public boolean canCompile(String extension) {
            return matchesExtension(extension, ".tsx");
        }

        @Override
        public String compile(Path file, String sourceCode) {
            return NekoJsxCompiler.compileTsx(file, sourceCode, false).code();
        }

        @Override
        public ScriptCompileResult compileDetailed(Path file, String sourceCode) {
            return NekoJsxCompiler.compileTsx(file, sourceCode, false);
        }

        @Override
        public ScriptCompileResult compileDetailed(Path file, String sourceCode, boolean jsxAutomaticRuntime) {
            return NekoJsxCompiler.compileTsx(file, sourceCode, jsxAutomaticRuntime);
        }
    };

    public static final NekoScriptLanguage JAVASCRIPT_LANGUAGE =
            new NekoScriptLanguage("javascript", JAVASCRIPT_EXTENSIONS, JAVASCRIPT);

    public static final NekoScriptLanguage TYPESCRIPT_LANGUAGE =
            new NekoScriptLanguage("typescript", TYPESCRIPT_EXTENSIONS, TYPESCRIPT);

    public static final NekoScriptLanguage JSX_LANGUAGE =
            new NekoScriptLanguage("jsx", JSX_EXTENSIONS, JSX);

    public static final NekoScriptLanguage TSX_LANGUAGE =
            new NekoScriptLanguage("tsx", TSX_EXTENSIONS, TSX);

    private NekoBuiltinCompilers() {}

    private static boolean matchesExtension(String extension, String dotted) {
        if (extension == null || extension.isBlank()) {
            return false;
        }
        String normalized = extension.toLowerCase(Locale.ROOT).trim();
        return dotted.equals(normalized) || dotted.substring(1).equals(normalized);
    }
}
