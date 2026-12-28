package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.core.compiler.frontend.Compilation;
import com.tkisor.nekojs.core.compiler.frontend.CompileOptions;
import com.tkisor.nekojs.core.compiler.source.SourceText;

import java.nio.file.Path;

/// Grammar features enabled for one parse of the original source.
public enum EcmaDialect {
    TYPESCRIPT(true, false), JSX(false, true), TSX(true, true);

    final boolean typed;
    final boolean tags;

    EcmaDialect(boolean typed, boolean tags) {
        this.typed = typed;
        this.tags = tags;
    }

    public Compilation compile(Path file, String source, CompileOptions options) {
        return new EcmaParser(new SourceText(file, source, false), this, options).compile();
    }
}
