package com.tkisor.nekojs.core.module.esm;

import com.tkisor.nekojs.core.compiler.NekoSourceLexerBase;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/// Scans executable syntax independently of static declaration boundaries. A top-level
/// block, a parenthesized expression and a template substitution all inherit their
/// enclosing execution context, whereas function bodies and concise arrows do not.
record NekoEsmRuntimeScanner(boolean await, boolean meta, List<NekoEsmRuntimeExpression> expressions) {
    private static final class Frame {
        final boolean function;
        int conditional;
        int arrow = -1;

        Frame(boolean function) {
            this.function = function;
        }

        boolean nested() { return function || arrow >= 0; }
    }

    static NekoEsmRuntimeScanner scan(String source, List<NekoEsmStatement> statements) {
        if (!source.contains("await") && !source.contains("import")) {
            return new NekoEsmRuntimeScanner(false, false, List.of());
        }
        var tokens = new NekoEsmLexer(source).expressions();
        int[] pairs = matching(tokens);
        var result = new ArrayList<NekoEsmRuntimeExpression>();
        var frames = new ArrayDeque<Frame>();
        frames.push(new Frame(false));
        boolean await = false;
        boolean meta = false;
        int statement = 0;
        for (int i = 0; i < tokens.size() - 1; i++) {
            var token = tokens.get(i);
            int start = token.span().start();
            while (statement < statements.size() && statements.get(statement).span().end() <= start) statement++;
            if (statement < statements.size()) {
                var item = statements.get(statement);
                if (start >= item.span().start() && (item.request() != null
                        || item instanceof NekoEsmExportDecl export && export.kind() == NekoEsmExportKind.LIST)) continue;
            }
            var previous = i == 0 ? tokens.getLast() : tokens.get(i - 1);
            var next = tokens.get(i + 1);
            Frame frame = frames.peek();
            if (frame.arrow >= 0 && previous.span().end() < start
                    && endsExpression(previous) && newStatement(token)
                    && newline(source, previous.span().end(), start)) frame.arrow = -1;
            switch (token.text()) {
                case "(", "[", "{" -> frames.push(new Frame(frame.nested()
                        || token.text("{") && functionBody(tokens, pairs, i)));
                case ")", "]", "}" -> { if (frames.size() > 1) frames.pop(); }
                case "=>" -> { if (!next.text("{") && frame.arrow < 0) frame.arrow = frame.conditional; }
                case ",", ";" -> frame.arrow = -1;
                case "?" -> frame.conditional++;
                case ":" -> {
                    if (frame.arrow == frame.conditional) frame.arrow = -1;
                    if (frame.conditional > 0) frame.conditional--;
                }
                case "await", "import" -> {
                    if (previous.text(".") || previous.text("?.") || next.text(":")) continue;
                    if (next.text("(") && pairs[i + 1] > i && tokens.get(pairs[i + 1] + 1).text("{")
                            && !previous.text("for")) continue;
                    if (token.text("await")) {
                        if (!frame.nested()) await = true;
                    } else if (next.text("(")) {
                        var arg = tokens.get(i + 2);
                        boolean literal = arg.kind() == NekoEsmTokenKind.STRING
                                && (tokens.get(i + 3).text(")") || tokens.get(i + 3).text(","));
                        result.add(new NekoEsmRuntimeExpression(NekoEsmRuntimeExpressionKind.DYNAMIC_IMPORT,
                                token.span(), literal ? arg.value() : null, literal ? arg.span() : null));
                    } else if (next.text(".") && tokens.get(i + 2).identifier("meta")) {
                        meta = true;
                        result.add(new NekoEsmRuntimeExpression(NekoEsmRuntimeExpressionKind.IMPORT_META,
                                new NekoEsmSpan(start, tokens.get(i + 2).span().end())));
                    }
                }
                default -> {}
            }
        }
        return new NekoEsmRuntimeScanner(await, meta, result);
    }

    private static int[] matching(List<NekoEsmToken> tokens) {
        int[] pairs = new int[tokens.size()];
        var opens = new ArrayDeque<Integer>();
        for (int i = 0; i < tokens.size(); i++) {
            switch (tokens.get(i).text()) {
                case "(" -> opens.push(i);
                case ")" -> {
                    if (opens.isEmpty()) continue;
                    int open = opens.pop();
                    pairs[open] = i;
                    pairs[i] = open;
                }
                default -> {}
            }
        }
        return pairs;
    }

    private static boolean functionBody(List<NekoEsmToken> tokens, int[] pairs, int i) {
        if (i == 0) return false;
        if (tokens.get(i - 1).text("=>")) return true;
        if (!tokens.get(i - 1).text(")")) return false;
        int open = pairs[i - 1];
        if (open <= 0) return false;
        return switch (tokens.get(open - 1).text()) {
            case "if", "while", "for", "switch", "catch", "with" -> false;
            case "await" -> open < 2 || !tokens.get(open - 2).text("for");
            default -> true;
        };
    }

    private static boolean endsExpression(NekoEsmToken token) {
        return switch (token.text()) {
            case "await", "yield", "delete", "typeof", "void", "new", "instanceof", "in" -> false;
            case ")", "]", "}", "++", "--" -> true;
            default -> token.kind() != NekoEsmTokenKind.PUNCTUATOR || Character.isDigit(token.text().charAt(0));
        };
    }

    private static boolean newStatement(NekoEsmToken token) {
        return token.kind() == NekoEsmTokenKind.IDENTIFIER && !token.text("in") && !token.text("instanceof")
                || token.text("{") || token.text("++") || token.text("--");
    }

    private static boolean newline(String source, int begin, int end) {
        for (int i = begin; i < end; i++) if (NekoSourceLexerBase.isLineTerminator(source.charAt(i))) return true;
        return false;
    }
}
