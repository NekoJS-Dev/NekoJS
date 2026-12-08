package com.tkisor.nekojs.probe.backend.python.fixture.names.consumer;

import com.tkisor.nekojs.probe.backend.python.fixture.names.second.Color_;

public class Record extends com.tkisor.nekojs.probe.backend.python.fixture.names.first.Record {
    public Color_ foreignColor() {
        return new Color_();
    }

    public com.tkisor.nekojs.probe.backend.python.fixture.names.first.Record firstValue() {
        return new com.tkisor.nekojs.probe.backend.python.fixture.names.first.Record();
    }

    public com.tkisor.nekojs.probe.backend.python.fixture.names.second.Record secondValue() {
        return new com.tkisor.nekojs.probe.backend.python.fixture.names.second.Record();
    }
}
