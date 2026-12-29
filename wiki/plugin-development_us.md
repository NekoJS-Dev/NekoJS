<!-- wiki-page: plugin-development; locale: us -->

> **English** · [中文](plugin-development_cn)

<a id="wiki-section-1"></a>
# Plugin development

A NekoJS plugin is an ordinary Minecraft mod that adds features to scripts from Java: new global bindings, event groups, type adapters, recipe namespaces, editor declarations and more.

NekoJS's own built-in features use the same plugin interface, so a plugin can do anything the built-ins do.

<a id="wiki-section-2"></a>
## Your first plugin

This plugin adds a global binding `MyHelper` to every script.

```java
package com.example.myaddon;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.data.BindingRegistry;

@RegisterNekoJSPlugin
public class MyAddonPlugin implements NekoJSPlugin {
    @Override
    public void registerBinding(BindingRegistry registry) {
        registry.register("MyHelper", new MyHelperJS());
    }
}
```

```java
package com.example.myaddon;

import com.tkisor.nekojs.api.annotation.Doc;

public class MyHelperJS {
    @Doc("Adds two integers.")
    public int add(int a, int b) {
        return a + b;
    }
}
```

Use it in a script:

```javascript
// server_scripts/test.js
console.info(MyHelper.add(1, 2)) // 3
```

To check it works:

1. Put your plugin mod, NekoJS and Graal in `mods/` and start the game.
2. Join a world and check that `logs/nekojs/server.log` prints `3`.
3. Run `/nekojs probe`. In VS Code, typing `MyHelper.` should show `add` with its description.

<a id="wiki-section-3"></a>
## Letting NekoJS find your plugin

Annotate a concrete `NekoJSPlugin` implementation with `@RegisterNekoJSPlugin` and give it a public no-argument constructor. Both loaders use the same annotation, but discover it in different places:

| Loader | How to register |
|---|---|
| NeoForge | NekoJS reads plugin annotations from FML mod scan data |
| Fabric | Declare `nekojs` directly under `depends`, `recommends` or `suggests` in `fabric.mod.json`. NekoJS looks for annotated plugin classes in that mod’s own roots |

Fabric checks mod metadata to choose which mods to scan. The annotation’s `requiredMods` only filters registration. Existing `nekojs` entrypoints still work without an annotation or a separate dependency declaration. Keep this entrypoint if you also target older NekoJS versions:

```json
{
  "entrypoints": {
    "nekojs": ["com.example.myaddon.MyAddonPlugin"]
  }
}
```

If both paths find the same class in the same mod, NekoJS uses the Fabric instance and registers it once. An unannotated entrypoint defaults to priority 1000. Fabric may construct the instance before NekoJS applies its filters, so keep client-only or optional dependency work out of the constructor.

There are no rules for package names, class names or how many plugin classes one mod has.

<a id="wiki-section-4"></a>
### @RegisterNekoJSPlugin parameters

```java
@RegisterNekoJSPlugin(
    priority = 1000,              // higher runs first; default 1000
    clientOnly = false,           // true: not loaded on a dedicated server
    requiredMods = { "create" }   // loaded only when all listed mods are present
)
```

| Parameter | Default | Effect |
|---|---|---|
| `priority` | `1000` | Plugin order; higher runs first. The built-in core plugin uses `NekoJSPlugin.CORE_PRIORITY` (`Integer.MAX_VALUE`) and always runs first |
| `clientOnly` | `false` | Load only on the client; skipped on a dedicated server |
| `requiredMods` | `{}` | Load only when every listed mod is present; useful for integration plugins |

Ties are ordered by fully qualified class name, then owner ID, both ascending. This orders the plugin list, not constructor calls.

A skipped plugin (missing required mod or `clientOnly`) only logs at debug level. A plugin class that cannot be instantiated logs the error `Failed to instantiate plugin ...`.

<a id="wiki-section-5"></a>
## When hooks run

Every `NekoJSPlugin` method has an empty default, so override only what you need. There are two kinds of hooks:

- **Registration hooks** (`registerXxx`) are called once each while NekoJS initializes plugins at game startup, to record your contributions. Write to the registry you are given only while the hook runs. Do not keep the registry for later: later writes have no effect, and some registries throw `IllegalStateException`.
- **Callback hooks** (`init`, `afterScriptsLoaded` and so on) are called at the matching moment. Overriding them is enough.

