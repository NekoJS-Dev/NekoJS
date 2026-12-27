package com.tkisor.nekojs.api.ui;

import graal.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InspectorSnapshotsTest {
    private static InspectorSnapshot read(Object style) {
        var edges = Map.of("left", 0, "top", 0, "right", 0, "bottom", 0);
        var rect = Map.of("x", 0, "y", 0, "width", 80, "height", 12);
        var viewport = Map.of("width", 80, "height", 12, "safeArea", edges,
                "contentWidth", 80, "contentHeight", 12, "profile", 1, "designScale", 1);
        var node = Map.of("type", "label", "style", style, "rect", rect, "clip", rect,
                "overflow", edges, "children", List.of());
        return InspectorSnapshots.read("panel", "test", Map.of("viewport", viewport, "nodes", List.of(node)));
    }

    @Test
    void nestedStyleCollectionsAreDetachedAndReadOnly() {
        var palette = new LinkedHashMap<>(Map.of("tone", "copper"));
        var align = new ArrayList<>(List.of("left"));
        var style = new LinkedHashMap<String, Object>();
        style.put("font", "primary");
        style.put("palette", palette);
        style.put("align", align);
        var snapshot = read(style);
        String original = InspectorSnapshots.canonical(snapshot);
        style.put("font", "changed");
        palette.put("tone", "cyan");
        align.set(0, "right");
        assertEquals(original, InspectorSnapshots.canonical(snapshot));
        assertNotEquals(original, InspectorSnapshots.canonical(read(style)));
        var frozen = snapshot.nodes().getFirst().style();
        assertThrows(UnsupportedOperationException.class, () -> ((Map<?, ?>) frozen.get("palette")).clear());
        assertThrows(UnsupportedOperationException.class, () -> ((List<?>) frozen.get("align")).clear());
        style.put("cycle", style);
        assertThrows(IllegalStateException.class, () -> read(style));
    }

    @Test
    void changingGuestStyleDoesNotChangeRetainedSnapshot() {
        try (Context context = Context.newBuilder("js").build()) {
            var style = context.eval("js", "({palette: {tone: 'copper'}, align: ['left']})");
            var snapshot = read(style);
            String original = InspectorSnapshots.canonical(snapshot);
            style.getMember("palette").putMember("tone", "cyan");
            style.getMember("align").setArrayElement(0, "right");
            assertEquals(original, InspectorSnapshots.canonical(snapshot));
            assertNotEquals(original, InspectorSnapshots.canonical(read(style)));
        }
    }
}
