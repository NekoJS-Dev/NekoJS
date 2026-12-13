package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.ScriptCompileResult;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;

import static com.tkisor.nekojs.core.compiler.NekoSourceLexerBase.STATE_AFTER_VALUE;
import static com.tkisor.nekojs.core.compiler.NekoSourceLexerBase.STATE_REGEX_ALLOWED;

/// Transpiler that compiles JSX/TSX element syntax into factory calls with source maps.
public final class NekoJsxCompiler {
    private static final Pattern LINE_BREAK = Pattern.compile("\r\n|\n|\r");

    private NekoJsxCompiler() {}

    public static ScriptCompileResult compileJsx(Path file, String source) {
        return compileJsx(file, source, false);
    }

    /**
     * Compiles .jsx files.
     * @param automatic true uses the standard automatic runtime ({@code jsx}/{@code jsxs}/{@code Fragment}, with children in props),
     *                  false uses the classic runtime ({@code globalThis.__nekoJsxFactory}/{@code __nekoJsxFragment}).
     */
    public static ScriptCompileResult compileJsx(Path file, String source, boolean automatic) {
        JsxTransformResult result = new Transpiler(file, source == null ? "" : source, automatic).transpileDetailed();
        return new ScriptCompileResult(result.code(), result.sourceMap());
    }

    public static ScriptCompileResult compileTsx(Path file, String source) {
        return compileTsx(file, source, false);
    }

    /** Similar to {@link #compileTsx(Path, String)} but with optional automatic runtime. */
    public static ScriptCompileResult compileTsx(Path file, String source, boolean automatic) {
        JsxTransformResult lowered = new Transpiler(file, source == null ? "" : source, automatic).transpileDetailed();
        NekoTypeScriptCompiler.TypeScriptTransformResult erased = NekoTypeScriptCompiler.erasePreservingSourceMap(file, lowered.code(), lowered.sourceMap());
        return new ScriptCompileResult(erased.code(), erased.sourceMap());
    }

    private static final class Transpiler {
        private final Path file;
        private final String source;
        private final int length;
        private final boolean automatic;
        private final String jsx;
        private final String jsxs;
        private final String fragment;
        private boolean usedJsx;
        private boolean usedFragment;
        private boolean usedJsxs;

        private Transpiler(Path file, String source, boolean automatic) {
            this.file = file;
            this.source = source;
            this.length = source.length();
            this.automatic = automatic;
            this.jsx = helperBinding("jsx");
            this.jsxs = helperBinding("jsxs");
            this.fragment = helperBinding("Fragment");
        }

        private JsxTransformResult transpileDetailed() {
            NekoSourceMapBuilder.Emitter output = emit();
            String code = output.code();
            int prependedLines = 0;
            if (automatic) {
                String runtimeImport = jsxRuntimeImport();
                if (!runtimeImport.isEmpty()) {
                    code = runtimeImport + code;
                    prependedLines = 1;
                }
            }
            return new JsxTransformResult(code, output.sourceMap(prependedLines));
        }

        private NekoSourceMapBuilder.Emitter emit() {
            NekoSourceMapBuilder.Emitter output = NekoSourceMapBuilder.emitter(file, source);
            ParseResult script = parseScript(0, false);
            output.appendMapped(script.text(), script.mappings());
            return output;
        }

