package com.tkisor.nekojs.client.ui;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tkisor.nekojs.TestGameDirs;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.client.gui.AbstractErrorDashboardScreen;
import com.tkisor.nekojs.client.gui.ErrorDashboardScreens;
import com.tkisor.nekojs.client.gui.NekoErrorDashboardScreen;
import com.tkisor.nekojs.core.NekoSharedHostAccess;
import com.tkisor.nekojs.core.module.LanguagePipelineSelection;
import com.tkisor.nekojs.core.error.ErrorDashboardModel;
import com.tkisor.nekojs.core.state.GenerationGlobals;
import com.tkisor.nekojs.core.state.GlobalStateStores;
import com.tkisor.nekojs.core.ui.BuiltinUiRuntime;
import com.tkisor.nekojs.network.ErrorSummaryDTO;
import com.tkisor.nekojs.platform.IModInfo;
import com.tkisor.nekojs.platform.IPlatform;
import com.tkisor.nekojs.platform.Platform;
import com.tkisor.nekojs.platform.compat.McClientCompat;
import com.tkisor.nekojs.script.ScriptManager;
import com.tkisor.nekojs.wrapper.client.McFontAdapter;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Engine;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import com.google.gson.Gson;
import com.mojang.blaze3d.pipeline.RenderTarget;

import static org.junit.jupiter.api.Assertions.*;

/// Headless 1.21.1 regression coverage for the unified JSX UI stack:
/// - [JsxScreen] 1.21.1 render/input shell;
/// - [UiPlatform] 1.21.1 pose, text, outline, item, font style, and deferred unclipped tooltips;
/// - [BuiltinErrorDashboard] + [ErrorDashboardScreens] live routing, compact escape, and fallback;
/// - [UiTextureUploaded] [DynamicTexture] ownership and cleanup on success and failure paths.
class Legacy1211NativeUiTest {

    @Test
    void uiPlatformSupportsStylePoseDrawingAndDeferredUnclippedTooltips() throws Exception {
        try (LegacyFixture fixture = new LegacyFixture()) {
            ResourceLocation customFont = ResourceLocation.parse("demo:wide");
            Style styled = UiPlatform.withFont(customFont);
            assertEquals(customFont, styled.getFont());
            assertEquals(1, UiPlatform.guiScale(Minecraft.getInstance()));

            RecordingGuiGraphics graphics = fixture.recordingGraphics();
            UiPlatform.pushPose(graphics);
            UiPlatform.translate(graphics, 12.0f, 8.0f);
            UiPlatform.scale(graphics, 2.0f, 2.0f);
            UiPlatform.drawText(graphics, Minecraft.getInstance().font, "hello", 1, 2, 0xFFFFFFFF, false);
            UiPlatform.drawText(graphics, Minecraft.getInstance().font, Component.literal("world").setStyle(styled),
                    3, 4, 0xFF00FF00, false);
            UiPlatform.drawCenteredText(graphics, Minecraft.getInstance().font, "center", 20, 5, 0xFF112233);
            UiPlatform.drawOutline(graphics, 0, 0, 30, 15, 0xFFABCDEF);
            UiPlatform.requestResizeCursor(graphics, "e");
            UiPlatform.drawItem(graphics, Minecraft.getInstance().font, null, 4, 6);
            UiPlatform.showItemTooltip(graphics, Minecraft.getInstance().font, null, 12, 14);
            UiPlatform.popPose(graphics);

            assertEquals(0, graphics.poseDepth);
            assertEquals(List.of("hello", "world", "center"), graphics.drawnTexts);
            assertEquals(1, graphics.outlines.size());
            assertEquals(1, graphics.itemsDrawn);
            assertEquals(1, graphics.itemDecorationsDrawn);
            assertEquals(1, graphics.tooltips.size());
            assertEquals("item-tooltip", graphics.tooltips.getFirst().text());

            // Region mount with node clip + region pose translation: tooltip must flush AFTER
            // scissor disable and pose pop, in unclipped screen coordinates.
            JsxHostAdapter region = fixture.regionAdapter(40, 30, 80, 50);
            Map<String, Object> props = Map.of("text", "Hover me", "tooltip", "Unclipped tip");
            fixture.commitLabel(region, props, 10, 10, 40, 14);
            RecordingGuiGraphics regionGraphics = fixture.recordingGraphics();
            // Mouse at screen (55, 45) -> region-local (15, 15), inside node (10..50, 10..24)
            region.render(regionGraphics, 55, 45);

            assertEquals(1, regionGraphics.tooltips.size());
            TooltipCall tip = regionGraphics.tooltips.getFirst();
            assertEquals("Unclipped tip", tip.text());
            assertEquals(55, tip.mouseX());
            assertEquals(45, tip.mouseY());
            assertEquals(0, tip.scissorDepthAtCall(), "1.21.1 tooltip must run after active scissors are disabled");
            assertEquals(0, tip.poseDepthAtCall(), "1.21.1 tooltip must run after region pose is popped");
        }
    }

