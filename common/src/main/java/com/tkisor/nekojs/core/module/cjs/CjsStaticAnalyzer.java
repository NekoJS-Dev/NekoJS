package com.tkisor.nekojs.core.module.cjs;

import com.tkisor.nekojs.core.module.esm.NekoEsmLexer;
import com.tkisor.nekojs.core.module.esm.NekoEsmToken;
import com.tkisor.nekojs.core.module.esm.NekoEsmTokenKind;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/// Scans CommonJS tokens for dependency and export hints. It does not evaluate
/// dynamic arguments or branch reachability, and may miss `require` shadowing
/// in arrow functions. A string token at the start of an argument is not proof
/// that the entire argument is a literal.
public final class CjsStaticAnalyzer {

    private CjsStaticAnalyzer() {}

    /** Analyzes CommonJS source; a {@code null} source is treated as an empty module. */
    public static CjsModuleRecord analyze(String source) {
        if (source == null || source.isEmpty()) {
            return CjsModuleRecord.EMPTY;
        }
        List<NekoEsmToken> tokens = new NekoEsmLexer(source).tokenize();

        Set<String> dependencies = new LinkedHashSet<>();
        Set<String> names = new LinkedHashSet<>();
        boolean assignsModuleExports = false;
        boolean assignsExportsMember = false;
        boolean hasEsmInteropMarker = false;
        boolean shadowedRequire = false;

        for (int i = 0; i < tokens.size(); i++) {
            NekoEsmToken t = tokens.get(i);
            if (t.kind() != NekoEsmTokenKind.IDENTIFIER) continue;

            if (t.text("require")) {
                if (isMemberAccess(tokens, i)) continue;          // x.require / x?.require
                if (isShadowingDeclaration(tokens, i)) {
                    shadowedRequire = true;
                    continue;
                }
                NekoEsmToken paren = peek(tokens, i + 1);
                NekoEsmToken arg = peek(tokens, i + 2);
                if (paren != null && paren.text("(")
                        && arg != null && arg.kind() == NekoEsmTokenKind.STRING) {
                    dependencies.add(arg.value());
                }
                continue;
            }

            if (t.text("module")) {
                NekoEsmToken dot = peek(tokens, i + 1);
                NekoEsmToken exportsTok = peek(tokens, i + 2);
                if (dot == null || !dot.text(".") || exportsTok == null || !exportsTok.identifier("exports")) {
                    continue;
                }
                NekoEsmToken after = peek(tokens, i + 3);
                if (after == null) continue;
                if (after.text(".")) {
                    assignsExportsMember = true;
                    NekoEsmToken member = peek(tokens, i + 4);
                    if (member != null && member.identifier("__esModule") && isTrueAssignment(tokens, i + 5)) {
                        hasEsmInteropMarker = true;
                    }
                } else if (isAssignmentOperator(after)) {
                    assignsModuleExports = true;
                    if (text(tokens, i + 4, "{")) objectKeys(tokens, i + 5, names);
                }
                continue;
            }

            if (t.text("exports")) {
                if (isMemberAccess(tokens, i) && !(i >= 2 && tokens.get(i - 2).identifier("module"))) continue;
                if (text(tokens, i + 1, "[") && text(tokens, i + 3, "]") && text(tokens, i + 4, "=")
                        && tokens.get(i + 2).kind() == NekoEsmTokenKind.STRING) {
                    names.add(tokens.get(i + 2).value());
                    assignsExportsMember = true;
                }
                NekoEsmToken dot = peek(tokens, i + 1);
                NekoEsmToken member = peek(tokens, i + 2);
                if (dot == null || !dot.text(".") || member == null || member.kind() != NekoEsmTokenKind.IDENTIFIER) {
                    continue;
                }
                assignsExportsMember = true;
                if (text(tokens, i + 3, "=") && !text(tokens, i + 4, "=")) names.add(member.value());
                if (member.text("__esModule") && isTrueAssignment(tokens, i + 3)) {
                    hasEsmInteropMarker = true;
                }
            }
        }

        return new CjsModuleRecord(
                shadowedRequire ? List.of() : List.copyOf(dependencies),
                names, assignsModuleExports,
                assignsExportsMember,
                hasEsmInteropMarker,
                shadowedRequire);
    }

