package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocsRegister;
import com.tkisor.nekojs.core.compiler.NodeModuleTypeDocs;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Verifies that [NodeModuleTypeDocs#registerBuiltin] exposes the canonical JSX runtime and
/// workspace `.d.ts` resources consumed by the TypeScript probe gate (`npm run test:probe-types`).
class JsxRuntimeProbeDeclarationGoldenTest {

    @Test
    void registeredJsxRuntimeDeclarationMatchesCanonicalResource() throws IOException {
        Map<String, String> registered = collectBuiltinDeclarations();
        String declaration = registered.get("nekojs.node-auto.nekojs.jsx-runtime");
        assertNotNull(declaration, "missing nekojs.node-auto.nekojs.jsx-runtime declaration");

        String canonical = readResource("nekojs/node/types/jsx-runtime.d.ts");
        assertEquals(normalize(canonical), normalize(declaration));

        assertFalse(declaration.isBlank(), declaration);
        assertTrue(declaration.contains("declare module 'nekojs/jsx-runtime' {"), declaration);
        assertTrue(declaration.contains("export namespace JSX {"), declaration);
        assertTrue(declaration.contains("interface IntrinsicElements"), declaration);
        assertFalse(declaration.contains("= Function"), "JSX callbacks must retain their callable signatures");
        assertTrue(declaration.contains("type NekoUiUpdater<T> = (current: T) => T"), declaration);
        assertTrue(declaration.contains("createRoot(render: NekoUiRender"), declaration);
        assertTrue(declaration.contains("NekoUiStore<State>"), declaration);
    }

    @Test
    void registeredWorkspaceDeclarationMatchesCanonicalResource() throws IOException {
        Map<String, String> registered = collectBuiltinDeclarations();
        String declaration = registered.get("nekojs.node-auto.nekojs.jsx-workspace");
        assertNotNull(declaration, "missing nekojs.node-auto.nekojs.jsx-workspace declaration");

        String canonical = readResource("nekojs/node/types/jsx-workspace.d.ts");
        assertEquals(normalize(canonical), normalize(declaration));

        assertFalse(declaration.isBlank(), declaration);
        assertTrue(declaration.contains("declare module 'nekojs/jsx-workspace' {"), declaration);
        assertTrue(declaration.contains("createWorkspace"), declaration);
    }

    private static Map<String, String> collectBuiltinDeclarations() {
        Map<String, String> entries = new LinkedHashMap<>();
        NodeModuleTypeDocs.registerBuiltin(new TypeDocsRegister() {
            @Override
            public void register(TypeDocCatalogEntry entry) {}

            @Override
            public void registerManualDeclaration(ManualDeclarationCatalogEntry entry) {
                entries.put(entry.id(), entry.declaration());
            }
        });
        return entries;
    }

    private static String normalize(String value) {
        return value.replace("\r\n", "\n").stripTrailing();
    }

    private static String readResource(String path) throws IOException {
        try (InputStream in = JsxRuntimeProbeDeclarationGoldenTest.class.getClassLoader()
                .getResourceAsStream(path)) {
            assertNotNull(in, "resource not found: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
