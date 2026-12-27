package com.tkisor.nekojs.core.compiler;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.time.Duration;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AST shape tests for {@link ValParser}: string literals, const/let/var declarations, named
 * and computed member access, optional computed access, escape decoding, and malformed input
 * that must not hang.
 */
class ValParserTest {

    private static ValNode.Block parse(String source) {
        return ValParser.parse(source);
    }

    private static ValNode first(ValNode.Block block) {
        assertNotNull(block);
        assertEquals(1, block.stmts().size(), "expected single statement");
        return block.stmts().getFirst();
    }

    @Test
    void stringLiteralKeepsValueAndPosition() {
        ValNode.Block block = parse("const key = 'getServer';");
        ValNode.VarDecl decl = assertInstanceOf(ValNode.VarDecl.class, first(block));
        assertEquals(ValNode.DeclarationKind.CONST, decl.kind());
        ValNode.StringLiteral lit = assertInstanceOf(ValNode.StringLiteral.class, decl.init());
        assertEquals("getServer", lit.value());
    }

    @Test
    void stringLiteralDecodesCommonEscapes() {
        assertEquals("a\nb", stringValue("const s = 'a\\nb';"));
        assertEquals("tA", stringValue("const s = 't\\x41';"));
        assertEquals("q\"u", stringValue("const s = \"q\\\"u\";"));
        assertEquals("a\\b", stringValue("const s = 'a\\\\b';"));
    }

    private static String stringValue(String source) {
        ValNode.VarDecl decl = (ValNode.VarDecl) parse(source).stmts().getFirst();
        return ((ValNode.StringLiteral) decl.init()).value();
    }

    @Test
    void varDeclDistinguishesKinds() {
        assertEquals(ValNode.DeclarationKind.LET,
                ((ValNode.VarDecl) parse("let x = 1;").stmts().getFirst()).kind());
        assertEquals(ValNode.DeclarationKind.VAR,
                ((ValNode.VarDecl) parse("var y = 2;").stmts().getFirst()).kind());
    }

    @Test
    void commaSeparatedDeclarationsKeepEveryBindingAndKind() {
        for (String keyword : List.of("let", "var", "const")) {
            String declarations = keyword.equals("const")
                    ? "firstHost = null, firstRoot = null, secondHost = null, secondRoot = null;"
                    : "firstHost, firstRoot, secondHost, secondRoot;";
            ValNode.Block block = parse(keyword + " " + declarations);
            assertEquals(List.of("firstHost", "firstRoot", "secondHost", "secondRoot"),
                    block.stmts().stream().map(node -> assertInstanceOf(ValNode.VarDecl.class, node).name()).toList());
            assertEquals(List.of("firstHost", "firstRoot", "secondHost", "secondRoot"),
                    List.copyOf(block.scope().keySet()));
            for (ValNode node : block.stmts()) {
                assertEquals(ValNode.DeclarationKind.valueOf(keyword.toUpperCase(Locale.ROOT)),
                        assertInstanceOf(ValNode.VarDecl.class, node).kind());
            }
        }
    }

    @Test
    void declarationSeparatorsExcludeNestedInitializerCommas() {
        ValNode.Block block = parse("const first = Item.of('stone', 1), "
                + "grouped = (left, right), values = [left, right], "
                + "options = { pair: [left, right] }, callback = (ctx, gui) => ctx.rect(1, 2), last = Utils;");
        assertEquals(List.of("first", "grouped", "values", "options", "callback", "last"),
                block.stmts().stream().map(node -> assertInstanceOf(ValNode.VarDecl.class, node).name()).toList());
        assertEquals(List.of("first", "grouped", "values", "options", "callback", "last"),
                List.copyOf(block.scope().keySet()));
        ValNode.CallExpr call = assertInstanceOf(ValNode.CallExpr.class,
                assertInstanceOf(ValNode.VarDecl.class, block.stmts().getFirst()).init());
        assertEquals(2, call.args().size());
        ValNode.ArrowFunc callback = assertInstanceOf(ValNode.ArrowFunc.class,
                assertInstanceOf(ValNode.VarDecl.class, block.stmts().get(4)).init());
        assertEquals(List.of("ctx", "gui"), callback.params());
    }

