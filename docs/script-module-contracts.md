# Script module contracts

A Java plugin registers source files once. The selected language frontend describes the exports using the original source and compiles the executable code separately. Probe and other frontends read the same declarations. The script context owns the actual exported values.

## A plugin with two languages

```java
package example;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.api.plugin.ScriptModuleRegistrar;

@RegisterNekoJSPlugin
public final class GeometryPlugin implements NekoJSPlugin {
    @Override
    public void registerScriptModules(ScriptModuleRegistrar modules) {
        modules.register(ScriptModule.builder("example:measure")
                .resource(GeometryPlugin.class, "/example/measure.py")
                .frontend("nekojs:python")
                .build());
        modules.register(ScriptModule.builder("example:geometry")
                .alias("geometry")
                .resource(GeometryPlugin.class, "/example/geometry.ts")
                .frontend("nekojs:typescript")
                .build());
    }
}
```

Place both UTF-8 files in the plugin JAR. The source for `src/main/resources/example/geometry.ts` exports a class.

```ts
export class Point {
    x: number
    constructor(x: number) { this.x = x }
}
```

The source for `src/main/resources/example/measure.py` imports it.

```python
from nekojs.modules.example.geometry import Point

def make(value: int) -> Point:
    return Point(value)

def measure(value: int) -> int:
    return make(value).x
```

A script can now use `import { measure } from "example:measure"` or `from nekojs.modules.example.measure import measure`. TypeScript sees a function from `number` to `number`. Python sees `int` on both sides. The return type of `make` is the `Point` exported by `example:geometry`. Both backends keep this import private to the signature. The host resolves the static dependency before executing the module even though the plugin registered the consumer first.

## Registration and execution

- The `nekojs:script_modules` extension point depends on `nekojs:script_compilers`. NekoJS contributes its [bundled sources](../common/src/main/java/com/tkisor/nekojs/core/node/BundledModules.java) through the public hook. A plugin can contribute either a frontend, modules, or both.
- The canonical ID and its aliases must be unique across plugins. Use an owner prefix such as `example:math`. Managed API, event and Java routes have their own owners. Every alias resolves to the same contract and the same per-context instance.
- Choose a named frontend that accepts the filename extension and emits JavaScript. Two files with the same extension can use different providers. Without an explicit ID the host uses the standard frontend for a known extension, then automatic matching for other extensions. User choices in `engine.toml` apply to user files and development MixinJS declarations. They never change a packaged module's binding.
- `resource(Owner.class, path)` uses the contributor's class loader. Use `source("name.ts", text)` for in-memory sources. The filename supplies both the extension and diagnostic location.
- Installation is synchronous. Declare dependencies for calls made during initialization with `requires("example:math")`. A registered module imports other registered modules by ID. Relative imports from arbitrary JAR paths and top-level `await` are unsupported. The host validates missing dependencies and cycles before starting module code.
- The host locks the set of public module names before the first bootstrap. It publishes a value only after that module finishes initialization. Loading a dependency too early reports `NEKO-1038`. Public modules can run without any Node bootstrap.
- Each script context gets fresh exports. The runtime may reuse a compiled artifact across generations only when a frontend opts into `CachePolicy.REUSABLE`. No compiled artifact may retain a guest value or context.

| Format | Execution | Public surface |
| --- | --- | --- |
| `ES_MODULE` (default) | Native ES module with automatic ordering of static imports | ES exports, with `require` returning the namespace |
| `COMMON_JS` | Wrapper with `exports`, `require`, `module`, `__filename` and `__dirname` | `module.exports` as the default, with named exports from the installed object |
| `BOOTSTRAP` | Context initialization in dependency order | Private |
| `RESOURCE` | Explicit compilation by the owner, such as the error dashboard | Private, outside installation order |

For example, given `module.exports = { default: "label", count: 2 }`, the ES default import is the complete object. The label is available as `object.default`, and `count` is also a named export. `require` inside a registered CommonJS module looks up registered public modules.

The managed Java binding and event namespaces are published separately by their existing plugin hooks. Their side and version rules still apply.

## What a frontend implements

1. Implement `IScriptCompiler.describe(file, source, options)` to return a [ModuleApi](../common/src/main/java/com/tkisor/nekojs/api/module/ModuleApi.java). Use the authored syntax tree before erasing types. At this stage the import index is empty. Analysis must never evaluate the script or load its dependencies.
2. The host overlays explicit `.api(...)` entries by name, preserving other inferred declarations. For CommonJS, each refinement also updates the object returned by `require` and default import. An explicit `default` describes that object in full. The value and type namespaces are distinct. A class can contribute a value with a constructor and a named instance type. For a compiler without a static analyzer the default is an empty API.
3. During `compile`, query `options.modules().resolve(id)` for a contract, `find(id, exportName)` for a type or `isConstructor(id, exportName)` for a constructor-only export. Python uses the last query to emit construction for imported classes. Dual callable and constructible values keep ordinary call semantics.
4. Return the executable JavaScript in `ScriptCompileResult`. Keep type extraction independent of the user script warning policy. Changing the emitted code or the inferred API should also change the provider's implementation revision.

