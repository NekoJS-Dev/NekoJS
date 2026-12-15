package com.tkisor.nekojs.api.surface;

import java.util.Objects;

/// One parameter in an API signature.
///
/// @param name non-null parameter name
/// @param type non-null parameter type
/// @param optional whether callers may omit this argument
/// @param varargs whether this parameter accepts trailing arguments; if so, it must be last
public record ApiParameter(String name, ApiTypeRef type, boolean optional, boolean varargs) {
    public ApiParameter {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
    }
}