        /// Scans JavaScript in the original file. Only an expression's own closing brace
        /// ends it; quoted text, nested elements and templates have separate lexical rules.
        private ParseResult parseScript(int start, boolean braced) {
            GeneratedAssembler output = new GeneratedAssembler("", -1);
            int last = start;
            int index = start;
            int depth = 0;
            int state = STATE_REGEX_ALLOWED;
            while (index < length) {
                char c = source.charAt(index);
                if (c == '\'' || c == '"') {
                    index = skipString(index, c);
                    state = STATE_AFTER_VALUE;
                    continue;
                }
                if (c == '`') {
                    output.appendOriginal(source, last, index);
                    index = appendTemplate(output, index);
                    state = STATE_AFTER_VALUE;
                    last = index;
                    continue;
                }
                if (c == '/') {
                    int skipped = NekoSourceLexerBase.skipSlash(source, length, index, state);
                    if (skipped == index && followsControlCondition(previousNonWhitespace(index - 1))) {
                        skipped = skipRegex(index + 1);
                    }
                    state = NekoSourceLexerBase.stateAfterSlash(source, length, index, state, skipped);
                    index = skipped == index ? index + 1 : skipped;
                    continue;
                }
                if (c == '<' && state == STATE_REGEX_ALLOWED && looksLikeJsxStart(index)) {
                    output.appendOriginal(source, last, index);
                    ParseResult parsed = parseJsx(index);
                    output.append(parsed.part());
                    index = parsed.nextIndex();
                    state = STATE_AFTER_VALUE;
                    last = index;
                    continue;
                }
                if (braced && c == '{') depth++;
                if (braced && c == '}') {
                    if (depth == 0) break;
                    depth--;
                }
                if (isIdentifierPart(c)) {
                    int end = NekoSourceLexerBase.readIdentifierEnd(source, length, index + 1);
                    boolean defaultExport = state != NekoSourceLexerBase.STATE_AFTER_DOT
                            && end - index == 7 && source.startsWith("default", index);
                    state = defaultExport ? STATE_REGEX_ALLOWED
                            : NekoSourceLexerBase.stateAfterIdentifier(source, index, end, state);
                    index = end;
                } else if (NekoSourceLexerBase.isUpdateOperator(source, length, index)) {
                    state = STATE_AFTER_VALUE;
                    index += 2;
                } else if (NekoSourceLexerBase.isSpreadOperator(source, length, index)) {
                    state = STATE_REGEX_ALLOWED;
                    index += 3;
                } else if (c == '<' && peek(index + 1) == '<') {
                    state = STATE_REGEX_ALLOWED;
                    index += 2;
                } else {
                    state = NekoSourceLexerBase.stateAfterChar(c, state);
                    index++;
                }
            }
            if (braced && index >= length) {
                throw jsxError("Unterminated JSX expression", start - 1);
            }
            output.appendOriginal(source, last, index);
            return new ParseResult(output.text(), output.mappings(), index);
        }

        private int appendTemplate(GeneratedAssembler output, int start) {
            int last = start;
            int index = start + 1;
            while (index < length) {
                char c = source.charAt(index);
                if (c == '\\') {
                    index += 2;
                } else if (c == '`') {
                    output.appendOriginal(source, last, index + 1);
                    return index + 1;
                } else if (c == '$' && peek(index + 1) == '{') {
                    output.appendOriginal(source, last, index + 2);
                    ParseResult expression = parseScript(index + 2, true);
                    output.append(expression.part());
                    last = expression.nextIndex();
                    index = last + 1;
                } else {
                    index++;
                }
            }
            throw jsxError("Unterminated template literal", start);
        }

        /// Reserve helper names across the whole file, including nested parameter lists.
        private String helperBinding(String exported) {
            if (!automatic) return exported;
            String name = exported;
            for (int suffix = 1; source.contains(name); suffix++) {
                name = exported + "$" + suffix;
            }
            return name;
        }

        private String importBinding(String exported, String local) {
            return exported.equals(local) ? exported : exported + " as " + local;
        }

        private String jsxRuntimeImport() {
            List<String> bindings = new ArrayList<>(3);
            if (usedJsx) bindings.add(importBinding("jsx", jsx));
            if (usedJsxs) bindings.add(importBinding("jsxs", jsxs));
            if (usedFragment) bindings.add(importBinding("Fragment", fragment));
            if (bindings.isEmpty()) return "";
            return "import { " + String.join(", ", bindings) + " } from 'nekojs/jsx-runtime';\n";
        }

