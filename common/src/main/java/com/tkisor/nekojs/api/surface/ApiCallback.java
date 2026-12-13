package com.tkisor.nekojs.api.surface;

import java.util.List;

/// A script callback whose caller must handle or propagate checked exceptions from [#call(List)].
@FunctionalInterface
public interface ApiCallback {
    Object call(List<Object> arguments) throws Exception;
}
