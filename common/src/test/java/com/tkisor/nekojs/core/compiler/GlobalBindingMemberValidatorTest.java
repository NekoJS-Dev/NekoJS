package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.JavaMemberIndex;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.ScriptBindingSchema;
import com.tkisor.nekojs.api.event.ScriptErrorReporter;
import com.tkisor.nekojs.bindings.RecipeSchemaBinding;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.tkisor.nekojs.script.ScriptTypeEnv;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Focused tests for the global binding member preflight outside events: a spelling check of member
 * access to schema bindings (Utils, Item, ... including event groups) anywhere in a script. The
 * production schema is registered by {@code ScriptEnvironmentFactory}: environment bindings,
 * managed globals and event groups.
 */
class GlobalBindingMemberValidatorTest {

    public static class UtilsJS {
        public void serverTell(String message) {
        }

        public Object getServer() {
            return new Object();
        }
    }

    /** Used by the chained type flow: of returns TestStackJS. */
    public static class TestItemJS {
        public static TestStackJS of(String id) {
            return new TestStackJS();
        }

        public static TestStackJS empty() {
            return new TestStackJS();
        }
    }

    public static class TestStackJS {
        public TestStackJS withCount(int count) {
            return this;
        }

        public String getId() {
            return "";
        }
    }

    private final List<String> reported = new ArrayList<>();
    private ScriptBindingSchema.View view;

    @BeforeEach
    void setUp() {
        TestPlatformInit.ensureInitialized();
        ScriptErrorReporter.set((type, kind, t) -> reported.add(String.valueOf(t.getMessage())));
        view = new ScriptBindingSchema.View(Map.of(
                "Utils", new ScriptBindingSchema.BindingMembers(JavaMemberIndex.allMembersOf(UtilsJS.class)),
                "Item", new ScriptBindingSchema.BindingMembers(
                        JavaMemberIndex.allMembersOf(TestItemJS.class), Set.of(TestItemJS.class)),
                 "ServerEvents", new ScriptBindingSchema.BindingMembers(Set.of("recipes", "started"))),
        // In production ScriptEnvironmentFactory collects these from the running Context; the test
        // provides a minimal built-in set
                Set.of("console", "Math", "JSON", "globalThis", "this", "arguments", "super"));
    }

    @AfterEach
    void tearDown() {
        ScriptErrorReporter.set(ScriptErrorReporter.Reporter.NOOP);
    }

    private static Path file(String name) {
        return ScriptTypeEnv.scriptsDir(ScriptType.SERVER).resolve(name + ".js");
    }

    private void validate(Path file, String source) {
        GlobalBindingMemberValidator.validate(file, source, view);
    }

    @Test
    void negatedArrayLiteralMethodIsNotAnUnknownGlobal() {
        validate(file("array-literal-member"),
                "const mode = 'idle'; if (!['replace', 'poison'].includes(mode)) {}\n");

        assertTrue(reported.isEmpty(), "Array method access must not become a free identifier: " + reported);
    }

    @Test
    void shorthandMethodsOnlyIntroduceBindingsInsideTheirOwnBodies() {
        validate(file("object-method"), """
                const owner = { key: "live", get(cb) { cb(null, this.key) } }
                const nested = { inner: { run(arg) { arg(); } } }
                const factory = () => ({ run(Utils) { Utils.local(); } })
                function create() { return { run(send) { send(); } }; }
                console.log({ /* member */ fire /* name */ (done) { done(); } });
                """);
        assertTrue(reported.isEmpty(), "Object methods should bind their own parameters: " + reported);

        validate(file("object-method-scope"), """
                const owner = {
                    get(cb) { const local = cb; local(); missing(); Utils.serverTel(); },
                    other() { cb(); local(); },
                    read: valueCall()
                };
                get();
                """);
        for (String name : List.of("cb", "local", "get", "missing", "valueCall")) {
            assertTrue(reported.stream().anyMatch(message -> message.contains("Unknown identifier '" + name + "'")),
                    name + ": " + reported);
        }
        assertTrue(reported.stream().anyMatch(message -> message.contains("no member 'serverTel'")), reported.toString());
        assertEquals(6, reported.size(), reported.toString());
    }

