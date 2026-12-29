package com.tkisor.nekojs.core.mixin.tool;

import com.tkisor.nekojs.core.mixin.MixinPlan;
import com.tkisor.nekojs.core.module.LanguagePipelineSelection;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

/// Compiles declarations against exact target bytes without loading target classes.
public final class MixinCompiler {
    private MixinCompiler() {}

    @FunctionalInterface
    public interface TargetBytes { byte[] read(String name) throws Exception; }

    public record Compilation(MixinPlan plan, Map<String, byte[]> sources) {
        public Compilation { sources = Map.copyOf(sources); }
    }

    private record ReplacementSite(String target, String selector, int insnIndex) {}

    public static Compilation compile(Path source, MixinPlan.Profile profile, TargetBytes targets,
                                      LanguagePipelineSelection pipelines) throws Exception {
        try (var declarations = new MixinDeclarations(source, pipelines)) {
            declarations.loadAll();
            declarations.hooks.sort(Comparator.comparing(MixinPlan.Hook::id));
            var replacementSites = new HashMap<ReplacementSite, String>();
            var targetBytesList = new ArrayList<byte[]>(declarations.hooks.size());
            for (var hook : declarations.hooks) {
                byte[] bytes = targets.read(hook.target());
                Set<Integer> replacedIndices = MixinCarrierWriter.validate(hook, bytes, targets);
                for (int insnIndex : replacedIndices) {
                    var site = new ReplacementSite(hook.target(), hook.selector(), insnIndex);
                    String existing = replacementSites.putIfAbsent(site, hook.id());
                    if (existing != null) {
                        throw MixinPlan.invalid("Overlapping " + hook.kind() + " replacement site in "
                                + hook.target() + "." + hook.selector() + " at instruction #" + insnIndex
                                + ": " + existing + " conflicts with " + hook.id());
                    }
                }
                targetBytesList.add(bytes);
            }
            String hash = computeHash(MixinPlan.ABI, MixinCarrierWriter.FORMAT, profile,
                    declarations.hooks, declarations.sources, targetBytesList);
            return new Compilation(new MixinPlan(MixinPlan.ABI, profile, hash, declarations.hooks), declarations.sources);
        }
    }

    static String computeHash(int abi, String format, MixinPlan.Profile profile, List<MixinPlan.Hook> hooks,
                              Map<String, byte[]> sources, List<byte[]> targetBytesList) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        digest.update(("abi=" + abi + ";format=" + format + ";").getBytes(StandardCharsets.UTF_8));
        digest.update(MixinCarrierWriter.JSON.toJson(profile).getBytes(StandardCharsets.UTF_8));
        digest.update(MixinCarrierWriter.JSON.toJson(hooks).getBytes(StandardCharsets.UTF_8));
        for (var entry : sources.entrySet()) {
            digest.update(entry.getKey().getBytes(StandardCharsets.UTF_8));
            digest.update(entry.getValue());
        }
        for (byte[] bytes : targetBytesList) {
            digest.update(bytes);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
