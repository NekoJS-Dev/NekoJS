//? if >=26 {
package com.tkisor.nekojs.client.ui;

import com.mojang.blaze3d.platform.InputConstants;
import com.google.gson.Gson;
import graal.graalvm.polyglot.Engine;
import com.tkisor.nekojs.core.NekoSharedHostAccess;
import com.tkisor.nekojs.core.module.LanguagePipelineSelection;
import com.tkisor.nekojs.core.ui.BuiltinUiRuntime;
import com.tkisor.nekojs.network.ErrorSummaryDTO;
import graal.graalvm.polyglot.Value;
import graal.graalvm.polyglot.proxy.ProxyExecutable;
import graal.graalvm.polyglot.proxy.ProxyObject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import com.tkisor.nekojs.bindings.static_access.I18nJS;
import com.tkisor.nekojs.client.gui.AbstractErrorDashboardScreen;
import com.tkisor.nekojs.client.gui.ErrorDashboardScreens;
import com.tkisor.nekojs.client.gui.NekoErrorDashboardScreen;
import com.tkisor.nekojs.core.error.ErrorDashboardModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;

import static org.junit.jupiter.api.Assertions.*;

class NativeBuiltinErrorDashboardTest {
    private static final Gson JSON = new Gson();

    @Test
    void responsiveLogicalLayoutAdaptsAcrossSplitCompactAndTinyViewports() throws Exception {
        try (NativeUiScreenFixture fixture = new NativeUiScreenFixture();
             Engine engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
             BuiltinUiRuntime runtime = new BuiltinUiRuntime(engine, new NekoSharedHostAccess(List.of()).get(),
                     LanguagePipelineSelection.bundled());
             var session = runtime.open(Runnable::run)) {
            fixture.prepareBuiltinHost();
            JsxHostAdapter host = JsxHostAdapter.builtin(session, 854, 499, failure -> fail(failure));
            session.beforeRelease(host::dispose);
            String indentedRaw = "环境: SERVER\n脚本: server_scripts/a.js\n\n>> 异常代码片段 (行 14, 列 5):\n   13 | const x = 1;\n > 14 |     boom();\n      |     ^\n";
            List<ErrorSummaryDTO> twoErrors = List.of(
                    new ErrorSummaryDTO("a", "server_scripts/a.js", 14, 1, "Error A", indentedRaw),
                    new ErrorSummaryDTO("b", "server_scripts/b.js", 3, 2, "Error B", "body B"));
            Value parse = session.context().eval("js", "JSON.parse");
            Value factory = session.errorDashboardFactory(new I18nJS());
            Value view = factory.execute(BuiltinUiHostBridge.host(host), bridge(new AtomicReference<>(twoErrors),
                    new AtomicReference<>(), new ArrayList<>()), parse.execute(JSON.toJson(twoErrors)));
            host.bindRoot(view.getMember("root"));

            for (int[] size : new int[][] { {480, 270}, {640, 360}, {854, 499}, {1280, 720} }) {
                host.resize(size[0], size[1]);
                var sidebar = find(host.roots(), "dashboard-sidebar");
                assertNotNull(sidebar, "split sidebar at " + size[0] + "x" + size[1]);
                assertNotNull(find(host.roots(), "dashboard-detail-pane"), "split detail at " + size[0] + "x" + size[1]);
                assertTrue(sidebar.width >= 158 && sidebar.width <= 248);
                assertNull(find(host.roots(), "dashboard-back"));
            }

            var rawNode = find(host.roots(), "dashboard-raw-text");
            assertNotNull(rawNode);
            assertTrue(rawNode.textLayout.lines().contains(""));
            assertTrue(rawNode.textLayout.lines().stream().anyMatch(line -> line.startsWith(" > 14 |     boom()")));

            for (int[] size : new int[][] { {427, 240}, {320, 180} }) {
                host.resize(size[0], size[1]);
                assertNotNull(find(host.roots(), "dashboard-sidebar"), "compact list at " + size[0] + "x" + size[1]);
                assertNull(find(host.roots(), "dashboard-detail-pane"), "compact hides detail until selected");
            }

            var rowA = find(host.roots(), "dashboard-row:a");
            assertNotNull(rowA);
            assertTrue(host.dispatchAt(rowA.x + 2, rowA.y + 2, "click", InputConstants.MOUSE_BUTTON_LEFT, 0));
            assertNull(find(host.roots(), "dashboard-sidebar"));
            assertNotNull(find(host.roots(), "dashboard-detail-pane"));
            assertNotNull(find(host.roots(), "dashboard-back"));
            assertTrue(view.invokeMember("escape").asBoolean(), "first escape returns to compact list");
            assertNotNull(find(host.roots(), "dashboard-sidebar"));
            assertNull(find(host.roots(), "dashboard-detail-pane"));
            assertFalse(view.invokeMember("escape").asBoolean(), "escape on list lets screen close");

            // Single error opens directly in detail mode on compact viewports.
            JsxHostAdapter compactHost = JsxHostAdapter.builtin(session, 427, 240, failure -> fail(failure));
            session.beforeRelease(compactHost::dispose);
            List<ErrorSummaryDTO> singleError = List.of(twoErrors.getFirst());
            Value compactView = factory.execute(BuiltinUiHostBridge.host(compactHost), bridge(new AtomicReference<>(singleError),
                    new AtomicReference<>(), new ArrayList<>()), parse.execute(JSON.toJson(singleError)));
            compactHost.bindRoot(compactView.getMember("root"));
            assertNotNull(find(compactHost.roots(), "dashboard-back"));
            assertEquals("Error A", find(compactHost.roots(), "dashboard-message").props.get("text"));
        }
    }

