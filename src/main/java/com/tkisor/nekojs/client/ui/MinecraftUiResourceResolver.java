package com.tkisor.nekojs.client.ui;

import com.tkisor.nekojs.api.ui.ResourceStatus;
import com.tkisor.nekojs.api.ui.UiDiagnostic;
import com.tkisor.nekojs.api.ui.UiErrorCodes;
import com.tkisor.nekojs.api.ui.UiResourceId;
import com.tkisor.nekojs.api.ui.UiResourceResolver;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.PngInfo;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.font.FontOption;
import net.minecraft.client.gui.font.providers.GlyphProviderDefinition;

/**
 * Resolves the existing Minecraft resource stack and owns one generation's uploaded UI textures.
 * Prepare resources on the client owner thread before painting; close releases only this owner's
 * texture slots. Resource-pack revision changes or explicit invalidation retire cached entries
 * without releasing slots still used by the active host plan. Commit prepared plans before calling
 * {@link #commitPrepared()}; close drains every owned slot. Successes and failures are cached so
 * reload can retry a missing or repaired image without reading or decoding each frame.
 */
public final class MinecraftUiResourceResolver implements UiResourceResolver, AutoCloseable {
    private static final int MAX_TEXTURE_BYTES = 16 * 1024 * 1024;
    private static final int MAX_FONT_BYTES = 1024 * 1024;
    private final ResourceManager resources;
    private final UiTextureBackend backend;
    private final Supplier<?> revision;
    private final Supplier<Set<FontOption>> fontOptions;
    private final Thread ownerThread;
    private final String slotPrefix = "ui/" + UUID.randomUUID().toString().replace("-", "") + "/";
    private final Map<String, Texture> textures = new HashMap<>();
    private final List<Texture> retiredTextures = new ArrayList<>();
    private final Map<String, FontResult> fonts = new HashMap<>();
    private Object currentRevision;
    private Set<FontOption> currentFontOptions;
    private long nextSlot;
    private long layoutRevision;
    private long preparedLayoutRevision;
    private boolean closed;

    public MinecraftUiResourceResolver(ResourceManager resources, TextureManager textures) {
        this(resources, UiTextureBackend.minecraft(textures), () -> resources.listPacks().toList(),
                MinecraftUiResourceResolver::gameFontOptions);
    }

    /** Headless test constructor: no client exists, so conditional providers filter against an empty option set. */
    MinecraftUiResourceResolver(ResourceManager resources, UiTextureBackend backend, Supplier<?> revision) {
        this(resources, backend, revision, () -> Set.of());
    }

    MinecraftUiResourceResolver(ResourceManager resources, UiTextureBackend backend, Supplier<?> revision,
            Supplier<Set<FontOption>> fontOptions) {
        this.resources = resources;
        this.backend = backend;
        this.revision = revision;
        this.fontOptions = fontOptions;
        this.ownerThread = Thread.currentThread();
        this.currentRevision = revision.get();
        this.currentFontOptions = Set.copyOf(fontOptions.get());
    }

    @Override
    public ResourceStatus resolveTexture(String rawId) {
        return texture(rawId).status();
    }

    public Texture texture(String rawId) {
        refresh();
        Optional<UiResourceId> parsed = UiResourceId.parse(rawId);
        if (parsed.isEmpty()) return new Texture(ResourceStatus.invalid(rawId), null, 0, 0);
        UiResourceId id = parsed.get();
        return textures.computeIfAbsent(id.toString(), ignored -> load(id));
    }

    @Override
    public ResourceStatus resolveFont(String rawId) {
        refresh();
        Optional<UiResourceId> parsed = UiResourceId.parse(rawId);
        if (parsed.isEmpty()) return ResourceStatus.invalid(rawId);
        UiResourceId id = parsed.get();
        return fonts.computeIfAbsent(id.toString(), ignored -> loadFont(id)).status();
    }