    @Test
    void multilineDeclaratorsAndInitializerBoundariesPreserveFollowingStatements() {
        ValNode.Block block = parse("let first = 'comma,inside', /* separator */\n"
                + " second = Utils\nsecond.getServer();\n"
                + "{ var localFirst, localSecond; localSecond.bindRoot(); }");
        assertEquals(4, block.stmts().size());
        assertEquals(List.of("first", "second"), List.copyOf(block.scope().keySet()));
        assertInstanceOf(ValNode.CallExpr.class, block.stmts().get(2));
        ValNode.Block nested = assertInstanceOf(ValNode.Block.class, block.stmts().get(3));
        assertEquals(List.of("localFirst", "localSecond"), List.copyOf(nested.scope().keySet()));
        assertEquals(3, nested.stmts().size());
    }

    @Test
    void compoundInitializersRetainEveryMemberAndOriginalOffset() {
        for (String expression : List.of("[Utils.serverTel()]", "true && Utils.serverTel()",
                "1 + Utils.serverTel()", "true ? Utils.serverTel() : Item.empty()",
                "(1 + Utils.serverTel())")) {
            String source = "const value = " + expression + ", later = Utils;";
            ValNode.Block block = parse(source);
            assertEquals(List.of("value", "later"), List.copyOf(block.scope().keySet()));
            ValNode.VarDecl declaration = assertInstanceOf(ValNode.VarDecl.class, block.stmts().getFirst());
            ValNode.MemberAccess member = findMember(declaration.init(), "serverTel");
            assertNotNull(member, expression);
            assertEquals(source.indexOf("serverTel"), member.start(), expression);
            if (declaration.init() instanceof ValNode.Block fragments) {
                assertTrue(fragments.scope().isEmpty(), "expression fragments must not declare operands");
            }
        }
    }

    @Test
    void prefixOperatorsAfterNewlinesStartSeparateStatements() {
        for (String operator : List.of("!", "++", "--")) {
            String source = "let value = Utils\n" + operator + "missing.call();";
            ValNode.Block block = parse(source);
            ValNode.VarDecl declaration = assertInstanceOf(ValNode.VarDecl.class, block.stmts().getFirst());
            assertEquals("Utils", assertInstanceOf(ValNode.Identifier.class, declaration.init()).name());
            assertNotNull(findMember(block, "call"), operator);
            assertTrue(declaration.end() <= source.indexOf(operator));
        }
        ValNode.VarDecl declaration = assertInstanceOf(ValNode.VarDecl.class,
                parse("const value = 1\n + Utils.serverTel();").stmts().getFirst());
        assertNotNull(findMember(declaration.init(), "serverTel"));
    }

    private static ValNode.MemberAccess findMember(ValNode node, String name) {
        if (node instanceof ValNode.MemberAccess member) {
            if (name.equals(member.member())) return member;
            return findMember(member.object(), name);
        }
        if (node instanceof ValNode.CallExpr call) {
            ValNode.MemberAccess member = findMember(call.callee(), name);
            if (member != null) return member;
            for (ValNode argument : call.args()) {
                member = findMember(argument, name);
                if (member != null) return member;
            }
        }
        if (node instanceof ValNode.Block block) {
            for (ValNode statement : block.stmts()) {
                ValNode.MemberAccess member = findMember(statement, name);
                if (member != null) return member;
            }
        }
        if (node instanceof ValNode.ArrowFunc arrow) {
            for (ValNode expression : arrow.body()) {
                ValNode.MemberAccess member = findMember(expression, name);
                if (member != null) return member;
            }
        }
        if (node instanceof ValNode.VarDecl declaration) return findMember(declaration.init(), name);
        return null;
    }