        private ParseResult parseJsx(int start) {
            if (peek(start + 1) == '>') {
                return parseFragment(start);
            }

            int nameStart = skipWhitespace(start + 1);
            int nameEnd = readJsxNameEnd(nameStart);
            if (nameEnd <= nameStart) {
                throw jsxError("Missing JSX element name", start);
            }

            String tagName = source.substring(nameStart, nameEnd);
            // Generic arguments are only for TS type checking and cannot be runtime component expressions.
            // Consume the argument segment so tokens inside <...> are not mistaken for JSX attributes.
            int index = skipGenericArgsIfPresent(nameEnd);
            List<GeneratedPart> props = new ArrayList<>();
            HashSet<String> names = new HashSet<>();
            boolean selfClosing = false;
            // Automatic runtime: key does not go into props, but is passed as the third argument to jsx()/jsxs() (React convention).
            GeneratedPart keyExpression = null;

            while (index < length) {
                index = skipWhitespace(index);
                if (index >= length) {
                    throw jsxError("Unterminated JSX element", start);
                }
                if (source.startsWith("/>", index)) {
                    selfClosing = true;
                    index += 2;
                    break;
                }
                if (source.charAt(index) == '>') {
                    index++;
                    break;
                }
                AttributeResult attribute = parseAttribute(index);
                if (attribute.name() != null && !names.add(attribute.name())) {
                    throw jsxError("Duplicate JSX attribute '" + attribute.name() + "'", index);
                }
                if (automatic && "key".equals(attribute.name())) {
                    keyExpression = attribute.valuePart();
                } else {
                    props.add(attribute.part());
                }
                index = attribute.nextIndex();
            }

            GeneratedPart typeExpression = new GeneratedPart(jsxTagExpression(tagName), List.of(new NekoSourceMapBuilder.MappingPoint(0, nameStart)));
            if (selfClosing) {
                return factoryCall(start, typeExpression, props, List.of(), keyExpression, index);
            }

            List<GeneratedPart> children = new ArrayList<>();
            index = parseChildren(index, tagName, children);
            return factoryCall(start, typeExpression, props, children, keyExpression, index);
        }

        private ParseResult parseFragment(int start) {
            int index = start + 2;
            List<GeneratedPart> children = new ArrayList<>();
            index = parseChildren(index, "", children);
            return fragmentCall(start, children, index);
        }

        private int parseChildren(int index, String closingTagName, List<GeneratedPart> children) {
            int i = index;
            int textStart = i;
            while (i < length) {
                char c = source.charAt(i);
                if (c == '{') {
                    flushText(textStart, i, children);
                    ParseResult expression = parseExpression(i, true);
                    if (!expression.text().isEmpty()) {
                        children.add(expression.part());
                    }
                    i = expression.nextIndex();
                    textStart = i;
                    continue;
                }
                if (c == '<') {
                    if (peek(i + 1) == '/') {
                        flushText(textStart, i, children);
                        return parseClosingTag(i, closingTagName);
                    }
                    flushText(textStart, i, children);
                    ParseResult nested = parseJsx(i);
                    children.add(nested.part());
                    i = nested.nextIndex();
                    textStart = i;
                    continue;
                }
                i++;
            }
            throw jsxError("Unterminated JSX element", index);
        }

        private int parseClosingTag(int start, String closingTagName) {
            int index = skipWhitespace(start + 2);
            int nameStart = index;
            int nameEnd = readJsxNameEnd(nameStart);
            String actualClosingTag = source.substring(nameStart, nameEnd);
            index = skipWhitespace(nameEnd);
            if (index >= length || source.charAt(index) != '>') {
                throw jsxError("Malformed JSX closing tag", start);
            }
            index++;
            if (!closingTagName.equals(actualClosingTag)) {
                throw jsxError("Mismatched JSX closing tag '</" + actualClosingTag + ">' expected '</" + closingTagName + ">'", start);
            }
            return index;
        }

        private ParseResult parseExpression(int start, boolean child) {
            int token = NekoSourceLexerBase.skipCommentOrWhitespace(source, length, start + 1);
            if (peek(token) == '}') {
                if (child) return new ParseResult("", List.of(), token + 1);
                throw jsxError("Missing JSX attribute expression", start);
            }
            boolean spread = source.startsWith("...", token);
            int value = spread ? token + 3 : start + 1;
            if (spread && peek(NekoSourceLexerBase.skipCommentOrWhitespace(source, length, value)) == '}') {
                throw jsxError("Missing spread expression", start);
            }
            ParseResult expression = parseScript(value, true);
            GeneratedAssembler part = new GeneratedAssembler(spread ? "..." : "", start);
            boolean wrap = child || !spread;
            if (wrap) part.append("(");
            part.append(expression.part());
            if (wrap) part.append(")");
            return new ParseResult(part.text(), part.mappings(), expression.nextIndex() + 1);
        }