    private record FontResult(ResourceStatus status, Throwable cause) {
        static FontResult failed(UiResourceId id, String code, String message, Throwable cause) {
            return new FontResult(new ResourceStatus(ResourceStatus.State.INVALID, id.toString(), null,
                    code, message + ": " + id), cause);
        }
    }

    private FontResult loadFont(UiResourceId id) {
        String path = id.path().endsWith(".json") ? id.path() : id.path() + ".json";
        Identifier location = Identifier.fromNamespaceAndPath(id.namespace(), "font/" + path);
        Optional<Resource> definition;
        try {
            definition = resources.getResource(location);
        } catch (RuntimeException failure) {
            return FontResult.failed(id, UiErrorCodes.RESOURCE_LOAD_FAILED, "UI font definition read failed", failure);
        }
        if (definition.isEmpty()) return new FontResult(ResourceStatus.missing(id), null);
        try {
            var providers = parseFontDefinition(definition.get(), location);
            loadNativeProviders(providers, new HashSet<>());
            return new FontResult(ResourceStatus.resolved(id.toString(), location.toString()), null);
        } catch (FontReadFailure failure) {
            return FontResult.failed(id, UiErrorCodes.RESOURCE_LOAD_FAILED,
                    "UI font definition read failed", failure.getCause());
        } catch (FontSizeExceededException failure) {
            return FontResult.failed(id, UiErrorCodes.INVALID_RESOURCE_SIZE,
                    "UI font definition exceeds the encoded byte limit", null);
        } catch (NativeProviderLoadFailure failure) {
            return FontResult.failed(id, UiErrorCodes.RESOURCE_LOAD_FAILED,
                    "UI font provider load failed", failure.getCause());
        } catch (RuntimeException failure) {
            return FontResult.failed(id, UiErrorCodes.RESOURCE_DECODE_FAILED, "UI font definition decode failed", failure);
        }
    }

    private List<GlyphProviderDefinition.Conditional> parseFontDefinition(Resource resource, Identifier location)
            throws FontSizeExceededException {
        byte[] bytes;
        try (InputStream input = resource.open()) {
            bytes = input.readNBytes(MAX_FONT_BYTES + 1);
        } catch (IOException | RuntimeException failure) {
            throw new FontReadFailure(failure);
        }
        if (bytes.length > MAX_FONT_BYTES) {
            throw new FontSizeExceededException("Font definition exceeds the encoded byte limit: " + location);
        }
        var json = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
        if (!json.isJsonObject() || !json.getAsJsonObject().has("providers")) {
            throw new IllegalArgumentException("Font definition requires a providers array: " + location);
        }
        return GlyphProviderDefinition.Conditional.CODEC.listOf()
                .parse(JsonOps.INSTANCE, json.getAsJsonObject().get("providers"))
                .getOrThrow();
    }

    private void loadNativeProviders(
            List<GlyphProviderDefinition.Conditional> providers,
            Set<Identifier> resolving) {
        for (var conditional : providers) {
            if (!conditional.filter().apply(currentFontOptions)) continue;
            var definition = conditional.definition();
            var unpacked = definition.unpack();
            var loader = unpacked.left();
            if (loader.isPresent()) {
                try {
                    var provider = loader.get().load(resources);
                    if (provider == null) throw new IllegalStateException("Font provider loader returned null");
                    provider.close();
                } catch (IOException | RuntimeException failure) {
                    throw new NativeProviderLoadFailure(failure);
                }
                continue;
            }
            var reference = unpacked.right().orElseThrow(
                    () -> new IllegalStateException("Font provider definition has no loader or reference"));
            if (!resolving.add(reference.id())) {
                throw new IllegalStateException("Cyclic font provider reference: " + reference.id());
            }
            try {
                Identifier location = Identifier.fromNamespaceAndPath(reference.id().getNamespace(),
                        "font/" + reference.id().getPath() + ".json");
                Resource resource = resources.getResource(location).orElseThrow(
                        () -> new IOException("Missing referenced font definition: " + location));
                loadNativeProviders(parseFontDefinition(resource, location), resolving);
            } catch (FontReadFailure failure) {
                throw new NativeProviderLoadFailure(failure.getCause());
            } catch (IOException | FontSizeExceededException | RuntimeException failure) {
                throw new NativeProviderLoadFailure(failure);
            } finally {
                resolving.remove(reference.id());
            }
        }
    }

