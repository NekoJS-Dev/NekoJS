package com.tkisor.nekojs.resource;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.pack.PackDependencyPlan;
import com.tkisor.nekojs.core.pack.ScriptPack;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import net.minecraft.server.packs.PackType;

import java.nio.file.Files;
import java.util.List;

/// Applies the same dependency rules to both native loaders. Keep registry order so
/// world and remote layers can override globals regardless of script execution order.
public final class ScriptPackResources {
    private ScriptPackResources() {}

    /// Data-only and client-only world packs do not need an extra script pass before server startup.
    public static boolean hasWorldServerScripts(PackDependencyPlan plan) {
        return plan.ordered().stream().filter(pack -> pack.scope() == ScriptPackScope.WORLD).anyMatch(pack -> {
            var descriptor = pack.manifest().descriptor();
            return descriptor == null ? Files.isDirectory(pack.scriptsDirFor(ScriptType.SERVER))
                    : !descriptor.entries().getOrDefault(ScriptType.SERVER, List.of()).isEmpty();
        });
    }

    public static List<ScriptPack> select(List<ScriptPack> packs, PackType type,
                                          PackDependencyPlan.Environment environment) {
        boolean client = type == PackType.CLIENT_RESOURCES;
        var sources = client ? packs : packs.stream()
                .filter(pack -> pack.scope() != ScriptPackScope.SERVER_CACHE).toList();
        var blocked = PackDependencyPlan.resolve(sources, environment,
                client ? ScriptType.CLIENT : ScriptType.SERVER).blocked();
        // The loader mounts MOD resources itself, but other packs may depend on them.
        return sources.stream().filter(pack -> pack.scope() != ScriptPackScope.MOD)
                .filter(pack -> !blocked.containsKey(pack.selector()))
                .filter(pack -> Files.isDirectory(pack.root().resolve(type.getDirectory()))).toList();
    }
}
