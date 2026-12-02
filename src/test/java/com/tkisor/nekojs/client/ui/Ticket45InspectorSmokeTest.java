package com.tkisor.nekojs.client.ui;

import com.google.gson.Gson;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.ui.DiskPackUiResourceResolver;
import com.tkisor.nekojs.api.ui.InspectorNode;
import com.tkisor.nekojs.api.ui.InspectorScreenshot;
import com.tkisor.nekojs.api.ui.InspectorSnapshot;
import com.tkisor.nekojs.api.ui.InspectorSnapshots;
import com.tkisor.nekojs.api.ui.ResourceStatus;
import com.tkisor.nekojs.api.ui.SnapshotDiff;
import com.tkisor.nekojs.api.ui.SnapshotDiffer;
import com.tkisor.nekojs.api.ui.UiInspector;
import com.tkisor.nekojs.api.ui.UiPngEncoder;
import com.tkisor.nekojs.core.state.GenerationGlobals;
import com.tkisor.nekojs.core.state.GlobalStateStores;
import com.tkisor.nekojs.script.ScriptManager;
import com.tkisor.nekojs.wrapper.client.McFontAdapter;
import graal.graalvm.polyglot.Context;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sun.misc.Unsafe;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Host-side inspector smoke and screenshot capture tests that run across all 5 Minecraft nodes
/// without requiring a live GPU context.
class Ticket45InspectorSmokeTest {

    @Test
    void adapterPublishesThePublicInspectorContract() {
        assertTrue(UiInspector.class.isAssignableFrom(JsxHostAdapter.class),
                "the Minecraft host is a UiInspector");
    }

    @Test
    void focusedIdsCollectIdBearingFocusedNodes() {
        JsxHostTree tree = new JsxHostTree();
        JsxHostTree.Transaction transaction = tree.begin();
        Object screen = transaction.create("screen", null, new LinkedHashMap<>(Map.of("id", "root")));
        Object named = transaction.create("input", null, new LinkedHashMap<>(Map.of("id", "name")));
        Object anonymous = transaction.create("button", "anon", new LinkedHashMap<>());
        transaction.order(screen, List.of(named, anonymous));
        transaction.order(null, List.of(screen));
        transaction.commit(List.of(screen));
        JsxHostTree.Node focused = tree.roots().getFirst().children.get(1);
        focused.focused = true;

        assertEquals(java.util.Set.of(), JsxHostAdapter.focusedIds(tree.roots()),
                "a focused node without an id is not locatable by the inspector");
        tree.roots().getFirst().children.getFirst().focused = true;
        assertEquals(java.util.Set.of("name"), JsxHostAdapter.focusedIds(tree.roots()),
                "the focused node with an id is collected");
    }

    @Test
    void hostObjectCollectPathDecoratesAndDiffs(@TempDir Path packRoot) throws IOException {
        Path texture = packRoot.resolve("assets/mymod/textures/gui/hero.png");
        Files.createDirectories(texture.getParent());
        Files.write(texture, new byte[] { 1 });
        DiskPackUiResourceResolver resources = new DiskPackUiResourceResolver(packRoot);

        InspectorSnapshot base = InspectorSnapshots.read("smoke-root", "neoforge-host", snapshotMap(240, 120));
        InspectorSnapshot decorated = InspectorSnapshots.decorate(base, java.util.Set.of("act"),
                resources::resolveTexture, List.of(new InspectorSnapshot.PhaseError(
                        "layout", "smoke-root", "width min must not exceed max")), null);

        InspectorNode act = find(decorated.nodes(), "act");
        assertNotNull(act);
        assertEquals(true, act.focused(), "focus decoration marks the focused id");
        assertEquals(ResourceStatus.State.RESOLVED, act.resources().get(0).state(),
                "the backed image id resolves");
        assertEquals("mymod:gui/hero", act.resources().get(0).id());
        assertEquals(ResourceStatus.State.MISSING, act.resources().get(1).state(),
                "the unbacked icon id reports missing");
        assertEquals("layout", decorated.errors().getFirst().phase());

        InspectorSnapshot drifted = InspectorSnapshots.decorate(
                InspectorSnapshots.read("smoke-root", "neoforge-host", snapshotMap(360, 120)),
                java.util.Set.of(), resources::resolveTexture, List.of(), null);
        SnapshotDiff diff = SnapshotDiffer.diff(decorated, drifted, "references/smoke.png");
        assertEquals(false, diff.matches());
        SnapshotDiff.Entry largest = diff.largest().orElseThrow();
        assertEquals("rect.width", largest.field(), "the button widening is the largest drift");
        assertEquals("240", largest.expected());
        assertEquals("360", largest.actual());
        assertEquals(120, largest.deviation(), 1e-9);
        assertTrue(diff.entries().stream().anyMatch(entry -> entry.field().equals("focused")),
                "focus loss is still reported");
        assertEquals("references/smoke.png", diff.referenceImage());
        assertEquals("neoforge-host", diff.actualSource());
    }

