// Keep behavior aligned with the 1.21.1 override. Script annotations are version-specific.
package com.tkisor.nekojs.client.posteffect;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.mojang.serialization.JsonOps;
import com.tkisor.nekojs.NekoJS;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.PostChainConfig;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/// Client post-effect registry based on Katton's `ClientPostEffectManager`.
/// `ClientEvents.postEffects` supplies a complete generation of definitions; renderer
/// changes from the `PostEffects` binding run on the client thread.
public final class PostEffectManager {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 26.x post-chain resources live at {@code assets/<ns>/post_effect/<path>.json}. */
    private static final FileToIdConverter POST_EFFECT_FILES = FileToIdConverter.json("post_effect");

    private static final Map<Identifier, Definition> DEFINITIONS = new ConcurrentHashMap<>();

    private PostEffectManager() {
    }

    /**
     * An installed effect: validated chain config, the chain JSON it came from, and optional
     * custom GLSL sources. Only the active generation holds definitions.
     */
    public record Definition(PostChainConfig config, String chainJson,
                             Map<Identifier, String> fragmentShaders,
                             Map<Identifier, String> vertexShaders) {
    }

    // ---- Declaration lifecycle (ClientEvents.postEffects; the adapter calls in at the commit point) ----

    /**
     * Parses and validates a declaration payload without storing it (candidate preflight):
     * {@code null} is returned for a rejected payload so the Adapter can fail the whole batch
     * before any live state changes.
     */
    @Nullable
    public static Definition parseDefinition(Identifier id, String chainJson,
                                             Map<Identifier, String> fragmentShaders,
                                             Map<Identifier, String> vertexShaders) {
        PostChainConfig config = parseChainConfig(id, chainJson);
        if (config == null) return null;
        return new Definition(config, chainJson,
                Map.copyOf(fragmentShaders), Map.copyOf(vertexShaders));
    }

    /// Installs a validated batch on the client thread at startup or reload commit.
    /// Closes cached chains for definitions that were removed, retired or changed.
    public static void installGeneration(long generation, Map<Identifier, Definition> definitions,
                                         Set<Identifier> retired) {
        Map<Identifier, Definition> previous = Map.copyOf(DEFINITIONS);
        Set<Identifier> removed = removedIds(previous, definitions, retired);
        // The cache key omits definition content, so changed definitions need eviction even under the same ID.
        Set<Identifier> changed = redefinedIds(previous, definitions);
        for (Identifier id : removed) {
            DEFINITIONS.remove(id);
            dropCachedChains(id);
        }
        for (Identifier id : changed) {
            dropCachedChains(id);
        }
        DEFINITIONS.putAll(definitions);
        ACTIVE_GENERATION = generation;
        LOGGER.info("Installed client post-effect generation {} ({} definition(s), {} removed, {} re-declared)",
                generation, definitions.size(), removed.size(), changed.size());
    }

    /// Previously installed IDs omitted from the new batch or explicitly retired.
    static Set<Identifier> removedIds(Map<Identifier, Definition> previous,
                                      Map<Identifier, Definition> next,
                                      Set<Identifier> retired) {
        Set<Identifier> removed = new LinkedHashSet<>();
        for (Identifier id : previous.keySet()) {
            if (!next.containsKey(id)) {
                removed.add(id);
            }
        }
        for (Identifier id : retired) {
            if (previous.containsKey(id)) {
                removed.add(id);
            }
        }
        return removed;
    }

    /// IDs present in both batches whose definitions changed.
    static Set<Identifier> redefinedIds(Map<Identifier, Definition> previous,
                                        Map<Identifier, Definition> next) {
        Set<Identifier> redefined = new LinkedHashSet<>();
        for (Map.Entry<Identifier, Definition> entry : next.entrySet()) {
            Definition before = previous.get(entry.getKey());
            if (before != null && !before.equals(entry.getValue())) {
                redefined.add(entry.getKey());
            }
        }
        return redefined;
    }

    /** Definitions currently installed (read-only; the declaration query face reads this). */
    public static Map<Identifier, Definition> installedDefinitions() {
        return Map.copyOf(DEFINITIONS);
    }