    @Test
    void callsBeforeIndependentBlocksRemainCallsInControlFlowAndFunctionBodies() {
        for (String source : List.of(
                "get(cb)\n{ cb() }",
                "{ get(cb)\n{ cb() } }",
                "function run() { get(cb)\n{ cb() } }",
                "if (true) { get(cb)\n{ cb() } }",
                "for (;;) { get(cb)\n{ cb() } break; }",
                "const owner = { run() { get(cb)\n{ cb() } } };")) {
            reported.clear();
            validate(file("separate-block"), source);
            assertEquals(2, reported.size(), source + ": " + reported);
            for (String name : List.of("get", "cb")) {
                assertTrue(reported.stream().anyMatch(message -> message.contains("Unknown identifier '" + name + "'")),
                        source + ": " + reported);
            }
        }
    }

    @Test
    void returnedArrayMethodsDoNotBecomeFreeCallsInModuleFunctions() {
        validate(file("returned-array"), """
                import { ServerEvents } from "nekojs:event/versioned"
                function tagResult(ingredient) {
                    try {
                        return [ingredient.test(Item.of("minecraft:stone")), ingredient.test(Item.of("minecraft:oak_planks"))].join(",")
                    } catch (e) { return e }
                }
                function other() { return [1, 2] /* receiver */ ?.map(value => value) }
                """);
        assertTrue(reported.isEmpty(), "The returned array must own the method call: " + reported);
    }

    @Test
    void arrayAndComputedMemberChainsKeepNestedAndStandaloneDiagnostics() {
        validate(file("array-member-errors"), """
                function collect(values) {
                    const selected = values[missing(), fallback()]?.finish();
                    return /* array */ [Utils.serverTel(), absent.call()] /* receiver */ .join(separator());
                }
                join();
                """);
        for (String name : List.of("missing", "fallback", "absent", "separator", "join")) {
            assertEquals(1, reported.stream().filter(message -> message.contains("Unknown identifier '" + name + "'")).count(),
                    name + ": " + reported);
        }
        assertTrue(reported.stream().anyMatch(message -> message.contains("no member 'serverTel'")), reported.toString());
        assertEquals(6, reported.size(), reported.toString());
    }

    @Test
    void literalMembersDoNotLeakThroughConditionOrInitializerRecovery() {
        for (String expression : List.of(
                "['replace', 'poison'].includes(mode)",
                "!['replace', 'poison'].includes(mode)",
                "[].includes(mode)",
                "[['replace'], /* ] inside a comment */ ['poison']][0].includes(mode)",
                "[, ...['replace'],].includes(mode)",
                "['replace'].map(value => value).includes(mode)",
                "['replace']['includes'](mode)")) {
            validate(file("array-literal-variants"), "const mode = 'idle'; const result = " + expression + ";");
            assertTrue(reported.isEmpty(), expression + ": " + reported);
        }
    }

    @Test
    void literalReceiversKeepNestedDiagnosticsAndDoNotWhitelistMemberNames() {
        validate(file("array-literal-errors"),
                "[Utils.serverTel('bad'), missing.call(), () => Item.empty().getIdd()]"
                        + ".includes(unknown()); includes();");

        for (String diagnostic : List.of("no member 'serverTel'", "Unknown identifier 'missing'",
                "no member 'getIdd'", "Unknown identifier 'unknown'", "Unknown identifier 'includes'")) {
            assertTrue(reported.stream().anyMatch(message -> message.contains(diagnostic)),
                    "Nested and standalone diagnostics must remain active: " + diagnostic + ": " + reported);
        }
        assertEquals(1, reported.stream().filter(message -> message.contains("Unknown identifier 'includes'")).count(),
                "Only the standalone call is an unknown global");
    }

