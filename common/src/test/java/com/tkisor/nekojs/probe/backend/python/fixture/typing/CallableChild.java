package com.tkisor.nekojs.probe.backend.python.fixture.typing;

import java.util.function.Function;

public class CallableChild implements Callable {
    public Object call() { return "value"; }

    public Object apply(Function<Object, Object> callback) {
        return callback.apply("value");
    }
}
