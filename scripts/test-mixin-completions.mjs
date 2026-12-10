import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import ts from 'typescript';

// Exercise the editor language service, not just assignability of generated declarations.
function completions(directory, declaration, source, compilerOptions = {}) {
    const root = path.resolve(directory).replaceAll("\\", "/");
    const file = `${root}/completion.js`;
    const position = source.indexOf('/*cursor*/');
    assert.notEqual(position, -1);
    const text = source.replace('/*cursor*/', '');
    const options = { strict: true, allowJs: true, checkJs: true, noEmit: true, target: ts.ScriptTarget.ES2022, types: [], ...compilerOptions };
    const host = {
        getScriptFileNames: () => [path.join(root, declaration), file],
        getScriptVersion: () => '1',
        getScriptSnapshot: name => {
            const value = name === file ? text : ts.sys.readFile(name);
            return value === undefined ? undefined : ts.ScriptSnapshot.fromString(value);
        },
        getCurrentDirectory: () => root,
        getCompilationSettings: () => options,
        getDefaultLibFileName: ts.getDefaultLibFilePath,
        fileExists: name => name === file || ts.sys.fileExists(name),
        readFile: name => name === file ? text : ts.sys.readFile(name),
        readDirectory: ts.sys.readDirectory,
    };
    const service = ts.createLanguageService(host);
    try {
        return service.getCompletionsAtPosition(file, position, {})?.entries.map(entry => entry.name) ?? [];
    } finally {
        service.dispose();
    }
}

