package com.tkisor.nekojs.client.ui;

import com.google.gson.Gson;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.client.gui.ErrorDashboardActions;
import com.tkisor.nekojs.client.gui.NekoErrorDashboardScreen;
import com.tkisor.nekojs.core.error.ErrorDashboardModel;
import com.tkisor.nekojs.core.ui.BuiltinUiRuntime;
import com.tkisor.nekojs.network.ErrorSummaryDTO;
import com.tkisor.nekojs.platform.compat.McClientCompat;
import graal.graalvm.polyglot.Value;
import graal.graalvm.polyglot.proxy.ProxyExecutable;
import graal.graalvm.polyglot.proxy.ProxyObject;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import com.tkisor.nekojs.bindings.static_access.I18nJS;

/// Shared lifecycle, error-model bridge, and fallback handling for the built-in JSX error
/// dashboard. Version-specific render and input overrides live in [BuiltinErrorDashboard].
public abstract class AbstractBuiltinErrorDashboard extends Screen {
    private static final Gson JSON = new Gson();
    private final BuiltinUiRuntime.Session session;
    private final McClientCompat.Impl screens;
    private final ErrorDashboardModel data = new ErrorDashboardModel();
    private final ErrorDashboardActions actions = new ErrorDashboardActions();
    private JsxHostAdapter host;
    private Value view;
    private Value parseJson;
    private boolean disposed;
    private boolean broken;
    private String selectedId;
    private ErrorSummaryDTO verifiedError;
    private JsxHostAdapter.Clipboard clipboard;

    protected AbstractBuiltinErrorDashboard(BuiltinUiRuntime.Session session, List<ErrorSummaryDTO> errors,
                                            McClientCompat.Impl screens) {
        super(Component.translatable("nekojs.gui.dashboard.title"));
        this.session = Objects.requireNonNull(session);
        this.screens = Objects.requireNonNull(screens);
        data.update(errors);
    }

    JsxHostAdapter host() {
        return host;
    }

    @Override
    protected void init() {
        if (disposed || session.isClosed()) return;
        try {
            if (host == null) {
                host = JsxHostAdapter.builtin(session, width, height, this::fail);
                session.beforeRelease(host::dispose);
                var factory = session.errorDashboardFactory(new I18nJS());
                parseJson = session.context().eval("js", "JSON.parse");
                view = factory.execute(BuiltinUiHostBridge.host(host), bridge(), snapshot());
                host.bindRoot(view.getMember("root"));
                if (broken) throw new IllegalStateException("[NEKO-7015] Built-in error dashboard initialization failed");
                view.invokeMember("refreshLocation");
            } else {
                host.setRegion(0, 0, Math.max(1, width), Math.max(1, height));
            }
        } catch (RuntimeException failure) { fail(failure); }
    }

    public void updateErrors(List<ErrorSummaryDTO> errors) {
        if (disposed || session.isClosed()) return;
        session.requireOwner();
        data.update(errors);
        if (broken) return;
        if (view != null) {
            try { view.invokeMember("update", snapshot()); }
            catch (RuntimeException failure) { fail(failure); }
        }
    }

    private Value snapshot() { return parseJson.execute(JSON.toJson(data.visibleErrors())); }

    private ProxyObject bridge() {
        return ProxyObject.fromMap(Map.of(
                "focus", (ProxyExecutable) args -> host.focusControl(args[0].asString()),
                "copy", (ProxyExecutable) args -> copy(args[0].asString(), args[1].asBoolean()),
                "checkLocation", (ProxyExecutable) args -> { checkLocation(BuiltinUiHostBridge.nullableText(args[0])); return null; },
                "openSource", (ProxyExecutable) args -> { openSource(args[0].asString()); return null; }));
    }

    private ErrorSummaryDTO error(String id) {
        return data.visibleErrors().stream().filter(row -> row.id().equals(id)).findFirst().orElse(null);
    }

    private boolean current(ErrorSummaryDTO error) {
        return !disposed && !broken && !session.isClosed() && Objects.equals(selectedId, error.id())
                && Objects.equals(error, error(error.id()));
    }

