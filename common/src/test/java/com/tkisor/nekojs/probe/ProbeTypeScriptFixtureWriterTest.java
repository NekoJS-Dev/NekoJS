package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.probe.backend.typescript.ManagedApiDeclarationGenerator;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.surface.*;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/// Compares managed API declarations with `common/src/test/probe-ts/generated/index.d.ts`
/// after normalizing line endings and trailing whitespace. The actual output is always saved
/// under `common/build/probe-ts-actual/`. Only explicit regeneration
/// (`-Dnekojs.golden.regenerate=true`) updates the golden file and skips comparison.
class ProbeTypeScriptFixtureWriterTest {

    private static final Path GOLDEN_PATH = Path.of(
            "src", "test", "probe-ts", "generated", "index.d.ts");
    private static final Path ACTUAL_PATH = Path.of(
            "build", "probe-ts-actual", "index.d.ts");

    private final ManagedApiDeclarationGenerator generator = new ManagedApiDeclarationGenerator();

    @BeforeAll
    static void initPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    private static EnvironmentKey serverEnv() {
        return new EnvironmentKey(
                ScriptTypeId.SERVER,
                RuntimeDist.DEDICATED_SERVER,
                "neoforge",
                "21.1.0",
                LoaderVersion.parse("21.1.0"),
                "1.21.1",
                Map.of());
    }

    @Test
    void generatedDeclarationMatchesGolden() throws IOException {
        // Build fixture surface with overloaded globals and callback payload
        ApiParameter stringInput = new ApiParameter("input", ApiTypeRef.primitive("string"), false, false);
        ApiParameter intInput = new ApiParameter("input", ApiTypeRef.primitive("int"), false, false);

        ApiSignature overloadedString = ApiSignature.function(List.of(stringInput), ApiTypeRef.primitive("string"));
        ApiSignature overloadedInt = ApiSignature.function(List.of(intInput), ApiTypeRef.voidType());

        ApiSymbol overloaded = new ApiSymbol(
                ApiSymbolId.parse("global:Overloaded"),
                List.of(overloadedString, overloadedInt));

        ApiSignature callbackSig = ApiSignature.function(
                List.of(new ApiParameter("name", ApiTypeRef.primitive("string"), false, false)),
                ApiTypeRef.voidType());
        ApiTypeRef callbackType = ApiTypeRef.callback(callbackSig);
        ApiParameter handlerParam = new ApiParameter("handler", callbackType, false, false);
        ApiSignature withCallbackSig = ApiSignature.function(List.of(handlerParam), ApiTypeRef.voidType());

        ApiSymbol withCallback = new ApiSymbol(
                ApiSymbolId.parse("global:WithCallback"),
                List.of(withCallbackSig));

        ApiSymbol stable = new ApiSymbol(
                ApiSymbolId.parse("global:Stable"),
                List.of(ApiSignature.function(
                        List.of(new ApiParameter("input", ApiTypeRef.primitive("string"), false, false)),
                        ApiTypeRef.primitive("string"))));

        ApiTypeRef text = ApiTypeRef.primitive("string");
        ApiTypeRef box = ApiTypeRef.symbol(ApiSymbolId.parse("type:Box"), List.of(text));
        ApiSymbol getBox = new ApiSymbol(ApiSymbolId.parse("global:GetBox"),
                List.of(ApiSignature.function(List.of(), box)));
        ApiTypeRef callback = ApiTypeRef.callback(ApiSignature.function(List.of(), text));
        ApiTypeRef nullable = ApiTypeRef.union(List.of(callback, ApiTypeRef.primitive("null")));
        ApiSymbol getCallback = new ApiSymbol(ApiSymbolId.parse("global:GetCallback"),
                List.of(ApiSignature.function(List.of(), nullable)));

        ApiSurfaceSnapshot surface = new ApiSurfaceSnapshot(
                List.of(overloaded, withCallback, stable, getBox, getCallback),
                serverEnv());

        ApiEnvironmentSnapshot env = new ApiEnvironmentSnapshot(serverEnv(), surface);
        Map<ScriptType, ApiEnvironmentSnapshot> managedApis = Map.of(ScriptType.SERVER, env);

        String actual = generator.generate(managedApis, ScriptType.SERVER);

        assertFalse(actual.isEmpty(), "Generated declaration should not be empty");
        assertFalse(actual.contains("net.minecraft"), "Should not contain net.minecraft: " + actual);
        assertFalse(actual.contains("net.neoforged"), "Should not contain net.neoforged: " + actual);
        assertFalse(actual.contains("net.minecraftforge"), "Should not contain net.minecraftforge: " + actual);

        Files.createDirectories(ACTUAL_PATH.getParent());
        Files.writeString(ACTUAL_PATH, actual, StandardCharsets.UTF_8);

        if (ProbeGoldenSupport.regenerateEnabled()) {
            Files.createDirectories(GOLDEN_PATH.getParent());
            Files.writeString(GOLDEN_PATH, actual, StandardCharsets.UTF_8);
            Assumptions.assumeTrue(false, "goldens regenerated; review and commit");
        }

        assertTrue(Files.exists(GOLDEN_PATH),
                "Golden file missing: " + GOLDEN_PATH.toAbsolutePath()
                        + "\nRun the test once, review the actual output at " + ACTUAL_PATH
                        + ", then copy it to " + GOLDEN_PATH);

        String golden = normalize(Files.readString(GOLDEN_PATH, StandardCharsets.UTF_8));
        assertEquals(golden, normalize(actual),
                "Generated declaration does not match golden. "
                        + "If intentional, update golden by copying:\n"
                        + "  " + ACTUAL_PATH + "\n  -> " + GOLDEN_PATH);
    }

    private static String normalize(String value) {
        return value.replace("\r\n", "\n").stripTrailing();
    }
}
