package com.tkisor.nekojs.core.lifecycle;

import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.core.NekoCoreContext;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.NekoSharedEngine;
import com.tkisor.nekojs.core.ScriptEventBridge;
import com.tkisor.nekojs.core.ScriptFilePolicy;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.compiler.NekoCompilationPipeline;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.module.NekoModulePipeline;
import com.tkisor.nekojs.core.module.NekoTrustContext;
import com.tkisor.nekojs.core.module.NekoModuleResolver;
import com.tkisor.nekojs.core.module.NekoScriptModuleLoaderHost;
import com.tkisor.nekojs.core.module.NekoEsmVirtualModuleRegistry;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import graal.graalvm.polyglot.Context;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import com.tkisor.nekojs.api.ScriptType;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Module cache and session lifetimes are owned by the runtime owner.
 *
 * <p>The root receives the single prepared cache instance at construction and exposes it through
 * {@link NekoRuntimeRoot#preparationCache()}. Independent roots do not see each other's cache,
 * and closing a root clears and releases it.
 */
class NekoRuntimeModuleCacheOwnershipTest {

    @BeforeAll
    static void bindPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    @Test
    void rootOwnsSharedCacheIsolatedRootsDoNotShareAndCloseReleases() throws Exception {
        NekoModulePipelineCache firstCache = newCache();
        NekoModulePipelineCache secondCache = newCache();
        NekoRuntimeRoot first = rootWith(firstCache);
        NekoRuntimeRoot second = rootWith(secondCache);
        try {
            assertSame(firstCache, first.preparationCache(), "root 必须持有装配传入的同一实例");

            Path script = NekoJSPaths.get().testScripts().resolve("ownership_probe.cjs");
            Files.createDirectories(script.getParent());
            Files.writeString(script, "module.exports = 1;\n");
            try {
                first.preparationCache().prepare(script);
                assertEquals(1, first.preparedModuleCountForDiagnostics(), "准备条目落在 owner 实例");
                assertEquals(0, second.preparedModuleCountForDiagnostics(), "独立 root 互不可见");
                NekoModulePipelineCache child = firstCache.openSession();
                child.prepare(script);
                assertEquals(2, first.preparedModuleCountForDiagnostics(),
                        "generation child entries remain under the same root owner");
            } finally {
                Files.deleteIfExists(script);
            }

            first.closeSilently();
            assertEquals(0, first.preparedModuleCountForDiagnostics(), "root close 释放其持有的全部 prepared 条目");
            assertEquals(0, second.preparedModuleCountForDiagnostics());
        } finally {
            second.closeSilently();
        }
    }

    @Test
    void runtimeRootRejectsAChildGenerationCache() {
        NekoModulePipelineCache owner = newCache();
        NekoModulePipelineCache child = owner.openSession();
        try {
            assertThrows(IllegalArgumentException.class, () -> rootWith(child),
                    "a generation child must not become another long-lived runtime owner");
        } finally {
            child.close();
            owner.close();
        }
    }

    @Test
    void factoryRootManagerAndHostAllUseTheSameCacheIdentity() throws Exception {
        NekoJSPaths paths = NekoJSPaths.get();
        SandboxConfig config = SandboxConfig.defaultConfig();
        ScriptCompilerRegistry compilers = ScriptCompilerRegistry.createRuntimeRegistry();
        NekoModulePipelineCache cache = newCache(compilers);
        NekoCoreContext core = new NekoCoreContext(
                NekoSharedEngine.get(), config, ClassFilter.INSTANCE, new DefaultErrorTracker(paths, config));
        IPluginRuntime plugins = (IPluginRuntime) Proxy.newProxyInstance(
                NekoRuntimeModuleCacheOwnershipTest.class.getClassLoader(),
                new Class<?>[]{IPluginRuntime.class}, new NullPluginRuntime());
        NekoSandboxFactory factory = new NekoSandboxFactory(core, paths, compilers, plugins, cache);
        NekoRuntimeRoot root = new NekoRuntimeRoot(core, plugins, ScriptEventBridge.EMPTY,
                new ScriptPropertyRegistry.Impl(), factory, cache);
        try {
            assertSame(cache, field(factory, "preparationCache"));
            assertSame(cache, root.preparationCache());
            var manager = root.createScriptManager(ScriptType.TEST);
            assertSame(cache, field(manager, "preparationCache"));
            try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
                NekoScriptModuleLoaderHost host = new NekoScriptModuleLoaderHost(context,
                        new NekoModuleResolver(paths.gameDir(), paths.root(), paths.nodeModules(),
                                ScriptFilePolicy.legacyRuntime()), cache);
                try {
                    assertSame(cache, field(host, "preparationCache"));
                } finally {
                    host.close();
                }
            }

            NekoModulePipelineCache otherCache = newCache();
            assertThrows(IllegalArgumentException.class,
                    () -> new NekoRuntimeRoot(core, plugins, ScriptEventBridge.EMPTY,
                            new ScriptPropertyRegistry.Impl(), factory, otherCache),
                    "root must reject a cache that is not owned by its sandbox factory");
        } finally {
            root.closeSilently();
        }
    }

    private static Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static NekoRuntimeRoot rootWith(NekoModulePipelineCache cache) {
        NekoJSPaths paths = NekoJSPaths.get();
        SandboxConfig config = SandboxConfig.defaultConfig();
        NekoCoreContext core = new NekoCoreContext(
                NekoSharedEngine.get(), config, ClassFilter.INSTANCE, new DefaultErrorTracker(paths, config));
        IPluginRuntime plugins = (IPluginRuntime) Proxy.newProxyInstance(
                NekoRuntimeModuleCacheOwnershipTest.class.getClassLoader(),
                new Class<?>[]{IPluginRuntime.class},
                new NullPluginRuntime());
        ScriptCompilerRegistry compilers = ScriptCompilerRegistry.createRuntimeRegistry();
        NekoSandboxFactory sandboxFactory = new NekoSandboxFactory(
                core, paths, compilers, plugins, cache);
        return new NekoRuntimeRoot(core, plugins, ScriptEventBridge.EMPTY,
                new ScriptPropertyRegistry.Impl(), sandboxFactory, cache);
    }

    private static NekoModulePipelineCache newCache() {
        NekoJSPaths paths = NekoJSPaths.get();
        SandboxConfig config = SandboxConfig.defaultConfig();
        ScriptCompilerRegistry compilers = ScriptCompilerRegistry.createRuntimeRegistry();
        return newCache(paths, config, compilers);
    }

    private static NekoModulePipelineCache newCache(ScriptCompilerRegistry compilers) {
        NekoJSPaths paths = NekoJSPaths.get();
        SandboxConfig config = SandboxConfig.defaultConfig();
        return newCache(paths, config, compilers);
    }

    private static NekoModulePipelineCache newCache(NekoJSPaths paths, SandboxConfig config,
                                                     ScriptCompilerRegistry compilers) {
        return new NekoModulePipelineCache(
                new NekoModulePipeline(new NekoCompilationPipeline(), compilers, config),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()),
                NekoTrustContext.local());
    }

    /** A plugin stub with no behavior: this test never assembles or executes anything, so every call
     * returns null, zero or an empty collection. */
    private static final class NullPluginRuntime implements InvocationHandler {
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            Class<?> type = method.getReturnType();
            if (type == boolean.class) {
                return false;
            }
            if (type == int.class) {
                return 0;
            }
            if (type == long.class) {
                return 0L;
            }
            if (type == void.class) {
                return null;
            }
            if (type == Map.class) {
                return Map.of();
            }
            if (type == List.class) {
                return List.of();
            }
            if (type == Set.class) {
                return Set.of();
            }
            if (type == Collection.class) {
                return List.of();
            }
            if (type == Optional.class) {
                return Optional.empty();
            }
            return null;
        }
    }
}
