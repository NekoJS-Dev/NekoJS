package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.error.NekoSourceMapView;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Maps raw GraalVM stack frame paths to the real locations that source maps resolve to.
 */
final class StackTraceMapper {
    private static final Pattern STACK_LOCATION = Pattern.compile("(\\()([^()\\r\\n]+?):(\\d+)(?::(\\d+))?(\\))");
    private static final Pattern AT_STACK_LOCATION = Pattern.compile(
            "(?m)^\\s*at\\s+(.+?):(\\d+):(\\d+)\\s*(?:\\)|$)");
    private final NekoSourceMapView sourceMaps;
    private final NekoVirtualModuleView virtualModules;

    record StackLocation(String path, int line, int column) {}

    StackTraceMapper(NekoSourceMapView sourceMaps, NekoVirtualModuleView virtualModules) {
        this.sourceMaps = sourceMaps;
        this.virtualModules = virtualModules;
    }

    static StackLocation firstScriptLocation(String message) {
        if (message == null || message.isBlank()) {
            return null;
        }
        Matcher matcher = AT_STACK_LOCATION.matcher(message);
        while (matcher.find()) {
            String path = matcher.group(1);
            if (path.indexOf(' ') >= 0 || path.indexOf('(') >= 0 || path.endsWith(".java") || path.endsWith(".class")) {
                // Java-style frames (including host frames embedded in a guest message) carry a
                // declaring method, never a script location.
                continue;
            }
            if (path.startsWith("file:")) {
                try {
                    path = Path.of(new URI(path)).toString();
                } catch (URISyntaxException | IllegalArgumentException ignored) {
                    // Keep the original stack spelling for the virtual registry filename index.
                }
            }
            return new StackLocation(path, Integer.parseInt(matcher.group(2)), Integer.parseInt(matcher.group(3)));
        }
        return null;
    }

    String mapStackText(String stack) {
        String[] lines = stack.split("\\R", -1);
        StringBuilder mapped = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                mapped.append('\n');
            }
            mapped.append(mapStackLine(lines[i]));
        }
        return mapped.toString();
    }

    private String mapStackLine(String line) {
        Matcher matcher = STACK_LOCATION.matcher(line);
        StringBuilder mapped = new StringBuilder();
        while (matcher.find()) {
            String path = matcher.group(2);
            String displayPath = virtualModules.displayPath(path);
            if (displayPath == null) {
                displayPath = path;
            }
            int lineNumber = Integer.parseInt(matcher.group(3));
            int columnNumber = matcher.group(4) == null ? 1 : Integer.parseInt(matcher.group(4));
            SourceMapRegistry.OriginalPosition position = sourceMaps.getMappedPosition(displayPath, lineNumber, columnNumber);
            String mappedPath = position.path != null && !position.path.isBlank() ? position.path : displayPath;
            String columnSuffix = matcher.group(4) == null ? "" : ":" + position.column;
            matcher.appendReplacement(mapped, Matcher.quoteReplacement(matcher.group(1) + mappedPath + ":" + position.line + columnSuffix + matcher.group(5)));
        }
        matcher.appendTail(mapped);
        return mapped.toString();
    }
}
