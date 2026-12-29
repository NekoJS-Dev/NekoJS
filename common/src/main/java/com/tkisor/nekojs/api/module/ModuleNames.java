package com.tkisor.nekojs.api.module;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/// Maps public module specifiers to Python import paths. Simple names stay readable:
/// `example:math` is `nekojs.modules.example.math`. Escaped components keep punctuation, case,
/// reserved names and bare aliases distinct, including on case-insensitive file systems.
public final class ModuleNames {
    private static final String PREFIX = "nekojs.modules.";
    private static final String BARE = "_bare";
    private static final String ESCAPE = "_x";
    private static final Pattern SPECIFIER = Pattern.compile("(?:[a-zA-Z0-9_.-]+:)?[@a-zA-Z0-9_$.-]+(?:/[@a-zA-Z0-9_$.-]++)*+");
    private static final Pattern SIMPLE = Pattern.compile("[a-z][a-z0-9_]*");
    private static final Set<String> RESERVED = Set.of(
            "and", "as", "assert", "async", "await", "break", "class", "continue", "def", "del", "elif",
            "else", "except", "finally", "for", "from", "global", "if", "import", "in", "is", "lambda",
            "nonlocal", "not", "or", "pass", "raise", "return", "try", "while", "with", "yield",
            "con", "prn", "aux", "nul", "com1", "com2", "com3", "com4", "com5", "com6", "com7", "com8",
            "com9", "lpt1", "lpt2", "lpt3", "lpt4", "lpt5", "lpt6", "lpt7", "lpt8", "lpt9");

    private ModuleNames() {}

    static String requireName(String name) {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("A module name is required");
        return name;
    }

    public static boolean isSpecifier(String id) {
        if (id == null || !SPECIFIER.matcher(id).matches()) return false;
        for (String part : id.split("[:/]")) {
            if (part.equals(".") || part.equals("..")) return false;
        }
        return true;
    }

    static String requireSpecifier(String id) {
        if (!isSpecifier(id)) throw new IllegalArgumentException("Invalid script module specifier: " + id);
        return id;
    }

    static List<String> aliases(String id, List<String> aliases) {
        var names = new HashSet<String>();
        names.add(id);
        for (String alias : aliases) {
            if (!names.add(requireSpecifier(alias))) {
                throw new IllegalArgumentException("Duplicate alias for script module " + id + ": " + alias);
            }
        }
        return List.copyOf(aliases);
    }

    static List<String> specifiers(String id, List<String> aliases) {
        if (aliases.isEmpty()) return List.of(id);
        var result = new ArrayList<String>(aliases.size() + 1);
        result.add(id);
        result.addAll(aliases);
        return List.copyOf(result);
    }

    public static String pythonPath(String specifier) {
        int colon = requireSpecifier(specifier).indexOf(':');
        var path = new StringBuilder(PREFIX).append(colon < 0 ? BARE : encode(specifier.substring(0, colon)));
        for (String segment : specifier.substring(colon + 1).split("/")) path.append('.').append(encode(segment));
        return path.toString();
    }

    /// Only canonical paths resolve. A relative import or a spelling with extra escape sequences
    /// must never be silently redirected to a plugin.
    public static Optional<String> fromPythonPath(String path) {
        if (!path.startsWith(PREFIX)) return Optional.empty();
        String[] parts = path.substring(PREFIX.length()).split("\\.", -1);
        if (parts.length < 2) return Optional.empty();
        try {
            var specifier = new StringBuilder();
            if (!BARE.equals(parts[0])) specifier.append(decode(parts[0])).append(':');
            for (int i = 1; i < parts.length; i++) {
                if (i > 1) specifier.append('/');
                specifier.append(decode(parts[i]));
            }
            String id = specifier.toString();
            return path.equals(pythonPath(id)) ? Optional.of(id) : Optional.empty();
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    private static String encode(String component) {
        if (SIMPLE.matcher(component).matches() && !RESERVED.contains(component)) return component;
        return ESCAPE + HexFormat.of().formatHex(component.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String component) {
        if (!component.startsWith(ESCAPE)) return component;
        return new String(HexFormat.of().parseHex(component.substring(ESCAPE.length())), StandardCharsets.UTF_8);
    }
}
