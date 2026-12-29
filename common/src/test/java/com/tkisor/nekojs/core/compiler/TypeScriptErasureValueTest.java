package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TypeScriptErasureValueTest {

    @Test
    void assertionsStopBeforeValueOperatorsAndOuterDelimiters() {
        for (String keyword : new String[]{"as", "satisfies"}) {
            String prefix = "const n = raw " + keyword + " number";
            for (String op : new String[]{"+", "-", "*", "/", "%", "**", "&&", "||", "??", "===", "!==", ">", "<"}) {
                check(prefix + " " + op + " 1;", "const n = raw " + op + " 1;");
            }
            check("const a = [raw " + keyword + " number];", "const a = [raw];");
            check(prefix + " ? yes : no;", "const n = raw ? yes : no;");
        }
    }

    @Test
    void assertionsKeepTypeOperatorsInsideTheirBounds() {
        check("const a = value as A[B] & C | undefined ?? fallback;", "const a = value ?? fallback;");
        check("const b = value as -1 | -2 + n;", "const b = value + n;");
        check("const c = value as T extends U ? X : Y && ok;", "const c = value && ok;");
        check("const d = value as Map<K, V[]> ?? fallback;", "const d = value ?? fallback;");
        check("const e = 计数 as number + 1;", "const e = 计数 + 1;");
        check("const f = value! as number + 1;", "const f = value + 1;");
        check("const g = raw as Map<K, V> - n;", "const g = raw - n;");
        check("const h = value as () => -1;", "const h = value;");
        check("const i = key as string in obj;", "const i = key in obj;");
        check("const j = value as unknown instanceof Box;", "const j = value instanceof Box;");
    }

    @Test
    void comparisonsAreNotGenericCalls() {
        for (String op : new String[]{"&&", "||", "??", "+", "/", "===", "!=="}) {
            String js = "const result = a < b " + op + " c > (d);";
            assertEquals(js, erase(js));
        }
        for (String js : new String[]{"if (a < b) fn(c > (d));", "const x = a < b ? left : c > (d);",
                "const x = a < b\nconst y = c > (d);"}) {
            assertEquals(js, erase(js));
        }
    }

    @Test
    void genericArrowInArrayLeavesTheElementAndBrackets() {
        String erased = erase("const ids = [<T,>(x:T) => x];");
        assertEquals("constids=[(x)=>x];", erased.replaceAll("\\s+", ""));
        CompilerExecutionAssertions.parse(erased);
        String js = "const ids = [a < b && c > (d)];";
        assertEquals(js, erase(js));
    }

    @Test
    void genericArrowInConditionalLeavesTheAlternateBranch() {
        String erased = erase("const id = p ? <T,>(v:T) => v : alt;");
        assertEquals("constid=p?(v)=>v:alt;", erased.replaceAll("\\s+", ""));
        CompilerExecutionAssertions.parse(erased);
        String js = "const id = p ? a < b && c > (d) : alt;";
        assertEquals(js, erase(js));
    }

    @Test
    void genericCallsAllowFunctionTypesCommentsAndLineBreaks() {
        check("const item = get<\n  string\n>(arg);", "const item = get(arg);");
        check("const fn = get<() => number>(f);", "const fn = get(f);");
        check("const num = get</* && > */ number>(n);", "const num = get(n);");
        check("const factory = makeBox<number>", "const factory = makeBox");
        check("const x = get<{[K in keyof T]-?: T[K]}>(v);", "const x = get(v);");
        check("const y = obj?.<T>(x);", "const y = obj?.(x);");
    }

    @Test
    void destructuredPropertyAliasesAndComputedKeysKeepTheirValues() {
        check("const { id: local }: Row = row;", "const { id: local } = row;");
        check("let { id: local = 3, nested: { name: user } } = row;",
                "let { id: local = 3, nested: { name: user } } = row;");
        check("var { [k]: local }: Row = row;", "var { [k]: local } = row;");
        check("const obj = { [k]: value };", "const obj = { [k]: value };");
        check("const [first, second]: Pair = row;", "const [first, second] = row;");
        check("function f({ id: local }: Row) { return local; }",
                "function f({ id: local }) { return local; }");
    }

    @Test
    void typeCanBeAValueNameOrAlias() {
        for (String js : new String[]{
                "import type from 'm'; const y = type;",
                "import { type as t } from 'm';",
                "export { type as t } from 'm';",
                "import { prototype as p } from 'm';",
                "import { value as type } from 'm';"
        }) {
            assertEquals(js, erase(js));
        }
        check("import { type as t, type Config as C, prototype as p } from 'm';",
                "import { type as t, prototype as p } from 'm';");
        check("import type, { type C, x } from 'm';", "import type, { x } from 'm';");
        check("import type { T }\n from 'm'; const x = 1;", "const x = 1;");
        check("import { type T } from 'm';", "import {} from 'm';");
    }

    private static void check(String source, String expected) {
        String erased = erase(source);
        assertEquals(expected.replaceAll("\\s+", ""), erased.replaceAll("\\s+", ""), source);
    }

    private static String erase(String source) {
        String erased = EcmaDialect.TYPESCRIPT.compile(Path.of("input.ts"), source, CompileOptions.DEFAULT).code();
        assertEquals(source.length(), erased.length(), source);
        for (int i = 0; i < source.length(); i++) {
            if (source.charAt(i) == '\n' || source.charAt(i) == '\r') {
                assertEquals(source.charAt(i), erased.charAt(i), source);
            }
        }
        return erased;
    }
}