A normal `/nekojs reload` does not call registration hooks again. Restart the game after changing a plugin.

<a id="wiki-section-6"></a>
## Hook reference

<a id="wiki-section-7"></a>
### Bindings, types and modules

| Hook | Purpose |
|---|---|
| `registerBinding(BindingRegistry)` | Register global bindings; see below |
| `registerAdapters(JSTypeAdapterRegistry)` | Register type adapters so Java parameters accept strings, objects and other JS inputs. See [Type adapters](type-adapters_us) |
| `registerTypeDocs(TypeDocsRegister)` | Add or replace editor declarations; see below |
| `registerScriptModules(ScriptModuleRegistrar)` | Register script modules, select their frontends and publish exports to Probe |

**Register a script module.** Import `ScriptModule` from `com.tkisor.nekojs.api.module` and `ScriptModuleRegistrar` from `com.tkisor.nekojs.api.plugin`. Here `MyPlugin` loads Python source from its own JAR.

```java
@Override
public void registerScriptModules(ScriptModuleRegistrar modules) {
    modules.register(ScriptModule.builder("example:math")
            .resource(MyPlugin.class, "/example/math.py")
            .frontend("nekojs:python")
            .alias("example-math")
            .build());
}
```

Put this file in `src/main/resources/example/math.py`.

```python
def add(a: int, b: int) -> int:
    return a + b
```

Use `import { add } from "example:math"` in JavaScript and TypeScript, or `from nekojs.modules.example.math import add` in Python. Probe reads the parameter and return annotations to generate `.d.ts` and `.pyi` files. Aliases share the canonical exports. Two modules with the same extension can select different frontend plugins. A plugin can also register a module or alias such as `python:units/length` to enable `from units.length import scale`. Explicit relative imports still resolve to local files. Probe publishes its types under `nekojs.modules.python.units.length`.

The default format is ES modules. The engine orders them by static imports. For CommonJS use `.format(ScriptModule.Format.COMMON_JS)` and declare initialization dependencies with `.requires("example:math")`. Registered modules install synchronously when a context opens. Dependency cycles and top-level `await` are unsupported.

A frontend can implement `IScriptCompiler.describe(file, source, options)` to return a `ModuleApi` before type erasure. Extraction runs without executing the module. During compilation `options.modules()` exposes other modules’ exports. Use `.api(overrides)` to refine dynamic exports by name.

<a id="wiki-section-8"></a>
### Events

| Hook | Purpose |
|---|---|
| `registerEvents(EventGroupRegistry)` | Register event groups (server and common) |
| `registerClientEvents(EventGroupRegistry)` | Register event groups that exist only on the client |

See [Event extensions](event-extensions_us) for how to write them.

<a id="wiki-section-9"></a>
### Recipes

| Hook | Purpose |
|---|---|
| `registerRecipeNamespaces(RecipeNamespaceRegister)` | Register the Java implementation behind `event.recipes.<namespace>.<method>(...)` |
| `registerRecipeSchemas(RecipeSchemaRegister)` | Register or correct the field definitions of a recipe type |
| `registerRecipeLifecycleHooks(RecipeLifecycleRegister)` | Register additional callbacks around recipe loading; `beforeRecipeLoading` and `afterRecipes` are always collected automatically by `RecipeLifecyclePoint` |

Recipe schema priority, highest first: `event.registerSchema` in scripts > data-driven > plugins > automatic scanning.

<a id="wiki-section-10"></a>
### Script languages, properties and workspace

| Hook | Purpose |
|---|---|
| `registerScriptCompilers(ScriptCompilerRegistrar)` | Register a new script language or file extension |
| `registerScriptProperties(ScriptPropertyRegistry)` | Register a new script property (`// key: value`); see [Script properties](script-properties_us) |
| `registerProbeBackends(ProbeBackendRegistry)` | Register a new declaration generator; see [Probe type generation](probe-type-generation_us) |
| `modifyWorkspaceConfig(JSConfigModel, String)` | Edit each script folder's `jsconfig.json` before writing when the file is missing (existing files are preserved) |

