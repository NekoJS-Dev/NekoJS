package com.tkisor.nekojs.client.ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.tkisor.nekojs.api.ui.TextLayout;
import com.tkisor.nekojs.api.ui.UiControlAppearance;
import com.tkisor.nekojs.api.ui.VisualSpec;
import com.tkisor.nekojs.wrapper.client.McFontAdapter;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;

/** Retained host nodes, prepared visual references, and an atomic reconciliation transaction. */
final class JsxHostTree {
    private Map<Long, Node> nodes = new LinkedHashMap<>();
    private List<Node> roots = List.of();
    private long nextIdentity = 1;
    private Long capturedIdentity;
    private int capturedButton;
    private String capturedType;

    List<Node> roots() { return roots; }

    Node retained(long identity) { return retained(roots, identity); }

    Node retained(Node expected) {
        return expected == null ? null : retained(roots, expected.identity);
    }

    private Node retained(List<Node> values, long identity) {
        for (Node node : values) {
            if (!node.isVisible()) continue;
            if (node.identity == identity) return Boolean.TRUE.equals(node.props.get("disabled")) ? null : node;
            Node nested = retained(node.children, identity);
            if (nested != null) return nested;
        }
        return null;
    }

    void capture(Node node, int button) {
        cancelCapture();
        if (!nodes.containsKey(node.identity)) return;
        capturedIdentity = node.identity;
        capturedButton = button;
        capturedType = node.type;
        nodes.get(node.identity).pressed = true;
    }

    Node captured(int button) {
        if (capturedIdentity == null || capturedButton != button) return null;
        Node captured = retained(nodes.get(capturedIdentity));
        if (captured == null || !captured.type.equals(capturedType)) {
            cancelCapture();
            return null;
        }
        return captured;
    }

    Node releaseCapture(int button) {
        Node captured = captured(button);
        if (captured == null) return null;
        cancelCapture();
        return captured;
    }

    void cancelCapture() {
        if (capturedIdentity != null) {
            Node captured = nodes.get(capturedIdentity);
            if (captured != null) captured.pressed = false;
        }
        capturedIdentity = null;
    }

    void clear() {
        cancelCapture();
        nodes = new LinkedHashMap<>();
        roots = List.of();
    }

    void close(Runnable closeRoot) {
        closeRoot.run();
        clear();
    }

    Transaction begin() { return new Transaction(); }

    final class Transaction {
        private final Map<Long, Node> staged = new LinkedHashMap<>();
        private List<Node> stagedRoots = new ArrayList<>();
        private boolean finished;

        private Transaction() {
            for (Node node : nodes.values()) staged.put(node.identity, node.copy());
            for (Node node : nodes.values()) {
                Node copy = staged.get(node.identity);
                for (Node child : node.children) copy.children.add(staged.get(child.identity));
            }
            for (Node node : roots) stagedRoots.add(staged.get(node.identity));
        }

        Object create(String type, String key, Map<String, Object> props) {
            requireOpen();
            Node node = new Node(nextIdentity++, type, key, new LinkedHashMap<>(props));
            staged.put(node.identity, node);
            return node;
        }

        void update(Object handle, String type, String key, Map<String, Object> props) {
            requireOpen();
            Node node = node(handle);
            node.type = type;
            node.key = key;
            Object previousOffset = node.props.get("scrollOffset");
            node.props = new LinkedHashMap<>(props);
            if ("scroll".equals(type) && !node.props.containsKey("scrollOffset") && previousOffset != null) {
                node.props.put("scrollOffset", previousOffset);
            }
            if ("input".equals(type) && node.props.containsKey("value")) {
                node.setInputValue(text(node.props.get("value")));
            }
            node.configureAppearance();
            if ("dialog".equals(type)) JsxModalScope.validate(node.props);
            JsxWorkspaceScope.validateProps(type, node.props);
            if ("slider".equals(type)) node.configureSlider();
        }

        void itemVisual(Object handle, JsxItemVisual.Resolved visual) {
            requireOpen();
            node(handle).itemVisual = visual;
        }