        private AttributeResult parseAttribute(int start) {
            if (source.charAt(start) == '{') {
                ParseResult expression = parseExpression(start, false);
                if (!expression.part().isSpread()) {
                    throw jsxError("Only spread attributes are allowed inside JSX attribute braces", start);
                }
                return new AttributeResult(expression.part(), expression.nextIndex(), null, null);
            }

            int nameEnd = readAttributeNameEnd(start);
            if (nameEnd <= start) {
                throw jsxError("Missing JSX attribute name", start);
            }
            String name = source.substring(start, nameEnd);
            int index = skipWhitespace(nameEnd);
            if (index >= length || source.charAt(index) != '=') {
                return attribute(name, start, nameEnd, GeneratedPart.unmapped("true"));
            }

            index = skipWhitespace(index + 1);
            if (index >= length) {
                throw jsxError("Missing JSX attribute value", start);
            }
            char valueStart = source.charAt(index);
            if (valueStart == '\'' || valueStart == '"') {
                int valueEnd = source.indexOf(valueStart, index + 1) + 1;
                if (valueEnd == 0) {
                    throw jsxError("Unterminated JSX attribute value", index);
                }
                // Escape decoded line breaks so multiline attributes produce valid JavaScript literals.
                String decoded = decodeHtmlEntities(source.substring(index + 1, valueEnd - 1));
                return attribute(name, start, valueEnd, new GeneratedPart(stringLiteral(decoded),
                        List.of(new NekoSourceMapBuilder.MappingPoint(0, index))));
            }
            if (valueStart == '{' || valueStart == '<') {
                ParseResult value = valueStart == '<' ? parseJsx(index) : parseExpression(index, false);
                if (value.part().isSpread()) {
                    throw jsxError("Unexpected spread in JSX attribute value", index);
                }
                return attribute(name, start, value.nextIndex(), value.part());
            }
            throw jsxError("JSX attribute values must be string literals, expressions or elements", index);
        }

        private AttributeResult attribute(String name, int start, int nextIndex, GeneratedPart value) {
            GeneratedAssembler field = new GeneratedAssembler(attributeKey(name) + ": ", start);
            field.append(value);
            return new AttributeResult(new GeneratedPart(field.text(), field.mappings()), nextIndex, name, value);
        }

        private void flushText(int start, int end, List<GeneratedPart> children) {
            if (end <= start) {
                return;
            }
            String normalized = normalizeText(source.substring(start, end));
            if (normalized != null) {
                children.add(new GeneratedPart(stringLiteral(normalized), List.of(new NekoSourceMapBuilder.MappingPoint(0, start))));
            }
        }

        /// Collapses JSX text whitespace following the React/Babel newline-driven rule:
        /// removes leading spaces/tabs after newlines and trailing spaces/tabs before newlines,
        /// drops blank lines, folds line breaks between non-empty lines into a single space,
        /// and preserves single-line whitespace (such as spaces between adjacent inline elements).
        private String normalizeText(String raw) {
            if (raw == null || raw.isEmpty()) {
                return null;
            }
            if (raw.indexOf('\n') < 0 && raw.indexOf('\r') < 0) {
                return decodeHtmlEntities(raw);
            }
            String[] lines = LINE_BREAK.split(raw, -1);
            int lastNonEmpty = -1;
            for (int i = 0; i < lines.length; i++) {
                if (hasNonSpaceOrTab(lines[i])) {
                    lastNonEmpty = i;
                }
            }
            if (lastNonEmpty < 0) {
                return null;
            }
            StringBuilder sb = new StringBuilder(raw.length());
            for (int i = 0; i <= lastNonEmpty; i++) {
                String line = lines[i];
                int start = 0;
                int end = line.length();
                boolean isFirst = i == 0;
                boolean isLast = i == lastNonEmpty;
                if (!isFirst) {
                    while (start < end && isSpaceOrTab(line.charAt(start))) {
                        start++;
                    }
                }
                if (!isLast) {
                    while (end > start && isSpaceOrTab(line.charAt(end - 1))) {
                        end--;
                    }
                }
                if (start < end) {
                    sb.append(line, start, end);
                    if (!isLast) {
                        sb.append(' ');
                    }
                }
            }
            if (sb.isEmpty()) {
                return null;
            }
            return decodeHtmlEntities(sb.toString());
        }