Call `registrar.registerFrontend(id, implementationRevision, languageId, extensions, compiler, semantics)` in `registerScriptCompilers(ScriptCompilerRegistrar)`. The types are in `com.tkisor.nekojs.api.compiler`. Use a unique lowercase namespaced ID and bump the revision when output behavior changes. One frontend can handle both `.jsx` and `.tsx`. Selecting its ID only under `.jsx` in [language pipelines](configuration_us#language-pipelines) leaves `.tsx` on `nekojs:tsx`.

`IScriptCompiler.compile(file, source, options)` receives the JSX runtime, module policy, purpose and type checking flag. Return a `ScriptCompileResult` with JavaScript, an optional v3 source map and findings. Findings use zero-based lines, UTF-16 columns and offsets. To reject input, throw `NekoCompileException` with one-based line and column. Frontends may run concurrently. Check `options.purpose()` to distinguish user scripts, registered script modules, the bundled UI and Mixin declarations.

`FrontendSemantics` declares input, output and additional capabilities. The default `PER_GENERATION` policy recompiles for each new generation. Choose `CachePolicy.REUSABLE` only when the result depends solely on the path, source text, options and implementation revision. This policy applies to all frontends. Named registrations also join automatic lookup. Unnamed registrations participate only in automatic lookup. `replaceLanguage` changes automatic matching and leaves configured IDs intact.

To contribute a check independently, override `registerScriptPreflights(ScriptPreflightRegistry)` and register a `ScriptPreflight`. Its immutable `Descriptor` specifies a unique check ID, revision, supported representations and dialects per `SOURCE` or `OUTPUT` stage, supported scopes, and required capabilities. The runtime-root worker can be called concurrently by Script Type owners: keep only thread-safe, pure analysis data and do not retain requests or schema state. Return findings normally; exceptions are provider failures. Registering a check does not schedule it.

<a id="wiki-section-11"></a>
### Lifecycle callbacks

| Method | When it is called |
|---|---|
| `init()` | After plugins are initialized, before startup scripts load |
| `initStartup()` | After startup scripts load |
| `afterInit()` | After all mods finish initializing (`FMLLoadCompleteEvent` on NeoForge) |
| `beforeScriptsLoaded(ScriptType)` | Before a full load or full reload of one script type; single-file reloads do not trigger it |
| `afterScriptsLoaded(ScriptType)` | After a full load or full reload of one script type; single-file reloads do not trigger it |
| `beforeRecipeLoading(RecipeLifecycleContext)` | Before recipes load; you can edit the raw recipe JSON |
| `afterRecipes(RecipeLifecycleContext)` | After all recipes have loaded |

`LifecyclePoint` and `RecipeLifecyclePoint` always register the convenience callbacks automatically before invoking `registerLifecycleHooks` or `registerRecipeLifecycleHooks`. Overriding either registration hook without calling `super` does not disconnect the convenience callbacks, and calling `super` does not register them twice.

<a id="wiki-section-12"></a>
### Data and resource generation

| Method | Purpose |
|---|---|
| `attachServerData` / `attachLevelData` / `attachPlayerData` | Attach in-memory custom data to the server, a level or a player; it is not saved |
| `generateData(DataGeneratorJS)` | Generate data pack content. Runs before the script `ServerEvents.generateData` and shares its generator |
| `generateAssets(DataGeneratorJS)` | Generate resource pack content. Runs before the script `ClientEvents.generateAssets` |
| `generateLang(LangGeneratorJS)` | Generate language file entries |
| `generatedLangs()` | Declare which languages `generateLang` is called for; default `en_us` |

`generateLang` is called once for **every** language in the current round, including languages requested by other plugins and scripts. If you only generate one language, check `generator.getLang()` first:

```java
@Override
public void generateLang(LangGeneratorJS generator) {
    if (!"zh_cn".equals(generator.getLang())) return;
    // add zh_cn entries here
}
```

<a id="wiki-section-13"></a>
## Registering global bindings

`registerBinding` is called once per script type, and each call gets the registry for that type.

```java
@Override
public void registerBinding(BindingRegistry registry) {
    // available to every script type
    registry.register("MyHelper", new MyHelperJS());

    // only available to client scripts
    registry.register(ScriptType.CLIENT, "MyClientHelper", new MyClientHelperJS());

    // bind a Java class: scripts can use its static members and call new
    registry.register("MyMath", MyMath.class);
}
```

- The value can be an instance (scripts call its public methods) or a `Class` (scripts use its static members).
- **The first binding with a name wins.** Later ones are ignored, `register` returns `false`, and the log shows a `NEKO-4001` warning. Built-in plugins have the highest priority, so you cannot replace built-in bindings such as `Item` or `Ingredient` by reusing the name.
- Names have no required format, but they are global variables in scripts. Include something specific to your mod to avoid clashes.
- `CLIENT` bindings are not collected on a dedicated server.

<a id="wiki-section-14"></a>
### Exporting as an API module

Instead of a global variable, a binding can be exported only as a module that scripts `import`:

```java
registry.register(Binding.of("MyHelper", new MyHelperJS()), exposure -> exposure.versioned());
```

```javascript
import { MyHelper } from 'nekojs/plugins/myaddon/api/version'
```

- `myaddon` in the module path is the mod ID that owns the plugin, as reported by the loader.
- `versioned()` exports to `nekojs/plugins/<modid>/api/version`; `stable()` exports to `nekojs/plugins/<modid>/api/stable`. Choose exactly one. The Binding category remains `version`; event groups use separate custom virtual modules such as `nekojs:event/versioned/<modid>`.
- Migrate old `nekojs/api/version/<modid>` and `nekojs/api/stable/<modid>` Binding imports to those owner-first paths. Those old Binding routes are not aliases. Official Binding modules (`nekojs/api/version`, `nekojs/api/stable`) and ordinary global Binding behavior are unchanged. This Binding migration is separate from the event virtual-module routes.
- `stable()` rejects public types that expose Minecraft or loader classes. A class that must expose native types needs `@ScriptNativeBridge` to pass.
- This form does **not** also create a global variable.
- A missing mod owner, an invalid export name or a duplicate export fails with `NEKO-4057`.

For how scripts use modules, see [Module system](module-system_us#wiki-api-modules).

<a id="wiki-section-15"></a>
### The binding's value type

`Binding.of(name, value)` infers the type from the value. When the value is a proxy (such as `ProxyObject`), Java reflection cannot see its members, so the pre-load member check and declaration generation get it wrong. Use the three-argument form to name the class that really has those members:

```java
registry.register(Binding.of("MyBlock", new DelegatingBinding(
        new MyBlockHelperJS(),                          // provides of / empty
        net.minecraft.world.level.block.Block.class,    // other static members go here
        Set.of("of", "empty")
), MyBlockHelperJS.class));
```

`DelegatingBinding` looks up the listed members on the helper first and sends everything else to the target class's static members. The built-in `Item` binding works this way. It is only a proxy: the native class from `Java.type(...)` does not have these extra methods.

`Binding.close(ScriptType)` is called when that script type's runtime is reset or shut down, not on every reload.

<a id="wiki-section-16"></a>
## Completion and documentation

There are two ways to give your bindings hints and descriptions in the editor:

1. **Annotations**: put `@Doc`, `@Param`, `@Return` and others on classes and methods. See [Annotations](annotations_us).
2. **`registerTypeDocs`**: register them in code, for cases annotations cannot express.

Describe a global binding, or set the type it has in declarations:

```java
@Override
public void registerTypeDocs(TypeDocsRegister docs) {
    docs.register(TypeDocCatalogEntry.binding(
            "MyHelper",            // binding name
            null,                  // type override; null uses the reflected type
            "Math helpers for my addon.",
            List.of("MyHelper.add(1, 2)")));
}
```

`TypeDocsRegister` has some more advanced methods:

| Method | Use |
|---|---|
| `register(TypeDocCatalogEntry)` | Description, examples and type override of a global binding |
| `registerManualDeclaration(ManualDeclarationCatalogEntry)` | A hand-written global TypeScript declaration |
| `registerClassDeclaration(ClassDeclarationCatalogEntry)` | Replace the TypeScript declaration generated for a Java class |
| `registerBeanAliasExclusion(...)` / `registerBeanMethodProjection(...)` | Adjust how Bean properties appear in declarations |

When a hand-written declaration uses Java types, name them with `withReferences`:

```java
docs.registerManualDeclaration(ManualDeclarationCatalogEntry.of(
        "myaddon:stack", "type MyStack = StackValue;", "A script-visible item stack.", List.of())
        .withReferences(Map.of("StackValue",
                ManualDeclarationCatalogEntry.TypeReference.host(ItemStack.class))));
```

`TypeReference.host(...)` refers to the Java type itself; `TypeReference.input(...)` refers to its input alias (every input form its adapters accept).

To replace a class declaration, you can write generic relationships that Java reflection cannot express:

```java
docs.registerClassDeclaration(ClassDeclarationCatalogEntry.of(
        RpcBuilder.class,
        """
        export class $RpcBuilder<T extends Record<string, 'string' | 'int'> = {}> {
            schema<const S extends Record<string, 'string' | 'int'>>(value: S): $RpcBuilder<S>;
            fn(callback: (args: { [K in keyof T]: T[K] extends 'string' ? string : number }) => void): void;
        }
        """));
```

When writing a class declaration:

- Write only the class body, without `declare module`. Keep the generator's class name format `$JavaName` (nested classes are `$Outer$Inner`).
- Do not redefine input aliases such as `$JavaName_`; the generator provides them.
- If the declaration uses other Java types, list them with the `of` overload that takes a `Set<Class<?>>`. A hidden or ungeneratable dependency fails with `NEKO-4033`.
- When one class has several replacements, the highest priority wins. Different definitions at the same priority fail with `NEKO-4032`.
- Replacements only change TypeScript declarations. The declaration must match the real Java behavior; NekoJS does not check this.

The built-in hand-written declarations live in `NekoCommonManualDeclarations` and make good references.

<a id="wiki-section-17"></a>
## Custom extension points

If your plugin should let **other plugins** register things with it (for example, you provide a machine framework and other mods register machines), define your own extension point. It uses the same mechanism as NekoJS's built-in hooks. All six extension-point SPI types (`NekoExtensionPoint`, `NekoExtensionContext`, `NekoExtensionHandle`, `NekoExtensionProvider`, `NekoExtensionRegistry`, and `Sealable`) live in `com.tkisor.nekojs.api.plugin`, with no dependency on `com.tkisor.nekojs.core.plugin`.

```java
import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;

public final class MachinesPoint {
    public static final String ID = "myaddon:machines";

    // other plugins implement this interface to contribute
    public interface Contributor extends NekoJSPlugin {
        default void registerMachines(MachineCollector collector) {}
    }

    public static final NekoExtensionPoint<List<Machine>> POINT =
            NekoExtensionPoint.builder(ID, Contributor.class)
                    .initializer(ctx -> new MachineCollector())
                    .collector(Contributor::registerMachines)
                    .finisher(MachineCollector::snapshot)
                    .build();
}
```

The plugin that defines the point also implements `NekoExtensionProvider` and registers it in `registerPluginExtensionPoints`:

```java
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.plugin.NekoExtensionHandle;
import com.tkisor.nekojs.api.plugin.NekoExtensionProvider;
import com.tkisor.nekojs.api.plugin.NekoExtensionRegistry;

@RegisterNekoJSPlugin
public class MyAddonPlugin implements NekoExtensionProvider {
    private static NekoExtensionHandle<List<Machine>> machines;

    @Override
    public void registerPluginExtensionPoints(NekoExtensionRegistry registry) {
        machines = registry.register(MachinesPoint.POINT);
    }

    public static List<Machine> machines() {
        return machines.result();   // available after plugin bootstrap
    }
}
```

Rules:

- `NekoExtensionPoint.builder(id)` collects from every `NekoJSPlugin`; `NekoExtensionPoint.builder(id, Contributor.class)` narrows collection to plugins matching that subtype.
- Optional configuration methods are chained on the immutable builder before `initializer(...)`: `dependsOn(...)` and `dependsOnOptional(...)` (both accept `NekoExtensionPoint<?>` instances or ID strings), `clientOnly()`, and `enabledWhen(Predicate<NekoExtensionContext>)`.
- The three-stage collection pipeline is enforced in order at compile time: `.initializer(...)` → `.collector(...)` → `.finisher(...)` → `.build()`. All three stages are required—always provide an explicit `finisher` (pass `Function.identity()` to publish the accumulator as-is).
- Conflict handling belongs to the accumulator itself: a keyed accumulator decides in its own registration method whether a duplicate wins, warns, or throws; there is no per-point merge policy switch. If the accumulator implements `Sealable`, `seal()` runs immediately after the finisher returns.
- The ID must be globally unique (including against the 15 built-in `nekojs:*` IDs) and non-blank; a duplicate throws `IllegalArgumentException`. Use `<your modid>:<name>`.
- Extension points can only be registered inside `registerPluginExtensionPoints`; registering after freeze throws `IllegalStateException`.
- To read an earlier point's finished product inside `initializer(ctx)`, declare `dependsOn(...)` (or `dependsOnOptional(...)` when the target may be absent) and call `ctx.result(...)` or `ctx.resultOrThrow(...)`. Out-of-order reads fail fast with `IllegalStateException`.
- `MachineCollector` and `Machine` are your own types, not NekoJS API.

Each built-in hook corresponds to an `XxxPoint` in the `com.tkisor.nekojs.core.plugin` package (all 15 built-in points are registered by `NekoBuiltinPointsPlugin`). Overriding the `NekoJSPlugin` hook and implementing the matching `XxxPoint.Contributor` interface have exactly the same effect.

<a id="wiki-section-18"></a>
## Cross-platform plugins

- Prefer NekoJS's platform-neutral types, for example `NekoId` instead of Minecraft's `Identifier` / `ResourceLocation`.
- Check runtime feature differences with `Platform.capabilities()` instead of hard-coding loader names.
- Use `requiredMods` or `clientOnly` to control loading of plugins that only apply to some platforms.
- To implement the same set of methods in several platforms' Extension interfaces, you can use the Spec interface pattern; see [Annotations](annotations_us).

<a id="wiki-section-19"></a>
## Gradle dependencies

NekoJS does not publish Maven artifacts yet, so plugins depend on the matching NekoJS release jar directly. Both loaders require GraalMC 25.5.0 or later. Use Modrinth Maven for NeoForge; Fabric can use CurseMaven:

```groovy
repositories {
    exclusiveContent {
        forRepository {
            maven {
                name = "Modrinth"
                url = "https://api.modrinth.com/maven"
            }
        }
        filter { includeGroup("maven.modrinth") }
    }
    // Used only by the Fabric alternative below.
    maven {
        url = "https://cursemaven.com"
        content { includeGroup("curse.maven") }
    }
}

dependencies {
    // NeoForge: GraalMC 25.5.0.
    compileOnly "maven.modrinth:bjcrgPcA:O8qtoV6d"
    // Fabric: replace the NeoForge dependency with this CurseForge file.
    // compileOnly "curse.maven:graal-1504336:9555615"
    // The NekoJS release jar for your Minecraft version and loader.
    compileOnly files("libs/nekojs-<version>.jar")
}
```

NekoJS's public API has no semantic versioning guarantee yet. Recompile and test your plugin after upgrading NekoJS.

<a id="wiki-section-20"></a>
## Reference: built-in plugins

The built-in features are spread over several plugins that make good references:

- `common/.../core/plugin/NekoCommonBuiltinPlugin.java`: platform-neutral bindings, compilers, script properties and type docs.
- `src/main/java/.../core/NekoJSCorePlugin.java`: Minecraft-facing bindings, adapters and events.
- `NekoBuiltinPointsPlugin`: registers all 15 built-in extension points.
- Fabric also has `FabricCorePlugin`.

Next steps:

- [Type adapters](type-adapters_us): let Java methods accept several JS input forms.
- [Event extensions](event-extensions_us): register custom event groups.
- [Annotations](annotations_us): control member names, visibility and editor descriptions.
- [Probe type generation](probe-type-generation_us): how bindings end up in `.d.ts`.

<!-- wiki-nav -->

---

[Previous: Node.js compatibility](nodejs-compatibility_us) · [Contents](Home) · [Next: Type adapters](type-adapters_us)
