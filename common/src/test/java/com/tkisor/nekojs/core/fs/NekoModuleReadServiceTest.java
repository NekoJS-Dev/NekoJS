package com.tkisor.nekojs.core.fs;

import com.tkisor.nekojs.core.ScriptFilePolicy;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NekoModuleReadServiceTest {
    @TempDir Path gameDir;

    @Test
    void readsOnlyCorrespondingExecutableSourcesWhenEmittedJavaScriptIsMissing() throws Exception {
        var paths = NekoJSPaths.fromGameDir(gameDir);
        var policy = new ScriptFilePolicy(ScriptCompilersPoint.createBundledRegistry());
        var dir = Files.createDirectories(paths.testScripts());
        for (var extension : List.of(".mts", ".cts", ".py", ".jsx", ".d.ts", ".d.mts", ".d.cts")) {
            Files.writeString(dir.resolve("same" + extension), "");
        }
        for (String name : List.of("same.js", "same.d.js", "same.d.mjs", "same.d.cjs")) {
            var requested = dir.resolve(name);
            assertEquals(requested, NekoModuleReadService.resolveReadableScript(requested, paths, policy));
        }
        Files.writeString(dir.resolve("same.ts"), "");
        Files.writeString(dir.resolve("same.tsx"), "");
        for (String extension : List.of(".js", ".mjs", ".cjs")) {
            var requested = dir.resolve("same" + extension);
            var source = dir.resolve("same" + extension.replace('j', 't'));
            assertEquals(source.toRealPath(), NekoModuleReadService.resolveReadableScript(requested, paths, policy));
            Files.writeString(requested, "");
            assertEquals(requested.toRealPath(), NekoModuleReadService.resolveReadableScript(requested, paths, policy));
        }
    }

    @Test
    void checksCandidateContainmentAfterExtensionSubstitution(@TempDir Path outside) throws Exception {
        var paths = NekoJSPaths.fromGameDir(gameDir);
        var policy = new ScriptFilePolicy(ScriptCompilersPoint.createBundledRegistry());
        var dir = Files.createDirectories(paths.testScripts());
        var privateSource = Files.writeString(outside.resolve("private.mts"), "");
        try {
            Files.createSymbolicLink(dir.resolve("linked.mts"), privateSource);
        } catch (UnsupportedOperationException | IOException unavailable) {
            org.junit.jupiter.api.Assumptions.abort("Symbolic links unavailable");
        }
        assertThrows(IOException.class, () -> NekoModuleReadService.resolveReadableScript(dir.resolve("linked.mjs"), paths, policy));
    }
}