    @Test
    void arrayLiteralKeepsItsReceiverElementsAndMemberOffsets() {
        String source = "[Utils.getServer(), /* ] */ ['x', 'y'],].includes(mode)";
        ValNode.CallExpr call = assertInstanceOf(ValNode.CallExpr.class, first(parse(source)));
        ValNode.MemberAccess member = assertInstanceOf(ValNode.MemberAccess.class, call.callee());
        assertEquals("includes", member.member());
        assertEquals(source.indexOf("includes"), member.start());
        ValNode.Block elements = assertInstanceOf(ValNode.Block.class, member.object());
        assertTrue(elements.scope().isEmpty(), "Literal contents do not introduce a declaration scope");
        assertEquals(0, elements.start());
        assertEquals(source.indexOf(".includes"), elements.end());
        assertEquals(2, elements.stmts().size());
        assertNotNull(findMember(elements, "getServer"));
        ValNode.Block nested = assertInstanceOf(ValNode.Block.class, elements.stmts().get(1));
        assertEquals(2, nested.stmts().size());
        assertEquals("mode", assertInstanceOf(ValNode.Identifier.class, call.args().getFirst()).name());
    }

    @Test
    void prefixKeywordsGiveArrayOperandsTheirOwnMemberChains() {
        for (String prefix : List.of("return", "throw", "await", "yield", "typeof", "void", "delete")) {
            String source = prefix + " /* before */ [ingredient.test(Item.of('minecraft:stone')), "
                    + "ingredient.test(Item.of('minecraft:oak_planks'))] /* after */ .join(',')";
            var call = assertInstanceOf(ValNode.CallExpr.class, first(parse(source)), source);
            var member = assertInstanceOf(ValNode.MemberAccess.class, call.callee());
            assertEquals("join", member.member());
            assertEquals(source.indexOf("join"), member.start());
            var array = assertInstanceOf(ValNode.Block.class, member.object());
            assertEquals(source.indexOf('['), array.start());
            assertEquals(source.indexOf(']') + 1, array.end());
            assertEquals(2, array.stmts().size());
            for (ValNode element : array.stmts()) {
                assertNotNull(findMember(element, "test"));
                assertNotNull(findMember(element, "of"));
            }
        }
    }

    @Test
    void computedKeysRetainTheirReceiverAndAllOperandsBeforeTheNextMember() {
        String source = "obj.return?.[choose(), /* ] */ fallback()].finish()";
        var call = assertInstanceOf(ValNode.CallExpr.class, first(parse(source)));
        var member = assertInstanceOf(ValNode.MemberAccess.class, call.callee());
        assertEquals("finish", member.member());
        var computed = assertInstanceOf(ValNode.ComputedMemberAccess.class, member.object());
        assertTrue(computed.optional());
        assertEquals("return", assertInstanceOf(ValNode.MemberAccess.class, computed.object()).member());
        assertEquals(2, assertInstanceOf(ValNode.Block.class, computed.key()).stmts().size());
    }

    @Test
    void quotedBracketNormalizedToNamedMemberAccess() {
        ValNode.Block block = parse("e['getServer']()");
        ValNode.CallExpr call = assertInstanceOf(ValNode.CallExpr.class, first(block));
        ValNode.MemberAccess access = assertInstanceOf(ValNode.MemberAccess.class, call.callee());
        assertEquals("getServer", access.member());
        assertTrue(access.bracket());
    }

    @Test
    void doubleQuotedBracketNormalized() {
        ValNode.Block block = parse("e[\"server\"]");
        ValNode.MemberAccess access = assertInstanceOf(ValNode.MemberAccess.class, first(block));
        assertEquals("server", access.member());
        assertTrue(access.bracket());
    }

