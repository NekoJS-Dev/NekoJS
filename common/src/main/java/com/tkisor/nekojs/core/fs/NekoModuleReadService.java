package com.tkisor.nekojs.core.fs;

import com.tkisor.nekojs.core.ScriptFilePolicy;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.module.NekoVirtualModuleView;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

public final class NekoModuleReadService {
    private NekoModuleReadService() {}

    static Path resolveReadableScript(Path path, NekoJSPaths paths, ScriptFilePolicy policy) throws IOException {
        Path original = paths.verifyInsideGameDir(path);
        if (Files.exists(original)) return original;
        for (Path candidate : policy.sourceCandidates(original)) {
            if (!Files.isRegularFile(candidate)) continue;
            Path source = paths.verifyInsideGameDir(candidate).toRealPath();
            if (policy.isSupportedScriptFile(source)) return source;
        }
        return original;
    }

    /// Reads virtual sources directly and prepares supported files with the caller's runtime cache.
    public static Optional<byte[]> readPreparedBytes(Path path, NekoModulePipelineCache preparationCache,
                                                     NekoVirtualModuleView virtualModules) throws IOException {
        String virtualSource = virtualModules.source(path);
        if (virtualSource != null) {
            return Optional.of(virtualSource.getBytes(StandardCharsets.UTF_8));
        }
        if (path.getFileName() != null && preparationCache.filePolicy().isSupportedScriptFile(path)) {
            return Optional.of(readTransformedModule(path, preparationCache));
        }
        return Optional.empty();
    }

    public static Optional<Map<String, Object>> virtualAttributes(Path path,
                                                                  NekoVirtualModuleView virtualModules) {
        if (virtualModules.isVirtualDirectory(path)) {
            return Optional.of(Map.of(
                    "isRegularFile", false,
                    "isDirectory", true,
                    "isSymbolicLink", false,
                    "isOther", false,
                    "size", 0L
            ));
        }
        if (virtualModules.isVirtualModule(path)) {
            String source = virtualModules.source(path);
            return Optional.of(Map.of(
                    "isRegularFile", true,
                    "isDirectory", false,
                    "isSymbolicLink", false,
                    "isOther", false,
                    "size", source == null ? 0L : (long) source.getBytes(StandardCharsets.UTF_8).length
            ));
        }
        return Optional.empty();
    }

    public static byte[] readTransformedModule(Path path, NekoModulePipelineCache preparationCache) throws IOException {
        return preparationCache.prepare(path).code().getBytes(StandardCharsets.UTF_8);
    }
}