const declarations = 'common/build/probe-ts-mixin-declarations';
const text = fs.readFileSync(path.join(declarations, 'mixin.d.ts'), 'utf8');
const target = text.match(/"([^"]+\$Target)":/)?.[1];
assert.ok(target, 'generated fixture target');
const prefix = 'import { Mixin } from "nekojs/mixin";\n';
const classes = completions(declarations, 'mixin.d.ts', prefix + 'Mixin.target("/*cursor*/", target => {});');
assert.ok(classes.includes(target), 'runtime class literal completion');
const selectors = completions(declarations, 'mixin.d.ts', prefix + 'Mixin.target("' + target + '", target => { target.inject("/*cursor*/", "demo:id", build => {}); });');
assert.ok(selectors.includes('<init>()V'), 'constructor descriptor completion');
assert.ok(selectors.includes('count(IZ)I'), 'exact method descriptor completion');
assert.ok(selectors.includes('reset()V'), 'static selector completion');
assert.ok(!selectors.includes('nativeMethod()V'), 'unsupported method is not suggested');
assert.ok(selectors.includes('withheld()J'), 'long ABI selector completion');
const builder = completions(declarations, 'mixin.d.ts', prefix + 'Mixin.target("' + target + '", target => { target.inject("reset()V", "demo:id", build => { build./*cursor*/ }); });');
for (const key of ['at', 'target', 'shift', 'opcode', 'ordinal', 'cancellable', 'scriptType', 'thread', 'require', 'staticMethod', 'priority']) assert.ok(builder.includes(key), key);
assert.ok(!builder.includes('remap'), 'unsupported builder field');
for (const [key, values] of Object.entries({
    at: ['HEAD', 'TAIL', 'RETURN', 'INVOKE', 'FIELD'],
    shift: ['BEFORE', 'AFTER'],
    opcode: ['GETFIELD', 'PUTFIELD', 'GETSTATIC', 'PUTSTATIC'],
    scriptType: ['SERVER', 'CLIENT'],
    thread: ['SERVER_MAIN', 'CLIENT_MAIN'],
})) {
    const choices = completions(declarations, 'mixin.d.ts', prefix + 'Mixin.target("' + target + '", target => { target.inject("reset()V", "demo:id", build => { build.' + key + ' = "/*cursor*/"; }); });');
    for (const value of values) assert.ok(choices.includes(value), key + ':' + value);
}
const modifyArgSelectors = completions(declarations, 'mixin.d.ts', prefix + 'Mixin.target("' + target + '", target => { target.modifyArg("/*cursor*/", "demo:id", build => {}); });');
assert.ok(modifyArgSelectors.includes('count(IZ)I'), 'modifyArg exact method descriptor completion');
assert.ok(modifyArgSelectors.includes('withheld()J'), 'modifyArg long ABI selector completion');
const modifyArgBuilder = completions(declarations, 'mixin.d.ts', prefix + 'Mixin.target("' + target + '", target => { target.modifyArg("count(IZ)I", "demo:id", build => { build./*cursor*/ }); });');
for (const key of ['at', 'target', 'ordinal', 'index', 'scriptType', 'thread', 'require', 'staticMethod', 'priority']) assert.ok(modifyArgBuilder.includes(key), 'modifyArg:' + key);
assert.ok(!modifyArgBuilder.includes('cancellable'), 'modifyArg builder has no cancellable');
assert.ok(!modifyArgBuilder.includes('remap'), 'unsupported modifyArg builder field');
const modifyArgAt = completions(declarations, 'mixin.d.ts', prefix + 'Mixin.target("' + target + '", target => { target.modifyArg("count(IZ)I", "demo:id", build => { build.at = "/*cursor*/"; }); });');
for (const value of ['HEAD', 'INVOKE']) assert.ok(modifyArgAt.includes(value), 'modifyArg.at:' + value);
assert.ok(!modifyArgAt.includes('RETURN'), 'modifyArg.at does not include RETURN');
const modifyConstantSelectors = completions(declarations, 'mixin.d.ts', prefix + 'Mixin.target("' + target + '", target => { target.modifyConstant("/*cursor*/", "demo:id", build => {}); });');
assert.ok(modifyConstantSelectors.includes('count(IZ)I'), 'modifyConstant exact method descriptor completion');
const modifyConstantBuilder = completions(declarations, 'mixin.d.ts', prefix + 'Mixin.target("' + target + '", target => { target.modifyConstant("count(IZ)I", "demo:id", build => { build./*cursor*/ }); });');
for (const key of ['intValue', 'longValue', 'floatValue', 'doubleValue', 'stringValue', 'ordinal', 'scriptType', 'thread', 'require', 'staticMethod', 'priority']) {
    assert.ok(modifyConstantBuilder.includes(key), 'modifyConstant:' + key);
}
assert.ok(!modifyConstantBuilder.includes('cancellable'), 'modifyConstant builder has no cancellable');
const redirectSelectors = completions(declarations, 'mixin.d.ts', prefix + 'Mixin.target("' + target + '", target => { target.redirect("/*cursor*/", "demo:id", build => {}); });');
assert.ok(redirectSelectors.includes('count(IZ)I'), 'redirect exact method descriptor completion');
const redirectBuilder = completions(declarations, 'mixin.d.ts', prefix + 'Mixin.target("' + target + '", target => { target.redirect("count(IZ)I", "demo:id", build => { build./*cursor*/ }); });');
for (const key of ['target', 'ordinal', 'invokeStatic', 'invokeInterface', 'scriptType', 'thread', 'require', 'staticMethod', 'priority']) {
    assert.ok(redirectBuilder.includes(key), 'redirect:' + key);
}
assert.ok(!redirectBuilder.includes('cancellable'), 'redirect builder has no cancellable');
const runtime = 'common/build/probe-ts-mixin-hooks';
const ids = completions(runtime, 'hooks.d.ts', 'MixinEvents.inject("/*cursor*/", event => {});');
assert.ok(ids.includes('demo:health'), 'installed hook literal completion');
assert.ok(ids.includes('demo:tail'), 'installed TAIL hook literal completion');
assert.ok(ids.includes('demo:invoke'), 'installed INVOKE hook literal completion');
assert.ok(ids.includes('demo:field'), 'installed FIELD hook literal completion');
assert.ok(!ids.includes('demo:modify_arg'), 'modifyArg hook is not suggested in inject');
assert.ok(!ids.includes('demo:modify_constant_int'), 'modifyConstant hook is not suggested in inject');
assert.ok(!ids.includes('demo:redirect_value'), 'redirect hook is not suggested in inject');
assert.ok(!ids.includes('demo:pending'), 'pending hook is not suggested');
assert.ok(!ids.includes('demo:client'), 'other-side hook is not suggested');
const modifyArgIds = completions(runtime, 'hooks.d.ts', 'MixinEvents.modifyArg("/*cursor*/", event => {});');
assert.ok(modifyArgIds.includes('demo:modify_arg'), 'installed modifyArg literal completion');
assert.ok(modifyArgIds.includes('demo:modify_invoke_arg'), 'installed INVOKE modifyArg literal completion');
assert.ok(!modifyArgIds.includes('demo:health'), 'inject hook is not suggested in modifyArg');
assert.ok(!modifyArgIds.includes('demo:pending'), 'pending modifyArg hook is not suggested');
const modifyConstantIds = completions(runtime, 'hooks.d.ts', 'MixinEvents.modifyConstant("/*cursor*/", event => {});');
assert.ok(modifyConstantIds.includes('demo:modify_constant_int'), 'installed modifyConstant int literal completion');
assert.ok(modifyConstantIds.includes('demo:modify_constant_str'), 'installed modifyConstant String literal completion');
assert.ok(!modifyConstantIds.includes('demo:health'), 'inject hook is not suggested in modifyConstant');
assert.ok(!modifyConstantIds.includes('demo:pending'), 'pending modifyConstant hook is not suggested');
const redirectIds = completions(runtime, 'hooks.d.ts', 'MixinEvents.redirect("/*cursor*/", event => {});');
assert.ok(redirectIds.includes('demo:redirect_value'), 'installed non-void redirect literal completion');
assert.ok(redirectIds.includes('demo:redirect_void'), 'installed void redirect literal completion');
assert.ok(!redirectIds.includes('demo:health'), 'inject hook is not suggested in redirect');
assert.ok(!redirectIds.includes('demo:pending'), 'pending redirect hook is not suggested');
const event = completions(runtime, 'hooks.d.ts', 'MixinEvents.inject("demo:health", event => { event./*cursor*/ });');
for (const key of ['self', 'args', 'returnValue']) assert.ok(event.includes(key), key);
assert.ok(!event.includes('cancel'), 'non-void RETURN has no cancel completion');
const tailVoidEvent = completions(runtime, 'hooks.d.ts', 'MixinEvents.inject("demo:tail_void", event => { event./*cursor*/ });');
for (const key of ['self', 'args']) assert.ok(tailVoidEvent.includes(key), 'tailVoid:' + key);
for (const absent of ['returnValue', 'cancel']) assert.ok(!tailVoidEvent.includes(absent), 'tailVoid absent:' + absent);
const invokeEvent = completions(runtime, 'hooks.d.ts', 'MixinEvents.inject("demo:invoke", event => { event./*cursor*/ });');
for (const key of ['self', 'args', 'returnValue']) assert.ok(invokeEvent.includes(key), 'invoke:' + key);
assert.ok(!invokeEvent.includes('cancel'), 'non-void INVOKE has no cancel completion');
const modifyArgEvent = completions(runtime, 'hooks.d.ts', 'MixinEvents.modifyArg("demo:modify_arg", event => { event./*cursor*/ });');
for (const key of ['self', 'value']) assert.ok(modifyArgEvent.includes(key), 'modifyArgEvent:' + key);
for (const absent of ['args', 'returnValue', 'cancel']) assert.ok(!modifyArgEvent.includes(absent), 'modifyArgEvent absent:' + absent);
const modifyConstantEvent = completions(runtime, 'hooks.d.ts', 'MixinEvents.modifyConstant("demo:modify_constant_int", event => { event./*cursor*/ });');
for (const key of ['self', 'value']) assert.ok(modifyConstantEvent.includes(key), 'modifyConstantEvent:' + key);
for (const absent of ['args', 'returnValue', 'cancel']) assert.ok(!modifyConstantEvent.includes(absent), 'modifyConstantEvent absent:' + absent);
const redirectValueEvent = completions(runtime, 'hooks.d.ts', 'MixinEvents.redirect("demo:redirect_value", event => { event./*cursor*/ });');
for (const key of ['self', 'target', 'args', 'returnValue']) assert.ok(redirectValueEvent.includes(key), 'redirectValueEvent:' + key);
assert.ok(!redirectValueEvent.includes('cancel'), 'non-void redirect has no cancel completion');
const redirectVoidEvent = completions(runtime, 'hooks.d.ts', 'MixinEvents.redirect("demo:redirect_void", event => { event./*cursor*/ });');
for (const key of ['self', 'target', 'args', 'cancel']) assert.ok(redirectVoidEvent.includes(key), 'redirectVoidEvent:' + key);
assert.ok(!redirectVoidEvent.includes('returnValue'), 'void redirect has no returnValue completion');
for (const checkJs of [true, false]) {
    const cancellation = completions(runtime, 'hooks.d.ts',
        'let mode = "cancel"; let cancellationCount = 0; function check(condition, label) {}\n' +
        'MixinEvents.inject("demo:cancel", event => {\n' +
        '  if (mode !== "cancel") return;\n' +
        '  cancellationCount++;\n' +
        '  check(event.args[0] === "NekoJS cancelled setter", "reference argument");\n' +
        '  event./*cursor*/\n' +
        '});', {
            checkJs,
            skipLibCheck: true,
            moduleDetection: ts.ModuleDetectionKind.Force,
            module: ts.ModuleKind.ESNext,
            moduleResolution: ts.ModuleResolutionKind.Bundler,
        });
    for (const key of ['self', 'args', 'cancel']) assert.ok(cancellation.includes(key), key + ':checkJs=' + checkJs);
    assert.ok(!cancellation.includes('returnValue'), 'void HEAD has no return replacement');
}
console.log('MixinJS language-service completion: class, selector, builder, installed ID and event fields including void cancellation passed');
