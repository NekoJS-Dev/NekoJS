package com.tkisor.nekojs.core.node;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.NekoSharedHostAccess;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.NekoJSFileSystem;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.fs.SandboxPolicy;
import com.tkisor.nekojs.core.module.NekoEsmVirtualModuleRegistry;
import com.tkisor.nekojs.core.module.NekoModulePipeline;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.module.NekoTrustContext;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.io.IOAccess;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import graal.graalvm.polyglot.Engine;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Exercises NekoJS's built-in Node modules from scripts running in a GraalJS context.
class NodeModulesJsRegressionTest {

    @BeforeAll
    static void initPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    private static final class Installed implements AutoCloseable {
        final Context context;
        final NekoNodeRuntime runtime;
        final List<String> failures = new ArrayList<>();
        final List<String> marks = new ArrayList<>();

        private final NekoModulePipelineCache cache;

        Installed() {
            this(false);
        }

        Installed(boolean sandboxInterop) {
            Context.Builder builder = Context.newBuilder("js");
            if (sandboxInterop) {
                builder.allowExperimentalOptions(true)
                        .allowHostAccess(new NekoSharedHostAccess(List.of()).get())
                        .option("js.foreign-object-prototype", "true")
                        .option("js.nashorn-compat", "true")
                        .option("js.ecmascript-version", "latest")
                        .option("js.strict", "true")
                        .option("js.v8-compat", "true");
            } else {
                builder.allowAllAccess(true);
            }
            NekoJSPaths paths = NekoJSPaths.get();
            SandboxConfig config = SandboxConfig.defaultConfig();
            ScriptCompilerRegistry compilers = ScriptCompilersPoint.createBundledRegistry();
            cache = new NekoModulePipelineCache(
                    new NekoModulePipeline(compilers, config),
                    new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()),
                    NekoTrustContext.local());
            context = builder.allowIO(io(paths, config, cache)).build();
            runtime = NekoNodeModuleInstaller.install(context, ScriptType.TEST, paths,
                    new DefaultErrorTracker(paths, config), config, cache);
            context.getBindings("js").putMember("__out", failures);
            context.getBindings("js").putMember("__marks", marks);
        }

        void eval(String js) {
            context.eval("js", js);
        }

        void checkAsync(String js) throws InterruptedException {
            eval("""
                    (async () => {
                      const req = globalThis.__nekoNodeResolve
                      const check = (ok, label) => { if (!ok) throw new Error(label) }
                    """ + js + """
                    })().then(() => __marks.add('done'), error => __out.add(String(error) + ' ' + error.stack))
                    """);
            drainTimers();
            assertTrue(failures.isEmpty(), "Script failed: " + failures);
            assertTrue(marks.contains("done"), "Script did not settle");
        }

        /** Mirrors the drive loop of ScriptManager.flushTestTimers and forces the promise microtask queue to
         * drain. */
        void drainTimers() throws InterruptedException {
            for (int i = 0; i < 1000 && runtime.hasPendingTimers(); i++) {
                runtime.flushReadyTimers();
                Thread.sleep(1L);
            }
            runtime.flushReadyTimers();
            context.eval("js", "0");
        }