        private static boolean isSpaceOrTab(char c) {
            return c == ' ' || c == '\t';
        }

        private static boolean hasNonSpaceOrTab(String line) {
            for (int i = 0; i < line.length(); i++) {
                if (!isSpaceOrTab(line.charAt(i))) {
                    return true;
                }
            }
            return false;
        }

        /// Decodes named and numeric HTML entities in JSX text and quoted attributes.
        /// Unrecognized entities remain literal.
        private String decodeHtmlEntities(String text) {
            if (text.indexOf('&') < 0) return text;
            StringBuilder sb = new StringBuilder(text.length());
            int i = 0, n = text.length();
            while (i < n) {
                char c = text.charAt(i);
                if (c != '&') { sb.append(c); i++; continue; }
                int semi = text.indexOf(';', i + 1);
                if (semi < 0 || semi - i > 10) { sb.append(c); i++; continue; } // Not an entity, original.
                String body = text.substring(i + 1, semi);
                String decoded = decodeEntityBody(body);
                if (decoded != null) {
                    sb.append(decoded);
                    i = semi + 1;
                } else {
                    sb.append(c); i++; // Unrecognized, original & retained.
                }
            }
            return sb.toString();
        }

        private String decodeEntityBody(String body) {
            return switch (body) {
                case "amp" -> "&";
                case "lt" -> "<";
                case "gt" -> ">";
                case "quot" -> "\"";
                case "apos" -> "'";
                case "nbsp" -> "\u00a0";
                default -> {
                    // Numeric entity &#39; / &#x27;
                    if (!body.startsWith("#")) yield null;
                    try {
                        int code = body.length() > 1 && (body.charAt(1) == 'x' || body.charAt(1) == 'X')
                                ? Integer.parseInt(body.substring(2), 16)
                                : Integer.parseInt(body.substring(1), 10);
                        yield (code < 0 || code > 0x10FFFF) ? null : new String(Character.toChars(code));
                    } catch (NumberFormatException e) {
                        yield null;
                    }
                }
            };
        }

        private String jsxTagExpression(String tagName) {
            // Namespace tags are not valid JavaScript expressions and must be passed as a full string to the factory.
            if (tagName.indexOf(':') >= 0 || tagName.indexOf('-') >= 0) {
                return stringLiteral(tagName);
            }
            // Member expressions / indexing / calls are passed through as component expressions.
            if (tagName.indexOf('.') >= 0 || tagName.indexOf('[') >= 0 || tagName.indexOf('(') >= 0) {
                return tagName;
            }
            if (!tagName.isEmpty()) {
                char first = tagName.charAt(0);
                if (Character.isUpperCase(first) || first == '_' || first == '$') {
                    return tagName;
                }
            }
            return stringLiteral(tagName);
        }

        private String attributeKey(String name) {
            if (!name.isEmpty() && isIdentifierStart(name.charAt(0))) {
                boolean valid = true;
                for (int i = 1; i < name.length(); i++) {
                    if (!isIdentifierPart(name.charAt(i))) {
                        valid = false;
                        break;
                    }
                }
                if (valid) {
                    return name;
                }
            }
            return stringLiteral(name);
        }

        private int readJsxNameEnd(int start) {
            int i = start;
            while (i < length) {
                char c = source.charAt(i);
                // < used for generic components <Foo<number>/> — stop at <, let the caller identify and skip generic arguments.
                if (Character.isWhitespace(c) || c == '/' || c == '>' || c == '{' || c == '=' || c == '<') {
                    break;
                }
                i++;
            }
            return i;
        }