        void order(Object parent, List<?> children) {
            requireOpen();
            List<Node> ordered = new ArrayList<>();
            for (Object child : children) ordered.add(node(child));
            if (parent == null) stagedRoots = ordered;
            else node(parent).children = ordered;
        }

        void remove(Object handle) {
            requireOpen();
            Node node = node(handle);
            node.removed = true;
            staged.remove(node.identity);
            for (Node candidate : staged.values()) candidate.children.remove(node);
            stagedRoots.remove(node);
        }

        void commit(List<?> requestedRoots) {
            commit(requestedRoots, ignored -> { });
        }

        void commit(List<?> requestedRoots, Consumer<List<Node>> beforePublish) {
            requireOpen();
            List<Node> ordered = new ArrayList<>();
            for (Object root : requestedRoots) ordered.add(node(root));
            if (!ordered.equals(stagedRoots)) throw new IllegalStateException("JSX host root order was not staged");
            List<Node> candidate = List.copyOf(stagedRoots);
            JsxWorkspaceScope.validateTree(candidate);
            beforePublish.accept(candidate);
            nodes = staged;
            roots = candidate;
            captured(capturedButton);
            finished = true;
        }

        void rollback() { finished = true; }

        private Node node(Object handle) {
            if (handle instanceof Node candidate && staged.get(candidate.identity) == candidate) return candidate;
            if (handle instanceof Node candidate && staged.containsKey(candidate.identity)) return staged.get(candidate.identity);
            throw new IllegalArgumentException("Unknown JSX host node handle");
        }

        private void requireOpen() {
            if (finished) throw new IllegalStateException("JSX host transaction is closed");
        }
    }

    static final class Node {
        final long identity;
        String type;
        String key;
        Map<String, Object> props;
        List<Node> children = new ArrayList<>();
        String inputValue;
        int inputScroll;
        double sliderValue;
        SliderRange sliderRange;
        UiControlAppearance appearance;
        int cursor;
        int selectionStart;
        int selectionEnd;
        boolean focused;
        boolean pressed;
        boolean removed;
        int x;
        int y;
        int width;
        int height;
        int clipX;
        int clipY;
        int clipWidth;
        int clipHeight;
        boolean hasClip;
        double scrollRange;
        VisualSpec visual;
        JsxItemVisual.Resolved itemVisual;
        UiTextureBlitPlan texturePlan;
        UiBoxPaintPlan boxPlan;
        TextLayout textLayout;
        McFontAdapter textFont;
        double textScale = 1;
        double coordinateScale = 1;

        Node(long identity, String type, String key, Map<String, Object> props) {
            this.identity = identity;
            this.type = type;
            this.key = key;
            this.props = props;
            this.inputValue = "input".equals(type) ? text(props.get("value")) : null;
            this.cursor = this.inputValue == null ? 0 : this.inputValue.length();
            this.selectionStart = this.cursor;
            this.selectionEnd = this.cursor;
            configureAppearance();
            if ("dialog".equals(type)) JsxModalScope.validate(props);
            JsxWorkspaceScope.validateProps(type, props);
            if ("slider".equals(type)) configureSlider();
        }

        private void configureAppearance() {
            if (props.containsKey("appearance") && props.get("appearance") == null) {
                throw new IllegalArgumentException("[NEKO-7008] appearance invalid: expected a map");
            }
            appearance = UiControlAppearance.parse(props.get("appearance"));
        }

        void configureSlider() {
            sliderRange = SliderRange.parse(props);
            sliderValue = SliderRange.finite(props, "value", 0);
            if (sliderValue < sliderRange.min || sliderValue > sliderRange.max) {
                throw new IllegalArgumentException("[NEKO-7011] Slider value must be within min and max");
            }
        }

        boolean updateSlider(double value, boolean snap) {
            if (Double.isNaN(value)) return false;
            double next = Math.max(sliderRange.min, Math.min(sliderRange.max, value));
            if (snap && next > sliderRange.min && next < sliderRange.max) {
                double units = Math.floor((next - sliderRange.min) / sliderRange.step + 0.5);
                double offset = Math.min(sliderRange.max - sliderRange.min, units * sliderRange.step);
                next = Math.max(sliderRange.min, Math.min(sliderRange.max, sliderRange.min + offset));
            }
            if (next == sliderValue) return false;
            sliderValue = next;
            props.put("value", next);
            return true;
        }

