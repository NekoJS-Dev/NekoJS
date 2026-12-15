package com.tkisor.nekojs.client.render;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.ScriptErrorReporter;
import com.tkisor.nekojs.core.state.CandidateStatePlan;
import com.tkisor.nekojs.script.ScriptContextRegistry;
import com.tkisor.nekojs.script.ScriptManager;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Value;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import com.tkisor.nekojs.core.lifecycle.CandidateDomainCollector;

/// Stores `ClientEvents.hudRender` and `worldRender` callbacks by ID.
/// [ClientRenderEvents] dispatches each layer in ascending priority order with
/// a [HudRenderContextJS] or [WorldRenderContextJS]. Dispatch evicts callbacks
/// from dead contexts and reports script exceptions through [ScriptErrorReporter]
/// without stopping the remaining callbacks.
///
/// Each [Candidate] stages registrations until commit. Table replacement and
/// dispatch run on the client owner thread, so a frame cannot observe a partial
/// update. Failure or cancellation before commit leaves both active tables intact.
/// Direct registrations follow [#beginActiveGeneration] instead.
public final class ClientRenderRegistry {
    /** HUD render layer: BACKGROUND runs before the vanilla HUD (RenderGuiEvent.Pre), NORMAL and FOREGROUND after it. */
    public enum HudLayer {
        BACKGROUND, NORMAL, FOREGROUND
    }

    /** World render layer: EARLY after translucent blocks, NORMAL after weather, LATE at the end of level rendering. */
    public enum WorldLayer {
        EARLY, NORMAL, LATE
    }

    private static final Map<String, Entry> HUD_RENDERERS = new ConcurrentHashMap<>();
    private static final Map<String, Entry> WORLD_RENDERERS = new ConcurrentHashMap<>();
    private static final Comparator<Entry> BY_PRIORITY = Comparator.comparingInt(Entry::priority);

    /** Pre-sorted per-layer snapshots invalidated on any mutation or dead-context eviction. */
    private static volatile List<List<Entry>> hudByLayer;
    private static volatile List<List<Entry>> worldByLayer;

    /// Batches remain keyed by context until [Candidate#publish()], joint publication,
    /// or [CandidateStatePlan#discard()].
    private static final Map<Context, Candidate> CANDIDATE_BATCHES = new ConcurrentHashMap<>();

    /// Keep each owner's original entries, even when a later pack shadows a renderer ID.
    private static final Map<Context, Candidate> activeBatches = new ConcurrentHashMap<>();

    /** Domain id of the candidate batch, shared by the collector and the candidate plan and used for
     * domain attribution in candidate failures. */
    static final String CANDIDATE_DOMAIN = "client-render-registration";

    private ClientRenderRegistry() {
    }

    /** Registers a HUD renderer, or replaces the one with the same id; the callback shape is
     * {@code (ctx, graphics) => void}. */
    public static void registerHud(String id, String scriptId, Context context, HudLayer layer, int priority, Value callback) {
        register(Kind.HUD, id, scriptId, context, layer.ordinal(), priority, callback);
    }

    /** Registers a world renderer, or replaces the one with the same id; the callback shape is {@code (ctx) => void}. */
    public static void registerWorld(String id, String scriptId, Context context, WorldLayer layer, int priority, Value callback) {
        register(Kind.WORLD, id, scriptId, context, layer.ordinal(), priority, callback);
    }

    /** Removes the HUD renderer with this id; returns {@code true} when it existed and was removed. */
    public static boolean unregisterHud(String id) {
        if (HUD_RENDERERS.remove(id) != null) {
            activeBatches.values().forEach(batch -> batch.hud.remove(id));
            invalidateCache(Kind.HUD);
            return true;
        }
        return false;
    }

    /** Removes the world renderer with this id; returns {@code true} when it existed and was removed. */
    public static boolean unregisterWorld(String id) {
        if (WORLD_RENDERERS.remove(id) != null) {
            activeBatches.values().forEach(batch -> batch.world.remove(id));
            invalidateCache(Kind.WORLD);
            return true;
        }
        return false;
    }

