<!-- wiki-page: typescript-and-jsx; locale: us -->

> **English** · [中文](typescript-and-jsx_cn)

<a id="wiki-section-1"></a>
# TypeScript and JSX

You can write scripts in TypeScript (`.ts`) and JSX (`.jsx`, `.tsx`). Put the file in a script folder and it runs. You do not need to install TypeScript or compile anything yourself.

<a id="wiki-section-2"></a>
## TypeScript

Create `nekojs/server_scripts/typed_recipes.ts`:

```typescript
import { ServerEvents } from "nekojs:event/versioned";

interface MyRecipe {
  output: string
  inputs: string[]
}

const recipes: MyRecipe[] = [
  { output: 'minecraft:dirt', inputs: ['minecraft:sand', 'minecraft:gravel'] },
  { output: 'minecraft:stick', inputs: ['minecraft:bamboo'] }
]

ServerEvents.recipes(event => {
  for (const r of recipes) {
    event.shapeless(r.output, r.inputs)
  }
})
```

Run `/nekojs reload` to apply it, just like a `.js` file.

**By default, NekoJS warns about clear local type mismatches at load time.** For example, `const speed: number = "8"` triggers `NEKO-1034`. The script still runs and `speed` remains a string. Checks cover explicit annotations, `satisfies`, simple objects and arrays, and calls and return values of local functions. Both Classic and Automatic check props and children of local TSX components. Dynamic values, assertions and unresolved imported types can pass without a warning.

To disable these warnings, set `mode = "off"` under `[typeChecking]` in the [engine configuration](configuration_us). For project-wide checks, run `/nekojs probe` and open the script folder in VS Code.

<a id="wiki-section-3"></a>
### Supported syntax

| Syntax | What happens at runtime |
|---|---|
| Type annotations, `type`, `interface`, generics, union types | Removed |
| `as`, `satisfies`, non-null assertions `x!` | Removed |
| `import type`, `export type`, `import { x, type T }` | Type parts removed, normal imports kept. Use `export type` for names with no runtime value |
| `declare`, `declare module`, `declare global` | Removed |
| Optional parameters `name?: T`, overload signatures, `implements` | Removed |
| `public`, `private`, `protected`, `readonly`, `abstract`, `override` | Modifier removed, `static` kept |
| Parameter properties `constructor(public x: number)` | Define fields before other instance fields and assign their values in the constructor. A derived class needs one standalone top-level `super(...)` statement |
| `enum`, `const enum` | Compiled to an object. Numeric members support reverse lookup. String members map names to values only |
| `namespace` | Declarations with the same name share an object. Writes to an exported variable are visible both inside and outside the namespace |
| `class Counter { accessor value: number = 0 }` | Creates private storage for each instance and a getter and setter. A `static` accessor stores its value on the class |

<a id="wiki-section-4"></a>
### Unsupported syntax

**Decorators (`@Decorator`) are not supported** and cause an error. Wrap the class in a normal function call instead:

```typescript
// Not supported:
// @register
// class Foo {}

// Write this instead:
const Foo = register(class Foo {})
```

An `as` assertion or ordinary type declaration does not validate data at runtime. The compiler also rejects `import =`, `export =` and `using`.

<a id="wiki-section-5"></a>
### Share types between files

Put types in their own file and bring them in with `import type`:

```typescript
// lib/types.ts
export interface ModConfig {
  version: number
  items: string[]
}
```

```typescript
// main.ts
import type { ModConfig } from './lib/types.ts'

const config: ModConfig = { version: 1, items: ['minecraft:stone'] }
console.info(`Config version ${config.version}`)
```

With ES modules enabled, a file whose only module declarations are `import type` or `export interface` still runs as an ES module. A type-only import never loads its target. CommonJS scripts that explicitly use `module.exports` or `exports` can still include type declarations.

In a `.ts` or `.tsx` file, `import { value } from './base.js'` looks for `base.js` first, then `base.ts` and `base.tsx` if the JavaScript file is missing. You can also write the source extension directly. See [Module system](module-system_us) for more on working with several files.

`import defer * as tools from './tools.ts'` checks dependencies at link time. The first read of an ordinary export on `tools` runs the synchronous module. Dependencies with top-level `await` run eagerly. Deferred and regular imports share the same module instance.

**To validate JSON data**, import `Schema` directly in the file that defines the type. Export the validator as a normal value. This requires ES modules.

```typescript
import { Schema } from 'nekojs:types'

interface Machine {
  id: string
  speed: number
  mode?: 'auto' | 'manual'
}

export const machine = Schema.of<Machine>()
const result = machine.safeParse({ id: 'mill', speed: '8' })
if (!result.ok) console.info(result.issues[0].path) // $.speed
```

On success, `safeParse` returns `{ ok: true, value }` with a copy that preserves extra JSON fields. On failure it returns `{ ok: false, issues }`. The `parse` method returns the copy directly or throws an error with `issues`. Validation never coerces values. You can omit an optional field, but an explicit `undefined` fails.

Supported types include strings, booleans, finite numbers, `null`, literal unions, constant enums, objects, arrays, fixed tuples, `T | null`, and resolvable local generic and recursive structures. Object unions need a required literal field with distinct values in each branch, as in `{kind: "a", x: number} | {kind: "b", y: string}`. A request involving `any`, a function or an unresolved external type fails compilation with `NEKO-1035`. Other files can import `machine` directly.