    @Test
    void flagsTypoedBindingMemberAnywhereInTheFile() {
        validate(file("typo"),
                "Utils.serverTel('hi')\r\nServerEvents.recipes(event => {\r\n  Utils.serverTel2('x')\r\n})\r\n");

        assertTrue(reported.stream().anyMatch(m -> m.contains("'Utils' has no member 'serverTel'")),
                "top-level typo must be reported: " + reported);
        assertTrue(reported.stream().anyMatch(m -> m.contains("'serverTel2'")),
                "typos inside callbacks must be reported too: " + reported);
    }

    @Test
    void flagsTypoedEventNameOnGroupBinding() {
        validate(file("evt"), "ServerEvents.recipez(event => {})\r\n");

        assertTrue(reported.stream().anyMatch(m -> m.contains("'ServerEvents' has no member 'recipez'")),
                "event-name typos on group bindings must be reported: " + reported);
    }

    @Test
    void knownMembersAndConstAliasAreNotFlagged() {
        validate(file("ok"),
                "Utils.serverTell('hi')\r\nconst u = Utils\r\nu.getServer()\r\nServerEvents.recipes(event => {})\r\n");

        assertTrue(reported.isEmpty(), "known members (direct + const alias) must not be reported: " + reported);
    }

    @Test
    void mapKeysAreRuntimePropertiesButCallsAndTheBindingStayChecked() {
        view = new ScriptBindingSchema.View(Map.of(
                "RecipeSchema", new ScriptBindingSchema.BindingMembers(
                        JavaMemberIndex.allMembersOf(RecipeSchemaBinding.class), Set.of(RecipeSchemaBinding.class))),
                Set.of("console"));

        validate(file("schema-description"), """
                const schema = RecipeSchema.describe("fabric_ci", "script_smelting")
                if (!schema.exists || schema.type !== "minecraft:smelting") console.error("missing")
                const fields = RecipeSchema.describe("fabric_ci", "script_smelting").fields
                const alias = schema
                alias["hasHandler"]
                schema.get("fields")
                """);
        assertTrue(reported.isEmpty(), "Map keys are not Java members: " + reported);

        validate(file("map-method-typos"), """
                RecipeSchema.descrbe("fabric_ci", "script_smelting")
                RecipeSchema.describe("fabric_ci", "script_smelting").containsKeey("type")
                """);
        assertEquals(2, reported.size(), reported.toString());
        assertTrue(reported.stream().anyMatch(m -> m.contains("no member 'descrbe'")));
        assertTrue(reported.stream().anyMatch(m -> m.contains("no member 'containsKeey'")));
    }

    @Test
    void chainedMemberTypoIsFlaggedViaTypeFlow() {
        validate(file("chain"),
                "const s = Item.of('minecraft:stone')\r\ns.withCont(3)\r\nItem.empty().getIdd()\r\n");

        assertTrue(reported.stream().anyMatch(m -> m.contains("no member 'withCont'")),
                "second-level typo via local must be reported: " + reported);
        assertTrue(reported.stream().anyMatch(m -> m.contains("no member 'getIdd'")),
                "chained typo on call result must be reported: " + reported);
    }

    @Test
    void chainedLegitimateAccessIsNotFlagged() {
        validate(file("chainok"),
                "Item.of('minecraft:stone').withCount(3).getId()\r\n");

        assertTrue(reported.isEmpty(), "legit chains must not be reported: " + reported);
    }

    @Test
    void unionMembersAcceptEitherTypeAndKeepSuggestionsFromBothTypes() {
        view = new ScriptBindingSchema.View(Map.of("Union", new ScriptBindingSchema.BindingMembers(
                Set.of(), Set.of(TestStackJS.class, UtilsJS.class))), Set.of("console"));

        validate(file("union-valid"), "Union.withCount(3); Union.serverTell('hi'); Union.id;");
        assertTrue(reported.isEmpty(), "a member on either possible type must remain valid: " + reported);

        validate(file("union-typos"), "Union.withCont(3); Union.serverTel('hi');");
        assertEquals(2, reported.size());
        assertTrue(reported.stream().anyMatch(message -> message.contains("Did you mean 'withCount'?")),
                "the suggestion must include the stack members: " + reported);
        assertTrue(reported.stream().anyMatch(message -> message.contains("Did you mean 'serverTell'?")),
                "the suggestion must include the helper members: " + reported);
    }

