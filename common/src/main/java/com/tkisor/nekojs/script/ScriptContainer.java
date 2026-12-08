package com.tkisor.nekojs.script;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.ScriptId;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import com.tkisor.nekojs.platform.Platform;
import com.tkisor.nekojs.script.prop.ScriptProperties;
import com.tkisor.nekojs.script.prop.ScriptProperty;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;

import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import com.tkisor.nekojs.core.pack.ScriptPack;
import java.util.List;

public final class ScriptContainer {
    public final ScriptId id;
    public final ScriptType type;
    public final Path path;
    public final ScriptProperties properties;

    /**
     * Id of the script pack this script belongs to; {@code null} for a script from a flat script
     * directory (workspace). Used to attribute by pack: probe display, and unregistering listeners
     * by prefix when a world pack unloads.
     */
    @Nullable
    public final String packId;
    /** Scope of the script pack; {@code null} for a flat script. */
    @Nullable
    public final ScriptPackScope packScope;
    /** Manifest version captured at discovery; runtime queries must not read newer metadata. */
    public final String packVersion;
    /** Immutable source snapshot attached by package discovery. */
    public ScriptPack pack;
    /** Resolved package prerequisites; file priority cannot invert these edges. */
    public List<String> packDependencies = List.of();

    public boolean disabled = false;
    public Throwable lastError;

    public ScriptContainer(ScriptId id, ScriptType type, Path path, ScriptPropertyRegistry propertyRegistry) {
        this(id, type, path, propertyRegistry, null, null);
    }

    public ScriptContainer(ScriptId id, ScriptType type, Path path, ScriptPropertyRegistry propertyRegistry,
                           @Nullable String packId, @Nullable ScriptPackScope packScope) {
        this(id, type, path, propertyRegistry, packId, packScope, "unknown");
    }

    public ScriptContainer(ScriptId id, ScriptType type, Path path, ScriptPropertyRegistry propertyRegistry,
                           @Nullable String packId, @Nullable ScriptPackScope packScope, String packVersion) {
        this.id = id;
        this.type = type;
        this.path = path;
        this.properties = new ScriptProperties(propertyRegistry);
        this.packId = packId;
        this.packScope = packScope;
        this.packVersion = packVersion;
    }

    public boolean isType(ScriptType type) {
        return this.type == type;
    }

    public boolean shouldRun() {
        return !disabled
            && !properties.getOrDefault(ScriptProperty.DISABLE)
            && properties.getOrDefault(ScriptProperty.MODLOADED).stream().allMatch(Platform::isLoaded);
    }

    public void preload() {
        var propertyMap = properties.registry.view();

        try (var reader = Files.newBufferedReader(path)) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }

                if (!line.startsWith("//")) {
                    break;
                }
                line = line.substring("//".length()).trim();

                var parts = line.split(":", 2);
                if (parts.length < 2) {
                    continue;
                }

                @SuppressWarnings("unchecked")
                var prop = (ScriptProperty<Object>) propertyMap.get(parts[0].trim());
                if (prop != null) {
                    try {
                        Object parsed = prop.read(parts[1].trim());
                        if (parsed == null) {
                            throw new IllegalArgumentException("Script property reader returned no parsed value");
                        }
                        properties.put(prop, parsed);
                    } catch (Exception e) {
                        ScriptTypeEnv.logger(type).warn(
                                "[NEKO-1025] Script property '{}' rejected at {}:{}; previous value or default retained",
                                prop.name, path, lineNumber, e);
                    }
                }
            }
        } catch (Exception e) {
            disabled = true;
            lastError = e;
        }
    }
}
