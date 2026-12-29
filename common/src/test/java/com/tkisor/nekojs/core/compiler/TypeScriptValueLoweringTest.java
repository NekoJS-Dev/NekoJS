package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TypeScriptValueLoweringTest {

    private static String emit(String source) {
        return EcmaDialect.TYPESCRIPT.compile(Path.of("values.ts"), source, CompileOptions.DEFAULT).code();
    }

    @Test
    void combinedFlagsReferenceEarlierMembersInsteadOfOuterVariables() {
        String js = emit("const R=8; enum F { R=1, W=2, RW=R|W, Combined=(RW << 1) | F.R }");
        assertTrue(js.contains("F[\"RW\"] = F.R|F.W"), js);
        assertTrue(js.contains("F[\"Combined\"] = (F.RW << 1) | F.R"), js);
    }

    @Test
    void aliasesOfStringMembersDoNotAddReverseKeys() {
        String js = emit("enum Names { Red='red', Alias=Names.Red, Other=Alias }");
        assertTrue(js.contains("Names[\"Alias\"] = Names.Red;"), js);
        assertTrue(js.contains("Names[\"Other\"] = Names.Alias;"), js);
        assertFalse(js.contains("Names[Names["), js);
    }

    @Test
    void commentsAndNestedCommasDoNotSplitOrDropMembers() {
        String js = emit("""
                enum Flags {
                  A=1, // first
                  B=2, /* between */ "a-b"=3, Next, Arr=[1,2].length
                }
                """);
        assertTrue(js.contains("Flags[\"B\"] = 2"), js);
        assertTrue(js.contains("Flags[\"a-b\"] = 3"), js);
        assertTrue(js.contains("Flags[\"Next\"] = 4"), js);
        assertTrue(js.contains("Flags[\"Arr\"] = [1,2].length"), js);
    }

    @Test
    void highRadixBitDoesNotBecomeANegativeNumber() {
        String js = emit("enum N { High = 0x8000000000000000 }");
        assertTrue(js.contains("N[\"High\"] = " + Double.toString(0x1.0p63)), js);
    }

    @Test
    void dottedAndRepeatedNestedDeclarationsReuseTheParentContainer() {
        String js = emit("""
                namespace Outer.Inner { export const a = 1; }
                namespace Outer { export namespace Inner { export const b = 2; } }
                namespace Outer.Inner.Leaf { export const c = 3; }
                """);
        assertTrue(js.contains("Inner.a = a;"), js);
        assertTrue(js.contains("Inner.b = b;"), js);
        assertTrue(js.contains("Leaf.c = c;"), js);
        assertTrue(js.contains("var Leaf = Inner.Leaf;"), js);
        assertTrue(js.indexOf("var Inner = Outer.Inner;") != js.lastIndexOf("var Inner = Outer.Inner;"), js);
        assertFalse(js.contains("Outer.a = a;"), js);
        assertFalse(js.contains("namespace "), js);
    }

    @Test
    void repeatedExportsAndClassMergesDoNotRedeclareTheContainer() {
        String js = emit("""
                export class Box {}
                export namespace Box { export const tag = 4; }
                export namespace Values { export const a = 1; }
                export namespace Values { export const b = 2; }
                """);
        assertFalse(js.contains("var Box;"), js);
        assertTrue(js.contains("Box.tag = tag;"), js);
        assertTrue(js.contains("export var Values;"), js);
        assertTrue(js.indexOf("export var Values;") == js.lastIndexOf("export var Values;"), js);
        assertFalse(js.contains("export ("), js);
    }

    @Test
    void constructorPropertyRecognizesContextualOverrideAndLeadingComments() {
        String js = emit("""
                class B { x = 0; }
                class D extends B {
                    constructor(public override x: number) { /* init */ super(); }
                }
                class Named { constructor(public override: string) {} }
                """);
        assertTrue(js.contains("constructor(x"), js);
        assertTrue(js.contains("constructor(override"), js);
        assertTrue(js.contains("this.override = override;"), js);
        assertTrue(js.contains("this.x = x;"), js);
        assertTrue(js.indexOf("super();") < js.indexOf("this.x = x;"), js);
    }

    @Test
    void declarationScansSkipRegexLiteralsAndQualifiedProperties() {
        String source = """
                const p = /enum E { A }/;
                const n = /namespace N { stuff }/;
                const v = target.namespace || target.module;
                """;
        assertTrue(emit(source).contains(source.strip()));
    }

    @Test
    void initializerCommasInsideRegexAreNotMemberSeparators() {
        String js = emit("enum Regex { Size=/a,b/.source.length, Ratio=Size/2 }");
        assertTrue(js.contains("Regex[\"Size\"] = /a,b/.source.length"), js);
        assertTrue(js.contains("Regex[\"Ratio\"] = Regex.Size/2"), js);
    }

    @Test
    void nestedExportsStayInTheirDeclaringScope() {
        String js = emit("""
                export namespace Groups {
                    export class Item {}
                    export namespace Item { export const tag = 6 }
                    namespace Private { export const hidden = 7 }
                    export async function fetchInfo() { return Private.hidden }
                }
                export enum Code { F }
                export namespace Code { export const tag = 9 }
                """);
        assertFalse(js.contains("var Item"), js);
        assertFalse(js.contains("Groups.hidden"), js);
        assertTrue(js.contains("Private.hidden = hidden;"), js);
        assertTrue(js.contains("Groups.fetchInfo = fetchInfo;"), js);
        assertFalse(js.contains("export async"), js);
        assertTrue(js.indexOf("export var Code;") == js.lastIndexOf("export var Code;"), js);
    }
}