    @Test
    void unknownIdentifierAsObjectOrCalleeIsFlagged() {
        validate(file("unknown"),
                "Util.serverTell('hi')\r\nqwq()\r\n");

        assertTrue(reported.stream().anyMatch(m -> m.contains("Unknown identifier 'Util'")),
                "typoed binding name must be reported: " + reported);
        assertTrue(reported.stream().anyMatch(m -> m.contains("Unknown identifier 'qwq'")),
                "unknown call target must be reported: " + reported);
    }

    @Test
    void everyModuleDeclaratorIsKnownInsideNamedFunctions() {
        validate(file("multi-declarator-lifecycle"),
                "let firstHost, firstRoot, secondHost, secondRoot;\n"
                        + "function replaceScreen() { secondHost.bindRoot(secondRoot); }\n"
                        + "function closeScreen() { firstRoot.close(); secondRoot.close(); }\n");
        assertTrue(reported.isEmpty(), "every module declarator must be known: " + reported);
    }

    @Test
    void laterInitializedDeclaratorsRetainBindingAndReturnTypeChecks() {
        validate(file("multi-declarator-types"),
                "const unused = 1, helper = Utils, stack = Item.of('minecraft:stone');\n"
                        + "helper.serverTel('bad'); stack.withCont(2);\n");
        assertTrue(reported.stream().noneMatch(message -> message.contains("Unknown identifier")),
                "later declarators must remain known: " + reported);
        assertTrue(reported.stream().anyMatch(message -> message.contains("no member 'serverTel'")),
                "later binding aliases must still be checked: " + reported);
        assertTrue(reported.stream().anyMatch(message -> message.contains("no member 'withCont'")),
                "later initializer return types must still be checked: " + reported);
    }

    @Test
    void nestedInitializerCommasDoNotDeclareReferencedNames() {
        validate(file("multi-declarator-nesting"),
                "let seed = (left, right), values = [left, right], later;\n"
                        + "function use() { later.bindRoot(); right.bindRoot(); }\n");
        assertTrue(reported.stream().noneMatch(message -> message.contains("Unknown identifier 'later'")),
                "declaration after nested initializers must be known: " + reported);
        assertTrue(reported.stream().anyMatch(message -> message.contains("Unknown identifier 'right'")),
                "nested comma operands must not be mistaken for declarations: " + reported);
    }

    @Test
    void compoundInitializersKeepMemberAndUnknownIdentifierDiagnostics() {
        for (String expression : List.of("[Utils.serverTel(), missing.call(), absent()]",
                "true && Utils.serverTel() && missing.call() && absent()",
                "1 + Utils.serverTel() + missing.call() + absent()",
                "true ? Utils.serverTel() : missing.call(absent())")) {
            reported.clear();
            validate(file("initializer-diagnostics"), "const value = " + expression + ", later = Utils;");
            assertTrue(reported.stream().anyMatch(message -> message.contains("no member 'serverTel'")),
                    expression + ": " + reported);
            assertTrue(reported.stream().anyMatch(message -> message.contains("Unknown identifier 'missing'")),
                    expression + ": " + reported);
            assertTrue(reported.stream().anyMatch(message -> message.contains("Unknown identifier 'absent'")),
                    expression + ": " + reported);
        }
    }

