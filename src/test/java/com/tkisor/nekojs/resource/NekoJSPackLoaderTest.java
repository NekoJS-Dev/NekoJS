//? if neoforge {
package com.tkisor.nekojs.resource;

import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.PackRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NekoJSPackLoaderTest {
    @Test
    void nativeRepositoriesOpenAndRemoveScriptPackLayers(@TempDir Path root) throws Exception {
        for (var type : List.of(PackType.CLIENT_RESOURCES, PackType.SERVER_DATA)) {
            Path child = root.resolve("child");
            Files.createDirectories(child.resolve(type.getDirectory()).resolve("demo"));
            var opens = new AtomicInteger();
            var parent = NekoJSPackLoader.directoryPack("nekojs", "Parent", root, type, opens::incrementAndGet);
            var pack = NekoJSPackLoader.directoryPack("nekojs/GLOBAL:child", "Child", child, type, () -> {});
            var enabled = new AtomicBoolean(true);
            var repository = new PackRepository(output -> output.accept(
                    enabled.get() ? parent.withChildren(List.of(pack.hidden())) : parent));
            repository.reload();
            assertEquals(0, opens.get());
            var layers = repository.openAllSelected();
            try {
                assertEquals(2, layers.size());
                assertTrue(layers.getLast().getNamespaces(type).contains("demo"));
                assertEquals(1, opens.get());
            } finally {
                layers.forEach(net.minecraft.server.packs.PackResources::close);
            }
            enabled.set(false);
            repository.reload();
            assertEquals(1, repository.getSelectedPacks().size());
        }
    }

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