    /** Returns whether the HUD layer has at least one live renderer. The render event fires every
     * frame, so this keeps the no-listener path cheap. */
    public static boolean hasHud(HudLayer layer) {
        return hasListener(Kind.HUD, layer.ordinal());
    }

    /** Returns whether the world layer has at least one live renderer. */
    public static boolean hasWorld(WorldLayer layer) {
        return hasListener(Kind.WORLD, layer.ordinal());
    }

    /** Clears all HUD and world renderers and releases the generation identity, so the next
     * registration starts a new generation. */
    public static void clearAll() {
        HUD_RENDERERS.clear();
        WORLD_RENDERERS.clear();
        CANDIDATE_BATCHES.clear();
        activeBatches.clear();
        invalidateAllCaches();
    }

    /// Returns the number of pending context batches, not the number of renderers.
    public static int pendingCandidateRegistrations() {
        return CANDIDATE_BATCHES.size();
    }

    /// Dispatches HUD callbacks for this layer with `(ctx, graphics)` in ascending priority order.
    public static void dispatchHud(HudLayer layer, Object ctx, Object graphics) {
        dispatch(Kind.HUD, layer.ordinal(), "hudRender", ctx, graphics);
    }

    /** Dispatches the renderers of the given world layer in ascending priority order, calling each with {@code (ctx)}. */
    public static void dispatchWorld(WorldLayer layer, Object ctx) {
        dispatch(Kind.WORLD, layer.ordinal(), "worldRender", ctx, null);
    }

    // ---- Registration routing: candidate batch or production table ----

    private enum Kind {
        HUD, WORLD
    }

    private static Map<String, Entry> live(Kind kind) {
        return kind == Kind.HUD ? HUD_RENDERERS : WORLD_RENDERERS;
    }

    private static void invalidateCache(Kind kind) {
        if (kind == Kind.HUD) {
            hudByLayer = null;
        } else {
            worldByLayer = null;
        }
    }

    private static void invalidateAllCaches() {
        hudByLayer = null;
        worldByLayer = null;
    }

    private static void register(Kind kind, String id, String scriptId, Context context,
                                 int layer, int priority, Value callback) {
        Entry entry = new Entry(id, scriptId, context, layer, priority, callback);
        if (!collectIntoCandidate(kind, id, entry, context)) {
            beginActiveGeneration(context);
            if (context != null) activeBatches.get(context).add(kind, id, entry);
            live(kind).put(id, entry);
            invalidateCache(kind);
        }
    }

    /// Returns `false` when the registration belongs in the active tables.
    private static boolean collectIntoCandidate(Kind kind, String id, Entry entry, Context context) {
        if (context == null) {
            return false;
        }
        Candidate batch = CANDIDATE_BATCHES.get(context);
        if (batch == null) {
            Candidate fresh = new Candidate(context);
            if (!ScriptManager.registerCandidatePlan(context, fresh)) {
                return false;
            }
            fresh.registered = true;
            CANDIDATE_BATCHES.put(context, fresh);
            batch = fresh;
        }
        batch.add(kind, id, entry);
        return true;
    }

    /// Registers a batch once per context. Under [CandidateDomainCollector], even
    /// an empty batch must participate so a commit can retire all old renderers.
    static void registerCandidateBatch(Context context,
            CandidateDomainCollector.Handle handle) {
        if (context == null) {
            return;
        }
        Candidate existing = CANDIDATE_BATCHES.get(context);
        Candidate batch = existing != null ? existing : new Candidate(context);
        if (!batch.registered) {
            // A failed plan registration must not leave a pending batch behind.
            batch.registered = true;
            handle.registerPlan(batch);
        }
        CANDIDATE_BATCHES.put(context, batch);
    }