Each validator supports up to 2,048 descriptor nodes. The combined descriptors in one file can contain up to 4,194,304 UTF-16 code units. When validating the same shape in several places, call `Schema.of<T>()` once and reuse the validator. A validation call processes up to 65,536 values at paths up to 64 levels deep and reports up to 20 issues.

<a id="wiki-section-6"></a>
### Java types in code completion

The types generated by `/nekojs probe` differ from everyday TypeScript in a few places:

- Java's `Object` appears as `unknown`. Check the type before using it, for example with `if (typeof value === 'string')`.
- When a parameter is a `List`, `Collection` or `Iterable`, you can pass a JavaScript array.
- When a parameter is a `Set`, an array is not accepted. Pass a real Java `Set`.

<a id="wiki-section-7"></a>
## JSX

JSX lets you write HTML-like tags inside JavaScript. You can use it in `.jsx` and `.tsx` files:

```jsx
// client_scripts/tree.jsx
const tree = (
  <panel title="Status">
    <label text="Health" />
    <label text="Hunger" />
  </panel>
)
console.info(tree.type)                // panel
console.info(tree.props.title)         // Status
console.info(tree.children.length)     // 2
```

**JSX on its own only builds a tree of data. It does not show anything on screen.** To build an interactive screen in Minecraft, see [JSX client UI](jsx-client-ui_us) (NeoForge 26.x only).

The usual JSX syntax works: elements, self-closing tags, fragments `<>...</>`, spread props `{...props}`, expressions `{x}`, `{cond && <A/>}`, `{list.map(...)}`, and components `<Foo/>` and `<Foo.Bar/>`. HTML entities such as `&amp;` and `&lt;` in text are decoded.

<a id="wiki-section-8"></a>
### Default mode (classic)

By default each JSX element compiles to a call to `globalThis.__nekoJsxFactory(type, props, ...children)`, and a fragment compiles to `globalThis.__nekoJsxFragment(...children)`.

NekoJS already provides both functions. They return objects like the one in the example above, with `type`, `props` and `children`. If you want a different shape, replace them:

```javascript
globalThis.__nekoJsxFactory = (type, props, ...children) => ({ type, props, children })
globalThis.__nekoJsxFragment = (...children) => children
```

<a id="wiki-section-9"></a>
### Automatic mode (optional)

Set this in `nekojs/config/engine.toml`:

```toml
jsxAutomaticRuntime = true
```

Restart the game, then run `/nekojs probe` again to update the editor settings.

In this mode, JSX imports `jsx`, `jsxs` and `Fragment` from the built-in module `nekojs/jsx-runtime`, the same way JSX works since React 17. The module ships with NekoJS; you do not put anything in `node_modules`. [JSX client UI](jsx-client-ui_us) uses this module.

You can select a mode for one file with `/** @jsxRuntime classic */` or `/** @jsxRuntime automatic */` in a leading block comment. In classic mode, `/** @jsx Kit.create */` selects the factory and `/** @jsxFrag Kit.Fragment */` passes the fragment type to that factory. In automatic mode, `/** @jsxImportSource my-ui */` imports the helpers from `my-ui/jsx-runtime`.

The two modes differ in the following ways.

| | Classic (default) | Automatic |
|---|---|---|
| Compiles to | `__nekoJsxFactory(...)` | `jsx(...)` / `jsxs(...)` |
| Children | Passed as extra arguments | Placed in `props.children` |
| Explicit `key` | Passed to the factory in props | Passed to the factory as the third argument |
| Custom factories | Replace the two global functions | Uses the `nekojs/jsx-runtime` module |

The built-in factories store `key` on the node. The component receives props without `key`. Pass the value under a separate prop name if the component needs it.

Attributes, spreads and `key` are evaluated from left to right before children. Check expressions with side effects when upgrading. With `i` initially `0`, `<label key={i++}>{i++}</label>` in Automatic mode has key `"0"` and child `1`. If the explicit `key` is `undefined`, the built-in runtime uses the `key` supplied by spread props.

<a id="wiki-section-10"></a>
## Editor setup

`/nekojs probe` creates a `jsconfig.json` in each script folder so that VS Code understands TypeScript and JSX. The JSX settings follow `jsxAutomaticRuntime`:

| Setting | Classic (default) | Automatic |
|---|---|---|
| `jsx` | `react` | `react-jsx` |
| `jsxFactory` / `jsxFragmentFactory` | `__nekoJsxFactory` / `__nekoJsxFragment` | Not set |
| `jsxImportSource` | Not set | `nekojs` |

NekoJS manages these settings. If you edit them by hand, the next probe puts them back.

To type-check a `.js` file too, add this as its first line:

```javascript
// @ts-check
```

For more on code completion and probe, see [Probe type generation](probe-type-generation_us).

<a id="wiki-section-11"></a>
## Next steps

- [JSX client UI](jsx-client-ui_us): build in-game screens with JSX (NeoForge 26.x).
- [Module system](module-system_us): multiple files, npm packages and `java:` imports.
- [Global bindings](global-bindings_us): tools you can use directly.

<!-- wiki-nav -->

---

[Previous: Module system](module-system_us) · [Contents](Home) · [Next: JSX client UI](jsx-client-ui_us)
