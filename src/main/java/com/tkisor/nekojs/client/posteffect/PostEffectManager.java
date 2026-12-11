// 26.x implementation, so this file must not contain version guards. The 1.21.1 implementation
// is the same-named file under versions/1.21.1/src; changing this file's behavior means
// updating that one too.
// The @Doc/@Param text on the script side already differs between the two trees and the
// probe-type golden checks it, so do not copy it into the twin file.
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

/**
 * Runtime registry for client post effects (client side only; ported from Katton's
 * {@code ClientPostEffectManager}).
 *
 * <p><b>Runtime binding face.</b> {@link #set}/{@link #clear}/{@link #toggle}/
 * {@link #current} back the {@code PostEffects} runtime binding and keep their existing
 * caller-visible behaviour (client-thread renderer mutation, resource-backed ids only).
 *
 * <p><b>Declaration face.</b> Scripts no longer register definitions through a binding:
 * {@code ClientEvents.postEffects} declarations are collected into an inert
 * {@code PostEffectCandidatePlan} and only the commit point installs the active generation
 * through {@link #installGeneration}. A generation owns exactly the definitions it declared;
 * the previous generation's definitions and their cached chains are released when the new
 * batch applies (event listeners are owned by the reload pipeline, not by this class).
 * A declared id without a matching {@code post_effect} resource still cannot be activated:
 * the activation path is {@code com.tkisor.nekojs.mixin.ShaderManagerMixin}, which this node
 * ships ({@code //? if >=26}), so {@link #set} refuses such an id explicitly instead of
 * silently rendering an empty frame.
 *
 * <p>All renderer mutations run on the client thread via {@code Minecraft#execute}.
 */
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

    /**
     * Installs one generation's definitions at the commit point and retires the rest. Every id
     * the swap removes — a previously installed definition the new set does not re-declare, or
     * a {@code retired} id that was installed — is dropped and its cached runtime chain closed;
     * a retired id that was never installed has no cache to release. The previous generation's
     * definitions never survive the swap (no stale definition from an old generation), and the
     * swap is observable through {@link #activeGeneration()} / {@link #installedDefinitions()}.
     *
     * <p>Production callers: {@code PostEffectDomainOwner#apply} (transactional COMMIT via
     * {@code PostEffectCandidatePlan#publish}) and {@code PostEffectDomainOwner#applyInitialPlan}
     * (the non-transactional client startup collection point). Both run on the client/owner thread.
     */
    public static void installGeneration(long generation, Map<Identifier, Definition> definitions,
                                         Set<Identifier> retired) {
        Map<Identifier, Definition> previous = Map.copyOf(DEFINITIONS);
        Set<Identifier> removed = removedIds(previous, definitions, retired);
        // The cache key is only (id, allowedTargets), not the definition content: re-declaring the same
        // id with a different chain must invalidate both, otherwise getPostChain hits the old
        // chain while the shader source already comes from the new definition (half update).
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

    /**
     * Ids the swap drops: installed definitions the new set does not re-declare, plus retired
     * ids that were installed. Package-private so the decision is unit-testable without a GPU.
     */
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

    /**
     * Ids whose runtime chain cache must be dropped even though they stay installed: the cache
     * key carries the id but not the definition, so a same-id re-declaration with different
     * chain JSON would otherwise keep serving the previous chain while the shader source already
     * comes from the new definition (a half update). Package-private for the same reason.
     */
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

    /**
     * Activates the post effect {@code id}. Returns {@code false} when the id is only known
     * as a declaration without a resource (needs the shader-manager activation path) or the
     * id cannot be found.
     */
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

    /** Currently active effect id ({@code GameRenderer#currentPostEffect()}), or null. */
    @Nullable
    public static Identifier current() {
//? if >=26.3 {
/*        return Minecraft.getInstance().gameRenderer.spectatedEntityPostEffect();
*///?} else {
        return Minecraft.getInstance().gameRenderer.currentPostEffect();
//?}
    }

    /**
     * Whether an effect is currently applied. {@code effectActive} is a private
     * {@code GameRenderer} field (no public getter), read via reflection.
     */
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

    // ---- post chain cache (keyed by the definition, reused across frames) ----

    private record CacheKey(Identifier id, Set<Identifier> allowedTargets) {
    }

    private static final Map<CacheKey, PostChain> POST_CHAIN_CACHE = new ConcurrentHashMap<>();

    /** Declaration generation whose definitions are installed ({@code -1} = none yet). */
    private static volatile long ACTIVE_GENERATION = -1L;

    /**
     * Loads (and caches) the runtime {@link PostChain} for an installed definition.
     * {@code com.tkisor.nekojs.mixin.ShaderManagerMixin} (this node only) injects at
     * {@code ShaderManager#getPostChain} HEAD and returns this when non-null.
     */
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

    /**
     * Cached reflective accessor for the private {@code GameRenderer} post-effect active flag.
     * On 26.x both {@code postEffectId} and {@code effectActive} exist but only the pair of
     * public accessors {@code currentPostEffect()}/{@code togglePostEffect()} expose them, so
     * {@code effectActive} is read reflectively (no AT/mixin needed for a plain read).
     */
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