    /** Active declaration generation number ({@code -1} before the first commit). */
    public static long activeGeneration() {
        return ACTIVE_GENERATION;
    }

    /** Whether a definition is installed by the active generation. */
    public static boolean hasDefinition(Identifier id) {
        return DEFINITIONS.containsKey(id);
    }

    // ---- activation (vanilla-resource-backed effects; client-thread execution) ----

    /// Requests activation on the client thread. Returns `false` only for an installed declaration
    /// without a matching `post_effect` resource. A `true` result does not confirm the effect loaded.
    public static boolean set(Identifier id) {
        if (isDeclarationOnly(id)) {
            LOGGER.warn("Post effect {} was declared without a post_effect resource and cannot be activated;"
                    + " add a resource-pack effect id instead", id);
            return false;
        }
//? if >=26.3 {
/*        Minecraft.getInstance().execute(() -> Minecraft.getInstance().gameRenderer.setSpectatedEntityPostEffect(id));
*///?} else {
        Minecraft.getInstance().execute(() -> Minecraft.getInstance().gameRenderer.setPostEffect(id));
//?}
        return true;
    }

    /** Deactivates any active post effect. */
    public static boolean clear() {
//? if >=26.3 {
/*        Minecraft.getInstance().execute(() -> Minecraft.getInstance().gameRenderer.clearSpectatedEntityPostEffect());
*///?} else {
        Minecraft.getInstance().execute(() -> Minecraft.getInstance().gameRenderer.clearPostEffect());
//?}
        return true;
    }

    /**
     * Toggles between {@code id} and no effect: activates when idle/different, clears when
     * {@code id} is currently active.
     */
    public static boolean toggle(Identifier id) {
        if (id.equals(current())) {
            return clear();
        }
        return set(id);
    }

    /// Current effect ID, or `null` if none is selected.
    @Nullable
    public static Identifier current() {
//? if >=26.3 {
/*        return Minecraft.getInstance().gameRenderer.spectatedEntityPostEffect();
*///?} else {
        return Minecraft.getInstance().gameRenderer.currentPostEffect();
//?}
    }

    /// Whether the renderer reports an active effect. A failed field lookup returns `false`.
    public static boolean isActive() {
        return GameRendererFields.isEffectActive();
    }

    /** True when the effect exists as a {@code post_effect} resource in the active packs. */
    public static boolean isResourceAvailable(Identifier id) {
        return Minecraft.getInstance().getResourceManager().getResource(POST_EFFECT_FILES.idToFile(id)).isPresent();
    }

    static boolean isDeclarationOnly(Identifier id) {
        return !isResourceAvailable(id) && DEFINITIONS.containsKey(id);
    }

    // ---- shader source serving (called by the ShaderManagerMixin) ----

    /// Runtime GLSL source for a fragment shader id installed by the active declaration generation.
    @Nullable
    public static String getRuntimeFragmentShader(Identifier id) {
        return getRuntimeShaderSource(id, true);
    }

    /// Runtime GLSL source for a vertex shader id installed by the active declaration generation.
    @Nullable
    public static String getRuntimeVertexShader(Identifier id) {
        return getRuntimeShaderSource(id, false);
    }

    @Nullable
    private static String getRuntimeShaderSource(Identifier id, boolean fragment) {
        for (Definition definition : DEFINITIONS.values()) {
            Map<Identifier, String> sources = fragment
                    ? definition.fragmentShaders()
                    : definition.vertexShaders();
            String source = sources.get(id);
            if (source != null) {
                return source;
            }
        }
        return null;
    }

    @Nullable
    private static PostChainConfig parseChainConfig(Identifier id, String chainJson) {
        try {
            var json = JsonParser.parseString(chainJson);
            return PostChainConfig.CODEC.parse(JsonOps.INSTANCE, json)
                    .getOrThrow(IllegalArgumentException::new);
        } catch (JsonParseException | IllegalArgumentException e) {
            NekoJS.LOGGER.warn("Failed to parse runtime client post effect {}", id, e);
            return null;
        }
    }

