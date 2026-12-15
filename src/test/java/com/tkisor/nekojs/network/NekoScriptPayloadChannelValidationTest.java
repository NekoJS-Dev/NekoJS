//? if neoforge {
package com.tkisor.nekojs.network;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// A script payload requires a non-blank channel of at most 64 characters.
class NekoScriptPayloadChannelValidationTest {

    @Test
    void validChannelIsAccepted() {
        assertDoesNotThrow(() -> new NekoScriptPayload("server_events", new CompoundTag()));
    }

    @Test
    void nullChannelIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new NekoScriptPayload(null, new CompoundTag()));
    }

    @Test
    void blankChannelIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new NekoScriptPayload("   ", new CompoundTag()));
    }

    @Test
    void channelOver64CharsIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new NekoScriptPayload("a".repeat(65), new CompoundTag()));
    }
}
//?}
