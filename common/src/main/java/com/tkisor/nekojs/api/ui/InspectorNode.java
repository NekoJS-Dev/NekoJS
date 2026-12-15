package com.tkisor.nekojs.api.ui;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/// One measured node in an [InspectorSnapshot].
///
/// @param id           script-assigned node id, null when the node has none
/// @param type         primitive type, e.g. `screen` or `#text`
/// @param key          reconciler key, null when absent
/// @param visible      whether the node participates in layout this frame
/// @param focused      whether the node currently holds host focus
/// @param rect         laid-out rectangle in logical viewport coordinates
/// @param clip         intersection of the rect with the ancestral clip
/// @param overflow     how far the rect escapes the parental clip, per edge
/// @param scrollOffset resolved scroll offset in pixels, null when not scrolling
/// @param style        props flattened for the current profile, in insertion order
/// @param bindings     sorted event names only, not callbacks
/// @param resources    statuses for controlled image and icon IDs
/// @param children     measured children in layout order
public record InspectorNode(
        String id,
        String type,
        String key,
        boolean visible,
        boolean focused,
        Rect rect,
        Rect clip,
        Overflow overflow,
        Double scrollOffset,
        Map<String, Object> style,
        List<String> bindings,
        List<ResourceStatus> resources,
        List<InspectorNode> children) {
    public InspectorNode {
        style = Collections.unmodifiableMap(new LinkedHashMap<>(style));
        bindings = List.copyOf(bindings);
        resources = List.copyOf(resources);
        children = List.copyOf(children);
    }

    /** Axis-aligned rectangle in logical viewport coordinates. */
    public record Rect(double x, double y, double width, double height) {
    }

    /** Escape of a rect beyond its parental clip, per edge, non-negative. */
    public record Overflow(double left, double top, double right, double bottom) {
    }
}