    @Test
    void initializedFunctionsAndArrowsKeepAllParametersAndDeclaratorsKnown() {
        validate(file("initializer-functions"),
                "const first = function named(firstArg, secondArg) {\n"
                        + "  let localFirst, localSecond;\n"
                        + "  named(); firstArg.call(); secondArg.call(); localFirst.call(); localSecond.call();\n"
                        + "}, second = (arrowFirst, arrowSecond) => {\n"
                        + "  const nested = function(innerArg) { innerArg.call(); };\n"
                        + "  arrowFirst.call(); arrowSecond.call(); nested();\n"
                        + "}, third = function(lastArg) { lastArg.call(); }, compact = value=>value.call(), "
                        + "compactPair = (left,right)=>left.call(right);\n"
                        + "first(); second(); third(); named(); compact(); compactPair();\n");
        assertEquals(1, reported.size(), reported.toString());
        assertTrue(reported.getFirst().contains("Unknown identifier 'named'"),
                "A named function expression must bind its name only inside its own body: " + reported);
    }

    @Test
    void nestedInitializerBodiesStillReportMissingMembersAndIdentifiers() {
        validate(file("nested-initializer-diagnostics"),
                "const callback = (arg) => { const nested = function(inner) {\n"
                        + "  const values = [Utils.serverTel(), missing.call()];\n"
                        + "  inner.call(); arg.call();\n"
                        + "}; nested(); };\n");
        assertTrue(reported.stream().anyMatch(message -> message.contains("no member 'serverTel'")),
                "nested initializer member must be checked: " + reported);
        assertTrue(reported.stream().anyMatch(message -> message.contains("Unknown identifier 'missing'")),
                "nested initializer identifier must be checked: " + reported);
        assertTrue(reported.stream().noneMatch(message -> message.contains("Unknown identifier 'inner'")
                        || message.contains("Unknown identifier 'arg'") || message.contains("Unknown identifier 'nested'")),
                "nested parameters and declarations must be known: " + reported);
    }

    @Test
    void newStatementPrefixOperatorsDoNotHideDiagnosticsBehindInitializers() {
        for (String operator : List.of("!", "++", "--")) {
            reported.clear();
            validate(file("initializer-asi"), "let value = Utils\n" + operator + "missing.field;\n");
            assertTrue(reported.stream().anyMatch(message -> message.contains("Unknown identifier 'missing'")),
                    operator + ": " + reported);
        }
    }

    @Test
    void directRegistrationCallbackWithTwoParametersKeepsBothParametersInScope() {
        view = new ScriptBindingSchema.View(Map.of(
                "ClientEvents", new ScriptBindingSchema.BindingMembers(Set.of("hudRender"))),
                Set.of("console", "Math", "JSON", "globalThis", "this", "arguments", "super"));

        validate(file("hud-two-params"),
                "ClientEvents.hudRender('demo:badge', { layer: 'foreground', priority: 100 }, (ctx, gui) => {\n"
                        + "  ctx.rect(4, 18, 96, 12, 0x40000000)\n"
                        + "  ctx.text('DASH READY', 6, 20, 0xFF55FF55)\n"
                        + "})\n");

        assertTrue(reported.isEmpty(),
                "direct registration callback parameters must stay in scope: " + reported);
    }

    @Test
    void typeofAndBareIdentifiersAreNotFlagged() {
        // ValParser leaks the operand of typeof as a separate statement (a bare identifier), so
        // reporting it would always be a false positive
        validate(file("typeof"),
                "if (typeof Java !== 'undefined') {\r\n  console.log('has java')\r\n}\r\n");

        assertTrue(reported.isEmpty(), "typeof guard and bare identifiers must not be reported: " + reported);
    }

    @Test
    void importAndCatchAndGlobalsAreNotFlagged() {
        validate(file("scope"),
                "import { ItemStack, Item as It } from 'nekojs:items'\r\n"
                + "try {\r\n  ItemStack.of('x')\r\n} catch (err) {\r\n  err.getMessage()\r\n}\r\n"
                + "JSON.parse('{}')\r\nMath.max(1, 2)\r\nconsole.log('hi')\r\n");

        assertTrue(reported.isEmpty(), "imports/catch params/JS builtins must not be reported: " + reported);
    }