    private static boolean text(List<NekoEsmToken> tokens, int i, String expected) {
        return i < tokens.size() && tokens.get(i).text(expected);
    }

    /// Collect only top-level keys of a literal assigned to module.exports. A computed
    /// or spread key is left to the runtime value and any explicitly requested imports.
    private static void objectKeys(List<NekoEsmToken> tokens, int first, Set<String> names) {
        int depth = 0;
        for (int i = first; i < tokens.size(); i++) {
            var token = tokens.get(i);
            if (depth == 0 && (i == first || tokens.get(i - 1).text(","))) {
                if ((token.text("get") || token.text("set") || token.text("async")) && text(tokens, i + 2, "(")) {
                    token = tokens.get(++i);
                }
                if (token.kind() == NekoEsmTokenKind.IDENTIFIER || token.kind() == NekoEsmTokenKind.STRING) {
                    names.add(token.value());
                }
            }
            switch (token.text()) {
                case "(", "[", "{" -> depth++;
                case ")", "]", "}" -> { if (depth-- == 0) return; }
                default -> {}
            }
        }
    }

    /** The previous token is {@code .} or {@code ?.}, so this is member access, not a module require reference. */
    private static boolean isMemberAccess(List<NekoEsmToken> tokens, int index) {
        NekoEsmToken prev = peek(tokens, index - 1);
        return prev != null && (prev.text(".") || prev.text("?."));
    }

    /// Checks for local declarations, assignments and ordinary function parameters that shadow `require`.
    private static boolean isShadowingDeclaration(List<NekoEsmToken> tokens, int index) {
        NekoEsmToken prev = peek(tokens, index - 1);
        if (prev != null) {
            if (prev.identifier("let") || prev.identifier("const") || prev.identifier("var")) {
                return true;
            }
            if (prev.text("(") || prev.text(",")) {
                return isInsideFunctionParamList(tokens, index);
            }
        }
        // An assignment can start the file, with no preceding token.
        return isAssignmentOperator(peek(tokens, index + 1));
    }

    /**
     * An interop marker assignment of the form {@code = true} or {@code = !0}; any other
     * right-hand value does not count.
     */
    private static boolean isTrueAssignment(List<NekoEsmToken> tokens, int eqIndex) {
        NekoEsmToken eq = peek(tokens, eqIndex);
        NekoEsmToken value = peek(tokens, eqIndex + 1);
        if (eq == null || !eq.text("=")) return false;
        if (value != null && value.identifier("true")) return true;
        // `!0` is common in minified Babel output
        NekoEsmToken not = peek(tokens, eqIndex + 1);
        NekoEsmToken zero = peek(tokens, eqIndex + 2);
        return not != null && not.text("!") && zero != null && zero.text("0");
    }

    /**
     * Looks backwards from the require position for the nearest function keyword with no closing
     * parenthesis in between, meaning require is inside the parameter list.
     */
    private static boolean isInsideFunctionParamList(List<NekoEsmToken> tokens, int index) {
        for (int j = index - 1; j >= 0; j--) {
            NekoEsmToken t = tokens.get(j);
            if (t.text(")")) return false;   // Brackets already closed, so this is not a parameter list
            if (t.identifier("function")) return true;
        }
        return false;
    }

    private static boolean isAssignmentOperator(NekoEsmToken token) {
        if (token == null || token.kind() != NekoEsmTokenKind.PUNCTUATOR) return false;
        String text = token.text();
        return text.equals("=") || text.equals("+=") || text.equals("-=") || text.equals("*=")
                || text.equals("/=") || text.equals("%=") || text.equals("||=") || text.equals("&&=")
                || text.equals("??=");
    }

    private static NekoEsmToken peek(List<NekoEsmToken> tokens, int index) {
        if (index < 0 || index >= tokens.size()) return null;
        NekoEsmToken t = tokens.get(index);
        return t.kind() == NekoEsmTokenKind.EOF ? null : t;
    }
}