    @Test
    void realScreenRoutingCopiesOriginalDataAndDoesNotReopenAfterClose() throws Exception {
        try (NativeUiScreenFixture fixture = new NativeUiScreenFixture();
             Engine engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
             BuiltinUiRuntime runtime = new BuiltinUiRuntime(engine, new NekoSharedHostAccess(List.of()).get(),
                     LanguagePipelineSelection.bundled())) {
            fixture.installDashboardScreens();
            AtomicReference<BuiltinUiRuntime.Session> session = new AtomicReference<>();
            ErrorDashboardScreens.install(() -> {
                var created = runtime.open(Minecraft.getInstance()::schedule);
                session.set(created); return created;
            }, fixture.dashboardScreens);
            String raw = "original\r\n\t§a\0literal";
            var errors = List.of(new ErrorSummaryDTO("real", "server_scripts/real.js", 1, 1, "Real error", raw));
            ErrorDashboardScreens.showOrUpdate(errors, true);
            assertInstanceOf(BuiltinErrorDashboard.class, fixture.dashboardScreens.currentScreen());
            var screen = (BuiltinErrorDashboard) fixture.dashboardScreens.currentScreen();
            var host = host(screen);
            assertFalse(host.roots().isEmpty());
            AtomicReference<String> copied = new AtomicReference<>();
            screen.clipboard(new JsxHostAdapter.Clipboard() {
                public String read() { return copied.get(); }
                public void write(String value) { copied.set(value); }
            });
            var button = find(host.roots(), "dashboard-copy-full");
            assertTrue(host.dispatchAt(button.x + 2, button.y + 2, "click", InputConstants.MOUSE_BUTTON_LEFT, 0));
            assertEquals(raw, copied.get());
            screen.clipboard(new JsxHostAdapter.Clipboard() {
                public String read() { return "not confirmed"; }
                public void write(String value) { }
            });
            host.dispatchAt(button.x + 2, button.y + 2, "click", InputConstants.MOUSE_BUTTON_LEFT, 0);
            assertNotNull(find(host.roots(), "dashboard-dialog"));
            screen.keyPressed(NativeUiScreenFixture.keyEvent(InputConstants.KEY_ESCAPE, 0, 0));
            assertNull(find(host.roots(), "dashboard-dialog"));
            assertSame(screen, fixture.dashboardScreens.currentScreen());
            screen.onClose();
            assertNull(fixture.dashboardScreens.currentScreen());
            assertTrue(session.get().isClosed());
            assertTrue(host.roots().isEmpty());
            ErrorDashboardScreens.showOrUpdate(errors, false);
            assertNull(fixture.dashboardScreens.currentScreen());
            fixture.flushClientTasks();
            assertNull(fixture.dashboardScreens.currentScreen());
            ErrorDashboardScreens.showOrUpdate(List.of(), false);
            assertNull(fixture.dashboardScreens.currentScreen());
            ErrorDashboardScreens.showOrUpdate(List.of(), true);
            var emptyScreen = assertInstanceOf(BuiltinErrorDashboard.class, fixture.dashboardScreens.currentScreen());
            var emptyHost = host(emptyScreen);
            assertNotNull(find(emptyHost.roots(), "dashboard-empty"));
            assertNotNull(find(emptyHost.roots(), "dashboard-search"));
            assertNull(find(emptyHost.roots(), "dashboard-copy-full"));
            emptyScreen.keyPressed(NativeUiScreenFixture.keyEvent(InputConstants.KEY_ESCAPE, 0, 0));
            fixture.flushClientTasks();
            assertNull(fixture.dashboardScreens.currentScreen());
            assertTrue(session.get().isClosed());
        }
    }