    /// Rebuild in dependency order, retaining live declarations without evaluating scripts.
    /// Individual candidates own cleanup so retiring one cannot discard another's entries.
    static void registerCandidateBatches(CandidateDomainCollector.Handle handle) {
        List<Context> contexts = handle.participantContexts();
        if (contexts.size() == 1 && handle.candidateContexts().size() == 1) {
            registerCandidateBatch(contexts.getFirst(), handle);
            return;
        }
        List<Candidate> batches = new ArrayList<>();
        for (Context context : contexts) {
            Candidate batch = activeBatches.get(context);
            if (batch == null) {
                batch = CANDIDATE_BATCHES.get(context);
                if (batch == null) {
                    batch = new Candidate(context);
                    if (!ScriptManager.registerCandidatePlan(context, batch)) continue;
                    batch.registered = true;
                    CANDIDATE_BATCHES.put(context, batch);
                }
                batch.delegated = true;
            }
            batches.add(batch);
        }
        handle.registerPlan(new CandidateStatePlan() {
            public String domain() { return CANDIDATE_DOMAIN; }
            public void preflight() {}
            public void publish() {
                HUD_RENDERERS.clear(); WORLD_RENDERERS.clear(); activeBatches.clear();
                for (Candidate batch : batches) {
                    HUD_RENDERERS.putAll(batch.hud); WORLD_RENDERERS.putAll(batch.world);
                    activeBatches.put(batch.context, batch); batch.published = true;
                    CANDIDATE_BATCHES.remove(batch.context, batch);
                }
                batches.clear();
                invalidateAllCaches();
            }
            public void discard() { batches.clear(); }
        });
    }

    /// The first direct registration from a new context clears both tables.
    /// A single-file reload reuses an active context and replaces only matching IDs.
    private static void beginActiveGeneration(Context context) {
        if (context == null || activeBatches.containsKey(context)) {
            return;
        }
        HUD_RENDERERS.clear();
        WORLD_RENDERERS.clear();
        activeBatches.clear(); activeBatches.put(context, new Candidate(context));
        invalidateAllCaches();
    }

    private static List<Entry> layerEntries(Kind kind, int layerOrdinal) {
        List<List<Entry>> cached = kind == Kind.HUD ? hudByLayer : worldByLayer;
        if (cached == null) {
            cached = buildLayerCache(kind);
            if (kind == Kind.HUD) {
                hudByLayer = cached;
            } else {
                worldByLayer = cached;
            }
        }
        return cached.get(layerOrdinal);
    }

    private static List<List<Entry>> buildLayerCache(Kind kind) {
        Map<String, Entry> map = live(kind);
        int layerCount = kind == Kind.HUD ? HudLayer.values().length : WorldLayer.values().length;
        List<List<Entry>> buckets = new ArrayList<>(layerCount);
        for (int i = 0; i < layerCount; i++) {
            buckets.add(new ArrayList<>());
        }
        for (Map.Entry<String, Entry> e : map.entrySet()) {
            Entry entry = e.getValue();
            if (ScriptManager.isContextDead(entry.context())) {
                map.remove(e.getKey(), entry);
                continue;
            }
            buckets.get(entry.layer()).add(entry);
        }
        List<List<Entry>> result = new ArrayList<>(layerCount);
        for (List<Entry> bucket : buckets) {
            if (bucket.isEmpty()) {
                result.add(List.of());
            } else {
                if (bucket.size() > 1) {
                    bucket.sort(BY_PRIORITY);
                }
                result.add(List.copyOf(bucket));
            }
        }
        return List.copyOf(result);
    }

    private static boolean hasListener(Kind kind, int layerOrdinal) {
        List<Entry> entries = layerEntries(kind, layerOrdinal);
        if (entries.isEmpty()) {
            return false;
        }
        boolean evicted = false;
        for (int i = 0, n = entries.size(); i < n; i++) {
            Entry entry = entries.get(i);
            if (ScriptManager.isContextDead(entry.context())) {
                live(kind).remove(entry.id(), entry);
                evicted = true;
                continue;
            }
            if (evicted) {
                invalidateCache(kind);
            }
            return true;
        }
        if (evicted) {
            invalidateCache(kind);
        }
        return false;
    }

