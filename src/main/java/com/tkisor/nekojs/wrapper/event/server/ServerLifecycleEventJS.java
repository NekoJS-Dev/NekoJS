package com.tkisor.nekojs.wrapper.event.server;

import lombok.Getter;
import net.minecraft.server.MinecraftServer;

/// Exposes the server as `event.server` during startup and shutdown lifecycle events.
public class ServerLifecycleEventJS {

    @Getter
    private final MinecraftServer server;

    public ServerLifecycleEventJS(MinecraftServer server) {
        this.server = server;
    }
}
