package com.tkisor.nekojs.api.spec;

import com.tkisor.nekojs.api.spec.inject.ServerSpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ServerSpecTest {

    @Test
    void serverSpecDeclaresAllUnifiedMethods() {
        assertDoesNotThrow(() -> ServerSpec.class.getMethod("neko$data"));
    }

    @Test
    void allMethodsAreDefaultWithSentinel() {
        SpecAssertions.assertDefaultSentinels(ServerSpec.class, new ServerSpec() {});
    }
}
