package com.tkisor.nekojs.core.module;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.core.ScriptFilePolicy;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/// A project's paths map only affects bare specifiers. Probe can include declarations
/// alongside runnable paths, so type-only substitutions never become runtime sources.
final class ProjectPaths {
    private ProjectPaths() {}

    static List<Path> candidates(Path file, String source, String specifier) throws IOException {
        JsonObject options;
        try {
            var root = JsonParser.parseString(normalizeJsonc(source));
            if (!root.isJsonObject()) return List.of();
            options = object(root.getAsJsonObject().get("compilerOptions"));
        } catch (JsonParseException malformed) {
            // An unrelated, unfinished editor file must not disable package imports.
            return List.of();
        }
        JsonObject paths = options == null ? null : object(options.get("paths"));
        if (paths == null) return List.of();
        ModulePattern match = ModulePattern.match(paths.keySet(), specifier, false);
        if (match == null) return List.of();
        JsonElement targets = paths.get(match.key());
        if (!targets.isJsonArray()) throw invalid(file, match.key(), "expected an array of paths");
        try {
            Path base = file.getParent();
            if (options.has("baseUrl")) base = base.resolve(pathText(options.get("baseUrl"), file, match.key()));
            var candidates = new ArrayList<Path>();
            for (JsonElement target : targets.getAsJsonArray()) {
                String path = match.substitute(pathText(target, file, match.key()));
                if (ScriptFilePolicy.isDeclaration(path)) continue;
                candidates.add(base.resolve(path).normalize());
            }
            return candidates;
        } catch (InvalidPathException badPath) {
            throw invalid(file, match.key(), badPath.getMessage());
        }
    }

    private static JsonObject object(JsonElement element) {
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static String pathText(JsonElement element, Path file, String key) throws IOException {
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
            String path = element.getAsString();
            if (!path.isBlank() && !path.contains(":") && !path.startsWith("/") && !path.startsWith("\\")) {
                return path.replace('\\', '/');
            }
        }
        throw invalid(file, key, "expected a relative path");
    }

    private static IOException invalid(Path file, String key, String message) {
        return new IOException("[NEKO-1039] Invalid paths mapping " + key + " in " + file + ": " + message);
    }

    /// Remove comments and trailing commas without touching strings such as "./lib/*".
    private static String normalizeJsonc(String source) {
        var result = new StringBuilder(source.length());
        boolean quoted = false;
        int comma = -1;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (quoted) {
                result.append(c);
                if (c == '\\' && i + 1 < source.length()) result.append(source.charAt(++i));
                else if (c == '"') quoted = false;
                continue;
            }
            if (c == '/' && i + 1 < source.length()) {
                char next = source.charAt(i + 1);
                if (next == '/') {
                    while (i + 1 < source.length() && "\r\n".indexOf(source.charAt(i + 1)) < 0) i++;
                    continue;
                }
                if (next == '*') {
                    int end = source.indexOf("*/", i + 2);
                    if (end < 0) return "";
                    i = end + 1;
                    result.append(' ');
                    continue;
                }
            }
            if (!Character.isWhitespace(c)) {
                if ((c == ']' || c == '}') && comma >= 0) result.setCharAt(comma, ' ');
                comma = c == ',' ? result.length() : -1;
            }
            quoted = c == '"';
            result.append(c);
        }
        return result.toString();
    }
}