    @Test
    void aBrokenGuestFallsBackOnceAndRootShutdownJustClosesTheScreen() throws Exception {
        try (NativeUiScreenFixture fixture = new NativeUiScreenFixture();
             Engine engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
             BuiltinUiRuntime runtime = new BuiltinUiRuntime(engine, new NekoSharedHostAccess(List.of()).get(),
                     LanguagePipelineSelection.bundled())) {
            fixture.installDashboardScreens();
            AtomicReference<BuiltinUiRuntime.Session> session = new AtomicReference<>();
            ErrorDashboardScreens.install(() -> {
                var created = runtime.open(Minecraft.getInstance()::schedule);
                session.set(created); return created;
            }, fixture.dashboardScreens);
            var errors = List.of(new ErrorSummaryDTO("failure", "virtual", -1, 1, "Error", "Original"));
            ErrorDashboardScreens.showOrUpdate(errors, true);
            var screen = (BuiltinErrorDashboard) fixture.dashboardScreens.currentScreen();
            var host = host(screen);
            session.get().context().close(true);
            var button = find(host.roots(), "dashboard-copy-full");
            host.dispatchAt(button.x + 2, button.y + 2, "click", InputConstants.MOUSE_BUTTON_LEFT, 0);
            ErrorDashboardScreens.showOrUpdate(
                    List.of(new ErrorSummaryDTO("latest", "virtual", -1, 2, "Latest error", "Latest details")), false);
            fixture.flushClientTasks();
            var fallback = fixture.dashboardScreens.currentScreen();
            assertInstanceOf(NekoErrorDashboardScreen.class, fallback);
            var modelField = AbstractErrorDashboardScreen.class.getDeclaredField("model");
            modelField.setAccessible(true);
            var fallbackModel = (ErrorDashboardModel) modelField.get(fallback);
            assertEquals("Latest details", fallbackModel.visibleErrors().getFirst().fullDetails());
            assertTrue(session.get().isClosed());
            assertTrue(host.roots().isEmpty());
            ErrorDashboardScreens.showOrUpdate(List.of(), false);
            assertSame(fallback, fixture.dashboardScreens.currentScreen());
            fixture.dashboardScreens.showScreen(null);
            ErrorDashboardScreens.showOrUpdate(errors, true);
            var next = (BuiltinErrorDashboard) fixture.dashboardScreens.currentScreen();
            runtime.close();
            next.mouseScrolled(2, 2, 0, -1);
            fixture.flushClientTasks();
            assertNull(fixture.dashboardScreens.currentScreen());
        }
    }