    @Test
    void headlessCaptureFallsBackToMetadataWithoutThrowing(@TempDir Path tempDir) throws Exception {
        try (HeadlessAdapterFixture fixture = new HeadlessAdapterFixture(false, 0, 0, 200, 120)) {
            fixture.publishLayout(200, 120);

            InspectorScreenshot shot = fixture.adapter.captureScreenshot().join();
            assertNotNull(shot);
            assertEquals("minecraft-viewport-meta", shot.source());
            assertEquals(200, shot.width());
            assertEquals(120, shot.height());
            assertFalse(shot.hasPixels());

            InspectorSnapshot inspected = fixture.adapter.inspectWithScreenshot().join();
            assertNotNull(inspected);
            assertNotNull(inspected.screenshot());
            assertEquals("minecraft-viewport-meta", inspected.screenshot().source());
            assertFalse(inspected.screenshot().hasPixels());

            CompletionException failure = assertThrows(CompletionException.class,
                    () -> fixture.adapter.saveScreenshot(tempDir.resolve("headless.png")).join());
            assertInstanceOf(IllegalStateException.class, failure.getCause());
        }
    }

    @Test
    void screenCaptureRetainsPixelsAndSavesPngToDisk(@TempDir Path tempDir) throws Exception {
        byte[] png = UiPngEncoder.encodeArgb(new int[] {
                0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFFFF
        }, 2, 2);
        record CaptureRequest(boolean regionMount, int x, int y, int width, int height) { }
        AtomicReference<CaptureRequest> recorded = new AtomicReference<>();

        try (HeadlessAdapterFixture fixture = new HeadlessAdapterFixture(false, 0, 0, 320, 180)) {
            fixture.publishLayout(320, 180);
            fixture.adapter.setFramebufferCaptureBackend((regionMount, x, y, width, height) -> {
                recorded.set(new CaptureRequest(regionMount, x, y, width, height));
                return CompletableFuture.completedFuture(
                        new InspectorScreenshot("minecraft-framebuffer", 2, 2, png));
            });

            InspectorSnapshot snapshot = fixture.adapter.inspectWithScreenshot().join();
            assertNotNull(snapshot);
            assertEquals(new CaptureRequest(false, 0, 0, 320, 180), recorded.get());
            InspectorScreenshot captured = snapshot.screenshot();
            assertNotNull(captured);
            assertTrue(captured.hasPixels());
            assertEquals("minecraft-framebuffer", captured.source());
            assertEquals(2, captured.width());
            assertEquals(2, captured.height());
            assertEquals((byte) 0x89, captured.pngBytes()[0]);
            assertEquals((byte) 'P', captured.pngBytes()[1]);
            assertEquals((byte) 'N', captured.pngBytes()[2]);
            assertEquals((byte) 'G', captured.pngBytes()[3]);
            assertArrayEquals(png, Base64.getDecoder().decode(captured.pngBase64()));

            // Subsequent synchronous inspect() retains the captured screenshot for the current layout.
            InspectorSnapshot retained = fixture.adapter.inspect();
            assertNotNull(retained);
            assertEquals(captured, retained.screenshot());

            Path target = tempDir.resolve("sub/capture.png");
            Path written = fixture.adapter.saveScreenshot(target).join();
            assertEquals(target, written);
            assertArrayEquals(png, Files.readAllBytes(target));
        }
    }