The ECMAScript frontend uses type annotations, reachable local definitions, JSDoc and statically identifiable exports. The Python frontend uses annotations, definitions and available literal information. Indirect exports, arbitrary runtime mutations and results requiring execution can remain unknown. Supply a targeted refinement for those values. The registry does not run module code to infer missing types.

## Imported and forwarded symbols

An imported type in a public signature keeps its defining module, source name and local spelling in `ModuleApi.TypeImport`. A value import used only by implementation code stays out of the API. A re-export has a separate `ModuleApi.Reexport` entry.

For example, another module can publish a convenience API.

```ts
export { Point as Position } from "example:geometry"
export * from "example:measure"
export * as measures from "example:measure"
```

A backend can create one `ModuleIndex` for the snapshot and ask for `reexports(id)`. Wildcards exclude the default export. Local and explicitly forwarded names win over wildcard matches. Two wildcard paths to the same declaration share one origin. A name from conflicting origins is omitted until the publisher disambiguates it. Constructors remain constructible through a renamed export.

## What a Probe backend receives

Use `NekoScriptCatalogSnapshot.scriptModules()` or the public runtime's `scriptModules()`. Each [ModuleContract](../common/src/main/java/com/tkisor/nekojs/api/module/ModuleContract.java) contains the canonical ID, aliases, filename, frontend ID, format and public API. The contract contains neither the executable source unit nor a compiler. A type definition may retain its authored **type syntax** for a matching backend, such as a conditional type or the JSX namespace.

- TypeScript writes `@manual/modules.d.ts` under its output root. Imports and literal `require` overloads use the same canonical exports. Aliases re-export them.
- Python writes packages under `nekojs/modules/`. `ModuleNames.pythonPath` and `fromPythonPath` implement the same reversible mapping for stubs and compilation. Bare aliases have a separate `_bare` namespace. Escaping preserves punctuation, case, Python keywords and reserved device names.
- For syntax outside the portable model, `.declaration("typescript", text)` replaces the complete canonical declaration for that target. A Python override supplies the canonical stub body. Backends still generate aliases. Prefer the portable API so both targets benefit.

## Relationship to Probe 2

[PR #72](https://github.com/NekoJS-Dev/NekoJS/pull/72) proposes an open type graph and an editable declaration model. The script contract follows the same separation of declaration identity, type expressions and backend formatting. The current implementation has no build or runtime dependency on the proposal. The links below pin the reviewed revision.

| Script contract | Potential projection into the proposed IR |
| --- | --- |
| Module ID, export namespace and name | Keep a module-scoped symbol. The [CodePath](https://github.com/ZZZank/NekoJS/blob/ca33d617aed34f8ba43ffe3709e061e9fba4d8bc/common/src/main/java/com/tkisor/nekojs/probe2/ir/CodePath.java) model identifies Java types and packages. A script specifier such as `node:fs/promises` needs its own identity. Preserve filename and frontend as provenance. |
| `Literal`, `Array`, `Union`, `Intersection` | Map representable nodes to `LiteralType`, `ArrayType`, `OrType` and `AndType`. Preserve empty or singleton groups according to the destination's arity rules. |
| `Named` | Resolve names inside their module and lexical type parameters. A script reference can implement [Type](https://github.com/ZZZank/NekoJS/blob/ca33d617aed34f8ba43ffe3709e061e9fba4d8bc/common/src/main/java/com/tkisor/nekojs/probe2/ir/type/Type.java) with no JVM erasure. Use `ParamType` for its arguments. |
| Callable objects, tuples and plugin-specific types | Add open type shapes retaining their structure. Both visitors support `forEachChild` and deduplicate nodes by identity. Keep call signatures distinct from constructors. |

Create editable nodes per generation. Apply [ordered declaration transformations](https://github.com/ZZZank/NekoJS/blob/ca33d617aed34f8ba43ffe3709e061e9fba4d8bc/common/src/main/java/com/tkisor/nekojs/probe2/ir/transform/IrTransformer.java) on the projection. The original contract and the compiler index remain immutable. This lets one generation or target refine a declaration without changing how an installed module executes. Java reflection overrides belong to the Java adapter. A source-language frontend already supplies its own types.

## Verification

Run `./gradlew :common:check` and then `npm run test:probe-types`. For a focused check, run `npm run test:probe-script-modules` after the Gradle tests. This checks typed module sources, inferred declarations, editor completion, signature help and hover types. The tests compare the installed exports with the contract and the TypeScript consumer, exercise a separately packaged [addon](../common/src/addonFixture/java/com/example/addon/ExampleAddonPlugin.java), check TS and Python projections, and execute cross-language imports in GraalJS. Use `./gradlew.bat` on Windows.
