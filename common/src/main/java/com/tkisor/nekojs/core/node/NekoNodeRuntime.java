package com.tkisor.nekojs.core.node;

import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.ErrorTracker;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.module.NekoScriptModuleLoaderHost;
import com.tkisor.nekojs.api.ScriptType;

/**
 * Per-context Node.js compatibility runtime.
 * Holds all Node-compatible subsystems and the module loader host.
 *
 * <p>Created once per {@link com.tkisor.nekojs.api.ScriptType} context
 * during {@link com.tkisor.nekojs.core.node.NekoNodeModuleInstaller#install install()}.
 * Exposed to JS as {@code __nekoNodeRuntime}.
 */
public final class NekoNodeRuntime implements AutoCloseable {
    private final ScriptType scriptType;
    private final NekoScriptModuleLoaderHost moduleLoaderHost;
    private final NekoNodeFS fs;
    private final NekoNodePath path;
    private final NekoNodeOS os = new NekoNodeOS();
    private final NekoNodeTimers timers;
    private final NekoNodeProcess process;
    private final NekoNodeCrypto crypto = new NekoNodeCrypto();

    public NekoNodeRuntime(ScriptType scriptType, NekoScriptModuleLoaderHost moduleLoaderHost, ErrorTracker errorTracker, SandboxConfig sandboxConfig) {
        this.scriptType = scriptType;
        this.moduleLoaderHost = moduleLoaderHost;
        this.fs = new NekoNodeFS(sandboxConfig);
        this.path = new NekoNodePath(fs::cwd);
        this.process = new NekoNodeProcess(fs);
        this.timers = new NekoNodeTimers(scriptType, errorTracker);
    }

    public ScriptType scriptType() {
        return scriptType;
    }

    public NekoScriptModuleLoaderHost moduleLoaderHost() {
        return moduleLoaderHost;
    }

    public NekoNodeFS fs() {
        return fs;
    }

    public NekoNodePath path() {
        return path;
    }

    public NekoNodeTimers timers() {
        return timers;
    }

    public NekoNodeOS os() {
        return os;
    }

    public NekoNodeProcess process() {
        return process;
    }

    public NekoNodeCrypto crypto() {
        return crypto;
    }

    /**
     * Monotonic clock in nanoseconds for process.hrtime and performance.now; Date.now only has
     * milliseconds and is not monotonic.
     */
    public long nanoTime() {
        return System.nanoTime();
    }

    public NekoNodeBuffer bufferFromString(String value, String encoding) {
        return NekoNodeBuffer.fromString(value, encoding);
    }

    public NekoNodeBuffer bufferAlloc(int size) {
        return NekoNodeBuffer.alloc(size);
    }

    public NekoNodeBuffer bufferConcat(NekoNodeBuffer[] buffers) {
        return NekoNodeBuffer.concat(buffers);
    }

    public NekoNodeBuffer bufferConcat(NekoNodeBuffer[] buffers, int totalLength) {
        return NekoNodeBuffer.concat(buffers, totalLength);
    }

    public int bufferByteLength(String value, String encoding) {
        return NekoNodeBuffer.byteLength(value, encoding);
    }

    public void flushReadyTimers() {
        timers.flushReadyCallbacks();
    }

    public boolean hasPendingTimers() {
        return timers.hasPendingCallbacks();
    }

    public MappedStackLine mapStackLine(String path, int line, int column) {
        String displayPath = moduleLoaderHost.virtualModules().displayPath(path);
        if (displayPath == null) {
            displayPath = path;
        }
        SourceMapRegistry.OriginalPosition mapped = moduleLoaderHost.sourceMaps().getMappedPosition(displayPath, line, column);
        String mappedPath = mapped.path != null && !mapped.path.isBlank() ? mapped.path : displayPath;
        return new MappedStackLine(mappedPath, mapped.line, mapped.column);
    }

    public record MappedStackLine(String path, int line, int column) {}

    @Override
    public void close() {
        try {
            timers.close();
        } finally {
            moduleLoaderHost.close();
        }
    }
}
