package com.tkisor.nekojs.resource;

import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.resources.IoSupplier;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Optional;

public class NekoJSPathPackResources extends PathPackResources {

    /** Resource layout selected by this node implementation. */
    public static boolean usesClientItemDefinitions() { return false; }

    private final PackType type;

    public NekoJSPathPackResources(String name, Path root, PackType type) {
        super(
                new PackLocationInfo(
                        name,
                        Component.literal(name),
                        NekoJSPackSource.PACK_SOURCE_NEKO,
                        Optional.empty()
                ),
                root
        );
        this.type = type;
    }

    /// Vanilla reads metadata independently of opening a directory layer. Only query the
    /// active game's format when a caller actually requests the synthetic pack.mcmeta.
    private byte[] metadata() {
        // SharedConstants.RESOURCE_PACK_FORMAT / DATA_PACK_FORMAT are deprecated: take the pack version from
        // the current WorldVersion by PackType (getPackVersion(PackType)).
        int format = SharedConstants.getCurrentVersion().getPackVersion(type);

        String json = """
                {
                  "pack": {
                    "pack_format": %d,
                    "description": "NekoJS Resources"
                  }
                }
                """.formatted(format);

        return json.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public IoSupplier<InputStream> getRootResource(String... path) {
        if (path.length == 1 && path[0].equals("pack.mcmeta")) {
            return () -> new ByteArrayInputStream(metadata());
        }
        return super.getRootResource(path);
    }
}
