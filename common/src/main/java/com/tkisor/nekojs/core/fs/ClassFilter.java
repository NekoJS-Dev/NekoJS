package com.tkisor.nekojs.core.fs;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.JavaClassLoadTelemetry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.config.SandboxConfigLoader;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Set;
import java.util.function.Predicate;
import java.util.concurrent.ConcurrentHashMap;

/// Filters host class lookups. `HostAccess` separately governs member access on returned objects.
/// This filter alone is not a complete sandbox; scripts must still be semi-trusted.
/// Use [#INSTANCE] for the shared policy and [#config()] to read its current settings.
public class ClassFilter implements Predicate<String> {

    public static final ClassFilter INSTANCE = new ClassFilter(SandboxConfig.defaultConfig());

    private volatile SandboxConfig config;

    private static final Set<String> THREAD_GROUP = Set.of("java.lang.Thread", "java.lang.ThreadGroup");
    private static final Set<String> REFLECT_GROUP = Set.of("java.lang.reflect", "java.lang.invoke.MethodHandles");
    private static final Set<String> ASM_GROUP = Set.of("org.objectweb.asm", "org.spongepowered.asm");
    private static final Set<String> GENERAL_BLACKLIST = Set.of(
            "java.lang.Class", "java.lang.Runtime", "java.lang.Process", "java.lang.ProcessBuilder",
            "java.lang.ClassLoader", "java.lang.System", "java.lang.Module",
            "java.io", "java.nio", "java.net", "java.util.jar", "java.util.zip",
            // The general restrictions also cover concurrency APIs.
            "java.util.concurrent", "java.lang.management", "java.util.prefs",
            "java.beans", "javax.management", "java.security",
            // Desktop, remote loading and database APIs.
            "java.awt", "javax.swing", "javax.imageio", "javax.naming", "java.rmi",
            "java.sql", "javax.sql",
            // Engine implementation classes are host-only.
            "com.tkisor.nekojs.core",
            // Polyglot runtime internals.
            "org.graalvm", "com.oracle.truffle",
            "sun", "com.sun", "jdk",
            "io.netty", "org.openjdk.nashorn", "jdk.nashorn", "org.lwjgl.system", "org.lwjgl.sdl",
            "javax.script", "graal.graalvm.polyglot",
            "net.neoforged.fml", "net.neoforged.accesstransformer", "net.neoforged.coremod",
            "cpw.mods.modlauncher", "cpw.mods.gross"
    );

    public ClassFilter(SandboxConfig config) {
        this.config = config;
    }

    public SandboxConfig config() {
        return config;
    }

    /// Replaces the lookup policy and clears cached decisions. Only the host may call this method.
    /// Bindings must not expose the filter or mutable configuration to scripts.
    public void updateConfig(SandboxConfig newConfig) {
        this.config = newConfig;
        decisionCache.clear();
    }

    @Override
    public boolean test(String className) {
        boolean allowed = isAllowed(className);
        JavaClassLoadTelemetry.recordAttempt(className, allowed);
        return allowed;
    }

    /// Caches lookup decisions by class name until the policy changes.
    private final ConcurrentHashMap<String, Boolean> decisionCache =
            new ConcurrentHashMap<>();

    private boolean isAllowed(String className) {
        Boolean cached = decisionCache.get(className);
        if (cached != null) return cached;
        boolean allowed = computeAllowed(className);
        decisionCache.put(className, allowed);
        return allowed;
    }

    private boolean computeAllowed(String className) {
        if (!config.allowThreads() && matchesGroup(className, THREAD_GROUP)) return false;
        if (!config.allowReflection() && matchesGroup(className, REFLECT_GROUP)) return false;
        if (!config.allowAsm() && matchesGroup(className, ASM_GROUP)) return false;
        if (matchesGroup(className, GENERAL_BLACKLIST)) return false;
        return true;
    }

    /// Matches an exact name or a prefix ending at a package (`.`) or nested-class (`$`) boundary.
    private static boolean matchesGroup(String className, Set<String> group) {
        for (String prefix : group) {
            if (className.equals(prefix)
                    || className.startsWith(prefix + '.')
                    || className.startsWith(prefix + '$')) {
                return true;
            }
        }
        return false;
    }

    /// Uses the read-only legacy settings only if the canonical file is absent.
    public static SandboxConfigLoader.Loaded loadEngineSettings(NekoJSPaths paths) {
        Path canonical = paths.engineConfig();
        Path legacy = paths.legacyEngineConfig();
        if (Files.notExists(canonical, LinkOption.NOFOLLOW_LINKS)
                && !Files.notExists(legacy, LinkOption.NOFOLLOW_LINKS)) {
            var loaded = loadEngineSettings(legacy, false);
            NekoJS.LOGGER.warn(
                    "[NekoJS] Legacy engine config found at {}. Please migrate it to {} "
                            + "(the canonical location is nekojs/config/ alongside probe.toml). "
                            + "The legacy file is still honored read-only and will NOT be moved automatically.",
                    legacy, canonical);
            return loaded;
        }
        return loadEngineSettings(canonical, true);
    }

    public static SandboxConfig loadEngineConfig() {
        return loadEngineSettings(NekoJSPaths.get()).config();
    }

    public static SandboxConfig loadEngineConfig(Path engineConfig) {
        return loadEngineSettings(engineConfig, true).config();
    }

    private static SandboxConfigLoader.Loaded loadEngineSettings(Path path, boolean writable) {
        SandboxConfig config = new SandboxConfigLoader().load(path, writable);
        INSTANCE.updateConfig(config);
        NekoJS.LOGGER.info(
                "Engine config loaded from {} ({}). Unsafe features enabled: {}",
                path, writable ? "canonical" : "legacy read-only", config.anyUnsafeFeatureEnabled()
        );
        return new SandboxConfigLoader.Loaded(path, config);
    }
}