        /// A function type's arrow is not the closing angle bracket of a type argument.
        private int skipGenericArgsIfPresent(int index) {
            if (index >= length || source.charAt(index) != '<') return index;
            int depth = 0;
            int i = index;
            while (i < length) {
                char c = source.charAt(i);
                if (c == '\'' || c == '"') { i = skipString(i, c); continue; }
                if (c == '`') { i = skipTemplate(i); continue; }
                if (c == '<') depth++;
                else if (c == '>' && peek(i - 1) != '=') { depth--; if (depth == 0) return i + 1; }
                else if (c == '/' && peek(i + 1) == '*') { i = skipBlockComment(i + 2); continue; }
                else if (c == '/' && peek(i + 1) == '/') { i = skipLineComment(i + 2); continue; }
                else if (depth == 1 && c == '/') return index;
                i++;
            }
            return index; // Not closed, treated as no-generic, let subsequent code throw the error.
        }

        private int readAttributeNameEnd(int start) {
            int i = start;
            while (i < length) {
                char c = source.charAt(i);
                if (Character.isWhitespace(c) || c == '/' || c == '>' || c == '=' || c == '{') {
                    break;
                }
                i++;
            }
            return i;
        }

        private boolean looksLikeJsxStart(int index) {
            int next = skipWhitespace(index + 1);
            if (next >= length) {
                return false;
            }
            char first = source.charAt(next);
            if (first == '/' || first == '>') {
                return true;
            }
            if (!isIdentifierStart(first) && first != '.' && first != '(' && first != '_') {
                return false;
            }
            return !looksLikeTsxGenericArrow(index);
        }

        /// Distinguishes generic arrow functions such as `<T,>(x: T) => x` from JSX opening tags.
        private boolean looksLikeTsxGenericArrow(int start) {
            int typeParametersEnd = skipGenericArgsIfPresent(start);
            if (typeParametersEnd == start) {
                return false;
            }
            int parameters = skipWhitespace(typeParametersEnd);
            if (peek(parameters) != '(') {
                return false;
            }
            int closeParameters = findMatchingParen(parameters);
            if (closeParameters < 0) {
                return false;
            }
            int afterParameters = skipWhitespace(closeParameters + 1);
            if (peek(afterParameters) == ':') {
                afterParameters = skipTsType(afterParameters + 1);
            }
            afterParameters = skipWhitespace(afterParameters);
            return peek(afterParameters) == '=' && peek(afterParameters + 1) == '>';
        }

        private int findMatchingParen(int openParen) {
            int depth = 0;
            for (int i = openParen; i < length; i++) {
                char c = source.charAt(i);
                if (c == '\'' || c == '"') { i = skipString(i, c) - 1; continue; }
                if (c == '`') { i = skipTemplate(i) - 1; continue; }
                if (c == '(') depth++;
                else if (c == ')' && --depth == 0) return i;
            }
            return -1;
        }

        private int skipTsType(int index) {
            int depth = 0;
            int i = index;
            while (i < length) {
                char c = source.charAt(i);
                if (c == '\'' || c == '"') { i = skipString(i, c); continue; }
                if (c == '`') { i = skipTemplate(i); continue; }
                if (c == '/' && peek(i + 1) == '*') { i = skipBlockComment(i + 2); continue; }
                if (c == '/' && peek(i + 1) == '/') { i = skipLineComment(i + 2); continue; }
                if (depth == 0 && (c == '=' || c == ',' || c == ';' || c == '\n' || c == '\r')) break;
                if ("<([{".indexOf(c) >= 0) depth++;
                if (">)]}".indexOf(c) >= 0 && !(c == '>' && peek(i - 1) == '=')) {
                    if (depth == 0) break;
                    depth--;
                }
                i++;
            }
            return i;
        }

