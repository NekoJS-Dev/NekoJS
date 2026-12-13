package com.tkisor.nekojs;

import java.nio.file.Path;

/// Uses a process-specific fixture directory to isolate concurrent test JVMs.
public final class TestGameDirs {

    private TestGameDirs() {}

    public static Path unique(String base) {
        return Path.of(System.getProperty("java.io.tmpdir"), base + '-' + ProcessHandle.current().pid());
    }
}