    @Test
    void computedBracketKeepsKeyExpression() {
        ValNode.Block block = parse("e[key]()");
        ValNode.CallExpr call = assertInstanceOf(ValNode.CallExpr.class, first(block));
        ValNode.ComputedMemberAccess computed =
                assertInstanceOf(ValNode.ComputedMemberAccess.class, call.callee());
        ValNode.Identifier key = assertInstanceOf(ValNode.Identifier.class, computed.key());
        assertEquals("key", key.name());
    }

    @Test
    void optionalComputedBracketMarkedOptional() {
        ValNode.Block block = parse("e?.[key]");
        ValNode.ComputedMemberAccess computed =
                assertInstanceOf(ValNode.ComputedMemberAccess.class, first(block));
        assertTrue(computed.optional());
    }

    @Test
    void optionalChainedMember() {
        ValNode.Block block = parse("e?.getServer()");
        ValNode.CallExpr call = assertInstanceOf(ValNode.CallExpr.class, first(block));
        ValNode.MemberAccess access = assertInstanceOf(ValNode.MemberAccess.class, call.callee());
        assertEquals("getServer", access.member());
    }

    @Test
    void chainedCallsKeepNestedShape() {
        ValNode.Block block = parse("e.getPlayer().getServer()");
        ValNode.CallExpr outer = assertInstanceOf(ValNode.CallExpr.class, first(block));
        ValNode.MemberAccess outerAccess = assertInstanceOf(ValNode.MemberAccess.class, outer.callee());
        assertEquals("getServer", outerAccess.member());
        ValNode.CallExpr inner = assertInstanceOf(ValNode.CallExpr.class, outerAccess.object());
        ValNode.MemberAccess innerAccess = assertInstanceOf(ValNode.MemberAccess.class, inner.callee());
        assertEquals("getPlayer", innerAccess.member());
    }

    @Test
    void commentsBetweenChainedCallsKeepTheReceiverAndMemberOffset() {
        String source = "e.getPlayer() // keep the receiver\r\n"
                + "// continue the chain\r\n.getServer();";
        ValNode.CallExpr outer = assertInstanceOf(ValNode.CallExpr.class, first(parse(source)));
        ValNode.MemberAccess member = assertInstanceOf(ValNode.MemberAccess.class, outer.callee());
        assertEquals("getServer", member.member());
        assertEquals(source.indexOf("getServer"), member.start());
        ValNode.CallExpr inner = assertInstanceOf(ValNode.CallExpr.class, member.object());
        assertEquals("getPlayer", assertInstanceOf(ValNode.MemberAccess.class, inner.callee()).member());
    }

    @Test
    void commentsMaySeparateMemberKeysAndCallArguments() {
        for (String source : List.of(
                "e./* member */getServer(/* empty */);",
                "e?./* member */getServer(/* empty */);",
                "e[/* key */'getServer'/* end */](/* first */'// literal'/* separator */, /* next */'/* literal */'/* end */);")) {
            ValNode.CallExpr call = assertInstanceOf(ValNode.CallExpr.class, first(parse(source)), source);
            ValNode.MemberAccess member = assertInstanceOf(ValNode.MemberAccess.class, call.callee(), source);
            assertEquals("getServer", member.member(), source);
            assertEquals(source.indexOf(member.bracket() ? "'getServer'" : "getServer"), member.start(), source);
            if (member.bracket()) {
                assertEquals(2, call.args().size());
                assertEquals("// literal", assertInstanceOf(ValNode.StringLiteral.class, call.args().get(0)).value());
                assertEquals("/* literal */", assertInstanceOf(ValNode.StringLiteral.class, call.args().get(1)).value());
            } else {
                assertTrue(call.args().isEmpty(), source);
            }
        }
    }