        /**
         * A regex literal may begin immediately after a control statement's closing parenthesis,
         * e.g. {@code if (condition) /pattern/.test(value)}. A bare {@code )} is otherwise a
         * value boundary, so it must not classify {@code 10 / 2} as a regex.
         */
        private boolean followsControlCondition(int closingParen) {
            if (peek(closingParen) != ')') {
                return false;
            }
            int depth = 1;
            for (int i = closingParen - 1; i >= 0; i--) {
                char c = source.charAt(i);
                if (c == ')') {
                    depth++;
                } else if (c == '(' && --depth == 0) {
                    int wordEnd = previousNonWhitespace(i - 1);
                    if (wordEnd >= 1 && source.charAt(wordEnd) == '/' && source.charAt(wordEnd - 1) == '*') {
                        int commentStart = source.lastIndexOf("/*", wordEnd - 2);
                        if (commentStart < 0) {
                            return false;
                        }
                        wordEnd = previousNonWhitespace(commentStart - 1);
                    }
                    if (wordEnd < 0 || !isIdentifierPart(source.charAt(wordEnd))) {
                        return false;
                    }
                    int wordStart = wordEnd;
                    while (wordStart >= 0 && isIdentifierPart(source.charAt(wordStart))) {
                        wordStart--;
                    }
                    String keyword = source.substring(wordStart + 1, wordEnd + 1);
                    return "if".equals(keyword) || "while".equals(keyword)
                            || "for".equals(keyword) || "with".equals(keyword);
                }
            }
            return false;
        }

        private int skipWhitespace(int index) {
            int i = index;
            while (i < length && Character.isWhitespace(source.charAt(i))) {
                i++;
            }
            return i;
        }

        private char peek(int index) {
            return index >= 0 && index < length ? source.charAt(index) : '\0';
        }

        private int skipString(int start, char quote) {
            return NekoSourceLexerBase.skipString(source, length, start, quote);
        }

        private int skipTemplate(int start) {
            return NekoSourceLexerBase.skipTemplate(source, length, start);
        }

        private int skipLineComment(int start) {
            return NekoSourceLexerBase.skipLineComment(source, length, start);
        }

        private int skipBlockComment(int start) {
            return NekoSourceLexerBase.skipBlockComment(source, length, start);
        }

        private int skipRegex(int start) {
            return NekoSourceLexerBase.skipRegex(source, length, start);
        }

        private int previousNonWhitespace(int index) {
            return NekoSourceLexerBase.previousNonWhitespace(source, length, index);
        }

        private boolean isIdentifierStart(char c) {
            return NekoSourceLexerBase.isIdentifierStart(c);
        }

        private boolean isIdentifierPart(char c) {
            return NekoSourceLexerBase.isIdentifierPart(c);
        }

        private ParseResult factoryCall(int originalStart, GeneratedPart typeExpression, List<GeneratedPart> props, List<GeneratedPart> children, GeneratedPart keyExpression, int nextIndex) {
            if (automatic) {
                // Standard automatic runtime:
                // - 0/1 child → jsx(type, props, key?)
                // - 2+ children → jsxs(type, props, key?)
                // - children always go into props.children (single value or array); key is the third argument, not in props.
                boolean multi = multipleChildren(children);
                if (multi) {
                    usedJsxs = true;
                } else {
                    usedJsx = true;
                }
                GeneratedAssembler call = new GeneratedAssembler((multi ? jsxs : jsx) + "(", originalStart);
                call.append(typeExpression);
                call.append(", ");
                call.append(objectPart(props, children));
                if (keyExpression != null) {
                    call.append(", ");
                    call.append(keyExpression);
                }
                call.append(")");
                return new ParseResult(call.text(), call.mappings(), nextIndex);
            }
            GeneratedAssembler call = new GeneratedAssembler("globalThis.__nekoJsxFactory(", originalStart);
            call.append(typeExpression);
            call.append(", ");
            call.append(objectPart(props, List.of()));
            for (GeneratedPart child : children) {
                call.append(", ");
                call.append(child);
            }
            call.append(")");
            return new ParseResult(call.text(), call.mappings(), nextIndex);
        }

        private ParseResult fragmentCall(int originalStart, List<GeneratedPart> children, int nextIndex) {
            if (automatic) {
                // Fragment is a type value, not a callable function: jsx(Fragment, props) / jsxs(Fragment, props).
                usedFragment = true;
                boolean multi = multipleChildren(children);
                if (multi) {
                    usedJsxs = true;
                } else {
                    usedJsx = true;
                }
                GeneratedAssembler call = new GeneratedAssembler((multi ? jsxs : jsx) + "(", originalStart);
                call.append(fragment);
                call.append(", ");
                call.append(objectPart(List.of(), children));
                call.append(")");
                return new ParseResult(call.text(), call.mappings(), nextIndex);
            }
            GeneratedAssembler call = new GeneratedAssembler("globalThis.__nekoJsxFragment(", originalStart);
            for (int i = 0; i < children.size(); i++) {
                if (i > 0) {
                    call.append(", ");
                }
                call.append(children.get(i));
            }
            call.append(")");
            return new ParseResult(call.text(), call.mappings(), nextIndex);
        }

