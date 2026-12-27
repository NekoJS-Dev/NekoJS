// Keep tag conversion behavior aligned with the 1.21.1 override.
package com.tkisor.nekojs.js.type_adapter;

import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.api.JSTypeAdapter;
import com.tkisor.nekojs.api.data.ValueConversionException;
import java.util.List;
import static com.tkisor.nekojs.api.AdapterInputShape.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import graal.graalvm.polyglot.Value;
import java.util.Map;

/// Converts `tag`, `registry|tag` or an object with `tag` and optional `type`.
/// The target class is raw `TagKey` because the registry type is selected at runtime.
@SuppressWarnings("rawtypes")
public class TagKeyAdapter implements JSTypeAdapter<TagKey> {

    private static final Map<String, ResourceKey<?>> REGISTRY_MAP = Map.of(
        "item", Registries.ITEM,
        "block", Registries.BLOCK,
        "fluid", Registries.FLUID,
        "entity", Registries.ENTITY_TYPE,
        "biome", Registries.BIOME);

    @Override
    public Class<TagKey> getTargetClass() {
        return TagKey.class;
    }

    @Override
    public List<AdapterInputShape> inputShapes() {
        return List.of(
                string(),
                object(
                        Slot.opt("type", string()),
                        Slot.req("tag", string())));
    }

    @Override
    public boolean test(Value value) {
        if (value.isString()) {
            return true;
        }
        if (value.hasMembers() && value.hasMember("tag")) {
            return true;
        }
        return false;
    }

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public TagKey apply(Value value) {
        String registryName = "item";
        String tagPath = "";

        if (value.isString()) {
            String str = value.asString();
            if (str.startsWith("#")) {
                str = str.substring(1);
            }

            if (str.contains("|")) {
                String[] parts = str.split("\\|", 2);
                // Reject empty segments such as the missing tag in "block|" before parsing the identifier.
                if (parts.length < 2 || parts[0].isBlank() || parts[1].isBlank()) {
                    throw new ValueConversionException(TagKey.class, "'registry|tag' string", str,
                        "malformed format, expected '<registry>|<tag>'");
                }
                registryName = parts[0].trim();
                tagPath = parts[1].trim();
            } else {
                tagPath = str;
            }
        }
        else if (value.hasMembers()) {
            if (value.hasMember("type")) {
                Value type = value.getMember("type");
                if (!type.isString()) throw invalidRegistry(type);
                registryName = type.asString().trim();
            }
            tagPath = value.getMember("tag").asString();
            if (tagPath.startsWith("#")) {
                tagPath = tagPath.substring(1);
            }
        }

        ResourceKey registryKey = REGISTRY_MAP.get(registryName);
        if (registryKey == null) throw invalidRegistry(registryName);
        Identifier id = Identifier.tryParse(tagPath);

        if (id == null) {
            throw new ValueConversionException(TagKey.class, "valid tag identifier", tagPath,
                "invalid tag identifier: " + tagPath);
        }

        return TagKey.create(registryKey, id);
    }

    private static ValueConversionException invalidRegistry(Object name) {
        return new ValueConversionException(TagKey.class, "item, block, fluid, entity or biome", name,
                "[NEKO-4080] Unknown tag registry type '" + name + "'");
    }
}
