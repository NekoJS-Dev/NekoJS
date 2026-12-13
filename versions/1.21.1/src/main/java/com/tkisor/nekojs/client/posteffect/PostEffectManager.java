// 1.21.1 implementation. It pairs with the same-named 26.x file under src/ in the version
// tree: this file is that file evaluated for this node. Keep them in sync when 26.x changes.
package com.tkisor.nekojs.client.posteffect;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.NekoJS;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/// Client post effects, adapted from Katton's `ClientPostEffectManager`.
/// [#installGeneration] replaces `ClientEvents.postEffects` declarations at commit.
/// On 1.21.1, activation also requires `assets/<ns>/shaders/post/<path>.json`;
/// a declaration alone cannot supply the shader chain.
///
/// The `PostEffects` binding exposes [#set], [#clear], [#toggle] and [#current].
/// Renderer changes run on the client thread.
public final class PostEffectManager {

    private static final Logger LOGGER = LoggerFactory.getLogger("NekoJS PostEffects");

    private static final Map<ResourceLocation, Definition> DEFINITIONS = new ConcurrentHashMap<>();

    /** Declaration generation whose definitions are installed ({@code -1} = none yet). */
    private static volatile long ACTIVE_GENERATION = -1L;

    /** 1.21.1 has no public getter for the current effect, so the runtime tracks the last set id. */
    private static volatile ResourceLocation lastSetId;

    private static volatile long selectionRevision;

    /** Renderer-owned chain identity; this reference does not extend its lifetime. */
    private static volatile WeakReference<PostChain> selectedChain = new WeakReference<>(null);

    private PostEffectManager() {
    }

    /** An installed effect: validated chain JSON (no GLSL source override on 1.21.1). */
    public record Definition(String chainJson) {
    }

    // ---- Declaration lifecycle (ClientEvents.postEffects; the adapter calls the commit point) ----

    /**
     * Parses and validates a declaration payload without storing it (candidate preflight):
     * {@code null} is returned for a rejected payload so the Adapter can fail the whole batch
     * before any live state changes.
     */
    @Nullable
    public static Definition parseDefinition(ResourceLocation id, String chainJson) {
        if (chainJson == null || chainJson.isBlank()) return null;
        try {
            JsonParser.parseString(chainJson);
        } catch (JsonParseException e) {
            NekoJS.LOGGER.warn("Failed to parse runtime client post effect {}", id, e);
            return null;
        }
        return new Definition(chainJson);
    }

    /// Replaces [#installedDefinitions()] and updates [#activeGeneration()] on the client thread.
    /// If [#lastSetId] was retired, clears the effect only if the renderer still uses that chain.
    public static void installGeneration(long generation, Map<ResourceLocation, Definition> definitions,
                                         Set<ResourceLocation> retired) {
        Map<ResourceLocation, Definition> previous = Map.copyOf(DEFINITIONS);
        Set<ResourceLocation> removed = removedIds(previous, definitions, retired);
        for (ResourceLocation id : removed) {
            DEFINITIONS.remove(id);
        }
        DEFINITIONS.putAll(definitions);
        ACTIVE_GENERATION = generation;
        boolean activeRetired = lastSetId != null && removed.contains(lastSetId);
        if (activeRetired) {
            if (current() != null) {
                clear();
            } else {
                forgetSelection();
            }
        }
        LOGGER.info("Installed client post-effect generation {} ({} definition(s), {} removed)",
                generation, definitions.size(), removed.size());
    }

    /// Previously installed IDs missing from the next generation or explicitly retired.
    static Set<ResourceLocation> removedIds(Map<ResourceLocation, Definition> previous,
                                            Map<ResourceLocation, Definition> next,
                                            Set<ResourceLocation> retired) {
        Set<ResourceLocation> removed = new LinkedHashSet<>();
        for (ResourceLocation id : previous.keySet()) {
            if (!next.containsKey(id)) {
                removed.add(id);
            }
        }
        for (ResourceLocation id : retired) {
            if (previous.containsKey(id)) {
                removed.add(id);
            }
        }
        return removed;
    }

    /// IDs present in both generations whose definitions changed.
    static Set<ResourceLocation> redefinedIds(Map<ResourceLocation, Definition> previous,
                                              Map<ResourceLocation, Definition> next) {
        Set<ResourceLocation> redefined = new LinkedHashSet<>();
        for (Map.Entry<ResourceLocation, Definition> entry : next.entrySet()) {
            Definition before = previous.get(entry.getKey());
            if (before != null && !before.equals(entry.getValue())) {
                redefined.add(entry.getKey());
            }
        }
        return redefined;
    }

    /** Definitions currently installed (read-only; the declaration query face reads this). */
    public static Map<ResourceLocation, Definition> installedDefinitions() {
        return Map.copyOf(DEFINITIONS);
    }

    /** Active declaration generation number ({@code -1} before the first commit). */
    public static long activeGeneration() {
        return ACTIVE_GENERATION;
    }

    /** Whether a definition is installed by the active generation. */
    public static boolean hasDefinition(ResourceLocation id) {
        return DEFINITIONS.containsKey(id);
    }

    // ---- activation (vanilla-resource-backed effects; client-thread execution) ----

    static ResourceLocation chainLocation(ResourceLocation id) {
        return id.withPath("shaders/post/" + id.getPath() + ".json");
    }