    private static void dispatch(Kind kind, int layerOrdinal, String kindName, Object ctx, Object graphics) {
        List<Entry> entries = layerEntries(kind, layerOrdinal);
        if (entries.isEmpty()) {
            return;
        }
        boolean evicted = false;
        for (int i = 0, n = entries.size(); i < n; i++) {
            Entry entry = entries.get(i);
            if (ScriptManager.isContextDead(entry.context())) {
                // The same ID may already refer to a replacement registered during this frame.
                live(kind).remove(entry.id(), entry);
                evicted = true;
                continue;
            }
            invokeEntry(entry, kindName, ctx, graphics);
        }
        if (evicted) {
            invalidateCache(kind);
        }
    }

    private static void invokeEntry(Entry entry, String kind, Object ctx, Object graphics) {
        if (ScriptManager.isContextDead(entry.context())) return;
        ScriptManager.noteCallbackEnter();
        try {
            String previousScriptId = ScriptContextRegistry.switchCurrentScriptId(entry.context(), entry.scriptId());
            try {
                if (graphics != null) {
                    entry.callback().executeVoid(ctx, graphics);
                } else {
                    entry.callback().executeVoid(ctx);
                }
            } finally {
                ScriptContextRegistry.restoreCurrentScriptId(entry.context(), previousScriptId);
            }
        } catch (Throwable t) {
            if (t instanceof Error) throw (Error) t;
            ScriptManager.reportContextKilled(entry.context(), t);
            ScriptErrorReporter.recordCallbackError(
                    ScriptType.CLIENT,
                    "renderer kind=" + kind + " script=" + (entry.scriptId() == null ? "unknown" : entry.scriptId()),
                    t);
        } finally {
            ScriptManager.noteCallbackExit();
        }
    }

    private record Entry(String id, String scriptId, Context context, int layer, int priority, Value callback) {
    }

    /// Renderer registrations staged by a single candidate context.
    private static final class Candidate implements CandidateStatePlan {

        private final Context context;

        /// Script execution and domain collection may both encounter the same batch.
        private boolean registered;
        private boolean delegated;
        private boolean published;
        private final Map<String, Entry> hud = new LinkedHashMap<>();
        private final Map<String, Entry> world = new LinkedHashMap<>();

        Candidate(Context context) {
            this.context = context;
        }

        void add(Kind kind, String id, Entry entry) {
            (kind == Kind.HUD ? hud : world).put(id, entry);
        }

        @Override
        public String domain() {
            return CANDIDATE_DOMAIN;
        }

        /// The registration callback already validated the renderer ID, layer, and callback.
        @Override
        public void preflight() {
        }

        /// Publishes the whole batch unless a joint plan owns publication for all
        /// participants. Publication must not throw after preflight.
        @Override
        public void publish() {
            if (delegated) return;
            HUD_RENDERERS.clear();
            HUD_RENDERERS.putAll(hud);
            WORLD_RENDERERS.clear();
            WORLD_RENDERERS.putAll(world);
            activeBatches.clear(); activeBatches.put(context, this);
            published = true;
            CANDIDATE_BATCHES.remove(context, this);
            invalidateAllCaches();
        }

        /// Releases an unpublished batch without changing live renderers. On generation
        /// close, removes only entries still owned by this context. Must be idempotent
        /// and must not throw.
        @Override
        public void discard() {
            CANDIDATE_BATCHES.remove(context, this);
            if (published && activeBatches.remove(context, this)) {
                HUD_RENDERERS.values().removeIf(entry -> context.equals(entry.context()));
                WORLD_RENDERERS.values().removeIf(entry -> context.equals(entry.context()));
                invalidateAllCaches();
            }
        }
    }
}
