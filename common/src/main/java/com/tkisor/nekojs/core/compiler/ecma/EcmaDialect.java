package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.api.module.ModuleApi;
import com.tkisor.nekojs.core.compiler.source.SourceText;

import java.nio.file.Path;

/// Grammar features enabled for one parse of the original source.
public enum EcmaDialect implements IScriptCompiler {
    JAVASCRIPT(false, false), TYPESCRIPT(true, false), JSX(false, true), TSX(true, true);

    final boolean typed;
    final boolean tags;

    EcmaDialect(boolean typed, boolean tags) {
        this.typed = typed;
        this.tags = tags;
    }

    @Override
    public ScriptCompileResult compile(Path file, String source, CompileOptions options) {
        if (this == JAVASCRIPT) return ScriptCompileResult.codeOnly(source);
        return new EcmaParser(new SourceText(file, source, false), this, options).compile();
    }

    @Override
    public ModuleApi describe(Path file, String source, CompileOptions options) {
        return new EcmaParser(new SourceText(file, source, false), this, options).describe();
    }
}