    /**
     * Activates the post effect {@code id}. Returns {@code false} when the id is only known
     * as a declaration without a resource or the id cannot be found.
     */
    public static boolean set(ResourceLocation id) {
        if (isDeclarationOnly(id)) {
            LOGGER.warn("Post effect {} was declared without a shaders/post chain resource and cannot be"
                    + " activated; add a resource-pack effect id instead", id);
            return false;
        }
        if (!isResourceAvailable(id)) {
            LOGGER.warn("Post effect {} has no shaders/post chain resource; refusing to activate", id);
            return false;
        }
        ResourceLocation location = chainLocation(id);
        long revision;
        synchronized (PostEffectManager.class) {
            lastSetId = id;
            revision = ++selectionRevision;
        }
        Minecraft.getInstance().execute(() -> {
            Minecraft.getInstance().gameRenderer.loadEffect(location);
            synchronized (PostEffectManager.class) {
                if (selectionRevision == revision) {
                    selectedChain = new WeakReference<>(Minecraft.getInstance().gameRenderer.currentEffect());
                }
            }
        });
        return true;
    }

    /** Deactivates any active post effect. */
    public static boolean clear() {
        forgetSelection();
        Minecraft.getInstance().execute(() -> Minecraft.getInstance().gameRenderer.shutdownEffect());
        return true;
    }

    /** Cancels a pending resource restoration without touching a renderer-owned replacement. */
    private static synchronized void forgetSelection() {
        lastSetId = null;
        selectionRevision++;
        selectedChain.clear();
    }

    /**
     * Toggles between {@code id} and no effect: activates when idle/different, clears when
     * {@code id} is currently active.
     */
    public static boolean toggle(ResourceLocation id) {
        if (id.equals(current())) {
            return clear();
        }
        return set(id);
    }

    /** Currently active effect id, or null (tracked via {@code lastSetId}; no public getter). */
    @Nullable
    public static ResourceLocation current() {
        ResourceLocation id;
        WeakReference<PostChain> chainRef;
        synchronized (PostEffectManager.class) {
            id = lastSetId;
            chainRef = selectedChain;
        }
        if (id == null) return null;
        PostChain chain = Minecraft.getInstance().gameRenderer.currentEffect();
        return chain != null && chain == chainRef.get() ? id : null;
    }

    private static final class EffectActiveFieldHolder {
        @Nullable
        static final Field FIELD = resolve();

        private static @Nullable Field resolve() {
            try {
                Field field = GameRenderer.class.getDeclaredField("effectActive");
                field.setAccessible(true);
                return field;
            } catch (ReflectiveOperationException e) {
                LOGGER.debug("Could not resolve GameRenderer.effectActive", e);
                return null;
            }
        }
    }

    /**
     * Whether an effect is currently applied. {@code effectActive} is a private
     * {@code GameRenderer} field (no public getter), read via cached reflection.
     */
    public static boolean isActive() {
        GameRenderer gameRenderer = Minecraft.getInstance().gameRenderer;
        if (gameRenderer.currentEffect() == null) return false;
        Field field = EffectActiveFieldHolder.FIELD;
        if (field == null) {
            // The early return above proved a chain is loaded; nothing on this thread can clear it in between.
            return true;
        }
        try {
            return Boolean.TRUE.equals(field.get(gameRenderer));
        } catch (ReflectiveOperationException e) {
            LOGGER.debug("Could not read GameRenderer.effectActive", e);
            return true;
        }
    }

    /**
     * Captures the currently rendered NekoJS selection before vanilla reloads its shaders.
     * Vanilla closes the old chain even when the CLIENT candidate is rejected. The completion
     * callback rebuilds that selection from the new resources, unless a set, clear, retirement,
     * or world change superseded it. It never reuses a chain whose GPU resources were closed.
     * The caller captures and runs this callback on the client thread.
     */
    @Nullable
    public static Runnable captureResourceReloadRestoration() {
        Minecraft minecraft = Minecraft.getInstance();
        ResourceLocation selected = current();
        if (selected == null || minecraft.level == null) return null;
        long revision;
        WeakReference<PostChain> chainRef;
        synchronized (PostEffectManager.class) {
            revision = selectionRevision;
            chainRef = selectedChain;
        }
        if (minecraft.gameRenderer.currentEffect() != chainRef.get()) return null;
        var level = minecraft.level;
        boolean active = isActive();
        return () -> {
            synchronized (PostEffectManager.class) {
                if (minecraft.level != level || selectionRevision != revision || !selected.equals(lastSetId)) return;
            }
            if (minecraft.gameRenderer.currentEffect() != null) return;
            if (!isResourceAvailable(selected)) return;
            minecraft.gameRenderer.loadEffect(chainLocation(selected));
            synchronized (PostEffectManager.class) {
                if (selectionRevision == revision) {
                    selectedChain = new WeakReference<>(minecraft.gameRenderer.currentEffect());
                }
            }
            if (!active && isActive()) minecraft.gameRenderer.togglePostEffect();
        };
    }

    /** True when the effect exists as a {@code shaders/post} resource in the active packs. */
    public static boolean isResourceAvailable(ResourceLocation id) {
        return Minecraft.getInstance().getResourceManager().getResource(chainLocation(id)).isPresent();
    }

    static boolean isDeclarationOnly(ResourceLocation id) {
        return !isResourceAvailable(id) && DEFINITIONS.containsKey(id);
    }
}
