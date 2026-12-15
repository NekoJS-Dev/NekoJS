//? if fabric {
/*package com.tkisor.nekojs.fabric.resource;

import net.minecraft.server.packs.PackLocationInfo;
//? if >=26.3 {
//import net.minecraft.server.packs.PackMetadataResources;
//import java.util.stream.Stream;
//?}
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;

import java.nio.file.Path;
import java.util.List;

/// Adapts the directory snapshot to each Fabric node's pack API. Metadata reads never generate resources.
record FabricDirectoryPackSupplier(PackType type, List<Path> roots, Runnable beforeOpen) implements Pack.ResourcesSupplier {
    private FabricDirectoryPackResources resources(PackLocationInfo location) {
        return new FabricDirectoryPackResources(location.id(), type, roots);
    }

    //? if >=26.3 {
    //@Override
    //public PackMetadataResources openMetadata(PackLocationInfo location) {
    //    return resources(location);
    //}
    //
    //@Override
    //public Stream<PackResources> openResources(PackLocationInfo location, Pack.Metadata metadata) {
    //    beforeOpen.run();
    //    return Stream.of(resources(location));
    //}
    //?} else {
    @Override
    public PackResources openPrimary(PackLocationInfo location) {
        return resources(location);
    }

    @Override
    public PackResources openFull(PackLocationInfo location, Pack.Metadata metadata) {
        beforeOpen.run();
        return resources(location);
    }
    //?}
}
*///?}
