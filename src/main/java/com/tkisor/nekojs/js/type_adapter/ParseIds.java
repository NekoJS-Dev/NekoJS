package com.tkisor.nekojs.js.type_adapter;

import com.tkisor.nekojs.api.data.ValueConversionException;
import net.minecraft.resources.Identifier;

/// Parses item and block IDs with `minecraft` as the default namespace.
/// Tag references and invalid IDs raise [ValueConversionException].
public final class ParseIds {
    private ParseIds() {}

    /// Returns `minecraft:air` for null or blank input.
    public static Identifier parseItemOrBlockId(String raw) {
        if (raw == null || raw.isBlank()) return Identifier.withDefaultNamespace("air");
        String id = raw.trim();
        if (id.startsWith("#")) {
            throw new ValueConversionException(Identifier.class, "item/block id (not tag)", raw,
                "expected item or block id but got tag id");
        }
        if (!id.contains(":")) id = "minecraft:" + id;
        Identifier location = Identifier.tryParse(id);
        if (location == null) {
            throw new ValueConversionException(Identifier.class, "valid item/block id", raw,
                "invalid id syntax");
        }
        return location;
    }

    /** Parses a positive integer count; throws {@link ValueConversionException} when the value is invalid. */
    static int parsePositiveCount(String raw) {
        int count;
        try {
            count = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new ValueConversionException(Object.class, "positive integer", raw,
                "count must be an integer", e);
        }
        if (count <= 0) {
            throw new ValueConversionException(Object.class, "positive integer", count,
                "count must be positive");
        }
        return count;
    }
}
