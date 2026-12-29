package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.api.compiler.CompileOptions.JsxRuntime;

import java.util.HashMap;
import java.util.regex.Pattern;

/// File directives apply only in block comments before the first token.
/// Speculative parses share these settings with the main parse.
record JsxPragmas(boolean automatic, String factory, String fragment, String runtime) {
    private static final Pattern DIRECTIVE = Pattern.compile(
            "(?:^|[\\s*])@(jsx(?:Runtime|ImportSource|Frag)?)\\s+([^\\s*]+)");

    static JsxPragmas read(EcmaParser parser) {
        var in = parser.in;
        boolean automatic = parser.options.jsxRuntime() == JsxRuntime.AUTOMATIC;
        if (!parser.tags || !in.text.contains("@jsx")) {
            return new JsxPragmas(automatic, null, null, "nekojs/jsx-runtime");
        }
        var settings = new HashMap<String, String>();
        var matcher = DIRECTIVE.matcher(in.text);
        in.leadingBlockComments((start, end) -> {
            matcher.region(start, end);
            while (matcher.find()) {
                String key = matcher.group(1), value = matcher.group(2);
                if (key.equals("jsxRuntime") && !value.equals("automatic") && !value.equals("classic")) {
                    throw in.source.error(matcher.start(2), "Expected 'automatic' or 'classic' after @jsxRuntime");
                }
                if ((key.equals("jsx") || key.equals("jsxFrag")) && !qualified(value)) {
                    throw in.source.error(matcher.start(2), "Expected a qualified name after @" + key);
                }
                settings.put(key, value);
            }
        });
        if (settings.containsKey("jsxRuntime")) automatic = settings.get("jsxRuntime").equals("automatic");
        return new JsxPragmas(automatic, settings.get("jsx"), settings.get("jsxFrag"),
                settings.getOrDefault("jsxImportSource", "nekojs") + "/jsx-runtime");
    }

    private static boolean qualified(String name) {
        boolean first = true;
        for (int i = 0; i < name.length();) {
            int c = name.codePointAt(i);
            if (first ? !EcmaScanner.wordStart(c) : c != '.' && !EcmaScanner.wordPart(c)) return false;
            first = c == '.';
            i += Character.charCount(c);
        }
        return !first;
    }
}
