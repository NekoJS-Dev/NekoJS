package com.tkisor.nekojs.api.catalog;

import java.nio.file.Path;

/// Declaration [#root()] and VS Code [#snippetsPath()]. The root excludes
/// script-specific subdirectories such as `@side-only/server`.
public record TypeOutputLayout(
        Path root,
        Path snippetsPath
) {
}