    @Test
    void enableScissorTransformsLocalRectsByCurrentPoseStack() throws Exception {
        try (LegacyFixture fixture = new LegacyFixture()) {
            RecordingGuiGraphics graphics = fixture.recordingGraphics();
            UiPlatform.pushPose(graphics);
            UiPlatform.translate(graphics, 50.0f, 40.0f);
            UiPlatform.enableScissor(graphics, 0, 0, 120, 80);
            graphics.disableScissor();
            UiPlatform.scale(graphics, 2.0f, 2.0f);
            UiPlatform.enableScissor(graphics, 5, 10, 25, 30);
            graphics.disableScissor();
            UiPlatform.popPose(graphics);

            assertEquals(List.of(
                    new ScissorCall(50, 40, 170, 120),
                    new ScissorCall(60, 60, 100, 100)),
                    graphics.scissors);

            // Region mount at (50, 40) size (120, 80) must emit screen-space scissor (50, 40, 170, 120)
            // and child clip (60, 50, 100, 64) rather than untransformed local coordinates.
            JsxHostAdapter region = fixture.regionAdapter(50, 40, 120, 80);
            fixture.commitLabel(region, Map.of("text", "Clipped", "tooltip", "Region tip"), 10, 10, 40, 14);
            RecordingGuiGraphics regionGraphics = fixture.recordingGraphics();
            region.render(regionGraphics, 0, 0);

            assertEquals(List.of(
                    new ScissorCall(50, 40, 170, 120),
                    new ScissorCall(60, 50, 100, 64)),
                    regionGraphics.scissors);
            assertTrue(regionGraphics.tooltips.isEmpty(), "mouse outside region must not trigger hover tooltips");
        }
    }