    @Test
    void productionFactoryUsesRealHostAndRetainsSearchSelectionAndScrollOnSnapshotUpdate() throws Exception {
        try (NativeUiScreenFixture fixture = new NativeUiScreenFixture();
             Engine engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
             BuiltinUiRuntime runtime = new BuiltinUiRuntime(engine, new NekoSharedHostAccess(List.of()).get(),
                     LanguagePipelineSelection.bundled());
             var session = runtime.open(Runnable::run)) {
            fixture.prepareBuiltinHost();
            List<RuntimeException> failures = new ArrayList<>();
            JsxHostAdapter host = JsxHostAdapter.builtin(session, 854, 499, failures::add);
            session.beforeRelease(host::dispose);
            AtomicReference<String> copied = new AtomicReference<>();
            List<String> actions = new ArrayList<>();
            String raw = "Original snapshot\n" + "Raw detail\n".repeat(160) + "    at lastFrame (a.js:42)";
            AtomicReference<List<ErrorSummaryDTO>> errors = new AtomicReference<>(List.of(
                    new ErrorSummaryDTO("a", "server_scripts/a.js", 42, 1, "Error A", raw),
                    new ErrorSummaryDTO("b", "server_scripts/b.js", 3, 2, "Error B", "body B")));
            var factory = session.errorDashboardFactory(new I18nJS());
            Value parse = session.context().eval("js", "JSON.parse");
            Value view = factory.execute(BuiltinUiHostBridge.host(host), bridge(errors, copied, actions), parse.execute(JSON.toJson(errors.get())));
            host.bindRoot(view.getMember("root"));
            assertTrue(failures.isEmpty(), failures::toString);
            assertNotNull(find(host.roots(), "dashboard-sidebar"));
            assertNull(find(host.roots(), "dashboard-prototype-controls"));
            assertEquals("Error A", find(host.roots(), "dashboard-message").props.get("text"));
            view.getMember("root").invokeMember("dispatch", "dashboard-search", "change", ProxyObject.fromMap(Map.of("value", "a.js")));
            var detailScroll = find(host.roots(), "dashboard-detail-scroll");
            assertTrue(host.dispatchScroll(detailScroll.x + 2, detailScroll.y + 2, -2));
            double before = ((Number) find(host.roots(), "dashboard-detail-scroll").props.get("scrollOffset")).doubleValue();
            assertTrue(before > 0);
            errors.set(List.of(new ErrorSummaryDTO("a", "server_scripts/a.js", 42, 4, "Updated A", raw)));
            view.invokeMember("update", parse.execute(JSON.toJson(errors.get())));
            assertEquals("a.js", find(host.roots(), "dashboard-search").inputValue);
            assertEquals("Updated A", find(host.roots(), "dashboard-message").props.get("text"));
            assertEquals(before, ((Number) find(host.roots(), "dashboard-detail-scroll").props.get("scrollOffset")).doubleValue(), 0.000001);
            view.getMember("root").invokeMember("dispatch", "dashboard-copy-full", "click", ProxyObject.fromMap(Map.of("button", 0)));
            assertEquals(raw, copied.get());
            view.invokeMember("locationResult", "a", true, "location_ready");
            view.getMember("root").invokeMember("dispatch", "dashboard-locate", "click", ProxyObject.fromMap(Map.of("button", 0)));
            view.getMember("root").invokeMember("dispatch", "dashboard-locate", "click", ProxyObject.fromMap(Map.of("button", 0)));
            assertEquals(1, actions.stream().filter("open:a"::equals).count());
            host.resize(640, 360);
            assertEquals(640, host.roots().getFirst().width);
            assertEquals(211, find(host.roots(), "dashboard-sidebar").width);
            assertEquals("a.js", find(host.roots(), "dashboard-search").inputValue);
            host.resize(427, 250);
            assertEquals(427, host.roots().getFirst().width);
            assertNotNull(find(host.roots(), "dashboard-back"));
            fixture.globals.close();
            assertFalse(session.isClosed(), "user generation cleanup must not own the bundled UI");
            assertTrue(fixture.paintHost(host).stream().anyMatch(draw -> draw.text().contains("Updated A")));
            session.close();
            assertTrue(host.roots().isEmpty());
            assertThrows(IllegalStateException.class, () -> host.dispatchScroll(5, 5, -1));
            assertTrue(failures.isEmpty(), failures::toString);
        }
    }

    private static ProxyObject bridge(AtomicReference<List<ErrorSummaryDTO>> errors,
            AtomicReference<String> copied, List<String> actions) {
        return ProxyObject.fromMap(Map.of(
                "translate", (ProxyExecutable) args -> args[0].asString(),
                "checkLocation", (ProxyExecutable) args -> { actions.add("check:" + args[0]); return null; },
                "openSource", (ProxyExecutable) args -> { actions.add("open:" + args[0].asString()); return null; },
                "copy", (ProxyExecutable) args -> {
                    var error = errors.get().stream().filter(row -> row.id().equals(args[0].asString())).findFirst().orElseThrow();
                    copied.set(args[1].asBoolean() ? error.fullDetails() : error.path()); return true;
                }));
    }

    private static JsxHostTree.Node find(List<JsxHostTree.Node> roots, String id) {
        for (JsxHostTree.Node node : roots) {
            if (id.equals(node.props.get("id"))) return node;
            var found = find(node.children, id);
            if (found != null) return found;
        }
        return null;
    }

    private static JsxHostAdapter host(BuiltinErrorDashboard screen) {
        return screen.host();
    }
}
//?}
