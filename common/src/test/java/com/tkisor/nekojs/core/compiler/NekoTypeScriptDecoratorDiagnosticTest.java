package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NekoTypeScriptDecoratorDiagnosticTest {
    private static final Path FILE = Path.of("decorators.ts");

    @ParameterizedTest
    @ValueSource(strings = {
            "const x = 1\n  @d class C {}",
            "class C { x = 1\n  @d f() {} }",
            "// @d\n  @d class C {}",
            "/* @d */ @d class C {}",
            "export @d class C {}",
            "export default @d class C {}",
            "const C = @d class {};",
            "@(d) class C {}",
            "@ d class C {}",
            "@/* note */d class C {}",
            "const s = `value: ${@d class C {}}`;",
            "const s = `@d ${`nested ${@d class C {}}`}`;",
            "const s = '🌐';\r\n  @d class C {}"
    })
    void emitsPublicClassAndMemberDecoratorsAtCodeTokens(String source) {
        String code = EcmaDialect.TYPESCRIPT.compile(FILE, source, CompileOptions.DEFAULT).code();
        CompilerExecutionAssertions.parseModule(code);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "class C { f(@d x: number) {} }",
            "class C { f(x: number, @d y: number) {} }",
            "class C { constructor(@d public x: number) {} }",
            "declare class C { @d f(): void; }",
            "class C { @d #hidden() {} }",
            "class C { @d constructor() {} }",
            "class C { @d static {} }",
            "@d function f() {}",
            "export default @d const foo = 1"
    })
    void rejectsUnsupportedDecoratorsAtTheCodeToken(String source) {
        int offset = source.lastIndexOf('@');
        NekoCompileException error = assertThrows(NekoCompileException.class,
                () -> EcmaDialect.TYPESCRIPT.compile(FILE, source, CompileOptions.DEFAULT).code());
        assertTrue(error.getMessage().contains("decorator"), error::getMessage);
        assertTrue(error.getMessage().contains(FILE.toString()), error::getMessage);
        assertEquals(1 + source.substring(0, offset).chars().filter(c -> c == '\n').count(), error.line());
        assertEquals(offset - source.lastIndexOf('\n', offset), error.column());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "// @d class C {}\nconst x = 1;",
            "/* @d */ const s = '@d';",
            "const email = /[@]d|@d/;",
            "const s = `@d ${'@d'} ${/@d/.test('x')}`;",
            "const s = `escaped \\${@d}`;",
            "if (ok) /@d/.test(text); else /@other/.test(text);",
            "if /* note */ (check()) /* note */ /@d/.test(text);",
            "const values = [/@d/, () => /@d/, /\\/@d/];",
            "const s = `${(() => { if (cond) /@d/.test(text); else /@d/.test(text); })()}`;",
            "for (const m of /@d/.exec(text)) {}",
            "const of = 4; const half = of / 2; const re = /@d/;",
            "if (ok) for (const m of /@d/.exec(s)) /@d/.test(m);",
            "const s = obj.if(ok) / /@d/.test(text);",
            "const message = alert / /@d/.test(text);"
    })
    void keepsAtSignsInTriviaAndLiteralText(String source) {
        assertEquals(source, EcmaDialect.TYPESCRIPT.compile(FILE, source, CompileOptions.DEFAULT).code());
    }

    @Test
    void jsxTextAndAttributeValuesAreNotDecorators() {
        String source = "const view = <div title='@d'>@d</div>;";
        for (boolean automatic : new boolean[]{false, true}) {
            String code = EcmaDialect.TSX.compile(Path.of("demo.tsx"), source, automatic ? CompileOptions.AUTOMATIC_JSX : CompileOptions.DEFAULT).code();
            assertTrue(code.contains("@d"), code);
        }
    }
}
