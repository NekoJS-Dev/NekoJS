package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocsRegister;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/// Registers canonical TypeScript declarations for built-in Node and JSX runtime modules
/// (`nekojs/node/types/*.d.ts`), plus CommonJS and `console` globals.
public final class NodeModuleTypeDocs {
    private static final String RESOURCE_ROOT = "nekojs/node/";
    private static final String MANIFEST = RESOURCE_ROOT + "modules.list";
    private static final String TYPES_ROOT = RESOURCE_ROOT + "types/";

    private static final String CJS_GLOBALS_DECLARATION = """
            declare function require(id: string): any;
            declare const module: { exports: any };
            declare const exports: any;
            """;

    private static final String CONSOLE_GLOBAL_DECLARATION = """
            interface Console {
                log(...values: unknown[]): void;
                info(...values: unknown[]): void;
                debug(...values: unknown[]): void;
                dir(...values: unknown[]): void;
                error(...values: unknown[]): void;
                warn(...values: unknown[]): void;
                assert(condition?: unknown, ...values: unknown[]): void;
                clear(): void;
                count(label?: unknown): void;
                countReset(label?: unknown): void;
                group(...values: unknown[]): void;
                groupCollapsed(...values: unknown[]): void;
                groupEnd(): void;
                time(label?: unknown): void;
                timeEnd(label?: unknown): void;
                timeLog(label?: unknown, ...values: unknown[]): void;
            }
            declare var console: Console;
            """;

    private NodeModuleTypeDocs() {}

    /// Registers canonical declarations for every `.ts` module listed in `nekojs/node/modules.list`,
    /// along with CommonJS interop globals and the GraalJS `console` global.
    public static void registerBuiltin(TypeDocsRegister registry) {
        registerBuiltinModuleDeclarations(registry);
        registry.registerManualDeclaration(ManualDeclarationCatalogEntry.of(
                "nekojs.node-auto.cjs-globals",
                CJS_GLOBALS_DECLARATION,
                "CommonJS interop globals provided by the script engine (require/module/exports).",
                List.of()));
        registry.registerManualDeclaration(ManualDeclarationCatalogEntry.of(
                "nekojs.node-auto.console-global",
                CONSOLE_GLOBAL_DECLARATION,
                "GraalJS console methods available in script contexts.",
                List.of("console.info('ready')")));
    }

    private static void registerBuiltinModuleDeclarations(TypeDocsRegister registry) {
        String manifest = readRequiredResource(MANIFEST);
        for (String raw : manifest.split("\\R")) {
            String entry = raw.trim();
            if (entry.isEmpty() || entry.startsWith("#") || !entry.endsWith(".ts")) continue;
            if (!entry.startsWith("modules/")) {
                throw new IllegalStateException("Expected built-in TypeScript module under modules/: " + entry);
            }
            String moduleName = entry.substring("modules/".length(), entry.length() - ".ts".length());
            String declarationPath = TYPES_ROOT + moduleName + ".d.ts";
            String declaration = readRequiredResource(declarationPath);
            if (declaration.isBlank()) {
                throw new IllegalStateException("Built-in declaration resource is blank: " + declarationPath);
            }
            registry.registerManualDeclaration(ManualDeclarationCatalogEntry.of(
                    declarationIdFor(entry),
                    declaration,
                    "Canonical TypeScript declaration for built-in module '" + entry + "'.",
                    List.of()));
        }
    }

    private static String declarationIdFor(String manifestEntry) {
        String moduleId = switch (manifestEntry) {
            case "modules/jsx-runtime.ts" -> "nekojs/jsx-runtime";
            case "modules/jsx-workspace.ts" -> "nekojs/jsx-workspace";
            default -> manifestEntry.replace('/', '.').replace(".ts", "");
        };
        return "nekojs.node-auto." + moduleId.replace('/', '.');
    }

    private static String readRequiredResource(String path) {
        try (InputStream in = NodeModuleTypeDocs.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing NekoJS Node declaration resource: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read NekoJS Node declaration resource: " + path, e);
        }
    }
}
