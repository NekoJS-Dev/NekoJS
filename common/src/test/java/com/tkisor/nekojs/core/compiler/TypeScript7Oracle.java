package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Opt-in differential checks on isolated modules. Never runs the emitted JavaScript.
@Tag("typescript7-oracle")
class TypeScript7Oracle {
    private static final String TSC = System.getProperty("nekojs.tsc7", "");
    private static final String LINUX_X64_SHA256 = "4f2de678286401759b3fb4475bafe35b8f32b4b3a07d92642bbf37eadc9b34a4";
    private static final String PROJECT = """
            {
              "compilerOptions": {
                "target": "ESNext", "module": "ESNext", "moduleResolution": "Bundler",
                "moduleDetection": "force", "isolatedModules": true, "verbatimModuleSyntax": true,
                "useDefineForClassFields": true, "preserveConstEnums": true,
                "types": [], "noResolve": true, "noCheck": true, "noEmitOnError": true,
                "rootDir": ".", "outDir": "out", "newLine": "lf"
              },
              "files": ["fixture.ts"]
            }
            """;

    @TempDir Path dir;

    @BeforeAll
    static void verifyCompiler(@TempDir Path scratch) throws Exception {
        Path binary = Path.of(TSC);
        assertTrue(binary.isAbsolute() && Files.isRegularFile(binary) && Files.isExecutable(binary),
                "Pass -Ptsc7=/absolute/path/to/native/tsc (TypeScript 7.0.2)");
        String pin = System.getProperty("nekojs.tsc7.sha256", "");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (var input = new DigestInputStream(Files.newInputStream(binary), digest)) {
            input.transferTo(OutputStream.nullOutputStream());
        }
        assertEquals(pin.isEmpty() ? LINUX_X64_SHA256 : pin, HexFormat.of().formatHex(digest.digest()), "tsc SHA-256");
        assertEquals("Version 7.0.2", run(scratch, 0, "--version").strip());
    }

    static Stream<String> modules() {
        return Stream.of(
                """
                import type { Row } from './types';
                import { type Id, value as local } from './values';
                export const result: Row = local<Id>(42);
                """,
                "import { type Row } from './side'; export const size: number = 2;",
                "export function first<T>(rows: T[]): T { return rows[0]!; }",
                "export const next: number = adjust<number>(x!) + 1;",
                "export const label: string = `value ${read() as string}`;",
                "export const increment = (n: number) => n as number + 1;",
                "export const result = service?.<number>(tick());",
                "export function split({ x: renamed }: Data) { return renamed; }",
                "export class Row { seen = Object.keys(this); constructor(public id: number) {} }",
                "export enum Mode { Off = 0, On = 1 }");
    }

    @ParameterizedTest
    @MethodSource("modules")
    void preservesBindingsCallsAndAssignments(String source) throws Exception {
        compile(source, 0);
        String reference = Files.readString(dir.resolve("out/fixture.js"));
        String actual = EcmaDialect.TYPESCRIPT.compile(dir.resolve("fixture.ts"), source, CompileOptions.DEFAULT).code();
        assertFalse(reference.isBlank());
        assertEquals(tokens(reference), tokens(actual), actual);
    }

    /// The fixtures use simple identifiers, integers, unescaped strings and single-character punctuation.
    private static List<String> tokens(String code) {
        return Pattern.compile("[\\w$]+|'[^']*'|\"[^\"]*\"|\\S").matcher(code).results()
                .map(MatchResult::group).toList();
    }

    /// NekoJS points to the literal; tsc points to the missing digit.
    @ParameterizedTest
    @CsvSource({"1e+, TS1124", "0x, TS1125"})
    void rejectsIncompleteNumbers(String literal, String diagnostic) throws Exception {
        String prefix = "  Broken = ";
        String source = "export enum Mode {\n" + prefix + literal + "\n}";
        String log = compile(source, 1);
        assertFalse(Files.exists(dir.resolve("out/fixture.js")));
        NekoCompileException error = assertThrows(NekoCompileException.class,
                () -> EcmaDialect.TYPESCRIPT.compile(dir.resolve("fixture.ts"), source, CompileOptions.DEFAULT).code());
        assertTrue(error.getMessage().contains("fixture.ts"), error::getMessage);
        assertEquals(2, error.line());
        assertEquals(prefix.length() + 1, error.column());
        int missingDigit = error.column() + literal.length();
        assertTrue(log.contains("fixture.ts(2," + missingDigit + "): error " + diagnostic + ":"), log);
    }

    private String compile(String source, int expectedExit) throws Exception {
        Files.writeString(dir.resolve("tsconfig.json"), PROJECT);
        Files.writeString(dir.resolve("fixture.ts"), source);
        return run(dir, expectedExit, "--project", "tsconfig.json", "--pretty", "false", "--locale", "en");
    }

    private static String run(Path dir, int expectedExit, String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of(TSC));
        command.addAll(List.of(arguments));
        Path log = dir.resolve("tsc.log");
        Process process = new ProcessBuilder(command).directory(dir.toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "tsc timed out");
            String output = Files.readString(log);
            assertEquals(expectedExit, process.exitValue(), output);
            return output;
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