    @Test
    void commentedComputedAccessAndFollowingStatementsKeepTheirBoundaries() {
        String source = "e /* receiver */ ?.[/* key */key/* end */](); // statement\r\n"
                + "after(); /* eof */";
        ValNode.Block block = parse(source);
        assertEquals(2, block.stmts().size());
        ValNode.CallExpr firstCall = assertInstanceOf(ValNode.CallExpr.class, block.stmts().get(0));
        ValNode.ComputedMemberAccess member = assertInstanceOf(ValNode.ComputedMemberAccess.class, firstCall.callee());
        assertTrue(member.optional());
        assertEquals("key", assertInstanceOf(ValNode.Identifier.class, member.key()).name());
        ValNode.CallExpr following = assertInstanceOf(ValNode.CallExpr.class, block.stmts().get(1));
        assertEquals("after", assertInstanceOf(ValNode.Identifier.class, following.callee()).name());
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            for (String tail : List.of("// eof", "/* eof */")) {
                assertInstanceOf(ValNode.CallExpr.class, first(parse("e.getServer() " + tail)));
            }
            parse("e.getServer() /* unclosed");
            parse("e.getServer() /*");
        });
    }

    @Test
    void shorthandMethodsKeepTheirPropertyKeysParametersAndBodyLocations() {
        String source = "const owner = /* literal */ { key: 'live', get /* key */ (cb) /* body */ { cb(null, this.key) }, "
                + "async run(next) { next() }, 'notify'(done) { done() }, *items(emit) { emit() }, "
                + "get value() { return this.key }, set value(input) { input() } };";
        var variable = assertInstanceOf(ValNode.VarDecl.class, first(parse(source)));
        var object = assertInstanceOf(ValNode.Block.class, variable.init());
        var methods = object.stmts().stream().filter(ValNode.ObjectMethod.class::isInstance)
                .map(ValNode.ObjectMethod.class::cast).toList();
        assertEquals(List.of("get", "run", "notify", "items", "value", "value"),
                methods.stream().map(ValNode.ObjectMethod::key).toList());
        var method = methods.getFirst();
        assertEquals(source.indexOf("get"), method.start());
        assertEquals(source.indexOf(", async"), method.end());
        assertEquals(List.of("cb"), method.params());
        var call = assertInstanceOf(ValNode.CallExpr.class, first(method.body()));
        var callback = assertInstanceOf(ValNode.Identifier.class, call.callee());
        assertEquals("cb", callback.name());
        assertEquals(source.indexOf("cb(null"), callback.start());
        assertEquals("key", assertInstanceOf(ValNode.MemberAccess.class, call.args().getLast()).member());
    }

    @Test
    void asyncFunctionsRetainTheirParametersBodiesAndOffsets() {
        String source = "const test = async () => {};";
        var initializer = assertInstanceOf(ValNode.VarDecl.class, first(parse(source))).init();
        var empty = assertInstanceOf(ValNode.ArrowFunc.class, initializer);
        assertEquals(List.of(), empty.params());
        assertEquals(source.indexOf("async"), empty.start());
        assertEquals(source.indexOf(';'), empty.end());

        String call = "register(async /* prefix */ ( /* a */ ctx, // b\n gui, ) /* end */ => /* body */ { ctx.draw(gui); }, after);";
        var registration = assertInstanceOf(ValNode.CallExpr.class, first(parse(call)));
        assertEquals(2, registration.args().size());
        var arrow = assertInstanceOf(ValNode.ArrowFunc.class, registration.args().getFirst());
        assertEquals(List.of("ctx", "gui"), arrow.params());
        assertEquals(call.indexOf("async"), arrow.start());
        assertEquals(call.indexOf(", after"), arrow.end());
        assertEquals(call.indexOf("draw"), findMember(arrow, "draw").start());

        var single = assertInstanceOf(ValNode.ArrowFunc.class, first(parse("async /* prefix */ x /* end */ => x.run()")));
        assertEquals(List.of("x"), single.params());
        assertNotNull(findMember(single, "run"));
        var function = assertInstanceOf(ValNode.FuncDecl.class, first(parse(
                "async /* prefix */ function load /* params */ ( /* arg */ input ) /* body */ { input.run(); }")));
        assertEquals("load", function.name());
        assertEquals(List.of("input"), function.params());
        assertEquals(1, function.body().size());
    }

    @Test
    void asyncRemainsAnIdentifierOutsideAsyncFunctionHeads() {
        for (String source : List.of("async()", "async /* call */ (x => x)", "async(() => 1)", "async\n(value)")) {
            var call = assertInstanceOf(ValNode.CallExpr.class, first(parse(source)), source);
            var identifier = assertInstanceOf(ValNode.Identifier.class, call.callee(), source);
            assertEquals("async", identifier.name(), source);
            assertEquals("async".length(), identifier.end(), source);
        }
        for (String separator : List.of("\n", "\r\n", "/*\n*/", "\u2028", "\u2029")) {
            var statements = parse("async" + separator + "function load() {}").stmts();
            assertEquals(2, statements.size(), separator);
            assertEquals("async", assertInstanceOf(ValNode.Identifier.class, statements.getFirst()).name());
            assertEquals("load", assertInstanceOf(ValNode.FuncDecl.class, statements.getLast()).name());
        }
    }

    @Test
    void parenthesizedArrowParametersAndGroupingKeepDistinctShapes() {
        ValNode.ArrowFunc twoParameters = assertInstanceOf(
                ValNode.ArrowFunc.class, first(parse("(ctx, gui) => ctx.rect()")));
        assertEquals(List.of("ctx", "gui"), twoParameters.params());

        ValNode.ArrowFunc noParameters = assertInstanceOf(
                ValNode.ArrowFunc.class, first(parse("() => console.log('ok')")));
        assertEquals(List.of(), noParameters.params());

        ValNode.Identifier grouped = assertInstanceOf(
                ValNode.Identifier.class, first(parse("(value)")));
        assertEquals("value", grouped.name());
    }

    @Test
    void conditionalArrowBodyRemainsOneArgumentAndPreservesBothBranches() {
        String source = "event.registerItem('stick', 'energy', (stack, context) => "
                + "context.ready() && context.enabled ? store.energy(stack) : store.empty()); "
                + "event.registerEntity('pig', 'fluid', (entity, side) => store.fluids(entity));";
        ValNode.Block block = parse(source);
        assertEquals(2, block.stmts().size());
        ValNode.CallExpr registration = assertInstanceOf(ValNode.CallExpr.class, block.stmts().getFirst());
        assertEquals(3, registration.args().size());
        ValNode.ArrowFunc provider = assertInstanceOf(ValNode.ArrowFunc.class, registration.args().get(2));
        assertEquals(List.of("stack", "context"), provider.params());
        assertEquals(source.indexOf("); event.registerEntity"), provider.end());
        for (String member : List.of("ready", "enabled", "energy", "empty")) {
            assertNotNull(findMember(provider, member), member);
        }
        ValNode.CallExpr following = assertInstanceOf(ValNode.CallExpr.class, block.stmts().get(1));
        assertEquals(3, following.args().size());
        assertEquals("registerEntity", assertInstanceOf(ValNode.MemberAccess.class, following.callee()).member());
    }

    @Test
    void nestedArrowExpressionsDoNotConsumeFollowingCallArguments() {
        String source = "register('block', (level, position, state, owner, side) => "
                + "side === north ? storage.find(level, position, inner => "
                + "inner.allowed ? owner.first() : owner.second()) : owner.fallback(), 'tail');";
        ValNode.CallExpr registration = assertInstanceOf(ValNode.CallExpr.class, first(parse(source)));
        assertEquals(3, registration.args().size());
        assertEquals("tail", assertInstanceOf(ValNode.StringLiteral.class, registration.args().get(2)).value());
        ValNode.ArrowFunc provider = assertInstanceOf(ValNode.ArrowFunc.class, registration.args().get(1));
        assertEquals(List.of("level", "position", "state", "owner", "side"), provider.params());
        for (String member : List.of("find", "allowed", "first", "second", "fallback")) {
            assertNotNull(findMember(provider, member), member);
        }
        assertEquals(source.indexOf(", 'tail'"), provider.end());
    }

    @Test
    void binaryArrowBodyKeepsNestedCommasAndCommentedDelimiters() {
        String source = "register(owner => owner.enabled() /* , ) ; */ && "
                + "store.lookup('comma,inside', owner.read()) || owner.fallback(), after);";
        ValNode.CallExpr registration = assertInstanceOf(ValNode.CallExpr.class, first(parse(source)));
        assertEquals(2, registration.args().size());
        assertEquals("after", assertInstanceOf(ValNode.Identifier.class, registration.args().get(1)).name());
        ValNode.ArrowFunc provider = assertInstanceOf(ValNode.ArrowFunc.class, registration.args().getFirst());
        for (String member : List.of("enabled", "lookup", "read", "fallback")) {
            assertNotNull(findMember(provider, member), member);
        }
    }

    @Test
    void multilineArrowExpressionsPreserveTheNextStatement() {
        String source = "const provider = owner => owner.ready()\n && owner.read()\n"
                + "provider.configure();";
        ValNode.Block block = parse(source);
        assertEquals(2, block.stmts().size());
        ValNode.ArrowFunc provider = assertInstanceOf(ValNode.ArrowFunc.class,
                assertInstanceOf(ValNode.VarDecl.class, block.stmts().getFirst()).init());
        assertNotNull(findMember(provider, "ready"));
        assertNotNull(findMember(provider, "read"));
        assertEquals("configure", assertInstanceOf(ValNode.MemberAccess.class,
                assertInstanceOf(ValNode.CallExpr.class, block.stmts().get(1)).callee()).member());
    }

    @Test
    void malformedInputDoesNotHang() {
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            parse("TestEvents.started((e) => { ; ; @#$ { ( ( }");
            parse("e[;]");
            parse("e[");
            parse("e.getServer( ; }");
            parse("const x = 'unclosed");
            parse("?.[");
            parse("[");
            parse("[[, ;");
        });
    }

    @Test
    void computedKeyWithConstStringAliasIsPreserved() {
        ValNode.Block block = parse("const k = 'getServer'; e[k]()");
        assertEquals(2, block.stmts().size());
        ValNode.CallExpr call = assertInstanceOf(ValNode.CallExpr.class, block.stmts().get(1));
        ValNode.ComputedMemberAccess computed =
                assertInstanceOf(ValNode.ComputedMemberAccess.class, call.callee());
        ValNode.Identifier key = assertInstanceOf(ValNode.Identifier.class, computed.key());
        assertEquals("k", key.name());
    }

    @Test
    void emptyIdentForUnparseablePartsDoesNotThrow() {
        // Template strings and malformed brackets must not throw.
        List<ValNode> stmts = parse("const s = `x${e.getServeer()}`;").stmts();
        assertTrue(stmts.size() >= 1);
    }

    @Test
    void templateSubstitutionRegexAfterBitwiseOperatorsPreservesFollowingDeclarations() {
        ValNode.Block block = parse(
                "const x = `${1 ^ /[}`]/.test('x')}`;\n"
                        + "const y = `${~ /[}`]/.test('y')}`;\n"
                        + "const after = 'kept';");
        assertEquals(List.of("x", "y", "after"),
                block.stmts().stream().map(node -> assertInstanceOf(ValNode.VarDecl.class, node).name()).toList());
        ValNode.VarDecl afterDecl = assertInstanceOf(ValNode.VarDecl.class, block.stmts().get(2));
        assertEquals("kept", assertInstanceOf(ValNode.StringLiteral.class, afterDecl.init()).value());

        // Unterminated template / interpolation / regex inside initializer must still finish without throwing or hanging.
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            parse("const a = `${1 ^ /unclosed");
            parse("const b = `${1 ^ /[}`");
            parse("const c = `${a + b");
        });
    }
}
