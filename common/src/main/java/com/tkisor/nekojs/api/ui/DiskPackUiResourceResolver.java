package com.tkisor.nekojs.api.ui;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * {@link UiResourceResolver} over the NekoJS disk pack root ({@code <gameDir>/nekojs}).
 * Ids resolve under its {@code assets/<namespace>/...} tree, the same tree the
 * {@code Assets} binding writes to. Resolution reads the disk only: an in-memory pack
 * reload is not observed here, and the vanilla resource stack decides whether a texture
 * is available once the version owner wires texture blitting.
 */
public final class DiskPackUiResourceResolver implements UiResourceResolver {
    private final Path packRoot;

    /**
     * @param packRoot the NekoJS disk pack root ({@code <gameDir>/nekojs})
     */
    public DiskPackUiResourceResolver(Path packRoot) {
        this.packRoot = packRoot;
    }

    @Override
    public ResourceStatus resolveTexture(String id) {
        return resolve(id, "textures", ".png");
    }

    @Override
    public ResourceStatus resolveFont(String id) {
        return resolve(id, "font", ".json");
    }

    private ResourceStatus resolve(String id, String directory, String suffix) {
        return UiResourceId.parse(id)
                .map(parsed -> resolveParsed(parsed, directory, suffix))
                .orElseGet(() -> ResourceStatus.invalid(String.valueOf(id)));
    }

    private ResourceStatus resolveParsed(UiResourceId id, String directory, String suffix) {
        String relative = id.path().endsWith(suffix) ? id.path() : id.path() + suffix;
        Path candidate = packRoot.resolve("assets").resolve(id.namespace())
                .resolve(directory).resolve(relative).normalize();
        // Id grammar already excludes traversal; the containment check keeps that
        // true even if the grammar rules ever drift.
        if (!candidate.startsWith(packRoot)) return ResourceStatus.invalid(id.toString());
        return Files.isRegularFile(candidate)
                ? ResourceStatus.resolved(id.toString(), candidate.toString())
                : ResourceStatus.missing(id);
    }
}
