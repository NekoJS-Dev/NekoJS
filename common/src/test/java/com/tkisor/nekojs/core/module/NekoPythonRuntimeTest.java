package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.compiler.NekoModuleMode;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.NekoJSFileSystem;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.fs.SandboxPolicy;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinkException;
import com.tkisor.nekojs.core.node.NekoNodeModuleInstaller;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.PolyglotException;
import graal.graalvm.polyglot.Value;
import graal.graalvm.polyglot.io.IOAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks execution, source attribution and cache behavior for transpiled Python modules in Graal.
class NekoPythonRuntimeTest {

    @TempDir
    Path gameDir;

    private NekoJSPaths paths;
    private ScriptCompilerRegistry compilers;
    private NekoModulePipelineCache cache;
    private Context context;
    private NekoScriptModuleLoaderHost host;

    @BeforeEach
    void setUp() throws Exception {
        TestPlatformInit.ensureInitialized(gameDir);
        paths = pathsFor(gameDir);
        Files.createDirectories(paths.serverScripts().resolve("src"));
        compilers = ScriptCompilersPoint.createBundledRegistry();

        SandboxConfig config = SandboxConfig.defaultConfig();
        cache = new NekoModulePipelineCache(
                new NekoModulePipeline(compilers, config),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()),
                NekoTrustContext.local());
        IOAccess ioAccess = IOAccess.newBuilder()
                .fileSystem(new NekoJSFileSystem(paths.root(), new SandboxPolicy(config, paths), paths, cache))
                .build();
        context = Context.newBuilder("js").allowAllAccess(true).allowIO(ioAccess).build();
        NekoNodeModuleInstaller.install(context, ScriptType.TEST, paths,
                new DefaultErrorTracker(paths, config), config, cache);
        host = (NekoScriptModuleLoaderHost) context.getBindings("js")
                .getMember("__nekoScriptModuleLoaderHost").asHostObject();
    }

    @AfterEach
    void tearDown() {
        if (context != null) {
            context.close();
        }
    }

    private Path write(String name, String source) throws IOException {
        Path file = paths.serverScripts().resolve("src/" + name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, source);
        return file;
    }

    @Test
    void explicitRelativeAndFunctionImportsShareTheResolvedModule() throws Exception {
        write("tree/lib.py", "n = 40\n");
        write("tree/sub/sibling.py", "value = 2\n");
        write("tree/sub/main.py", """
                from ..lib import n
                from . import sibling
                def value():
                    from .sibling import value as extra
                    return [n + extra, sibling.value == extra]
                result = value()
                """);
        var result = asValue(host.loadEntry("./server_scripts/src/tree/sub/main.py")).getMember("result");
        assertEquals(42, result.getArrayElement(0).asInt());
        assertTrue(result.getArrayElement(1).asBoolean());
    }

    @Test
    void importedObjectsUseTheSameProtocolAndStructuralKeys() throws Exception {
        write("model.py", """
                class Empty:
                    def __len__(self): return 0
                    def __getitem__(self, index): return index + 1
                entry = Empty()
                values = {(1, 2): 40}
                """);
        write("user.py", """
                from model import entry, values
                result = values[(True, 2)] + entry[1] if not entry else 0
                """);
        assertEquals(42, asValue(host.loadEntry("./server_scripts/src/user.py")).getMember("result").asInt());
    }

    // ---- Existing Python semantics run through the shared pipeline ----

    @Test
    void indentationDefinitionsCallsAndCommentsRunUnchanged() throws Exception {
        write("semantics.py", "# leading comment stays inert\n"
                + "def classify(n):\n"
                + "    if n < 0:\n"
                + "        return 'neg'\n"
                + "    elif n == 0:\n"
                + "        return 'zero'\n"
                + "    else:\n"
                + "        # a nested comment must not shift the generated lines\n"
                + "        return 'pos'\n"
                + "total = 0\n"
                + "for n in range(-1, 2):\n"
                + "    total += 1\n"
                + "combined = classify(0) + classify(1) + classify(-1) + str(total)\n");

        Value exports = asValue(host.loadEntry("./server_scripts/src/semantics.py"));

        assertEquals("zeroposneg3", exports.getMember("combined").asString(),
                "indentation, else/elif, comments and for-loop semantics must survive transpilation");
    }

    @Test
    void classesAndClosuresRunUnchanged() throws Exception {
        write("classes.py", "class Counter:\n"
                + "    def __init__(self, start=0):\n"
                + "        self.value = start\n"
                + "    def bump(self, by):\n"
                + "        self.value += by\n"
                + "        return self.value\n"
                + "    def label(self):\n"
                + "        return f'n={self.value}'\n"
                + "\n"
                + "def make():\n"
                + "    counter = Counter(10)\n"
                + "    def step():\n"
                + "        return counter.bump(5)\n"
                + "    return step\n"
                + "step = make()\n"
                + "first = step()\n"
                + "second = step()\n"
                + "text = Counter(1).label()\n");

        Value exports = asValue(host.loadEntry("./server_scripts/src/classes.py"));

        assertEquals(15, exports.getMember("first").asInt(), "class method + augmented assignment");
        assertEquals(20, exports.getMember("second").asInt(), "closure must keep mutating the same instance");
        assertEquals("n=1", exports.getMember("text").asString(), "default parameter + f-string");
    }

    @Test
    void defaultsUseTheDefinitionScopeAndKeepMutableValuesBetweenCalls() throws Exception {
        write("defaults.py", """
                n = 4
                def choose(k=n):
                    return k
                def bag(items=[]):
                    items.append(1)
                    return len(items)
                f = lambda k=n: k
                class Box:
                    def read(self, k=n, **kwargs):
                        return k
                n = 9
                chosen = choose()
                first = bag()
                second = bag()
                explicit = choose(6)
                lambda_value = f()
                method = Box().read()
                keyword = Box().read(k=12)
                """);
        Value exports = asValue(host.loadEntry("./server_scripts/src/defaults.py"));
        assertEquals(4, exports.getMember("chosen").asInt());
        assertEquals(1, exports.getMember("first").asInt());
        assertEquals(2, exports.getMember("second").asInt());
        assertEquals(6, exports.getMember("explicit").asInt());
        assertEquals(4, exports.getMember("lambda_value").asInt());
        assertEquals(4, exports.getMember("method").asInt());
        assertEquals(12, exports.getMember("keyword").asInt());
    }

    @Test
    void defaultExpressionsRunOncePerDefinitionEvenWhenAnArgumentIsSupplied() throws Exception {
        write("factories.py", """
                calls = []
                def fresh():
                    calls.append(1)
                    return []
                def factory():
                    def count(items=fresh()):
                        items.append(1)
                        return len(items)
                    return count
                one = factory()
                two = factory()
                definitions = len(calls)
                explicit = one([1, 2])
                first = one()
                second = one()
                other = two()
                total = len(calls)
                """);
        Value exports = asValue(host.loadEntry("./server_scripts/src/factories.py"));
        assertEquals(2, exports.getMember("definitions").asInt());
        assertEquals(3, exports.getMember("explicit").asInt());
        assertEquals(1, exports.getMember("first").asInt());
        assertEquals(2, exports.getMember("second").asInt());
        assertEquals(1, exports.getMember("other").asInt());
        assertEquals(2, exports.getMember("total").asInt());
    }

    @Test
    void missingRemoveAndIndexRaiseValueErrorWhileFindReturnsMinusOne() throws Exception {
        write("search.py", """
                xs = [4]
                missing = []
                try:
                    xs.remove(3)
                except ValueError:
                    missing.append(1)
                try:
                    'abc'.index('z')
                except ValueError:
                    missing.append(2)
                caught = len(missing)
                removed = xs.remove(4)
                remaining = len(xs)
                zero = 'abc'.index('a')
                position = 'abc'.index('b')
                result = 'abc'.find('z')
                """);
        Value exports = asValue(host.loadEntry("./server_scripts/src/search.py"));
        assertEquals(2, exports.getMember("caught").asInt());
        assertTrue(exports.getMember("removed").isNull());
        assertEquals(0, exports.getMember("remaining").asInt());
        assertEquals(0, exports.getMember("zero").asInt());
        assertEquals(1, exports.getMember("position").asInt());
        assertEquals(-1, exports.getMember("result").asInt());
    }

    @Test
    void pythonModulesImportEachOtherThroughTheSharedResolver() throws Exception {
        write("mathlib.py", "def double(n):\n"
                + "    return n * 2\n"
                + "\n"
                + "TAG = 'mathlib'\n");
        write("uses_math.py", "from mathlib import double, TAG\n"
                + "import mathlib\n"
                + "value = double(21)\n"
                + "tag = TAG\n"
                + "same = mathlib.double is double\n");

        Value exports = asValue(host.loadEntry("./server_scripts/src/uses_math.py"));

        assertEquals(42, exports.getMember("value").asInt(), "named import from a sibling .py module");
        assertEquals("mathlib", exports.getMember("tag").asString());
        assertTrue(exports.getMember("same").asBoolean(),
                "named import and namespace import must expose the same module identity");
    }

    // ---- Runtime failures map back to authored .py positions ----

    @Test
    void runtimeFailureInRaisedFunctionReportsAuthoredLineAndIdentity() throws Exception {
        write("boom.py", "def helper(n):\n"
                + "    total = n + 1\n"
                + "    if total > 0:\n"
                + "        raise ValueError('py-boom')\n"
                + "    return total\n"
                + "\n"
                + "helper(1)\n");

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/boom.py"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertTrue(String.valueOf(staged.getMessage()).contains("py-boom"), String.valueOf(staged));
        assertEquals("server_scripts/src/boom.py", staged.sourcePath().replace('\\', '/'));
        assertEquals("server_scripts/src/boom.py", staged.moduleId().replace('\\', '/'),
                "the failing module identity must stay the authored .py module");
        assertEquals(4, staged.sourceLine(),
                "the raise must be reported at its authored Python line, not at a generated prelude line: "
                        + staged.detail());
        assertEquals("        raise ".length() + 1, staged.sourceColumn(), staged.detail());
        assertInstanceOf(PolyglotException.class, staged.getCause(),
                "the guest cause must remain available for diagnostics");
    }

    @Test
    void runtimeFailureInCommonJsShapedPythonReportsAuthoredLineNotGeneratedLine() throws Exception {
        // A script without a top-level define or assignment is CJS-shaped, so its output carries prepended
        // helper lines such as __nekoDiv.
        write("cjs-mode.py", "from nekojs import *\n"
                + "print('start')\n"
                + "print(10 / 0)\n");

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/cjs-mode.py"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertEquals("server_scripts/src/cjs-mode.py", staged.sourcePath().replace('\\', '/'));
        assertEquals(3, staged.sourceLine(),
                "generated helper lines must not be reported as the authored Python line: " + staged.detail());
        assertEquals("print(10 ".length() + 1, staged.sourceColumn(), staged.detail());
    }

    @Test
    void failureInExpandedAugmentedAssignmentReportsTheIndentedWrite() throws Exception {
        write("writeback.py", "rows = [[1]]\nif True:\n    rows[0] += 42\n");
        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/writeback.py"));
        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertEquals("server_scripts/src/writeback.py", staged.sourcePath().replace('\\', '/'));
        assertEquals(3, staged.sourceLine(), staged.detail());
        assertEquals(5, staged.sourceColumn(), staged.detail());
    }

    /** Python source parse errors report the authored position during preparation, like lexer and
     * emit-stage errors. */
    @Test
    void pythonSourceParseErrorIsReportedAtPrepareWithTheAuthoredLine() throws Exception {
        // An unclosed call fails only at end of file in Python (NEWLINE lands on line 4), so the position is
        // the line and column the parser actually reports, not the line the call starts on.
        Path file = write("bad_parse_runtime.py", "def f():\n    return 1\nvalue = f(\n");

        Exception failure = assertThrows(Exception.class, () -> cache.prepare(file));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.PREPARE, NekoModuleError.OWNER_PREPARATION);
        assertEquals("server_scripts/src/bad_parse_runtime.py", staged.sourcePath().replace('\\', '/'));
        assertEquals(4, staged.sourceLine(), staged.detail());
        assertTrue(staged.sourceColumn() > 0, staged.detail());
    }

    /// A missing export in a transpiled Python import fails during ESM linking, not preparation.
    @Test
    void generatedJsLinkFailureIsDistinguishedFromPythonSourceAndExecutionErrors() throws Exception {
        write("link_sibling.py", "def present():\n"
                + "    return 1\n"
                + "\n"
                + "OTHER = 2\n");
        Path entry = write("link_entry.py", "from link_sibling import absent_name\n"
                + "value = 1\n");

        NekoPreparedModule prepared = cache.prepare(entry);
        assertEquals("python", prepared.languageId());
        assertTrue(prepared.code().contains("import { absent_name as __nekoImport$absent_name }"), prepared.code());
        assertEquals(NekoModuleMode.ESM, prepared.mode());

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/link_entry.py"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.LINK, NekoModuleError.OWNER_RESOLUTION_CACHE);
        assertTrue(String.valueOf(staged.getMessage()).contains("absent_name"), String.valueOf(staged));
        assertEquals("server_scripts/src/link_entry.py", staged.sourcePath().replace('\\', '/'),
                "the link failure must name the authored importing .py module: " + staged.detail());
        assertInstanceOf(NekoEsmLinkException.class, staged.getCause(),
                "the diagnostic must be the real generated-JS link failure, not a Python source error");

        write("link_sibling.py", "def present():\n"
                + "    raise ValueError('sibling-runtime-boom')\n");
        write("link_entry.py", "from link_sibling import present\n"
                + "value = present()\n");
        IOException runtimeFailure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/link_entry.py"));
        NekoModuleError runtimeStaged = NekoModulePipelinePrepareTest.assertStaged(
                runtimeFailure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertEquals("server_scripts/src/link_sibling.py", runtimeStaged.sourcePath().replace('\\', '/'),
                "a runtime failure in the sibling must be attributed to the sibling");
    }

    @Test
    void crossImportRuntimeFailureKeepsTheFailingChildPythonIdentity() throws Exception {
        write("child.py", "def explode():\n"
                + "    raise ValueError('child-boom')\n");
        write("outer.py", "from child import explode\n"
                + "explode()\n");

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/outer.py"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertTrue(String.valueOf(staged.getMessage()).contains("child-boom"), String.valueOf(staged));
        assertEquals("server_scripts/src/child.py", staged.sourcePath().replace('\\', '/'),
                "a nested Python failure must name the failing child, not the importing entry");
        assertEquals("server_scripts/src/child.py", staged.moduleId().replace('\\', '/'));
        assertEquals(2, staged.sourceLine(),
                "the child's authored raise line must survive the cross-import boundary: " + staged.detail());
    }

    @Test
    void asyncEntryLoadingOfPythonChildKeepsTheChildIdentityAndAuthoredLine() throws Exception {
        write("dyn_child.py", "def explode():\n"
                + "    raise ValueError('dyn-child-boom')\n"
                + "\n"
                + "explode()\n");
        write("dyn_outer.py", "import dyn_child\n"
                + "\n"
                + "value = 1\n");

        // loadEntryAsync must attribute failures like the sync entry: the failing .py child keeps its identity
        // and authored line.
        Throwable failure;
        try {
            failure = assertThrows(ExecutionException.class,
                    () -> host.loadEntryAsync("./server_scripts/src/dyn_outer.py").get(10, TimeUnit.SECONDS));
        } catch (AssertionError notAFuture) {
            // When the host throws the stage error synchronously before returning a future, observe that error
            // directly.
            failure = assertThrows(Exception.class,
                    () -> host.loadEntryAsync("./server_scripts/src/dyn_outer.py"));
        }

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertTrue(String.valueOf(staged.getMessage()).contains("dyn-child-boom"), String.valueOf(staged));
        assertEquals("server_scripts/src/dyn_child.py", staged.sourcePath().replace('\\', '/'), staged.detail());
        assertEquals(4, staged.sourceLine(),
                "the async child's authored raise line must be reported: " + staged.detail());
    }

    // ---- The same resolution/cache invalidates Python modules ----

    @Test
    void changedPythonDependencyIsReloadedThroughTheSharedCache() throws Exception {
        write("dep_lib.py", "def tag():\n"
                + "    return 'one'\n");
        write("dep_entry.py", "from dep_lib import tag\n"
                + "value = tag()\n");

        Value before = asValue(host.loadEntry("./server_scripts/src/dep_entry.py"));
        assertEquals("one", before.getMember("value").asString());

        Files.writeString(paths.serverScripts().resolve("src/dep_lib.py"),
                "def tag():\n    return 'two'\n");
        host.invalidateModuleTree("./server_scripts/src/dep_entry.py");

        Value after = asValue(host.loadEntry("./server_scripts/src/dep_entry.py"));
        assertEquals("two", after.getMember("value").asString(),
                "a changed Python dependency must invalidate through the shared cache, not a second resolver");
    }

    @Test
    void changedPythonDependencyIsObservedWithoutAnExplicitInvalidate() throws Exception {
        write("auto_lib.py", "def tag():\n"
                + "    return 'auto-one'\n");
        write("auto_entry.py", "from auto_lib import tag\n"
                + "value = tag()\n");

        Value before = asValue(host.loadEntry("./server_scripts/src/auto_entry.py"));
        assertEquals("auto-one", before.getMember("value").asString());

        // Only the file on disk changes; no explicit invalidate or clear.
        Files.writeString(paths.serverScripts().resolve("src/auto_lib.py"),
                "def tag():\n    return 'auto-two'\n");

        Value after = asValue(host.loadEntry("./server_scripts/src/auto_entry.py"));
        assertEquals("auto-two", after.getMember("value").asString(),
                "a changed dependency must be observed by the automatic dependency-driven invalidation");
    }

    @Test
    void unchangedPythonDependencyIsNotReevaluated() throws Exception {
        write("once_lib.py", "calls = {'n': 0}\n"
                + "\n"
                + "def bump():\n"
                + "    calls['n'] = calls['n'] + 1\n"
                + "    return calls['n']\n");
        write("once_entry.py", "from once_lib import bump\n"
                + "first = bump()\n"
                + "second = bump()\n");

        Value exports = asValue(host.loadEntry("./server_scripts/src/once_entry.py"));

        assertEquals(1, exports.getMember("first").asInt(), "module state must be shared across imports");
        assertEquals(2, exports.getMember("second").asInt(),
                "the imported Python module must be evaluated once, like any other module identity");
    }

    @Test
    void namedImportsCaptureValuesWhileNamespaceMembersRemainLive() throws Exception {
        write("counter.ts", """
                export let current = 1
                export const items: number[] = []
                export function bump() { current++; items.push(current) }
                """);
        write("snapshots.py", """
                from counter import current, items, bump
                import counter
                bump()
                captured = current
                live = counter.current
                first = items[0]
                from counter import current
                refreshed = current
                """);
        Value entry = asValue(host.loadEntry("./server_scripts/src/snapshots.py"));
        assertEquals(1, entry.getMember("captured").asInt());
        assertEquals(2, entry.getMember("live").asInt());
        assertEquals(2, entry.getMember("first").asInt());
        assertEquals(2, entry.getMember("refreshed").asInt());
    }

    @Test
    void readingAnImportBeforeItsStatementRaisesPythonNameError() throws Exception {
        write("later.py", "answer = 42\n");
        write("early.py", """
                try:
                    observed = helper.answer
                except NameError:
                    observed = 'unbound'
                import later as helper
                loaded = helper.answer
                """);
        Value entry = asValue(host.loadEntry("./server_scripts/src/early.py"));
        assertEquals("unbound", entry.getMember("observed").asString());
        assertEquals(42, entry.getMember("loaded").asInt());
    }

    @Test
    void deferredImportsObserveStatementOrderAndShareTheNormalModuleCache() throws Exception {
        write("order/logs.py", "events = []\n");
        write("order/plugin.py", """
                from logs import events
                events.append('registered')
                if True:
                    tag = 'ready'
                """);
        write("order/start.py", """
                from logs import events
                events.append('before')
                import plugin
                from plugin import tag
                events.append('after')
                trace = ','.join(events)
                label = plugin.tag + ':' + tag
                """);
        Value entry = asValue(host.loadEntry("./server_scripts/src/order/start.py"));
        assertEquals("before,registered,after", entry.getMember("trace").asString());
        assertEquals("ready:ready", entry.getMember("label").asString());
        write("order/plugin.py", "tag = 'changed'\n");
        Value reloaded = asValue(host.loadEntry("./server_scripts/src/order/start.py"));
        assertEquals("changed:changed", reloaded.getMember("label").asString());
    }

    @Test
    void exceptionAncestryAndActiveHandlersCrossPythonModuleBoundaries() throws Exception {
        write("errors/source.py", """
                class Missing(KeyError): pass
                def fail(): raise Missing('key')
                def again(): raise
                """);
        write("errors/consumer.py", """
                from source import fail, again
                class Missing(KeyError): pass
                try:
                    try: fail()
                    except Missing: state = 'unrelated'
                    except LookupError as error:
                        if isinstance(error, KeyError): again()
                except KeyError: state = 'propagated'
                """);
        Value entry = asValue(host.loadEntry("./server_scripts/src/errors/consumer.py"));
        assertEquals("propagated", entry.getMember("state").asString());
    }

    @Test
    void importedPythonClassesCanBeCalledDirectlyAndThroughAliases() throws Exception {
        write("models.py", """
                class Point:
                    def __init__(self, n): self.n = n
                    def value(self): return self.n
                """);
        write("draw.py", """
                from models import Point
                import models
                make = Point
                p = Point(3)
                q = models.Point(4)
                result = p.value() + q.value() + make(2).value()
                """);
        Value entry = asValue(host.loadEntry("./server_scripts/src/draw.py"));
        assertEquals(9, entry.getMember("result").asInt());
    }

    // ---- Mixed Python, JS and ESM error attribution ----

    @Test
    void pythonAndEsmModulesImportEachOtherWithObservableAttribution() throws Exception {
        write("mixed_esm.mjs", "export const tag = 'esm';\n");
        write("mixed_py.py", "import mixed_esm\n"
                + "\n"
                + "def read():\n"
                + "    return mixed_esm.tag\n"
                + "\n"
                + "seen = read()\n");

        Value fromPython = asValue(host.loadEntry("./server_scripts/src/mixed_py.py"));
        assertEquals("esm", fromPython.getMember("seen").asString(),
                "a .py module must import a .mjs module through the shared resolution path");

        write("mixed_js_entry.mjs", "import { seen } from './mixed_py.py';\n"
                + "export const value = seen;\n");
        Value fromEsm = asValue(host.loadEntry("./server_scripts/src/mixed_js_entry.mjs"));
        assertEquals("esm", fromEsm.getMember("value").asString(),
                "an .mjs module must import a .py module through the same identity model");
    }

    @Test
    void missingPythonModuleIsResolvedAtTheResolveStageNotExecution() throws Exception {
        write("missing_import.py", "from not_there import thing\n"
                + "value = 1\n");

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/missing_import.py"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.RESOLVE, NekoModuleError.OWNER_RESOLUTION_CACHE);
        assertTrue(String.valueOf(staged.getMessage()).contains("not_there"), String.valueOf(staged));
        assertEquals("server_scripts/src/missing_import.py", staged.sourcePath().replace('\\', '/'),
                "the RESOLVE failure must name the authored importing .py module: " + staged.detail());
        assertEquals("./not_there", staged.moduleId());
    }

    @Test
    void failingEsmChildImportedFromPythonKeepsTheEsmChildIdentity() throws Exception {
        write("esm_child.mjs", "export const ok = 1;\n"
                + "throw new Error('esm-child-boom');\n");
        write("esm_outer.py", "import esm_child\n"
                + "\n"
                + "value = esm_child.ok\n");

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/esm_outer.py"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertTrue(String.valueOf(staged.getMessage()).contains("esm-child-boom"), String.valueOf(staged));
        assertEquals("server_scripts/src/esm_child.mjs", staged.sourcePath().replace('\\', '/'),
                "a failing ESM child must keep its own identity instead of being attributed to the .py importer");
    }

    // ---- helpers ----

    private static Value asValue(Object exports) {
        assertTrue(exports instanceof Value, "host must return a guest Value, was: " + exports);
        return (Value) exports;
    }

    private static NekoJSPaths pathsFor(Path gameDir) throws Exception {
        Constructor<NekoJSPaths> constructor = NekoJSPaths.class.getDeclaredConstructor(Path.class);
        constructor.setAccessible(true);
        return constructor.newInstance(gameDir);
    }
}
