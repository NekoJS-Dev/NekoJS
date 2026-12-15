package com.tkisor.nekojs.core.pack.tool;

import com.tkisor.nekojs.core.pack.sync.PackSyncClient;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PackArchiveLimitsTest {
    @Test void onlyTheGeneratedInventoryIsOutsideTheContentBudget() throws Exception {
        long limit = PackSyncClient.MAX_TOTAL_BUNDLE_BYTES;
        assertEquals(limit, PackTools.addContentBytes(limit - 1, "manifest.json", 1));
        assertEquals(limit, PackTools.addContentBytes(limit, "nekojs-pack.json", 256));
        assertThrows(IOException.class, () -> PackTools.addContentBytes(limit, "assets/nekojs-pack.json", 1));
        assertThrows(IOException.class, () -> PackTools.addContentBytes(limit, "manifest.json", 1));
    }
}