    @Test
    void regionMountForwardsExactBoundsToCaptureBackend() throws Exception {
        byte[] png = UiPngEncoder.encodeArgb(new int[] { 0xFF336699, 0xFF996633 }, 2, 1);
        record CaptureRequest(boolean regionMount, int x, int y, int width, int height) { }
        AtomicReference<CaptureRequest> recorded = new AtomicReference<>();

        try (HeadlessAdapterFixture fixture = new HeadlessAdapterFixture(true, 24, 48, 160, 90)) {
            fixture.publishLayout(160, 90);
            fixture.adapter.setFramebufferCaptureBackend((regionMount, x, y, width, height) -> {
                recorded.set(new CaptureRequest(regionMount, x, y, width, height));
                return CompletableFuture.completedFuture(
                        new InspectorScreenshot("minecraft-region-framebuffer", 2, 1, png));
            });

            InspectorScreenshot captured = fixture.adapter.captureScreenshot().join();
            assertEquals(new CaptureRequest(true, 24, 48, 160, 90), recorded.get());
            assertTrue(captured.hasPixels());
            assertEquals("minecraft-region-framebuffer", captured.source());
        }
    }

    @Test
    void relayoutAndCloseInvalidateRetainedAndInFlightScreenshots() throws Exception {
        byte[] frame1Png = UiPngEncoder.encodeArgb(new int[] { 0xFF111111 }, 1, 1);
        byte[] frame2Png = UiPngEncoder.encodeArgb(new int[] { 0xFF222222 }, 1, 1);
        byte[] latePng = UiPngEncoder.encodeArgb(new int[] { 0xFF333333 }, 1, 1);

        try (HeadlessAdapterFixture fixture = new HeadlessAdapterFixture(false, 0, 0, 120, 80)) {
            fixture.publishLayout(120, 80);

            // Capture frame 1 and confirm inspect() retains it.
            fixture.adapter.setFramebufferCaptureBackend((r, x, y, w, h) ->
                    CompletableFuture.completedFuture(new InspectorScreenshot("minecraft-framebuffer", 1, 1, frame1Png)));
            InspectorScreenshot first = fixture.adapter.captureScreenshot().join();
            assertEquals(first, fixture.adapter.inspect().screenshot());

            // Relayout invalidates the retained screenshot immediately.
            fixture.publishLayout(120, 80);
            InspectorScreenshot afterRelayout = fixture.adapter.inspect().screenshot();
            assertFalse(afterRelayout.hasPixels(), "relayout must invalidate stale retained pixels");
            assertEquals("minecraft-viewport-meta", afterRelayout.source());

            // Start an async capture, then relayout before it finishes: late completion must not clobber retained state.
            CompletableFuture<InspectorScreenshot> delayedRelayoutCapture = new CompletableFuture<>();
            fixture.adapter.setFramebufferCaptureBackend((r, x, y, w, h) -> delayedRelayoutCapture);
            CompletableFuture<InspectorScreenshot> inFlight = fixture.adapter.captureScreenshot();
            fixture.publishLayout(120, 80);
            delayedRelayoutCapture.complete(new InspectorScreenshot("minecraft-framebuffer", 1, 1, frame2Png));
            assertTrue(inFlight.join().hasPixels());
            assertFalse(fixture.adapter.inspect().screenshot().hasPixels(),
                    "late async completion from an older layout must not populate retainedScreenshot");

            // Start another async capture, then close() before it finishes: close must stay clean.
            CompletableFuture<InspectorScreenshot> delayedCloseCapture = new CompletableFuture<>();
            fixture.adapter.setFramebufferCaptureBackend((r, x, y, w, h) -> delayedCloseCapture);
            CompletableFuture<InspectorScreenshot> inFlightClose = fixture.adapter.captureScreenshot();
            assertTrue(fixture.adapter.close());
            delayedCloseCapture.complete(new InspectorScreenshot("minecraft-framebuffer", 1, 1, latePng));
            assertTrue(inFlightClose.join().hasPixels());
            Field retainedField = JsxHostAdapter.class.getDeclaredField("retainedScreenshot");
            retainedField.setAccessible(true);
            assertEquals(null, retainedField.get(fixture.adapter),
                    "late async completion after close() must not retain pixels");
        }
    }

    private static InspectorNode find(List<InspectorNode> nodes, String id) {
        for (InspectorNode node : nodes) {
            if (id.equals(node.id())) return node;
            InspectorNode nested = find(node.children(), id);
            if (nested != null) return nested;
        }
        return null;
    }

    /// Minimal cross-version headless [JsxHostAdapter] fixture with zero version-specific Minecraft types.
    private static final class HeadlessAdapterFixture implements AutoCloseable {
        final Context context = Context.newBuilder("js").allowAllAccess(true).build();
        final GenerationGlobals globals = new GlobalStateStores().newGeneration(ScriptType.CLIENT, false);
        final JsxHostAdapter adapter;

