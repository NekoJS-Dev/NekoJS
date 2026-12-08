package com.tkisor.nekojs.probe.backend.python.fixture.names.consumer;

import com.tkisor.nekojs.probe.backend.python.fixture.names.second.Color_;

public enum Color {
    RED;

    public Color_ foreignValue() {
        return new Color_();
    }
}