    /** Parses and normalizes a {@code Map<String, String>} shader-source table from JS. */
    public static Map<Identifier, String> parseShaderMap(Map<String, String> raw) {
        Map<Identifier, String> parsed = new LinkedHashMap<>();
        if (raw == null) return parsed;
        for (var entry : raw.entrySet()) {
            Identifier shaderId = Identifier.tryParse(entry.getKey());
            if (shaderId != null && entry.getValue() != null) {
                parsed.put(shaderId, entry.getValue());
            }
        }
        return parsed;
    }

    private record CacheKey(Identifier id, Set<Identifier> allowedTargets) {
    }

    private static final Map<CacheKey, PostChain> POST_CHAIN_CACHE = new ConcurrentHashMap<>();

    /** Declaration generation whose definitions are installed ({@code -1} = none yet). */
    private static volatile long ACTIVE_GENERATION = -1L;

    /// Reuses a [PostChain] by effect ID and allowed targets across frames.
    /// Returns `null` if no definition is installed or the chain cannot be loaded.
    @Nullable
    public static PostChain getOrCreatePostChain(Identifier id, Set<Identifier> allowedTargets,
                                                 TextureManager textureManager,
                                                 Projection projection,
                                                 ProjectionMatrixBuffer projectionMatrixBuffer) {
        Definition definition = DEFINITIONS.get(id);
        if (definition == null) return null;
        PostChain cached = POST_CHAIN_CACHE.get(new CacheKey(id, allowedTargets));
        if (cached != null) return cached;

        CacheKey key = new CacheKey(id, new LinkedHashSet<>(allowedTargets));
        PostChain chain;
        try {
            chain = PostChain.load(definition.config(), textureManager, key.allowedTargets(),
                    id, projection, projectionMatrixBuffer);
        } catch (Exception e) {
            LOGGER.warn("Failed to load runtime client post effect {}", id, e);
            return null;
        }
        PostChain winner = POST_CHAIN_CACHE.putIfAbsent(key, chain);
        if (winner != null) {
            chain.close();
            return winner;
        }
        return chain;
    }

    /** Drops every cached chain for one id (retire path — releases the old generation's GPU resources). */
    private static void dropCachedChains(Identifier id) {
        for (Map.Entry<CacheKey, PostChain> entry : POST_CHAIN_CACHE.entrySet()) {
            if (!entry.getKey().id().equals(id)) continue;
            if (POST_CHAIN_CACHE.remove(entry.getKey()) != null) {
                closeQuietly(entry.getValue());
            }
        }
    }

    /**
     * Drops cached runtime chains (resource reload / shutdown — {@code ShaderManagerMixin} calls
     * this on {@code apply}/{@code close}).
     */
    public static void invalidatePostChainCache() {
        for (PostChain chain : POST_CHAIN_CACHE.values()) {
            closeQuietly(chain);
        }
        POST_CHAIN_CACHE.clear();
    }

    private static void closeQuietly(PostChain chain) {
        try {
            chain.close();
        } catch (Exception ignored) {
        }
    }

    /// Caches the version-specific renderer flag and stops retrying after a reflection failure.
    private static final class GameRendererFields {
        private static volatile Field cachedField;
        private static volatile boolean lookupFailed;

        static boolean isEffectActive() {
            if (lookupFailed) return false;
            Object gameRenderer = Minecraft.getInstance().gameRenderer;
            try {
                Field field = cachedField;
                if (field == null) {
//? if >=26.3 {
/*                    field = gameRenderer.getClass().getDeclaredField("spectatedEntityEffectActive");
*///?} else {
                    field = gameRenderer.getClass().getDeclaredField("effectActive");
//?}
                    field.setAccessible(true);
                    cachedField = field;
                }
                return (Boolean) field.get(gameRenderer);
            } catch (ReflectiveOperationException e) {
                lookupFailed = true;
                LOGGER.debug("Could not read GameRenderer.effectActive", e);
                return false;
            }
        }
    }
}