    private static Set<FontOption> gameFontOptions() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.options == null) return Set.of();
        boolean uniform = minecraft.options.forceUnicodeFont().get();
        boolean japanese = minecraft.options.japaneseGlyphVariants().get();
        if (uniform && japanese) return Set.of(FontOption.UNIFORM, FontOption.JAPANESE_VARIANTS);
        if (uniform) return Set.of(FontOption.UNIFORM);
        return japanese ? Set.of(FontOption.JAPANESE_VARIANTS) : Set.of();
    }

    private static final class NativeProviderLoadFailure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private NativeProviderLoadFailure(Throwable cause) {
            super(cause);
        }
    }

    private static final class FontReadFailure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private FontReadFailure(Throwable cause) {
            super(cause);
        }
    }

    private static final class FontSizeExceededException extends Exception {
        private static final long serialVersionUID = 1L;

        private FontSizeExceededException(String message) {
            super(message);
        }
    }

    /// Returns whether a pack reload or a font option change invalidated the cached layout.
    public boolean refresh() {
        requireOpen();
        Object nextRevision = revision.get();
        Set<FontOption> nextOptions = fontOptions.get();
        if (!Objects.equals(currentRevision, nextRevision)) {
            invalidate();
            currentRevision = nextRevision;
        } else if (!currentFontOptions.equals(nextOptions)) {
            invalidateFonts();
        } else {
            return false;
        }
        currentFontOptions = Set.copyOf(nextOptions);
        return true;
    }

    public void invalidate() {
        requireOpen();
        retiredTextures.addAll(textures.values());
        textures.clear();
        invalidateFonts();
    }

    private void invalidateFonts() {
        layoutRevision++;
        fonts.clear();
    }

    /// A measurement can refresh the cache before the retained nodes are prepared again.
    /// Avoid enumerating the resource packs on every frame.
    boolean preparedLayoutChanged() {
        requireOpen();
        return preparedLayoutRevision != layoutRevision || !currentFontOptions.equals(fontOptions.get());
    }

    long textLayoutRevision() {
        refresh();
        return layoutRevision;
    }

    /** Releases retired slots after the caller successfully publishes the prepared host plan. */
    public void commitPrepared() {
        requireOpen();
        preparedLayoutRevision = layoutRevision;
        List<Texture> retired = List.copyOf(retiredTextures);
        retiredTextures.clear();
        releaseTextures(retired);
    }

    /** Returns a cached failure cause without looking up resources or changing their revision. */
    public Throwable failureCause(String rawId) {
        requireOpen();
        Optional<UiResourceId> parsed = UiResourceId.parse(rawId);
        if (parsed.isEmpty()) return null;
        String id = parsed.get().toString();
        Texture texture = textures.get(id);
        if (texture != null && texture.cause() != null) return texture.cause();
        FontResult font = fonts.get(id);
        return font == null ? null : font.cause();
    }

    @Override
    public void close() {
        if (closed) return;
        requireOwner();
        List<Texture> owned = new ArrayList<>(retiredTextures);
        owned.addAll(textures.values());
        retiredTextures.clear();
        textures.clear();
        fonts.clear();
        try {
            releaseTextures(owned);
        } finally {
            closed = true;
        }
    }

    private Texture load(UiResourceId id) {
        Identifier resourceId = textureLocation(id);
        Optional<Resource> resource;
        try {
            resource = resources.getResource(resourceId);
        } catch (RuntimeException failure) {
            return failed(id, UiErrorCodes.RESOURCE_LOAD_FAILED, "UI texture lookup failed", failure);
        }
        if (resource.isEmpty()) return new Texture(ResourceStatus.missing(id), null, 0, 0);
        byte[] bytes;
        try (InputStream stream = resource.get().open()) {
            bytes = stream.readNBytes(MAX_TEXTURE_BYTES + 1);
            if (bytes.length > MAX_TEXTURE_BYTES) {
                return failed(id, UiErrorCodes.RESOURCE_LOAD_FAILED, "UI texture exceeds the 16 MiB input limit");
            }
        } catch (IOException | RuntimeException failure) {
            return failed(id, UiErrorCodes.RESOURCE_LOAD_FAILED, "UI texture read failed", failure);
        }
        PngInfo dimensions;
        try {
            dimensions = PngInfo.fromBytes(bytes);
        } catch (IOException | RuntimeException failure) {
            return failed(id, UiErrorCodes.RESOURCE_DECODE_FAILED, "UI texture PNG header decode failed", failure);
        }
        if (dimensions.width() <= 0 || dimensions.height() <= 0
                || dimensions.width() > 8192 || dimensions.height() > 8192
                || (long) dimensions.width() * dimensions.height() > 16 * 1024 * 1024) {
            return failed(id, UiErrorCodes.INVALID_RESOURCE_SIZE, "UI texture dimensions exceed the supported image limits");
        }
        Identifier slot = Identifier.fromNamespaceAndPath("nekojs", slotPrefix + nextSlot++);
        try {
            UiTextureBackend.Size size = backend.upload(slot, resourceId, bytes);
            if (size.width() <= 0 || size.height() <= 0) {
                backend.release(slot);
                return failed(id, UiErrorCodes.INVALID_RESOURCE_SIZE, "UI texture dimensions must be positive");
            }
            return new Texture(ResourceStatus.resolved(id.toString(), resourceId.toString()), slot, size.width(), size.height());
        } catch (UiTextureBackend.Failure failure) {
            return failed(id, failure.decoding() ? UiErrorCodes.RESOURCE_DECODE_FAILED : UiErrorCodes.RESOURCE_LOAD_FAILED,
                    failure.decoding() ? "UI texture decode failed" : "UI texture upload failed", failure);
        }
    }

    static Identifier textureLocation(UiResourceId id) {
        String path = id.path();
        if (!path.startsWith("textures/")) path = "textures/" + path;
        if (!path.endsWith(".png")) path += ".png";
        return Identifier.fromNamespaceAndPath(id.namespace(), path);
    }

    private static Texture failed(UiResourceId id, String code, String message) {
        return failed(id, code, message, null);
    }

    private static Texture failed(UiResourceId id, String code, String message, Throwable cause) {
        return new Texture(new ResourceStatus(ResourceStatus.State.INVALID, id.toString(), null, code,
                message + ": " + id), null, 0, 0, cause);
    }

    private void releaseTextures(Collection<Texture> owned) {
        Throwable firstFailure = null;
        for (Texture texture : owned) {
            if (texture.slot() == null) continue;
            try {
                backend.release(texture.slot());
            } catch (RuntimeException | Error failure) {
                if (firstFailure == null) firstFailure = failure;
                else if (firstFailure != failure) firstFailure.addSuppressed(failure);
            }
        }
        if (firstFailure instanceof RuntimeException failure) throw failure;
        if (firstFailure instanceof Error failure) throw failure;
    }

    private void requireOpen() {
        requireOwner();
        if (closed) throw new IllegalStateException("[NEKO-7001] UI texture owner is closed");
    }

    private void requireOwner() {
        if (Thread.currentThread() != ownerThread) {
            throw new IllegalStateException("[NEKO-7004] UI textures must be prepared on the client owner thread");
        }
    }

    public record Texture(ResourceStatus status, Identifier slot, int width, int height, Throwable cause) {
        public Texture(ResourceStatus status, Identifier slot, int width, int height) {
            this(status, slot, width, height, null);
        }

        public UiDiagnostic diagnostic(UiDiagnostic.Location location) {
            if (status.state() == ResourceStatus.State.RESOLVED) return null;
            return new UiDiagnostic(status.code(), status.message(), location.rootId(), location.nodeType(),
                    location.nodeKey(), status.id(), location.generation());
        }
    }
}