        int controlWidth() { return (int) Math.round(width / coordinateScale); }

        double sliderAt(double mouseX) {
            double ratio = Math.max(0, Math.min(1,
                    ((mouseX - x) / coordinateScale - 4) / Math.max(1, controlWidth() - 8)));
            if (ratio <= 0) return sliderRange.min;
            if (ratio >= 1) return sliderRange.max;
            return sliderRange.min + ratio * (sliderRange.max - sliderRange.min);
        }

        void followInputCursor(ToIntFunction<String> measure) {
            int viewport = Math.max(0, controlWidth() - 9);
            int caret = measure.applyAsInt(inputValue.substring(0, cursor));
            if (caret < inputScroll) inputScroll = caret;
            else if (caret > (long) inputScroll + viewport) inputScroll = Math.max(0, caret - viewport);
            int maximum = Math.max(0, measure.applyAsInt(inputValue) - viewport);
            inputScroll = Math.max(0, Math.min(inputScroll, maximum));
        }

        boolean hasSelection() { return selectionStart != selectionEnd; }

        int selectionStart() { return Math.min(selectionStart, selectionEnd); }

        int selectionEnd() { return Math.max(selectionStart, selectionEnd); }

        void collapseSelection(int position) {
            cursor = Math.max(0, Math.min(position, inputValue.length()));
            if (cursor > 0 && cursor < inputValue.length()
                    && Character.isHighSurrogate(inputValue.charAt(cursor - 1))
                    && Character.isLowSurrogate(inputValue.charAt(cursor))) cursor--;
            selectionStart = cursor;
            selectionEnd = cursor;
        }

        void replaceSelection(String replacement) {
            int start = selectionStart();
            int end = selectionEnd();
            inputValue = inputValue.substring(0, start) + replacement + inputValue.substring(end);
            cursor = start + replacement.length();
            selectionStart = cursor;
            selectionEnd = cursor;
        }

        boolean deleteBackward() {
            if (hasSelection()) {
                replaceSelection("");
                return true;
            }
            if (cursor <= 0) return false;
            int previous = inputValue.offsetByCodePoints(cursor, -1);
            inputValue = inputValue.substring(0, previous) + inputValue.substring(cursor);
            collapseSelection(previous);
            return true;
        }

        boolean deleteForward() {
            if (hasSelection()) {
                replaceSelection("");
                return true;
            }
            if (cursor >= inputValue.length()) return false;
            int next = inputValue.offsetByCodePoints(cursor, 1);
            inputValue = inputValue.substring(0, cursor) + inputValue.substring(next);
            collapseSelection(cursor);
            return true;
        }

        void setInputValue(String value) {
            if (value.equals(inputValue)) return;
            inputValue = value;
            collapseSelection(Math.min(cursor, value.length()));
        }

        void moveCursor(int position, boolean selecting) {
            int target = Math.max(0, Math.min(position, inputValue.length()));
            if (target > 0 && target < inputValue.length()
                    && Character.isLowSurrogate(inputValue.charAt(target))) target--;
            cursor = target;
            if (selecting) selectionEnd = cursor;
            else collapseSelection(cursor);
        }

        void selectAll() {
            selectionStart = 0;
            selectionEnd = inputValue.length();
            cursor = selectionEnd;
        }

        void insertText(String value, int maxLength) {
            StringBuilder filtered = new StringBuilder();
            value.codePoints().filter(codepoint -> !Character.isISOControl(codepoint)
                    && !(codepoint >= Character.MIN_SURROGATE && codepoint <= Character.MAX_SURROGATE))
                    .forEach(filtered::appendCodePoint);
            value = filtered.toString();
            if (value.isEmpty()) return;
            int start = selectionStart();
            int end = selectionEnd();
            int retainedLength = inputValue.codePointCount(0, start)
                    + inputValue.codePointCount(end, inputValue.length());
            int capacity = Math.max(0, maxLength - retainedLength);
            int accepted = Math.min(capacity, value.codePointCount(0, value.length()));
            if (accepted == 0 && !hasSelection()) return;
            replaceSelection(value.substring(0, value.offsetByCodePoints(0, accepted)));
        }

