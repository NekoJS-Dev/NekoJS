import assert from 'node:assert/strict';
import path from 'node:path';
import ts from 'typescript';

const root = path.resolve('common/build/probe-ts-modules');
const file = path.join(root, 'consumer.ts');
// A dynamic require fallback must not hide the literal overloads supplied by Probe.
const source = [
    "import * as tools from 'public-utils'",
    "import { Point } from 'example:geometry'",
    "import { make } from 'example:points'",
    "import common from 'example:common'",
    "import overlay from 'example:overlay'",
    "declare global { function require(id: string): any }",
    "require('node:path').join('a', 'b')",
    "require('fs/promises').readFile",
    "require('example:overlay').added",
    "require('math-utils').add(1, 2)",
    "tools.names.greet('hello')",
    "tools.welcome('reader')",
    "new Point(4).x",
    "make(3).x",
    "common.default",
    "overlay.changed",
].join('\n');
const readFile = name => path.resolve(name) === file ? source : ts.sys.readFile(name);
const service = ts.createLanguageService({
    useCaseSensitiveFileNames: () => ts.sys.useCaseSensitiveFileNames,
    fileExists: name => path.resolve(name) === file || ts.sys.fileExists(name),
    readDirectory: ts.sys.readDirectory,
    readFile,
    getScriptFileNames: () => [file, path.join(root, 'modules.d.ts'), path.join(root, 'cross-language.d.ts')],
    getScriptVersion: () => '1',
    getScriptSnapshot(name) {
        const text = readFile(name);
        return text === undefined ? undefined : ts.ScriptSnapshot.fromString(text);
    },
    getCompilationSettings: () => ({
        module: ts.ModuleKind.ESNext, moduleResolution: ts.ModuleResolutionKind.Bundler,
        target: ts.ScriptTarget.ES2022, types: [], strict: true, noEmit: true,
    }),
    getCurrentDirectory: () => root,
    getDefaultLibFileName: ts.getDefaultLibFilePath,
});

function after(fragment) {
    const index = source.indexOf(fragment);
    assert.notEqual(index, -1, fragment);
    return index + fragment.length;
}

function properties(fragment, ...expected) {
    const result = service.getCompletionsAtPosition(file, after(fragment), {});
    const names = new Set(result?.entries.map(entry => entry.name));
    for (const name of expected) assert.ok(names.has(name), fragment + name);
    return names;
}

try {
    const errors = [...service.getSyntacticDiagnostics(file), ...service.getSemanticDiagnostics(file)];
    assert.deepEqual(errors.map(error => ts.flattenDiagnosticMessageText(error.messageText, '\n')), []);
    properties("require('node:path').", 'join', 'basename');
    properties("require('fs/promises').", 'readFile', 'writeFile');
    properties("require('example:overlay').", 'inherited', 'added', 'changed');
    properties('common.', 'default', 'count');
    properties('make(3).', 'x');
    properties('new Point(4).', 'x');
    properties('tools.names.', 'greet', 'prefix');
    const exports = properties('tools.', 'welcome', 'names', 'add', 'default');
    assert.ok(!exports.has('Model'), 'A type-only re-export has no runtime property');
    for (const [call, type] of [['new Point(', 'number'], ['.add(', 'number'], ['tools.welcome(', 'string']]) {
        const hint = service.getSignatureHelpItems(file, after(call), undefined);
        const parameter = hint?.items[0]?.parameters[0];
        assert.ok(parameter && ts.displayPartsToString(parameter.displayParts).includes(type), call);
    }
    for (const [access, type] of [['common.default', 'string'], ['make(3).x', 'number'],
            ['overlay.changed', 'number'], ["require('example:overlay').added", 'boolean']]) {
        const info = service.getQuickInfoAtPosition(file, after(access) - 1);
        assert.ok(info && ts.displayPartsToString(info.displayParts).includes(type), access);
    }
} finally {
    service.dispose();
}
