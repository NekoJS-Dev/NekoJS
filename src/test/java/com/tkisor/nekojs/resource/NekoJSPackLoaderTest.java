//? if neoforge {
package com.tkisor.nekojs.resource;

import net.minecraft.server.packs.PackType;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NekoJSPackLoaderTest {
    @Test
    void onlyTheFirstFullClientOpenPerScanGeneratesResources() {
        var calls = new AtomicInteger();
        var first = NekoJSPackLoader.prepareOnce(PackType.CLIENT_RESOURCES, calls::incrementAndGet);
        NekoJSPackLoader.prepareOnce(PackType.SERVER_DATA, calls::incrementAndGet).run();
        assertEquals(0, calls.get());

        first.run();
        first.run();
        assertEquals(1, calls.get());

        NekoJSPackLoader.prepareOnce(PackType.CLIENT_RESOURCES, calls::incrementAndGet).run();
        assertEquals(2, calls.get());
    }
}
//?}
