package com.tkisor.nekojs.core.module;

import java.nio.file.Path;
import java.util.List;

public record NekoResolvedModule(
        Path path,
        String id,
        String dirname,
        String specifier,
        NekoModuleKind kind,
        List<String> resolutionInputs
) {
    public NekoResolvedModule {
        resolutionInputs = List.copyOf(resolutionInputs);
    }

    public static NekoResolvedModule special(String specifier, NekoModuleKind kind) {
        return new NekoResolvedModule(null, null, null, specifier, kind, List.of());
    }

    NekoResolvedModule withResolutionInputs(List<String> inputs) {
        return inputs.isEmpty() ? this : new NekoResolvedModule(path, id, dirname, specifier, kind, inputs);
    }

    public boolean special() {
        return path == null;
    }

    public boolean json() {
        return kind == NekoModuleKind.JSON;
    }
}