    @Test
    void locallyDeclaredEntityWithNegativeArgsAndTemplateIsNotFlagged() {
        validate(file("entity"),
                "console.info('loaded')\r\n"
                + "ServerEvents.started(event => {\r\n"
                + "  const server = event.getServer()\r\n"
                + "  const level = server.overworld()\r\n"
                + "  const entity = level.spawnEntity('nekojs:test_script_mob', 0, -60, 0)\r\n"
                + "  if (entity == null) {\r\n"
                + "    console.error('expected to spawn')\r\n"
                + "    return\r\n"
                + "  }\r\n"
                + "  console.info(`spawned type=${entity.getType()}`)\r\n"
                + "  entity.discard()\r\n"
                + "})\r\n");

        assertTrue(reported.stream().noneMatch(m -> m.contains("'entity'")),
                "locally declared entity must not be reported: " + reported);
    }

    @Test
    void multilineChainedCallbackParamsAreNotFlagged() {
        validate(file("builder"),
                "StartupEvents.registry('item', event => {\r\n"
                + "    event.create('mymod:cool_gem', builder => {\r\n"
                + "        builder.maxStackSize = 16\r\n"
                + "        builder.rarity = 'rare'\r\n"
                + "        builder.fireResistant = true\r\n"
                + "    })\r\n"
                + "})\r\n"
                + "StartupEvents.registry('entity_type', event => {\r\n"
                + "    event.create('nekojs:test_mob', builder => {\r\n"
                + "        builder.attributes(attributes => {\r\n"
                + "            attributes.maxHealth(10)\r\n"
                + "        })\r\n"
                + "        .goals(goals => {\r\n"
                + "            goals.floatInWater(0)\r\n"
                + "        })\r\n"
                + "    })\r\n"
                + "})\r\n");

        assertTrue(reported.stream().noneMatch(m -> m.contains("'builder'")
                        || m.contains("'goals'") || m.contains("'attributes'")),
                "chained callback params must not be reported: " + reported);
    }

    @Test
    void namedFunctionDeclarationAndCallAreNotFlagged() {
        validate(file("fn"),
                "function assertEventGroup(group, keys) {\r\n"
                + "  keys.forEach(k => console.log(k))\r\n"
                + "}\r\n"
                + "assertEventGroup(ClientEvents, ['tick'])\r\n");

        assertTrue(reported.stream().noneMatch(m -> m.contains("'assertEventGroup'")
                        || m.contains("'group'") || m.contains("'keys'") || m.contains("'k'")),
                "named function decl and its params must not be reported: " + reported);
    }

    @Test
    void lexicalScopesAndWritesControlHostOrigins() {
        validate(file("write-flow"), """
                function local(Utils, hidden) { Utils.notGlobal(); hidden(); }
                let alias = Utils;
                const captured = alias;
                alias.firstTypo();
                alias = {local(){return 3}};
                alias.local();
                captured.secondTypo();
                hidden();
                """);
        for (String name : List.of("firstTypo", "secondTypo", "hidden")) {
            assertTrue(reported.stream().anyMatch(message -> message.contains("'" + name + "'")), reported.toString());
        }
        assertEquals(3, reported.size(), reported.toString());
    }

    @Test
    void preflightChecksInterpolationsButIgnoresLiteralTextAndRegexBodies() {
        validate(file("lexical-boundaries"), """
                const regex = /MissingThing.fake()/;
                const description = 'class Ghost';
                const t = `Utils.ignore() ${`${Utils.bad()}`}`;
                Utils["\\u{73}erverTell"]("hello");
                Ghost.send();
                Item.of("ore").getId().padStart(5,"0");
                Item.of("ore").getId().padStrat(5,"0");
                """);
        for (String name : List.of("bad", "Ghost", "padStrat")) {
            assertTrue(reported.stream().anyMatch(message -> message.contains("'" + name + "'")), reported.toString());
        }
        assertEquals(3, reported.size(), reported.toString());
    }

}
