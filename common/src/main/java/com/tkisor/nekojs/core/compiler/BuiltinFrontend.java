package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.api.compiler.ScriptCompilerRegistrar;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;
import com.tkisor.nekojs.core.compiler.frontend.Compilation;
import com.tkisor.nekojs.core.compiler.frontend.CompileOptions;
import com.tkisor.nekojs.core.compiler.python.PythonToJsCompiler;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/// Pure built-in compilers. Registration, selection and cache eligibility share the same identity.
public enum BuiltinFrontend implements IScriptCompiler {
    JAVASCRIPT("javascript", "1", FrontendSemantics.TYPESCRIPT_AUTHORING,
            (file, source, options) -> new Compilation(ScriptCompileResult.codeOnly(source == null ? "" : source), List.of()),
            ".js", ".mjs", ".cjs"),
    TYPESCRIPT("typescript", "2", FrontendSemantics.TYPESCRIPT_AUTHORING, EcmaDialect.TYPESCRIPT::compile, ".ts"),
    JSX("jsx", "2", FrontendSemantics.TYPESCRIPT_AUTHORING, EcmaDialect.JSX::compile, ".jsx"),
    TSX("tsx", "2", FrontendSemantics.TYPESCRIPT_AUTHORING, EcmaDialect.TSX::compile, ".tsx"),
    PYTHON("python", "2", FrontendSemantics.PYTHON_AUTHORING, PythonToJsCompiler::compile, ".py");

    @FunctionalInterface
    private interface Compiler {
        Compilation compile(Path file, String source, CompileOptions options);
    }

    private final Compiler compiler;
    private final NekoScriptLanguage language;
    private final FrontendDescriptor descriptor;

    BuiltinFrontend(String language, String revision, String capability, Compiler compiler, String... extensions) {
        this.compiler = compiler;
        this.language = new NekoScriptLanguage(language, new LinkedHashSet<>(List.of(extensions)), this);
        String id = "nekojs:" + language;
        var semantics = new FrontendSemantics(new FrontendSemantics.Input(FrontendSemantics.SOURCE_TEXT, id),
                FrontendSemantics.JAVASCRIPT_OUTPUT, Set.of(capability));
        descriptor = new FrontendDescriptor(id, language, this.language.extensions(), revision, semantics);
    }

    public FrontendDescriptor descriptor() {
        return descriptor;
    }

    public NekoScriptLanguage language() {
        return language;
    }

    public void register(ScriptCompilerRegistrar registrar) {
        registrar.registerFrontend(descriptor.id(), descriptor.implementationRevision(), descriptor.languageId(),
                descriptor.extensions(), this, descriptor.semantics());
    }

    @Override
    public boolean canCompile(String extension) {
        return extension != null && !extension.isBlank()
                && language.extensions().contains(NekoScriptLanguage.normalizeExtension(extension));
    }

    @Override
    public String compile(Path file, String source) {
        return compileDetailed(file, source).code();
    }

    @Override
    public ScriptCompileResult compileDetailed(Path file, String source) {
        return compile(file, source, CompileOptions.DEFAULT).artifact();
    }

    public Compilation compile(Path file, String source, CompileOptions options) {
        return compiler.compile(file, source, options);
    }
}
