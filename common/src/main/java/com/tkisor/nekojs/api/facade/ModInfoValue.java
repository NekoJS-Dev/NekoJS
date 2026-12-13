package com.tkisor.nekojs.api.facade;

import com.tkisor.nekojs.api.annotation.ContractReceiver;
import java.util.Objects;

/// Immutable `ModInfo` snapshot returned by [PlatformFacade#getInfo(String)].
/// All components must be non-null and non-blank.
///
/// @param id      mod id
/// @param name    mod display name
/// @param version mod version string
@ContractReceiver("ModInfo")
public record ModInfoValue(String id, String name, String version) {
    public ModInfoValue {
        id = requireText(id, "id");
        name = requireText(name, "name");
        version = requireText(version, "version");
    }

    private static String requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " cannot be blank");
        }
        return value;
    }
}