    @Test
    void jsxScreenRenderAndInputShellRoutesThroughAbstractJsxScreen() throws Exception {
        try (LegacyFixture fixture = new LegacyFixture()) {
            fixture.commitLabel(fixture.adapter, Map.of("text", "Legacy Screen"), 5, 6, 120, 12);
            RecordingGuiGraphics graphics = fixture.recordingGraphics();

            fixture.screen.render(graphics, 10, 10, 0.0f);
            assertEquals(1, fixture.screen.paintCount());
            assertTrue(graphics.drawnTexts.contains("Legacy Screen"));
            assertFalse(fixture.screen.isDisposed());

            // Escape closes screen via AbstractJsxScreen#dispatchKey -> JsxHostAdapter#key -> screen.onClose()
            assertTrue(fixture.screen.keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0));
            assertTrue(fixture.screen.isDisposed());
        }
    }

    @Test
    void builtinErrorDashboardRendersHandlesCompactEscapeAndFallsBackOnFailure() throws Exception {
        try (LegacyFixture fixture = new LegacyFixture();
             Engine engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
             BuiltinUiRuntime runtime = new BuiltinUiRuntime(engine, new NekoSharedHostAccess(List.of()).get(),
                     LanguagePipelineSelection.bundled())) {
            fixture.installDashboardScreens();
            AtomicReference<BuiltinUiRuntime.Session> sessionRef = new AtomicReference<>();
            ErrorDashboardScreens.install(() -> {
                var created = runtime.open(fixture.dashboardScreens::scheduleClientTask);
                sessionRef.set(created);
                return created;
            }, fixture.dashboardScreens);

            List<ErrorSummaryDTO> twoErrors = List.of(
                    new ErrorSummaryDTO("a", "server_scripts/a.js", 10, 1, "Error A", "Details A"),
                    new ErrorSummaryDTO("b", "server_scripts/b.js", 20, 2, "Error B", "Details B"));
            ErrorDashboardScreens.showOrUpdate(twoErrors, true);
            BuiltinErrorDashboard dashboard = assertInstanceOf(BuiltinErrorDashboard.class,
                    fixture.dashboardScreens.currentScreen());
            assertNotNull(dashboard.host());

            // Render on 1.21.1 Screen#render(GuiGraphics, int, int, float)
            RecordingGuiGraphics graphics = fixture.recordingGraphics();
            dashboard.render(graphics, 0, 0, 0.0f);
            assertTrue(graphics.drawnTexts.stream().anyMatch(text -> text.contains("Error A")));

            // Switch to compact viewport, select row A -> detail view, then press Escape once to return to list
            dashboard.host().resize(427, 240);
            JsxHostTree.Node rowA = find(dashboard.host().roots(), "dashboard-row:a");
            assertNotNull(rowA);
            assertTrue(dashboard.host().dispatchAt(rowA.x + 2, rowA.y + 2, "click", 0, 0));
            assertNotNull(find(dashboard.host().roots(), "dashboard-back"));
            assertTrue(dashboard.keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0));
            assertNull(find(dashboard.host().roots(), "dashboard-detail-pane"),
                    "first Escape in compact detail must return to list");
            assertSame(dashboard, fixture.dashboardScreens.currentScreen());

            // Break guest context and trigger fallback through scheduleClientTask
            sessionRef.get().context().close(true);
            dashboard.mouseScrolled(5, 5, 0, -1);
            ErrorDashboardScreens.showOrUpdate(
                    List.of(new ErrorSummaryDTO("latest", "virtual", -1, 3, "Latest", "Latest 1.21.1 details")), false);
            fixture.flushClientTasks();

            Screen fallback = fixture.dashboardScreens.currentScreen();
            assertInstanceOf(NekoErrorDashboardScreen.class, fallback);
            Field modelField = AbstractErrorDashboardScreen.class.getDeclaredField("model");
            modelField.setAccessible(true);
            ErrorDashboardModel fallbackModel = (ErrorDashboardModel) modelField.get(fallback);
            assertEquals("Latest 1.21.1 details", fallbackModel.visibleErrors().getFirst().fullDetails());
            assertTrue(sessionRef.get().isClosed());
        }
    }

    @Test
    void textureUploadTransfersNativeImageOwnershipAndCleansUpOnErrors() throws Exception {
        ResourceLocation slot = ResourceLocation.fromNamespaceAndPath("nekojs", "ui/test/0");
        ResourceLocation resource = ResourceLocation.fromNamespaceAndPath("demo", "textures/ui/icon.png");

        // 1. Decoding failure
        RecordingTextureManager manager = allocate(RecordingTextureManager.class);
        manager.registered = new HashMap<>();
        UiTextureBackend.Failure decodeFailure = assertThrows(UiTextureBackend.Failure.class,
                () -> UiTextureUploaded.upload(manager, slot, resource, new byte[] {1, 2, 3, 4}));
        assertTrue(decodeFailure.decoding());

        // 2. Success: DynamicTexture owns NativeImage; image is NOT closed during upload, and closes when released
        NativeImage okImage = new NativeImage(32, 16, false);
        TrackingDynamicTexture okTexture = trackingDynamicTexture(okImage);
        UiTextureBackend.Size size = UiTextureUploaded.register(manager, slot, okImage, img -> okTexture);
        assertEquals(new UiTextureBackend.Size(32, 16), size);
        assertFalse(isImageClosed(okImage), "DynamicTexture owns NativeImage and must keep it open after upload");
        assertSame(okTexture, manager.registered.get(slot));
        manager.release(slot);
        assertTrue(okTexture.closed.get());
        assertTrue(isImageClosed(okImage), "releasing the slot must close DynamicTexture and its owned NativeImage");

        // 3. DynamicTexture constructor throws: NativeImage MUST be closed
        NativeImage ctorFailImage = new NativeImage(16, 16, false);
        UiTextureBackend.Failure ctorFailure = assertThrows(UiTextureBackend.Failure.class,
                () -> UiTextureUploaded.register(manager, slot, ctorFailImage, img -> {
                    throw new IllegalStateException("gl upload failed");
                }));
        assertFalse(ctorFailure.decoding());
        assertTrue(isImageClosed(ctorFailImage), "NativeImage must close when DynamicTexture creation fails");

        // 4. TextureManager#register throws: DynamicTexture (and its owned NativeImage) MUST be closed
        RecordingTextureManager failingManager = allocate(RecordingTextureManager.class);
        failingManager.registered = new HashMap<>();
        failingManager.failOnRegister = true;
        NativeImage regFailImage = new NativeImage(8, 8, false);
        TrackingDynamicTexture regFailTexture = trackingDynamicTexture(regFailImage);
        UiTextureBackend.Failure regFailure = assertThrows(UiTextureBackend.Failure.class,
                () -> UiTextureUploaded.register(failingManager, slot, regFailImage, img -> regFailTexture));
        assertFalse(regFailure.decoding());
        assertTrue(regFailTexture.closed.get(), "DynamicTexture must close when TextureManager#register fails");
        assertTrue(isImageClosed(regFailImage));
    }

    private static boolean isImageClosed(NativeImage image) throws ReflectiveOperationException {
        Field pixels = NativeImage.class.getDeclaredField("pixels");
        pixels.setAccessible(true);
        return pixels.getLong(image) == 0L;
    }

    private static TrackingDynamicTexture trackingDynamicTexture(NativeImage image) throws Exception {
        TrackingDynamicTexture texture = allocate(TrackingDynamicTexture.class);
        texture.owned = image;
        texture.closed = new AtomicBoolean();
        return texture;
    }

    private static JsxHostTree.Node find(List<JsxHostTree.Node> roots, String id) {
        for (JsxHostTree.Node node : roots) {
            if (id.equals(node.props.get("id"))) return node;
            JsxHostTree.Node nested = find(node.children, id);
            if (nested != null) return nested;
        }
        return null;
    }

    private record TooltipCall(String text, int mouseX, int mouseY, int scissorDepthAtCall, int poseDepthAtCall) { }

    private record ScissorCall(int minX, int minY, int maxX, int maxY) { }

    private static final class TrackingDynamicTexture extends DynamicTexture {
        private NativeImage owned;
        private AtomicBoolean closed;

        private TrackingDynamicTexture() {
            super(1, 1, false);
        }

        @Override
        public void close() {
            closed.set(true);
            if (owned != null) owned.close();
        }
    }

    private static final class RecordingTextureManager extends TextureManager {
        private Map<ResourceLocation, AbstractTexture> registered;
        private boolean failOnRegister;

        private RecordingTextureManager() {
            super(null);
        }

        @Override
        public void register(ResourceLocation id, AbstractTexture texture) {
            if (failOnRegister) throw new IllegalStateException("register rejected");
            registered.put(id, texture);
        }

        @Override
        public void release(ResourceLocation id) {
            AbstractTexture removed = registered.remove(id);
            if (removed != null) removed.close();
        }
    }

    private static final class RecordingFont extends Font {
        private RecordingFont() {
            super(null, false);
        }

        @Override
        public int width(String text) {
            return text.codePointCount(0, text.length()) * 6;
        }

        @Override
        public int width(FormattedText text) {
            int[] total = new int[1];
            text.visit((style, segment) -> {
                total[0] += segment.codePointCount(0, segment.length()) * 6;
                return Optional.empty();
            }, Style.EMPTY);
            return total[0];
        }
    }

    private static final class TrackingPoseStack extends PoseStack {
        private final RecordingGuiGraphics owner;

        private TrackingPoseStack(RecordingGuiGraphics owner) {
            this.owner = owner;
        }

        @Override
        public void pushPose() {
            owner.poseDepth++;
            super.pushPose();
        }

        @Override
        public void popPose() {
            super.popPose();
            owner.poseDepth--;
        }
    }

    private static final class RecordingGuiGraphics extends GuiGraphics {
        private TrackingPoseStack poseStack;
        private List<String> drawnTexts;
        private List<int[]> outlines;
        private List<TooltipCall> tooltips;
        private List<ScissorCall> scissors;
        private int scissorDepth;
        private int poseDepth;
        private int itemsDrawn;
        private int itemDecorationsDrawn;

        private RecordingGuiGraphics() {
            super(null, null);
        }

        @Override
        public PoseStack pose() {
            return poseStack;
        }

        @Override
        public void enableScissor(int minX, int minY, int maxX, int maxY) {
            scissors.add(new ScissorCall(minX, minY, maxX, maxY));
            scissorDepth++;
        }

        @Override
        public void disableScissor() {
            scissorDepth--;
        }

        @Override
        public void fill(int minX, int minY, int maxX, int maxY, int color) { }

        @Override
        public int drawString(Font font, String text, int x, int y, int color, boolean dropShadow) {
            drawnTexts.add(text);
            return x + font.width(text);
        }

        @Override
        public int drawString(Font font, Component text, int x, int y, int color, boolean dropShadow) {
            drawnTexts.add(text.getString());
            return x + font.width(text);
        }

        @Override
        public void drawCenteredString(Font font, String text, int x, int y, int color) {
            drawnTexts.add(text);
        }

        @Override
        public void renderOutline(int x, int y, int width, int height, int color) {
            outlines.add(new int[] {x, y, width, height, color});
        }

        @Override
        public void renderItem(ItemStack stack, int x, int y) {
            itemsDrawn++;
        }

        @Override
        public void renderItemDecorations(Font font, ItemStack stack, int x, int y) {
            itemDecorationsDrawn++;
        }

        @Override
        public void renderTooltip(Font font, Component text, int mouseX, int mouseY) {
            tooltips.add(new TooltipCall(text.getString(), mouseX, mouseY, scissorDepth, poseDepth));
        }

        @Override
        public void renderTooltip(Font font, ItemStack stack, int mouseX, int mouseY) {
            tooltips.add(new TooltipCall("item-tooltip", mouseX, mouseY, scissorDepth, poseDepth));
        }
    }

    private static final class LegacyFixture implements AutoCloseable {
        final Context context = Context.newBuilder("js").allowAllAccess(true).build();
        final GenerationGlobals globals = new GlobalStateStores().newGeneration(ScriptType.CLIENT, false);
        final JsxHostAdapter adapter;
        final JsxScreen screen;
        private final Field clientField;
        private final Minecraft previous;
        private final Queue<Runnable> clientTasks = new ConcurrentLinkedQueue<>();
        private Object previousSessionFactory;
        private Object previousScreenHost;
        private Screen currentScreen;
        McClientCompat.Impl dashboardScreens;

        LegacyFixture() throws Exception {
            clientField = Minecraft.class.getDeclaredField("instance");
            clientField.setAccessible(true);
            previous = (Minecraft) clientField.get(null);
            Minecraft minecraft = allocate(Minecraft.class);
            RecordingFont font = allocate(RecordingFont.class);
            setField(font, "lineHeight", 9);
            setField(minecraft, "font", font);
            setField(minecraft, "resourceManager", new ReloadableResourceManager(PackType.CLIENT_RESOURCES));
            clientField.set(null, minecraft);

            adapter = createAdapter(minecraft, font, false, 0, 0, 200, 120);
            screen = allocate(JsxScreen.class);
            setField(screen, "adapter", adapter);
            setField(screen, "minecraft", minecraft);
            setField(screen, "title", Component.literal("Legacy Fixture"));
            setField(adapter, "screen", screen);
            globals.registerUiRoot(adapter);
        }

        JsxHostAdapter regionAdapter(int x, int y, int width, int height) throws Exception {
            JsxHostAdapter region = createAdapter(Minecraft.getInstance(), Minecraft.getInstance().font,
                    true, x, y, width, height);
            globals.registerUiRoot(region);
            return region;
        }

        private JsxHostAdapter createAdapter(Minecraft minecraft, Font font, boolean regionMount,
                                             int regionX, int regionY, int width, int height) throws Exception {
            JsxHostAdapter host = allocate(JsxHostAdapter.class);
            setField(host, "minecraft", minecraft);
            setField(host, "ownerThread", Thread.currentThread());
            setField(host, "regionMount", regionMount);
            setField(host, "regionX", regionX);
            setField(host, "regionY", regionY);
            setField(host, "textLayouts", new UiTextLayoutCache());
            setField(host, "tree", new JsxHostTree());
            setField(host, "fontAdapter", new McFontAdapter(font));
            setField(host, "retainedErrors", new ArrayList<>());
            setField(host, "manager", new ScriptManager(ScriptType.CLIENT, null, null, null, null,
                    null, null, null, List.of(), null));
            setField(host, "globals", globals);
            setField(host, "lifecycle", new UiRootLifecycle(false, 0, globals));
            setField(host, "viewportWidth", width);
            setField(host, "viewportHeight", height);
            setField(host, "resources", new MinecraftUiResourceResolver(minecraft.getResourceManager(),
                    new UiTextureBackend() {
                        @Override
                        public Size upload(ResourceLocation slot, ResourceLocation resource, byte[] bytes) {
                            throw new AssertionError("No textures uploaded");
                        }

                        @Override
                        public void release(ResourceLocation slot) {
                            throw new AssertionError("No textures released");
                        }
                    }, () -> 0));
            return host;
        }

        void commitLabel(JsxHostAdapter target, Map<String, Object> props, int x, int y, int width, int height) {
            Map<String, Object> rect = Map.of("x", x, "y", y, "width", width, "height", height);
            Map<String, Object> node = Map.of("type", "label", "id", "label", "visible", true, "rect", rect,
                    "clip", rect, "overflow", Map.of("left", 0, "top", 0, "right", 0, "bottom", 0),
                    "style", props, "children", List.of(), "bindings", List.of());
            Map<String, Object> viewport = Map.of("width", 200, "height", 120, "contentWidth", 200,
                    "contentHeight", 120, "profile", 1, "designScale", 1,
                    "safeArea", Map.of("left", 0, "top", 0, "right", 0, "bottom", 0));
            String snapshot = new Gson().toJson(Map.of("rootId", "legacy-test", "viewport", viewport,
                    "nodes", List.of(node), "diagnostics", List.of()));
            target.layout(null, null, context.eval("js", "(" + snapshot + ")"));
            JsxHostAdapter.JsxHostTransaction tx = target.begin();
            Object handle = tx.create("label", "label", props);
            tx.order(null, List.of(handle));
            tx.commit(List.of(handle));
        }

        void installDashboardScreens() throws Exception {
            try {
                Platform.instance();
            } catch (IllegalStateException missing) {
                Platform.init(new IPlatform() {
                    @Override public boolean isClient() { return false; }
                    @Override public boolean isDevelopment() { return true; }
                    @Override public String getMcVersion() { return "1.21.1-test"; }
                    @Override public Path getGameDir() { return TestGameDirs.unique("legacy-dashboard"); }
                    @Override public Map<String, IModInfo> getMods() { return Map.of(); }
                    @Override public IModInfo getInfo(String id) { return null; }
                    @Override public String getLoaderId() { return "neoforge"; }
                    @Override public String getLoaderVersion() { return "0"; }
                });
            }
            for (String name : List.of("sessions", "screenHost")) {
                Field field = ErrorDashboardScreens.class.getDeclaredField(name);
                field.setAccessible(true);
                if (name.equals("sessions")) previousSessionFactory = field.get(null);
                else previousScreenHost = field.get(null);
            }
            dashboardScreens = new McClientCompat.Impl() {
                @Override public Screen currentScreen() { return currentScreen; }
                @Override public void showScreen(Screen next) {
                    Screen previousScreen = currentScreen;
                    currentScreen = next;
                    if (previousScreen != null) previousScreen.removed();
                    if (next instanceof BuiltinErrorDashboard dashboard) {
                        try {
                            setField(dashboard, "minecraft", Minecraft.getInstance());
                            setField(dashboard, "font", Minecraft.getInstance().font);
                            dashboard.width = 854;
                            dashboard.height = 499;
                            dashboard.init();
                        } catch (Exception failure) {
                            throw new AssertionError(failure);
                        }
                    }
                }
                @Override public String renderBackendDescription() { return "legacy-fixture"; }
                @Override public void addOrUpdateSystemToast(SystemToast.SystemToastId id, Component title, Component description) { }
                @Override public HoverEvent hoverEventShowText(Component text) {
                    return new HoverEvent(HoverEvent.Action.SHOW_TEXT, text);
                }
                @Override public void scheduleClientTask(Runnable task) {
                    clientTasks.add(task);
                }
                @Override public RenderTarget mainRenderTarget(Minecraft minecraft) {
                    return null;
                }
                @Override public int modShift() { return McClientCompat.get().modShift(); }
                @Override public int modControl() { return McClientCompat.get().modControl(); }
                @Override public int modAlt() { return McClientCompat.get().modAlt(); }
                @Override public int modSuper() { return McClientCompat.get().modSuper(); }
                @Override public String keyName(int key) { return McClientCompat.get().keyName(key); }
            };
        }

        void flushClientTasks() {
            Runnable task;
            while ((task = clientTasks.poll()) != null) task.run();
        }

        RecordingGuiGraphics recordingGraphics() throws Exception {
            RecordingGuiGraphics graphics = allocate(RecordingGuiGraphics.class);
            graphics.poseStack = new TrackingPoseStack(graphics);
            graphics.drawnTexts = new ArrayList<>();
            graphics.outlines = new ArrayList<>();
            graphics.tooltips = new ArrayList<>();
            graphics.scissors = new ArrayList<>();
            return graphics;
        }

        @Override
        public void close() throws ReflectiveOperationException {
            try {
                globals.close();
            } finally {
                try {
                    context.close();
                } finally {
                    try {
                        if (dashboardScreens != null) {
                            for (String name : List.of("sessions", "screenHost")) {
                                Field field = ErrorDashboardScreens.class.getDeclaredField(name);
                                field.setAccessible(true);
                                field.set(null, name.equals("sessions") ? previousSessionFactory : previousScreenHost);
                            }
                        }
                    } finally {
                        clientField.set(null, previous);
                    }
                }
            }
        }
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(target.getClass().getName() + "." + name);
    }
}
