package com.tkisor.nekojs.core.module;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.Locale;

/// Selects public package entry points without probing the filesystem. An exports map
/// owns the entire public surface, even when a requested file happens to exist.
record PackageManifest(String name, JsonObject fields) {
    static PackageManifest parse(String name, String text) throws IOException {
        try {
            JsonElement value = JsonParser.parseString(text);
            if (value.isJsonObject()) return new PackageManifest(name, value.getAsJsonObject());
        } catch (JsonParseException invalid) {
            throw new IOException("[NEKO-1039] Invalid " + name + "/package.json", invalid);
        }
        throw new IOException("[NEKO-1039] Expected a JSON object in " + name + "/package.json");
    }

    String main() throws IOException {
        JsonElement entry = fields.get("main");
        if (entry == null || entry.isJsonNull()) return null;
        if (!isString(entry)) throw invalid("main must be a path");
        String path = entry.getAsString();
        if (path.isBlank() || path.equals(".") || path.equals("./")) return null;
        return relativeTarget(path, false);
    }

    boolean hasExports() {
        return fields.has("exports") && !fields.get("exports").isJsonNull();
    }

    String exported(String request, String condition) throws IOException {
        JsonElement exports = fields.get("exports");
        ModulePattern match = new ModulePattern(".", null);
        if (exports.isJsonObject() && isSubpathMap(exports.getAsJsonObject())) {
            var map = exports.getAsJsonObject();
            match = ModulePattern.match(map.keySet(), request, true);
            if (match == null) throw notExported(request, condition);
            exports = map.get(match.key());
        } else if (!request.equals(".")) {
            throw notExported(request, condition);
        }
        String target = select(exports, condition, match);
        if (target == null || target.isEmpty()) throw notExported(request, condition);
        return target;
    }

    private boolean isSubpathMap(JsonObject object) throws IOException {
        boolean subpaths = object.keySet().stream().anyMatch(key -> key.startsWith("."));
        if (subpaths && !object.keySet().stream().allMatch(key -> key.equals(".") || key.startsWith("./"))) {
            throw invalid("exports mixes subpath and condition keys");
        }
        return subpaths;
    }

    /// Null means no matching condition. An empty result is an explicit block.
    private String select(JsonElement branch, String condition, ModulePattern pattern) throws IOException {
        if (branch.isJsonNull()) return "";
        if (isString(branch)) return relativeTarget(pattern.substitute(branch.getAsString()), true);
        if (branch.isJsonArray()) {
            for (JsonElement option : branch.getAsJsonArray()) {
                String selected = select(option, condition, pattern);
                if (selected != null) return selected;
            }
            return "";
        }
        if (!branch.isJsonObject() || isSubpathMap(branch.getAsJsonObject())) {
            throw invalid("expected a path or conditions in exports");
        }
        for (var option : branch.getAsJsonObject().entrySet()) {
            String key = option.getKey();
            if (!key.equals(condition) && !key.equals("node") && !key.equals("default")) continue;
            String selected = select(option.getValue(), condition, pattern);
            if (selected != null) return selected;
        }
        return null;
    }

    private String relativeTarget(String target, boolean exported) throws IOException {
        if (exported && !target.startsWith("./")) throw invalid("exports target must start with ./");
        String relative = target.startsWith("./") ? target.substring(2) : target;
        if (!exported && relative.endsWith("/")) relative = relative.substring(0, relative.length() - 1);
        if (!safeSegments(relative)) throw invalid("invalid package target " + target);
        return relative;
    }

    static boolean safeSegments(String value) {
        if (value.indexOf('\\') >= 0 || value.indexOf(':') >= 0 || value.indexOf('\0') >= 0) return false;
        for (String segment : value.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")
                    || segment.equalsIgnoreCase("node_modules")) return false;
            if (segment.contains("%")) {
                String folded = segment.toLowerCase(Locale.ROOT);
                if (folded.contains("%2f") || folded.contains("%5c") || folded.contains("%2e")) return false;
            }
        }
        return true;
    }

    private static boolean isString(JsonElement value) {
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isString();
    }

    private IOException notExported(String request, String condition) {
        return new IOException("[NEKO-1039] ERR_PACKAGE_PATH_NOT_EXPORTED: " + name
                + " does not export " + request + " for " + condition);
    }

    private IOException invalid(String detail) {
        return new IOException("[NEKO-1039] Invalid " + name + "/package.json: " + detail);
    }
}