        private boolean multipleChildren(List<GeneratedPart> children) {
            return children.size() > 1 || (!children.isEmpty() && children.getFirst().isSpread());
        }

        private GeneratedPart objectPart(List<GeneratedPart> props, List<GeneratedPart> children) {
            if (props.isEmpty() && children.isEmpty()) return GeneratedPart.unmapped("null");
            GeneratedAssembler object = new GeneratedAssembler("{", -1);
            object.appendJoined(props);
            if (!children.isEmpty()) {
                if (!props.isEmpty()) object.append(", ");
                object.append("children: ");
                boolean multi = multipleChildren(children);
                if (multi) object.append("[");
                object.appendJoined(children);
                if (multi) object.append("]");
            }
            object.append("}");
            return new GeneratedPart(object.text(), object.mappings());
        }

        private String stringLiteral(String value) {
            if (value == null) {
                return "''";
            }
            return "'" + value.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "\\r") + "'";
        }

        private NekoCompileException jsxError(String message, int index) {
            int line = 1;
            int column = 1;
            int end = Math.max(0, Math.min(index, length));
            for (int i = 0; i < end; i++) {
                if (source.charAt(i) == '\n') {
                    line++;
                    column = 1;
                } else {
                    column++;
                }
            }
            return new NekoCompileException(message + " in " + file + " at " + line + ":" + column, line, column);
        }
    }

    private static final class GeneratedAssembler {
        private final StringBuilder text = new StringBuilder();
        private final List<NekoSourceMapBuilder.MappingPoint> mappings = new ArrayList<>();

        private GeneratedAssembler(String prefix, int originalOffset) {
            if (originalOffset >= 0) {
                mappings.add(new NekoSourceMapBuilder.MappingPoint(0, originalOffset));
            }
            text.append(prefix);
        }

        private void append(String value) {
            text.append(value);
        }

        private void appendOriginal(String source, int start, int end) {
            if (start >= end) return;
            int offset = text.length();
            text.append(source, start, end);
            mappings.add(new NekoSourceMapBuilder.MappingPoint(offset, start));
            for (int i = start; i < end; ) {
                int newline = source.indexOf('\n', i, end);
                if (newline < 0 || newline + 1 == end) break;
                i = newline + 1;
                mappings.add(new NekoSourceMapBuilder.MappingPoint(offset + i - start, i));
            }
        }

        private void appendJoined(List<GeneratedPart> parts) {
            for (int i = 0; i < parts.size(); i++) {
                if (i > 0) append(", ");
                append(parts.get(i));
            }
        }

        private void append(GeneratedPart part) {
            int offset = text.length();
            text.append(part.text());
            for (NekoSourceMapBuilder.MappingPoint mapping : part.mappings()) {
                mappings.add(new NekoSourceMapBuilder.MappingPoint(offset + mapping.generatedOffset(), mapping.originalOffset()));
            }
        }

        private String text() {
            return text.toString();
        }

        private List<NekoSourceMapBuilder.MappingPoint> mappings() {
            return mappings;
        }
    }

    private record JsxTransformResult(String code, String sourceMap) {}
    private record GeneratedPart(String text, List<NekoSourceMapBuilder.MappingPoint> mappings) {
        private boolean isSpread() {
            return text.startsWith("...");
        }

        private static GeneratedPart unmapped(String text) {
            return new GeneratedPart(text, List.of());
        }
    }
    private record ParseResult(String text, List<NekoSourceMapBuilder.MappingPoint> mappings, int nextIndex) {
        private GeneratedPart part() {
            return new GeneratedPart(text, mappings);
        }
    }
    private record AttributeResult(GeneratedPart part, int nextIndex, String name, GeneratedPart valuePart) {}
}