        @Override
        public void close() {
            try { runtime.close(); }
            finally { context.close(); cache.close(); }
        }
    }

    private static IOAccess io(NekoJSPaths paths, SandboxConfig config, NekoModulePipelineCache cache) {
        return IOAccess.newBuilder().fileSystem(new NekoJSFileSystem(paths.root(),
                new SandboxPolicy(config, paths), paths, cache)).build();
    }

    @Test
    void sharedBuiltinSourcesStillInstallIndependentModuleObjects() {
        NekoJSPaths paths = NekoJSPaths.get();
        SandboxConfig config = SandboxConfig.defaultConfig();
        ScriptCompilerRegistry compilers = ScriptCompilersPoint.createBundledRegistry();
        try (Engine engine = Engine.create();
             NekoModulePipelineCache cache = new NekoModulePipelineCache(
                     new NekoModulePipeline(compilers, config),
                     new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()),
                     NekoTrustContext.local())) {
            try (NekoModulePipelineCache firstSession = cache.openSession();
                 Context first = Context.newBuilder("js").engine(engine).allowAllAccess(true)
                         .allowIO(io(paths, config, firstSession)).build();
                 NekoNodeRuntime firstRuntime = NekoNodeModuleInstaller.install(first, ScriptType.TEST, paths,
                         new DefaultErrorTracker(paths, config), config, firstSession)) {
                first.eval("js", "globalThis.__nekoNodeResolve('node:events').generationMarker = 'first';");
                assertTrue(first.eval("js", "globalThis.__nekoNodeResolve('node:events').generationMarker === 'first'").asBoolean());
            }
            try (NekoModulePipelineCache secondSession = cache.openSession();
                 Context second = Context.newBuilder("js").engine(engine).allowAllAccess(true)
                         .allowIO(io(paths, config, secondSession)).build();
                 NekoNodeRuntime secondRuntime = NekoNodeModuleInstaller.install(second, ScriptType.TEST, paths,
                         new DefaultErrorTracker(paths, config), config, secondSession)) {
                assertTrue(second.eval("js", "typeof globalThis.__nekoNodeResolve('node:events').generationMarker === 'undefined'").asBoolean());
                assertTrue(second.eval("js", "typeof globalThis.__nekoNodeResolve('node:events').EventEmitter === 'function'").asBoolean());
            }
        }
    }

    @Test
    void nodeModuleSurfaceMatchesNodeSemantics() {
        try (Installed installed = new Installed()) {
            installed.eval(SYNC_CHECKS_JS);
            assertTrue(installed.failures.isEmpty(), "failed checks: " + installed.failures);
        }
    }

    @Test
    void strictAssertionsAndErrorPredicatesRespectTheOriginalValues() throws InterruptedException {
        try (Installed installed = new Installed()) {
            installed.checkAsync("""
                    const assert = req('node:assert'), strict = req('node:assert/strict')
                    function fails(fn) {
                      try { fn() } catch (e) { return e instanceof assert.AssertionError }
                      return false
                    }
                    assert.equal('7', 7)
                    check(fails(() => strict.equal('7', 7)), 'strict equality')
                    assert.strictEqual(NaN, NaN)
                    check(fails(() => assert.strictEqual(0, -0)), 'signed zero')
                    check(fails(() => strict.notEqual(NaN, NaN)), 'negated NaN')
                    check(assert.deepEqual([1], ['1']) && !assert.deepEqual([1], [2]), 'loose boolean helper')
                    check(fails(() => strict.deepEqual([1], ['1'])), 'strict deep equality')
                    const left = new Map([['v', { a: 1 }]]), right = new Map([['v', { a: 2 }]])
                    check(fails(() => assert.deepStrictEqual(left, right)), 'map values')
                    check(fails(() => assert.deepStrictEqual(new Set(['a']), new Set(['b']))), 'set elements')
                    strict.deepEqual(new Set([{n: 1}, 'b']), new Set(['b', {n: 1}]))
                    strict.deepEqual(new Map([[{k: 1}, 1], [{k: 1}, 2]]), new Map([[{k: 1}, 2], [{k: 1}, 1]]))
                    const a = new Map(), b = new Map()
                    a.set('self', a)
                    b.set('self', b)
                    strict.deepEqual(a, b)
                    const embedded = new Map([['self', b]])
                    check(fails(() => strict.deepEqual(a, embedded)), 'different cycle depths')
                    check(fails(() => strict.deepEqual(embedded, a)), 'symmetric cycle comparison')
                    const ex = new RangeError('wrong')
                    const throwing = () => { throw ex }
                    assert.throws(throwing, error => error === ex)
                    assert.throws(throwing, { name: 'RangeError' })
                    assert.throws(throwing, RangeError)
                    let sync, asyncError
                    try { assert.doesNotThrow(throwing, /missing/) } catch (e) { sync = e }
                    try { await assert.doesNotReject(Promise.reject(ex), /missing/) } catch (e) { asyncError = e }
                    check(sync === ex && asyncError === ex, 'unmatched errors rethrown')
                    check(fails(() => assert.doesNotThrow(throwing, e => e === ex)), 'matched predicate')
                    """);
        }
    }

    @Test
    void strictCollectionsCompareBuffersAndOnlyTheVisibleBytesOfDataViews() throws InterruptedException {
        try (Installed installed = new Installed()) {
            installed.checkAsync("""
                    const assert = req('node:assert')
                    const bytes = (...values) => Uint8Array.from(values).buffer
                    const map = data => new Map([['payload', data]])
                    assert.notDeepStrictEqual(map(bytes(1)), map(bytes(2)))
                    assert.notDeepStrictEqual(map(bytes(1)), map(bytes(1, 0)))
                    assert.deepStrictEqual(map(bytes(1, 2)), map(bytes(1, 2)))
                    const slice = new DataView(bytes(0, 1, 2, 9), 1, 2)
                    const same = new DataView(bytes(1, 2, 3), 0, 2)
                    const different = new DataView(bytes(0, 1, 4, 9), 1, 2)
                    assert.deepStrictEqual(new Set([slice]), new Set([same]))
                    assert.notDeepStrictEqual(new Set([slice]), new Set([different]))
                    assert.notDeepStrictEqual(new Set([slice]), new Set([new DataView(bytes(1))]))
                    assert.deepStrictEqual(new Map([[slice, 'x']]), new Map([[same, 'x']]))
                    slice.label = 'only on the left'
                    assert.notDeepStrictEqual(slice, same)
                    if (typeof SharedArrayBuffer !== 'undefined') {
                      const left = new SharedArrayBuffer(2), right = new SharedArrayBuffer(2)
                      new Uint8Array(right)[1] = 1
                      assert.notDeepStrictEqual(map(left), map(right))
                    }
                    """);
        }
    }

    @Test
    void exceptionObjectMatchersKeepTypesAndNonEnumerableErrorFields() throws InterruptedException {
        try (Installed installed = new Installed()) {
            installed.checkAsync("""
                    const assert = req('node:assert')
                    const error = Object.assign(new Error('original'), { code: 1, details: { values: [1] } })
                    const throwing = () => { throw error }
                    assert.throws(throwing, { name: 'Error', message: /^orig/, code: 1 })
                    await assert.rejects(Promise.reject(error), new Error('original'))
                    async function preservesError(invoke) {
                      try { await invoke() } catch (caught) { return caught === error }
                      return false
                    }
                    for (const filter of [{ code: '1' }, { details: { values: ['1'] } }, { absent: undefined },
                        new Error('different'), new TypeError('original')]) {
                      check(await preservesError(() => assert.throws(throwing, filter)), 'throws mismatch')
                      check(await preservesError(() => assert.doesNotThrow(throwing, filter)), 'doesNotThrow mismatch')
                      check(await preservesError(() => assert.rejects(Promise.reject(error), filter)), 'rejects mismatch')
                      check(await preservesError(() => assert.doesNotReject(Promise.reject(error), filter)), 'doesNotReject mismatch')
                    }
                    check(await assert.doesNotReject(Promise.resolve(7)) === undefined, 'doesNotReject resolves without a value')
                    check(await assert.doesNotReject(() => Promise.resolve(7), 'pass') === undefined, 'message overload')
                    check(assert.deepEqual({ code: 1 }, { code: '1' }), 'loose helper still accepts numeric strings')
                    """);
        }
    }

    @Test
    void eventSnapshotsDoNotRefireOnceOrDropBursts() throws InterruptedException {
        try (Installed installed = new Installed()) {
            installed.checkAsync("""
                    const events = req('node:events'), emitter = new events.EventEmitter()
                    const trace = []
                    emitter.once('event', function() { trace.push(1); this.emit('event') })
                    emitter.once('event', function() { trace.push(this === emitter ? 2 : -2) })
                    emitter.emit('event')
                    check(trace.join() === '1,2', 'reentrant once')
                    emitter.on('before', function() { trace.push(this === emitter ? 4 : -4) })
                    emitter.prependOnceListener('before', function() { trace.push(this === emitter ? 3 : -3) })
                    emitter.emit('before')
                    check(trace.join() === '1,2,3,4', 'listener receivers')
                    emitter.on(events.errorMonitor, () => trace.push(5))
                    emitter.on('error', () => trace.push(6))
                    emitter.emit('error', new Error('handled'))
                    check(trace.join() === '1,2,3,4,5,6', 'error monitoring order')
                    const stream = events.on(emitter, 'value')
                    const first = stream.next()
                    emitter.emit('value', 'first')
                    emitter.emit('value', 'second')
                    check((await first).value[0] === 'first', 'first queued event')
                    check((await stream.next()).value[0] === 'second', 'second queued event')
                    const waiting = stream.next()
                    const finished = await stream.return()
                    finished.done = false
                    check((await waiting).done && emitter.listenerCount('value') === 0, 'iterator return releases listeners')
                    check((await stream.next()).done, 'a modified result cannot reopen a closed iterator')
                    check(emitter.listenerCount('error') === 1, 'existing error listener preserved')
                    const other = new events.EventEmitter()
                    const iter = events.on(other, 'value')[Symbol.asyncIterator]()
                    const sentinel = new Error('early')
                    other.emit('value', 7)
                    other.emit('error', sentinel)
                    check((await iter.next()).value[0] === 7, 'queued before error')
                    let caught
                    try { await iter.next() } catch (e) { caught = e }
                    check(caught === sentinel && (await iter.next()).done && other.eventNames().length === 0, 'iterator failure')
                    """);
        }
    }

    @Test
    void testCasesAreCountedOnceAndCleanupIsNotRetried() throws InterruptedException {
        try (Installed installed = new Installed()) {
            installed.eval("""
                    const test = __nekoNodeResolve('node:test')
                    console.info = line => __marks.add(String(line))
                    test.afterEach(t => {
                      if (t.name === 'cleanup') {
                        __marks.add('hook')
                        throw new Error('cleanup failed')
                      }
                    })
                    test.afterEach(t => __marks.add('finished:' + t.name))
                    test('cleanup', () => {})
                    test('dynamic', t => { t.skip(); t.skip('again') })
                    test.skip('declared', () => { throw new Error('not reached') })
                    test.run()
                    """);
            installed.drainTimers();
            assertTrue(installed.marks.contains("[NekoJS Test][SUMMARY] passed=0 failed=1 skipped=2 todo=0"),
                    "Unexpected summary: " + installed.marks);
            assertTrue(installed.marks.stream().filter("hook"::equals).count() == 1, "Cleanup must run once");
            assertTrue(installed.marks.contains("finished:cleanup"), "Later cleanup hooks must still run");
            assertFalse(installed.marks.contains("[NekoJS Test][PASS] dynamic"), "A skipped test must not pass");
        }
    }

    @Test
    void utilityAdaptersKeepReceiversAndArrayBufferAliases() throws InterruptedException {
        try (Installed installed = new Installed()) {
            installed.checkAsync("""
                    const util = req('node:util')
                    const obj = { key: 'value', get(cb) { cb(null, this.key) } }
                    check(await util.promisify(obj.get).call(obj) === 'value', 'promisify receiver')
                    const method = util.callbackify(function (suffix) { return Promise.resolve(this.key + suffix) })
                    const observed = await new Promise((resolve, reject) => {
                      method.call(obj, '!', function (error, result) {
                        if (error) reject(error)
                        else resolve([this, result])
                      })
                    })
                    check(observed[0] === obj && observed[1] === 'value!', 'callbackify receivers and arguments')
                    const rejection = await new Promise(resolve => {
                      util.callbackify(() => Promise.reject('failed')).call(obj, function (err) { resolve([this, err]) })
                    })
                    check(rejection[0] === obj && rejection[1] === 'failed', 'callbackify failure receiver')
                    check(util.format('r: %s %d', 'x') === 'r: x %d', 'unfilled placeholder')
                    check(util.format('r: %s %% %d', 'x', 3, 'y') === 'r: x % 3 y', 'extra argument')
                    const b = new ArrayBuffer(12), v = new Uint8Array(b, 4, 3), data = new DataView(b, 4, 4)
                    const copy = structuredClone({v, b, w: v, data})
                    check(copy.v.buffer === copy.b && copy.v === copy.w && copy.v.byteOffset === 4, 'view and backing buffer')
                    check(copy.v.length === 3 && copy.data.byteLength === 4 && copy.data.buffer === copy.b, 'view bounds')
                    copy.v[0] = 8
                    check(copy.data.getUint8(0) === 8 && v[0] === 0, 'view alias and original isolation')
                    const shared = new SharedArrayBuffer(10), bytes = new Uint8Array(shared, 4, 3)
                    bytes.set([3, 4, 5])
                    const view = new DataView(shared, 5, 2)
                    for (const src of [{shared, bytes, view}, {view, bytes, shared}]) {
                      const out = structuredClone({...src, alias: bytes})
                      check(out.shared instanceof SharedArrayBuffer && out.shared.byteLength === 10, 'shared storage')
                      check(out.bytes !== bytes && out.bytes === out.alias && out.bytes.buffer === out.shared, 'shared view alias')
                      check(out.bytes.byteOffset === 4 && out.bytes.length === 3 && out.bytes.join() === '3,4,5', 'shared view range')
                      check(out.view !== view && out.view.buffer === out.shared && out.view.byteOffset === 5 && out.view.byteLength === 2, 'shared data view')
                      out.view.setUint8(0, 9)
                      check(bytes[1] === 9 && out.bytes[1] === 9, 'shared data stays shared')
                      bytes[1] = 4
                      check(out.view.getUint8(0) === 4, 'shared updates in both directions')
                    }
                    """);
        }
    }

    @Test
    void pathsUseTheCurrentScriptDirectoryAndPreserveRootComponents() throws InterruptedException {
        try (Installed installed = new Installed()) {
            installed.checkAsync("""
                    const path = req('node:path'), fs = req('node:fs')
                    const dir = 'nekojs/node-path-' + Date.now()
                    const initial = process.cwd()
                    fs.mkdirSync(dir, {recursive: true})
                    try {
                      process.chdir(dir)
                      check(path.resolve('x') === path.resolve(process.cwd(), 'x'), 'current directory')
                      check(path.resolve(initial) === initial, 'absolute path')
                      check(path.relative('part', path.resolve('part', 'tail')) === 'tail', 'relative inputs')
                      check(path.join('a', '/b') === 'a' + path.sep + 'b', 'joined prefix')
                      check(path.normalize('x/..') === '.', 'empty normalization')
                      check(path.dirname(path.sep) === path.sep, 'root dirname')
                      const posix = path.posix
                      check(posix.resolve('..', 'db') === posix.dirname(posix.resolve()) + '/db', 'parent path')
                      check(posix.resolve('x', '/absolute', '..', 'db') === '/db', 'absolute reset')
                      check(posix.format({root: '/', name: 'base', ext: '.log'}) === '/base.log', 'format root')
                      check(posix.format({dir: '/a', name: 'base', ext: 'log'}) === '/a/base.log', 'format dot')
                      check(posix.relative('/hi', '/hi') === '.', 'same path')
                    } finally {
                      process.chdir(initial)
                      fs.rmSync(dir, {recursive: true, force: true})
                    }
                    const os = req('node:os')
                    check(os.release() === String(__nekoNodeRuntime.os().release()), 'OS release')
                    check(os.version() === String(__nekoNodeRuntime.os().version()), 'OS version')
                    """);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void binaryOperationsPreserveBytesViewsAndCopies(boolean sandboxInterop) throws InterruptedException {
        try (Installed installed = new Installed(sandboxInterop)) {
            installed.checkAsync("""
                    const { Buffer, Blob } = req('node:buffer')
                    const low = Buffer.from([0x7f]), high = Buffer.from([0x80]), last = Buffer.from([0xff])
                    check(Buffer.compare(high, low) === 1 && low.compare(high) === -1, 'unsigned compare')
                    check(last.compare(low) === 1 && last.compare(last) === 0, 'normalized comparison')
                    for (const [text, encoding, size] of [['cafebabe', 'hex', 4], ['YWJj', 'base64', 3],
                            ['--8', 'base64url', 2], ['\u65e5', 'utf8', 3]]) {
                      check(Buffer.byteLength(text, encoding) === size && Buffer.from(text, encoding).length === size, encoding)
                    }
                    const original = Buffer.from([5, 6, 7])
                    const copy = Buffer.from(original), view = original.subarray(1, 2)
                    check(copy.length === 3 && view.length === 1, 'buffer lengths')
                    copy[0] = 40
                    view[0] = 44
                    check(original[0] === 5 && original[1] === 44 && copy[1] === 6, 'copy and view aliasing')
                    check(Buffer.concat([copy, view], 1).toString('hex') === '28', 'truncate')
                    check(Buffer.concat([view], 3).toString('hex') === '2c0000', 'zero pad')
                    check(Buffer.concat([copy, view]).toString('hex') === '2806072c', 'auto length')
                    check(Buffer.concat([copy], 0).length === 0, 'explicit zero length')
                    const bytes = new Uint8Array([9, 16, 255, 8])
                    const blob = new Blob([bytes.subarray(1, 3)])
                    bytes[2] = 0
                    const saved = new Uint8Array(await blob.arrayBuffer())
                    check(blob.size === 2 && saved[0] === 16 && saved[1] === 255, 'binary blob snapshot')
                    saved[0] = 33
                    check(new Uint8Array(await blob.arrayBuffer())[0] === 16, 'independent arrayBuffer results')
                    check(await new Blob(['éA']).slice(2, 3).text() === 'A', 'byte slice')
                    const nested = new Uint8Array(await new Blob([blob, view]).arrayBuffer())
                    check(nested.length === 3 && nested[0] === 16 && nested[1] === 255 && nested[2] === 44, 'nested blob')
                    """);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void fsPreservesBinaryDataAndReportsEachResultOnce(boolean sandboxInterop) throws InterruptedException {
        try (Installed installed = new Installed(sandboxInterop)) {
            installed.checkAsync("""
                    const fs = req('node:fs')
                    const dir = 'nekojs/node-fs-binary-' + Date.now(), file = dir + '/data'
                    fs.mkdirSync(dir, {recursive: true})
                    try {
                      const raw = Buffer.from([0xc3, 0x28, 0xff])
                      for (const append of [
                        () => fs.appendFileSync(file, raw),
                        () => new Promise((resolve, reject) => fs.appendFile(file, raw, e => e ? reject(e) : resolve())),
                        () => fs.promises.appendFile(file, raw),
                        () => fs.writeFileSync(file, raw, {flag: 'a'}),
                        () => fs.appendFileSync(file, new Uint8Array([0, 195, 40, 255]).subarray(1)),
                      ]) {
                        fs.writeFileSync(file, 'q')
                        await append()
                        check(fs.readFileSync(file, 'hex') === '71c328ff', 'raw append')
                        check(fs.statSync(file).size === 4, 'written size')
                      }
                      fs.writeFileSync(file, 'QUI=', 'base64')
                      fs.appendFileSync(file, 'ff', { encoding: 'hex' })
                      check(await fs.promises.readFile(file, 'hex') === '4142ff', 'encoded file')
                      const sentinel = new Error('callback')
                      for (const name of [file, file + '-missing']) {
                        let calls = 0, caught
                        try {
                          fs.readFile(name, 'hex', (err, result) => {
                            calls++
                            check(name === file ? !err && result === '4142ff' : !!err, 'read callback')
                            throw sentinel
                          })
                        } catch (error) { caught = error }
                        check(calls === 1 && caught === sentinel, 'callback exception propagation')
                      }
                      fs.unlinkSync(file)
                      check(!fs.existsSync(file), 'regular file removed')
                      for (const unlink of [
                        () => fs.unlinkSync(dir),
                        () => new Promise((resolve, reject) => fs.unlink(dir, e => e ? reject(e) : resolve())),
                        () => fs.promises.unlink(dir),
                      ]) {
                        let caught
                        try { await unlink() } catch (error) { caught = error }
                        check(caught && caught.code === 'EISDIR' && fs.existsSync(dir), 'directory preserved: ' + caught)
                      }
                    } finally {
                      fs.rmSync(dir, {recursive: true, force: true})
                    }
                    """);
        }
    }

    @Test
    void utilProxyPredicateKeepsItsExistingFalseResult() {
        try (Installed installed = new Installed()) {
            assertTrue(installed.context.eval("js", """
                    (() => {
                      const util = globalThis.__nekoNodeResolve('node:util');
                      const alias = globalThis.__nekoNodeResolve('util');
                      const values = [null, 1, {}, new Proxy({}, {})];
                      return values.every(value => util.types.isProxy(value) === false
                        && alias.types.isProxy(value) === false);
                    })()
                    """).asBoolean());
        }
    }

    @Test
    void asyncAssertRejectsInvokesFunctionAndReports() throws InterruptedException {
        try (Installed installed = new Installed()) {
            installed.eval(ASYNC_CHECKS_JS);
            installed.drainTimers();
            assertTrue(installed.failures.isEmpty(), "failed: " + installed.failures);
            assertTrue(installed.marks.contains("rejects.sync.ok"), "marks: " + installed.marks);
            assertTrue(installed.marks.contains("rejects.async.ok"), "marks: " + installed.marks);
            assertTrue(installed.marks.contains("dnr.ok"), "marks: " + installed.marks);
            assertTrue(installed.marks.contains("dnr.throw.caught:ERR_ASSERTION"), "marks: " + installed.marks);
            assertTrue(installed.marks.contains("nextTick.ran"), "marks: " + installed.marks);
            assertTrue(installed.marks.contains("blob.text:ab"), "marks: " + installed.marks);
            assertFalse(installed.marks.contains("dnr.throw.false-pass"), "marks: " + installed.marks);
            // nextTick keeps its own microtask queue, so its callbacks run before plain microtasks registered
            // after them. GraalJS has no queueMicrotask, and setImmediate would wait for a game tick.
            assertTrue(installed.marks.indexOf("order:tick") < installed.marks.indexOf("order:promise"), "marks: " + installed.marks);
            assertTrue(installed.marks.contains("order:microtask"), "marks: " + installed.marks);
        }
    }

    @Test
    void circularRequireReturnsPartialExportsInsteadOfRecursing() {
        try (Installed installed = new Installed()) {
            installed.eval(CIRCULAR_REQUIRE_JS);
            assertTrue(installed.failures.isEmpty(), "failed: " + installed.failures);
            assertTrue(installed.marks.contains("circ.ok"), "marks: " + installed.marks);
        }
    }

    private static final String SYNC_CHECKS_JS = """
const out = globalThis.__out
function check(name, cond) { if (!cond) out.add(name) }
const req = globalThis.__nekoNodeResolve
const assert = req('node:assert')
const path = req('node:path')
const buffer = req('node:buffer')
const Buffer = buffer.Buffer
const Blob = buffer.Blob
const os = req('node:os')
const fs = req('node:fs')
const mod = req('node:module')
const events = req('node:events')
const util = req('node:util')

// path.parse 解包为普通对象（此前泄漏 Java record 访问器方法）
const p1 = path.parse('b.txt')
check('path.parse.base', p1.base === 'b.txt')
check('path.parse.ext', p1.ext === '.txt')
check('path.parse.name', p1.name === 'b')
check('path.parse.dir', p1.dir === '.')
check('path.parse.root', p1.root === '')
// format 接受普通对象（此前宿主只接受 PathParts record，guest 无法构造）
check('path.format.plain', path.format({ dir: 'x', base: 'a.txt' }).endsWith('a.txt'))
check('path.format.nameext', path.format({ name: 'a', ext: '.txt' }) === 'a.txt')

// posix 子模块独立语义（此前 parse/format/resolve/relative 被平台实现劫持）
check('posix.sep', path.posix.sep === '/')
check('posix.parse', path.posix.parse('/a/b.txt').dir === '/a' && path.posix.parse('/a/b.txt').ext === '.txt')
check('posix.parse.root', path.posix.parse('/a/b.txt').root === '/')
check('posix.parse.trailing', path.posix.parse('/a/b/').base === 'b')
check('posix.format', path.posix.format({ dir: '/x/y', base: 'a.txt' }) === '/x/y/a.txt')
check('posix.format.nameext', path.posix.format({ dir: '/x', name: 'a', ext: '.txt' }) === '/x/a.txt')
check('posix.resolve', path.posix.resolve('/a', 'b') === '/a/b')
check('posix.resolve.parent', path.posix.resolve('/a/b', '../c') === '/a/c')
check('posix.relative', path.posix.relative('/a/b', '/a/c') === '../c')
check('posix.relative.same', path.posix.relative('/a', '/a') === '.')
check('posix.join', path.posix.join('/a', 'b', 'c') === '/a/b/c')

// win32 子模块独立语义
const wPath = String.raw`C:\\a\\b.txt`
const w1 = path.win32.parse(wPath)
check('win32.parse.root', w1.root === 'C:' + path.win32.sep)
check('win32.parse.dir', w1.dir === String.raw`C:\\a`)
check('win32.parse.base', w1.base === 'b.txt')
check('win32.format', path.win32.format({ dir: String.raw`C:\\x`, base: 'a.txt' }) === String.raw`C:\\x\\a.txt`)
check('win32.parse.fwd', path.win32.parse('C:/x/y.txt').base === 'y.txt')

// buffer 编码（此前 fromString 对 base64/hex 抛 IllegalCharsetNameException）
check('b64.decode', Buffer.from('aGk=', 'base64').toString() === 'hi')
check('b64.encode', Buffer.from('hi').toString('base64') === 'aGk=')
check('b64url.encode', Buffer.from('hi').toString('base64url') === 'aGk')
check('b64url.decode', Buffer.from('aGk', 'base64url').toString() === 'hi')
check('isEncoding.b64url', Buffer.isEncoding('base64url'))
check('hex.decode', Buffer.from('48656c6c6f', 'hex').toString() === 'Hello')
check('hex.encode', Buffer.from('Hello').toString('hex') === '48656c6c6f')

// buffer 字符串 needle（此前宿主收到 null 抛错）
check('indexOf.str', Buffer.from('abc').indexOf('bc') === 1)
check('indexOf.str.miss', Buffer.from('abc').indexOf('z') === -1)
check('indexOf.buf', Buffer.from('abc').indexOf(Buffer.from('bc')) === 1)
check('includes.str', Buffer.from('abc').includes('ab'))

// byteLength 非字符串入参（此前 String(value) 得到 "[object ...]" 长度）
check('byteLength.buf', Buffer.byteLength(Buffer.from('héllo')) === 6)
check('byteLength.str', Buffer.byteLength('héllo') === 6)
check('byteLength.view', Buffer.byteLength(new Uint8Array(5)) === 5)

// write / alloc fill
const wb = Buffer.alloc(8)
check('write.returns', wb.write('xyz', 2) === 5)
check('write.bytes', wb.toString('hex') === '000078797a000000')
check('alloc.fill.str', Buffer.alloc(4, 'ab').toString() === 'abab')
check('alloc.fill.num', Buffer.alloc(3, 7).toString('hex') === '070707')

// Blob.size 按字节计（此前按 UTF-16 code unit 计数）
check('blob.size', new Blob(['héllo']).size === 6)

// assert 宽松/严格 deepEqual 语义分离（此前 deepEqual 实为严格、notDeepEqual 是别名）
check('deepStrictEqual.rejects.coercion', (() => { try { assert.deepStrictEqual(['1'], [1]); return false } catch (_) { return true } })())
check('deepEqual.allows.coercion', (() => { try { assert.deepEqual(['1'], [1]); return true } catch (e) { out.add('dbg.deepEqual:' + e); return false } })())
check('notDeepEqual.loose', (() => { try { assert.notDeepEqual(['1'], [1]); return false } catch (_) { return true } })())
check('notDeepStrictEqual.strict', (() => { try { assert.notDeepStrictEqual([1], [1]); return false } catch (_) { return true } })())

// 深比较环引用保护
const ca = { name: 'c' }; ca.self = ca
const cb = { name: 'c' }; cb.self = cb
check('assert.circular', (() => { try { assert.deepStrictEqual(ca, cb); return true } catch (e) { out.add('dbg.circular:' + e); return false } })())
check('util.circular', (() => { try { return util.isDeepStrictEqual(ca, cb) } catch (e) { out.add('dbg.util.circular:' + e); return false } })())

// buffer fill 字符串（此前静默填零）与负数 fromIndex（此前 clamp 到 0）
check('fill.str', Buffer.alloc(6).fill('ab').toString() === 'ababab')
check('fill.str.range', Buffer.alloc(4).fill(7, 1, 3).toString('hex') === '00070700')
check('indexOf.neg', Buffer.from('abcdef').indexOf('cd', -3) === -1)
check('indexOf.neg.hit', Buffer.from('abcdef').indexOf('ef', -2) === 4)
check('buffer.realAB', new Uint8Array(Buffer.from('hi').buffer).length === 2)
check('from.view', Buffer.from(new Uint8Array([104, 105])).toString() === 'hi')

// crypto 模块
const crypto = req('node:crypto')
check('crypto.uuid', /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(crypto.randomUUID()))
check('crypto.uuid.unique', crypto.randomUUID() !== crypto.randomUUID())
check('crypto.randomBytes.len', crypto.randomBytes(8).length === 8)
check('crypto.sha256', crypto.createHash('sha256').update('hello').digest('hex') === '2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824')
check('crypto.md5', crypto.createHash('md5').update('hello').digest('hex') === '5d41402abc4b2a76b9719d911017c592')
check('crypto.sha256.buffer', Buffer.isBuffer(crypto.createHash('sha256').update('hello').digest()) && crypto.createHash('sha256').update('hello').digest().length === 32)
check('crypto.hmac', crypto.createHmac('sha256', 'key').update('The quick brown fox jumps over the lazy dog').digest('hex') === 'f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8')
check('crypto.timingSafeEqual', crypto.timingSafeEqual(Buffer.from('abc'), Buffer.from('abc')) && !crypto.timingSafeEqual(Buffer.from('abc'), Buffer.from('abd')))
check('crypto.unsupported.algo', (() => { try { crypto.createHash('nope'); return false } catch (_) { return true } })())

// 全局环境
check('global.alias', global === globalThis)
check('performance.now', typeof performance.now() === 'number' && performance.now() <= performance.now())
check('atob.btoa', btoa('hi') === 'aGk=' && atob('aGk=') === 'hi')
const enc = new TextEncoder()
const dec = new TextDecoder()
check('textencoder.len', enc.encode('héllo').length === 6)
check('textcodec.roundtrip', dec.decode(enc.encode('héllo wörld')) === 'héllo wörld')

// structuredClone：深拷贝 + 隔离 + 环 + Map/Date
const scSource = { n: 1, nested: { s: 'x' }, m: new Map([['k', 'v']]), d: new Date(1234) }
scSource.self = scSource
const cloned = structuredClone(scSource)
check('clone.deep', cloned.n === 1 && cloned.nested.s === 'x' && cloned.m.get('k') === 'v' && cloned.d.getTime() === 1234)
check('clone.circular', cloned.self === cloned && cloned.nested !== scSource.nested)
cloned.nested.s = 'changed'
check('clone.isolated', scSource.nested.s === 'x')

// hrtime 纳秒位合法（此前毫秒粒度且双重取时竞态）
const hrt = process.hrtime()
check('hrtime.nanos', hrt[1] >= 0 && hrt[1] < 1e9)
const cpuA = process.cpuUsage()
check('cpuUsage.sane', cpuA.user >= 0 && cpuA.system === 0)
const cpuB = process.cpuUsage(cpuA)
check('cpuUsage.diff', cpuB.user >= 0)

// fs flag：wx 独占、a 追加、未知 flag 报错
const flagDir = 'nekojs/node-flag-' + Date.now()
fs.mkdirSync(flagDir, { recursive: true })
fs.writeFileSync(flagDir + '/f.txt', 'x', { flag: 'wx' })
check('fs.flag.wx.exclusive', (() => { try { fs.writeFileSync(flagDir + '/f.txt', 'y', { flag: 'wx' }); return false } catch (_) { return true } })())
fs.writeFileSync(flagDir + '/f.txt', 'a', { flag: 'a' })
fs.writeFileSync(flagDir + '/f.txt', 'b', { flag: 'a' })
check('fs.flag.a.append', fs.readFileSync(flagDir + '/f.txt', 'utf8') === 'xab')
check('fs.flag.unsupported', (() => { try { fs.writeFileSync(flagDir + '/g.txt', 'x', { flag: 'r+' }); return false } catch (_) { return true } })())
fs.rmSync(flagDir, { recursive: true, force: true })

// os.EOL 平台化（此前硬编码 \\n）
check('os.EOL', os.EOL === (process.platform === 'win32' ? '\\r\\n' : '\\n'))

// module.isBuiltin / builtinModules
check('isBuiltin.node', mod.isBuiltin('node:fs'))
check('isBuiltin.bare', mod.isBuiltin('fs'))
check('isBuiltin.negative', !mod.isBuiltin('java:java.util.Map'))
check('builtinModules', mod.builtinModules.indexOf('fs') >= 0 && mod.builtinModules.indexOf('node:fs') < 0)

// events.errorMonitor：监听器被调用且不阻止抛出
const emitter = new events.EventEmitter()
let monitored = false
emitter.on(events.errorMonitor, () => { monitored = true })
let errorThrew = false
try { emitter.emit('error', new Error('boom')) } catch (_) { errorThrew = true }
check('errorMonitor', errorThrew && monitored)
check('setMaxListeners.infinity', (() => { try { emitter.setMaxListeners(Infinity); return true } catch (_) { return false } })())

// process.exit no-op、stdout.write
let exitThrew = false
try { process.exit(0) } catch (_) { exitThrew = true }
check('process.exit.noop', !exitThrew)
check('process.stdout.write', process.stdout.write('x') === true)

// fs.lstat（此前调用了不存在的宿主方法 lstatSync）+ withFileTypes + 回调必填
const dirName = 'nekojs/node-regression-' + Date.now()
fs.mkdirSync(dirName, { recursive: true })
fs.writeFileSync(dirName + '/f.txt', 'hello')
check('fs.lstatSync.file', fs.lstatSync(dirName + '/f.txt').isFile())
check('fs.lstatSync.size', fs.lstatSync(dirName + '/f.txt').size === 5)
const entries = fs.readdirSync(dirName, { withFileTypes: true })
check('fs.withFileTypes', (() => {
  if (!entries || entries.length !== 1) { out.add('dbg.wft.count:' + entries.length); return false }
  const d = entries[0]
  if (d.name !== 'f.txt') { out.add('dbg.wft.name:' + d.name); return false }
  if (!d.isFile()) { out.add('dbg.wft.isFile:' + d.isFile() + ' dir:' + d.isDirectory()); return false }
  return true
})())
check('fs.callback.required', (() => { try { fs.readFile('whatever'); return false } catch (_) { return true } })())
fs.rmSync(dirName, { recursive: true, force: true })
check('fs.cleanup', !fs.existsSync(dirName))
""";

    private static final String ASYNC_CHECKS_JS = """
const out = globalThis.__out
const marks = globalThis.__marks
const req = globalThis.__nekoNodeResolve
const assert = req('node:assert')
const buffer = req('node:buffer')

// assert.rejects 此前从不调用 fn（任何合法用例必失败）；同步 throw 与异步 reject 都按 rejection 处理
assert.rejects(() => { throw new Error('boom-sync') }, /boom-sync/).then(
  () => marks.add('rejects.sync.ok'),
  (e) => out.add('rejects.sync.fail:' + e))
assert.rejects(() => new Promise((_, reject) => setTimeout(() => reject(new Error('boom-async')), 5)), /boom-async/).then(
  () => marks.add('rejects.async.ok'),
  (e) => out.add('rejects.async.fail:' + e))
// doesNotReject 此前从不调用 fn（无条件假阳性）；真异常必须报 ERR_ASSERTION
assert.doesNotReject(() => Promise.resolve(1)).then(
  () => marks.add('dnr.ok'),
  (e) => out.add('dnr.fail:' + e))
assert.doesNotReject(() => { throw new Error('dnr-boom') }).then(
  () => out.add('dnr.throw.false-pass'),
  (e) => marks.add('dnr.throw.caught:' + (e && e.code)))
// nextTick 正常路径 + Blob.text/arrayBuffer + 微任务顺序
process.nextTick(() => marks.add('nextTick.ran'))
process.nextTick(() => marks.add('order:tick'))
Promise.resolve().then(() => marks.add('order:promise'))
queueMicrotask(() => marks.add('order:microtask'))
new buffer.Blob(['a', 'b']).text().then((t) => marks.add('blob.text:' + t))
new buffer.Blob(['ab']).arrayBuffer().then((ab) => marks.add('blob.ab:' + ab.byteLength))
""";

    /** Circular require between A and B must terminate and return partial exports, as Node does,
     * instead of recursing until StackOverflowError. */
    private static final String CIRCULAR_REQUIRE_JS = """
const out = globalThis.__out
const marks = globalThis.__marks
const fs = globalThis.__nekoNodeResolve('node:fs')
const dir = 'nekojs/test_scripts'
try {
  fs.mkdirSync(dir, { recursive: true })
  fs.writeFileSync(dir + '/circ-a.js', 'const b = require("./circ-b.js")\\nmodule.exports = { tag: "a", bTag: b.tag, sawAInB: b.sawA }')
  fs.writeFileSync(dir + '/circ-b.js', 'const a = require("./circ-a.js")\\nmodule.exports = { tag: "b", sawA: a ? a.tag : "none" }')
  const a = globalThis.__nekoScriptLoader.loadEntry('test_scripts/circ-a.js')
  if (a && a.tag === 'a' && a.bTag === 'b' && a.sawAInB === undefined) {
    marks.add('circ.ok')
  } else {
    out.add('circ.bad:' + JSON.stringify(a))
  }
} catch (e) {
  out.add('circ.throw:' + e)
} finally {
  fs.rmSync('nekojs/test_scripts/circ-a.js', { force: true })
  fs.rmSync('nekojs/test_scripts/circ-b.js', { force: true })
}
""";
}
