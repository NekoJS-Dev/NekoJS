package com.tkisor.nekojs.probe.backend.typescript;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.Matcher;

/** Allocates private import names by Java identity while preserving public module declarations. */
final class TypeScriptImportNames {
    private static final Pattern UNICODE_ESCAPE = Pattern.compile("\\\\u(?:\\{([0-9a-fA-F]{1,6})\\}|([0-9a-fA-F]{4}))");
    record Symbol(String fqn, String exportedName) {}

    private final Map<Symbol, String> names = new LinkedHashMap<>();
    private boolean aliases;

    TypeScriptImportNames(Set<Symbol> imports, Set<String> declarations, Set<String> extraImports) {
        this(imports, declarations, extraImports, Set.of());
    }

    TypeScriptImportNames(Set<Symbol> imports, Set<String> declarations, Set<String> extraImports,
                          Set<Symbol> authoredImports) {
        Map<String, Integer> counts = new HashMap<>();
        Map<String, Integer> authoredCounts = new HashMap<>();
        for (Symbol symbol : authoredImports) authoredCounts.merge(symbol.exportedName(), 1, Integer::sum);
        Set<Symbol> preferred = new HashSet<>();
        for (Symbol symbol : authoredImports) {
            if (authoredCounts.get(symbol.exportedName()) == 1) preferred.add(symbol);
        }
        Set<String> reserved = new HashSet<>(declarations);
        for (String statement : extraImports) reserveImportNames(statement, reserved);
        Set<String> occupied = new HashSet<>(reserved);
        for (Symbol symbol : imports) {
            counts.merge(symbol.exportedName(), 1, Integer::sum);
            reserved.add(symbol.exportedName());
        }
        // Authored text keeps its canonical imports when unambiguous. Reflected references can be renamed.
        // Ambiguous authored names require inline import types; never emit duplicate local bindings.
        for (Symbol symbol : imports.stream().sorted(Comparator.comparing((Symbol symbol) -> !preferred.contains(symbol))
                .thenComparing(Symbol::fqn)
                .thenComparing(Symbol::exportedName)).toList()) {
            String name = symbol.exportedName();
            if (occupied.contains(name) || (counts.get(name) > 1 && !preferred.contains(symbol))) {
                String base = "$NekoImport" + name;
                name = base;
                for (int suffix = 1; reserved.contains(name); suffix++) name = base + suffix;
                reserved.add(name);
                aliases = true;
            }
            names.put(symbol, name);
            occupied.add(name);
        }
    }

    private static void reserveImportNames(String statement, Set<String> reserved) {
        // Opaque imports stay unchanged. Reserving binding identifiers also covers default and namespace
        // bindings; quoted module specifiers bind nothing, so their contents are skipped. A string closes
        // only on the same quote kind — the other quote is content, as in import { "a'b" as $X }.
        String decoded = UNICODE_ESCAPE.matcher(statement).replaceAll(match -> {
            int codePoint = Integer.parseInt(match.group(1) != null ? match.group(1) : match.group(2), 16);
            return Matcher.quoteReplacement(Character.isValidCodePoint(codePoint)
                    ? new String(Character.toChars(codePoint)) : match.group());
        });
        StringBuilder identifier = new StringBuilder();
        int quote = 0;
        int[] codePoints = decoded.codePoints().toArray();
        for (int index = 0; index < codePoints.length; index++) {
            int codePoint = codePoints[index];
            if (quote != 0) {
                if (codePoint == '\\' && index + 1 < codePoints.length) {
                    index++;
                } else if (codePoint == quote) {
                    quote = 0;
                }
                continue;
            }
            if (codePoint == '"' || codePoint == '\'') {
                if (!identifier.isEmpty()) {
                    reserved.add(identifier.toString());
                    identifier.setLength(0);
                }
                quote = codePoint;
                continue;
            }
            if (codePoint == '$' || codePoint == '_' || Character.isUnicodeIdentifierPart(codePoint)) {
                identifier.appendCodePoint(codePoint);
            } else if (!identifier.isEmpty()) {
                reserved.add(identifier.toString());
                identifier.setLength(0);
            }
        }
        if (!identifier.isEmpty()) reserved.add(identifier.toString());
    }

    String reference(String fqn, String exportedName) {
        return names.getOrDefault(new Symbol(fqn, exportedName), exportedName);
    }

    boolean hasAliases() { return aliases; }

    Map<Symbol, String> bindings() { return Map.copyOf(names); }
}