        void updateScrollRange(double range) {
            scrollRange = Math.max(0, range);
            Object offset = props.get("scrollOffset");
            double previous = offset instanceof Number number ? number.doubleValue() : 0;
            double next = Math.max(0, Math.min(previous, scrollRange));
            props.put("scrollOffset", next);
            int displacement = (int) previous - (int) next;
            for (Node child : children) child.translateVertically(displacement);
        }

        private void translateVertically(int displacement) {
            y += displacement;
            for (Node child : children) child.translateVertically(displacement);
        }

        private Node(Node source) {
            this.identity = source.identity;
            this.type = source.type;
            this.key = source.key;
            this.props = new LinkedHashMap<>(source.props);
            this.inputValue = source.inputValue;
            this.inputScroll = source.inputScroll;
            this.sliderValue = source.sliderValue;
            this.sliderRange = source.sliderRange;
            this.appearance = source.appearance;
            this.cursor = source.cursor;
            this.selectionStart = source.selectionStart;
            this.selectionEnd = source.selectionEnd;
            this.focused = source.focused;
            this.pressed = source.pressed;
            this.removed = source.removed;
            this.x = source.x;
            this.y = source.y;
            this.width = source.width;
            this.height = source.height;
            this.clipX = source.clipX;
            this.clipY = source.clipY;
            this.clipWidth = source.clipWidth;
            this.clipHeight = source.clipHeight;
            this.hasClip = source.hasClip;
            this.scrollRange = source.scrollRange;
            this.visual = source.visual;
            this.itemVisual = source.itemVisual;
            this.texturePlan = source.texturePlan;
            this.boxPlan = source.boxPlan;
            this.textLayout = source.textLayout;
            this.textFont = source.textFont;
            this.textScale = source.textScale;
            this.coordinateScale = source.coordinateScale;
        }

        boolean isVisible() {
            return !removed && !Boolean.FALSE.equals(props.get("visible"));
        }

        boolean isEnabled() {
            return isVisible() && !Boolean.TRUE.equals(props.get("disabled"));
        }

        boolean isFocusable() {
            return "button".equals(type) || "input".equals(type) || "slider".equals(type);
        }

        boolean withinBounds(double px, double py) {
            return px >= x && py >= y && px < (double) x + width && py < (double) y + height;
        }

        boolean withinClip(double px, double py) {
            return !hasClip || px >= clipX && py >= clipY
                    && px < (double) clipX + clipWidth && py < (double) clipY + clipHeight;
        }

        boolean containsPoint(double px, double py) {
            return withinBounds(px, py) && withinClip(px, py);
        }

        Node copy() {
            return new Node(this);
        }
    }

    record SliderRange(double min, double max, double step) {
        static SliderRange parse(Map<String, Object> props) {
            double min = finite(props, "min", 0);
            double max = finite(props, "max", 100);
            double step = finite(props, "step", 1);
            double span = max - min;
            if (!(min < max) || step <= 0 || !Double.isFinite(span) || !Double.isFinite(span / step)) {
                throw new IllegalArgumentException("[NEKO-7011] Slider requires min < max, step > 0 and a finite span and step ratio");
            }
            return new SliderRange(min, max, step);
        }

        static double finite(Map<String, Object> props, String key, double fallback) {
            if (!props.containsKey(key)) return fallback;
            Object raw = props.get(key);
            if (!(raw instanceof Number number) || !Double.isFinite(number.doubleValue())) {
                throw new IllegalArgumentException("[NEKO-7011] Slider " + key + " must be a finite number");
            }
            return number.doubleValue();
        }
    }

    private static String text(Object value) { return value == null ? "" : String.valueOf(value); }
}