    private void checkLocation(String id) {
        selectedId = id;
        verifiedError = null;
        long request = actions.beginLocationCheck();
        ErrorSummaryDTO error = error(id);
        if (error == null) return;
        actions.checkLocation(Minecraft.getInstance(), error, request, () -> current(error), result -> {
            verifiedError = result.available() ? error : null;
            invoke("locationResult", id, result.available(), result.key());
        });
    }

    private void openSource(String id) {
        ErrorSummaryDTO error = error(id);
        if (error == null || actions.isOpening() || !current(error) || !Objects.equals(error, verifiedError)) return;
        actions.openSource(Minecraft.getInstance(), error, () -> current(error), result -> {
            invoke("openResult", id, result.accepted(), result.lineRequested(), result.reasonKey());
            checkLocation(id);
        });
    }

    private boolean copy(String id, boolean full) {
        ErrorSummaryDTO error = error(id);
        if (error == null || disposed || session.isClosed()) return false;
        String original = full ? error.fullDetails() : error.path();
        return clipboard == null
                ? ErrorDashboardActions.copyVerified(Minecraft.getInstance(), original)
                : ErrorDashboardActions.copyVerified(original, clipboard::write, clipboard::read);
    }

    void clipboard(JsxHostAdapter.Clipboard clipboard) { this.clipboard = Objects.requireNonNull(clipboard); }

    private void invoke(String method, Object... args) {
        if (disposed || broken || session.isClosed()) return;
        try { view.invokeMember(method, args); }
        catch (RuntimeException failure) { fail(failure); }
    }

    private void fail(RuntimeException failure) {
        if (disposed || broken || session.isClosed()) return;
        broken = true;
        NekoJS.LOGGER.warn("[NEKO-7015] Built-in error dashboard failed; native fallback requested", failure);
        screens.scheduleClientTask(() -> {
            if (!disposed && !session.isClosed() && screens.currentScreen() == this) {
                screens.showScreen(NekoErrorDashboardScreen.create(data.visibleErrors()));
            }
        });
    }

    private boolean route(BooleanSupplier action) {
        if (disposed || host == null) return false;
        if (session.isClosed()) { onClose(); return true; }
        if (broken) return false;
        try {
            boolean handled = action.getAsBoolean();
            if (host.isDisposed()) onClose();
            return handled;
        } catch (RuntimeException failure) { fail(failure); return true; }
    }

    protected final void renderDashboard(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        route(() -> { host.render(graphics, mouseX, mouseY); return true; });
    }

    protected final boolean handleClick(double mouseX, double mouseY, int button, int modifiers) {
        return route(() -> host.dispatchAt(mouseX, mouseY, "click", button, modifiers));
    }

    protected final boolean handleDrag(double mouseX, double mouseY, int button) {
        return route(() -> host.dispatchDrag(mouseX, mouseY, button));
    }

    protected final boolean handleRelease(double mouseX, double mouseY, int button) {
        return route(() -> host.dispatchRelease(mouseX, mouseY, button));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return route(() -> host.dispatchScroll(mouseX, mouseY, scrollX, scrollY));
    }

    protected final boolean handleKeyPressed(int key, int modifiers) {
        return handleKeyPressed(key, McClientCompat.get().defaultShortcutKey(key), modifiers);
    }

    protected final boolean handleKeyPressed(int key, int shortcutKey, int modifiers) {
        return route(() -> (key == InputConstants.KEY_ESCAPE
                && view != null && view.hasMember("escape") && view.invokeMember("escape").asBoolean())
                || host.key(key, shortcutKey, modifiers));
    }

    protected final boolean handleCharTyped(int codepoint) {
        if (view == null) return false;
        return route(() -> view.invokeMember("textInput", codepoint, host.inputFocused()).asBoolean()
                || host.textInput(codepoint));
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public Component getNarrationMessage() {
        return host == null || disposed || session.isClosed() ? title : Component.literal(host.narration());
    }

    @Override
    public void onClose() {
        if (screens.currentScreen() == this) screens.showScreen(null);
    }

    @Override
    public void removed() {
        if (disposed) return;
        disposed = true;
        actions.cancelPending();
        try { session.close(); }
        finally { super.removed(); }
    }
}
