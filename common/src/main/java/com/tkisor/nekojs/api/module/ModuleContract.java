package com.tkisor.nekojs.api.module;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/// A published module in the script catalog. Identity and aliases are distinct from the source
/// file and selected frontend. Only public, immutable metadata crosses into Probe.
public record ModuleContract(String id, List<String> aliases, String filename, String frontend,
                             ScriptModule.Format format, ModuleApi api, Map<String, String> declarations) {
    public ModuleContract {
        ModuleNames.requireSpecifier(id);
        aliases = ModuleNames.aliases(id, aliases);
        ModuleNames.requireName(filename);
        ModuleNames.requireName(frontend);
        if (!format.isPublic()) throw new IllegalArgumentException("Private resources cannot be published: " + id);
        Objects.requireNonNull(api, "api");
        declarations = Map.copyOf(declarations);
    }

    public List<String> specifiers() {
        return ModuleNames.specifiers(id, aliases);
    }
}