        HeadlessAdapterFixture(boolean regionMount, int regionX, int regionY, int width, int height) throws Exception {
            Minecraft minecraft = allocate(Minecraft.class);
            Font font = allocate(Font.class);
            Field lineHeight = Font.class.getDeclaredField("lineHeight");
            lineHeight.setAccessible(true);
            lineHeight.set(font, 9);
            setField(minecraft, "font", font);

            adapter = allocate(JsxHostAdapter.class);
            setField(adapter, "minecraft", minecraft);
            setField(adapter, "ownerThread", Thread.currentThread());
            setField(adapter, "regionMount", regionMount);
            setField(adapter, "regionX", regionX);
            setField(adapter, "regionY", regionY);
            setField(adapter, "viewportWidth", width);
            setField(adapter, "viewportHeight", height);
            setField(adapter, "textLayouts", new UiTextLayoutCache());
            setField(adapter, "tree", new JsxHostTree());
            setField(adapter, "fontAdapter", new McFontAdapter(font));
            setField(adapter, "retainedErrors", new ArrayList<>());
            setField(adapter, "manager", new ScriptManager(ScriptType.CLIENT, null, null, null, null,
                    null, null, null, List.of(), null));
            setField(adapter, "globals", globals);
            setField(adapter, "lifecycle", new UiRootLifecycle(false, 0, globals));
            setField(adapter, "resources", new MinecraftUiResourceResolver(null, null, List::of));
            globals.registerUiRoot(adapter);
        }

        void publishLayout(int width, int height) {
            Map<String, Object> snapshot = new LinkedHashMap<>();
            snapshot.put("rootId", "screenshot-smoke");
            snapshot.put("viewport", viewport(width, height));
            snapshot.put("nodes", List.of());
            snapshot.put("diagnostics", List.of());
            String json = new Gson().toJson(snapshot);
            adapter.layout(null, null, context.eval("js", "(" + json + ")"), true);
        }

        @Override
        public void close() {
            try {
                adapter.dispose();
            } finally {
                context.close();
            }
        }

        @SuppressWarnings("unchecked")
        private static <T> T allocate(Class<T> type) throws Exception {
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return (T) ((Unsafe) field.get(null)).allocateInstance(type);
        }

        private static void setField(Object target, String name, Object value) throws Exception {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        }
    }

    /** The runtime layout snapshot shape as plain host data, one screen with a button. */
    private static Map<String, Object> snapshotMap(int buttonWidth, int viewportWidth) {
        Map<String, Object> button = new LinkedHashMap<>();
        button.put("type", "button");
        button.put("key", null);
        button.put("id", "act");
        button.put("visible", true);
        button.put("rect", rect(0, 0, buttonWidth, 20));
        // Parental clip stays constant, so the button widening is the unique largest drift.
        button.put("clip", rect(0, 0, 120, 20));
        button.put("overflow", Map.of("left", 0, "top", 0, "right", 0, "bottom", 0));
        button.put("style", new LinkedHashMap<>(Map.of(
                "resource", "mymod:gui/hero", "icon", "mymod:gui/absent", "text", "Act")));
        button.put("bindings", List.of("click"));
        button.put("children", List.of());

        Map<String, Object> screen = new LinkedHashMap<>(button);
        screen.put("type", "screen");
        screen.put("id", "root");
        screen.put("rect", rect(0, 0, viewportWidth, 120));
        screen.put("clip", rect(0, 0, viewportWidth, 120));
        screen.put("style", new LinkedHashMap<>());
        screen.put("bindings", List.of());
        screen.put("children", List.of(button));

        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("profile", 2);
        snapshot.put("viewport", viewport(viewportWidth, 120));
        snapshot.put("nodes", List.of(screen));
        snapshot.put("diagnostics", List.of());
        return snapshot;
    }

    private static Map<String, Object> rect(double x, double y, double width, double height) {
        return new LinkedHashMap<>(Map.of("x", x, "y", y, "width", width, "height", height));
    }

    private static Map<String, Object> viewport(int width, int height) {
        Map<String, Object> viewport = new LinkedHashMap<>();
        viewport.put("width", width);
        viewport.put("height", height);
        viewport.put("safeArea", Map.of("top", 0, "right", 0, "bottom", 0, "left", 0));
        viewport.put("contentWidth", width);
        viewport.put("contentHeight", height);
        viewport.put("profile", 2);
        viewport.put("guiScale", 2);
        viewport.put("designScale", 1.0);
        return viewport;
    }
}
