package com.tkisor.nekojs.probe.backend.python.fixture.names.writer;

import com.tkisor.nekojs.probe.backend.python.fixture.names.first.Record;

public class Child extends Record {
    public Record getPayload() {
        return new Record();
    }
}
