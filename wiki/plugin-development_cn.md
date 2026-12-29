<!-- wiki-page: plugin-development; locale: cn -->

> **中文** · [English](plugin-development_us)

<a id="wiki-section-1"></a>
# 插件开发

NekoJS 插件是一个普通的 Minecraft 模组，它用 Java 给脚本添加新功能：新的全局绑定、事件组、类型适配器、配方命名空间、补全声明等。

NekoJS 自己的内置功能也是用同一套插件接口实现的，所以插件能做的事情和内置功能一样多。

<a id="wiki-section-2"></a>
## 第一个插件

下面的插件给所有脚本加一个全局绑定 `MyHelper`。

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

在脚本里使用：

```javascript
// server_scripts/test.js
console.info(MyHelper.add(1, 2)) // 3
```

验证步骤：

1. 把插件模组、NekoJS 和 Graal 一起放进 `mods/`，启动游戏。
2. 进入世界，查看 `logs/nekojs/server.log` 是否输出 `3`。
3. 执行 `/nekojs probe`，在 VS Code 里输入 `MyHelper.`，应能看到 `add` 和它的说明。

<a id="wiki-section-3"></a>
## 让 NekoJS 发现插件

在具体的 `NekoJSPlugin` 实现类上标注 `@RegisterNekoJSPlugin`，并提供公开的无参构造器。两端使用同一注解，发现范围不同：

| 加载器 | 怎么注册 |
|---|---|
| NeoForge | NekoJS 从 FML 的模组扫描数据中读取插件注解 |
| Fabric | 在 `fabric.mod.json` 的 `depends`、`recommends` 或 `suggests` 中直接声明 `nekojs`。NekoJS 会在该模组自己的根目录中查找带注解的插件类 |

Fabric 按模组元数据确定扫描范围，注解的 `requiredMods` 只负责注册时的条件过滤。已有的 `nekojs` entrypoint 仍然有效，无需额外声明依赖或注解。要兼容旧版 NekoJS，可保留下面的入口：

```json
{
  "entrypoints": {
    "nekojs": ["com.example.myaddon.MyAddonPlugin"]
  }
}
```

同一模组的同一个类同时通过两个入口被发现时，优先使用 Fabric 提供的实例，不重复注册。无注解的入口默认优先级为 1000。Fabric 可能已在 NekoJS 过滤前创建入口实例，请勿在构造器中执行只适用于客户端或可选依赖的操作。

包名、类名和一个模组里有几个插件类都没有限制。

<a id="wiki-section-4"></a>
### @RegisterNekoJSPlugin 的参数

```java
@RegisterNekoJSPlugin(
    priority = 1000,              // 越大越先运行，默认 1000
    clientOnly = false,           // true 时专用服务器上不加载
    requiredMods = { "create" }   // 列出的模组都存在才加载
)
```

| 参数 | 默认值 | 作用 |
|---|---|---|
| `priority` | `1000` | 插件运行顺序，大的先运行。内置核心插件用 `NekoJSPlugin.CORE_PRIORITY`（`Integer.MAX_VALUE`），总是最先 |
| `clientOnly` | `false` | 只在客户端加载，专用服务器上跳过 |
| `requiredMods` | `{}` | 列出的模组全部存在时才加载，适合写联动插件 |

优先级相同时，先按插件类全名、再按所属模组 ID 升序排列。这是插件列表的顺序，不是构造器调用顺序。

插件被跳过（缺少前置模组或 `clientOnly`）时只记 debug 日志。插件类无法实例化时会记 error 日志 `Failed to instantiate plugin ...`。

<a id="wiki-section-5"></a>
## 钩子在什么时候运行

`NekoJSPlugin` 的方法都有默认空实现，只覆写需要的就行。钩子分两类：

- **注册钩子**（`registerXxx`）：在游戏启动时 NekoJS 初始化插件期间各调用一次，把内容登记进 NekoJS。只能在钩子运行期间往传进来的 registry 里写；不要把 registry 存起来以后用，之后写入的内容不会生效，部分 registry 还会抛 `IllegalStateException`。
- **回调钩子**（`init`、`afterScriptsLoaded` 等）：在对应时刻被调用，覆写即生效。

普通的 `/nekojs reload` 不会重新调用注册钩子。修改插件后要重启游戏。

<a id="wiki-section-6"></a>
## 钩子一览

<a id="wiki-section-7"></a>
### 绑定、类型和模块

| 钩子 | 作用 |
|---|---|
| `registerBinding(BindingRegistry)` | 注册全局绑定，见下文 |
| `registerAdapters(JSTypeAdapterRegistry)` | 注册类型适配器，让 Java 参数接受字符串、对象等多种 JS 输入。见 [类型适配器](type-adapters_cn) |
| `registerTypeDocs(TypeDocsRegister)` | 补充或替换补全声明，见下文 |
| `registerScriptModules(ScriptModuleRegistrar)` | 注册脚本模块，选择前端并将公开导出提供给 Probe |

**注册脚本模块**　从 `com.tkisor.nekojs.api.module` 导入 `ScriptModule`，从 `com.tkisor.nekojs.api.plugin` 导入 `ScriptModuleRegistrar`。下面的 `MyPlugin` 从自己的 JAR 加载 Python 源码。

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

将以下文件放入 `src/main/resources/example/math.py`。

```python
def add(a: int, b: int) -> int:
    return a + b
```

JavaScript 和 TypeScript 用 `import { add } from "example:math"`，Python 用 `from nekojs.modules.example.math import add`。Probe 从源码注解提取参数和返回类型，分别生成 `.d.ts` 和 `.pyi`。别名和主名称共享同一份导出。每个模块都能指定独立的前端，即使扩展名相同也可以选择不同插件。 插件也可以将模块或别名注册为 `python:units/length`，Python 脚本就能用 `from units.length import scale`。显式相对导入仍然读取本地文件。Probe 将此模块的类型发布到 `nekojs.modules.python.units.length`。

默认格式是 ES 模块，引擎会按静态导入排序。CommonJS 模块使用 `.format(ScriptModule.Format.COMMON_JS)`，并通过 `.requires("example:math")` 声明初始化时要用的依赖。注册模块在上下文创建时同步安装，不能有循环依赖或顶层 `await`。

前端可以实现 `IScriptCompiler.describe(file, source, options)`，在擦除类型前返回 `ModuleApi`。提取过程不执行模块。编译时，`options.modules()` 可查询其他模块的导出。动态导出可用 `.api(overrides)` 按名称补充。

<a id="wiki-section-8"></a>
### 事件

| 钩子 | 作用 |
|---|---|
| `registerEvents(EventGroupRegistry)` | 注册事件组（服务端和通用） |
| `registerClientEvents(EventGroupRegistry)` | 注册只在客户端存在的事件组 |

写法见 [事件扩展](event-extensions_cn)。

<a id="wiki-section-9"></a>
### 配方

| 钩子 | 作用 |
|---|---|
| `registerRecipeNamespaces(RecipeNamespaceRegister)` | 注册 `event.recipes.<namespace>.<method>(...)` 的 Java 实现 |
| `registerRecipeSchemas(RecipeSchemaRegister)` | 注册或修正配方类型的字段定义 |
| `registerRecipeLifecycleHooks(RecipeLifecycleRegister)` | 注册额外的配方加载前后回调；`beforeRecipeLoading` 和 `afterRecipes` 由 `RecipeLifecyclePoint` 自动收集 |

配方 schema 的优先级从高到低：脚本里的 `event.registerSchema` > 数据驱动 > 插件 > 自动扫描。

<a id="wiki-section-10"></a>
### 脚本语言、属性和工作区

| 钩子 | 作用 |
|---|---|
| `registerScriptCompilers(ScriptCompilerRegistrar)` | 注册新的脚本语言或文件扩展名 |
| `registerScriptProperties(ScriptPropertyRegistry)` | 注册新的脚本属性（`// key: value`），见 [脚本属性](script-properties_cn) |
| `registerProbeBackends(ProbeBackendRegistry)` | 注册新的补全声明生成器，见 [Probe 类型生成](probe-type-generation_cn) |
| `modifyWorkspaceConfig(JSConfigModel, String)` | 在写出各脚本目录缺失的 `jsconfig.json` 前修改它（已有文件保留不覆盖） |

在 `registerScriptCompilers(ScriptCompilerRegistrar)` 中调用 `registrar.registerFrontend(id, implementationRevision, languageId, extensions, compiler, semantics)`。相关类型位于 `com.tkisor.nekojs.api.compiler`。ID 使用唯一的小写命名空间，输出行为改变时更新实现版本。例如插件可以为 `.jsx` 和 `.tsx` 注册同一个前端。用户只在 [语言流水线](configuration_cn#language-pipelines) 的 `.jsx` 表指定这个 ID，`.tsx` 就仍然使用 `nekojs:tsx`。

`IScriptCompiler.compile(file, source, options)` 接收 JSX 运行模式、模块开关、编译用途和类型检查开关，返回 `ScriptCompileResult`。结果包含 JavaScript、可选的 v3 源码映射和提示。提示中的行、UTF-16 列和偏移量从 0 开始。需要拒绝源码时抛出 `NekoCompileException`，其行列从 1 开始。前端可能并发调用，编译器应按 `options.purpose()` 区分用户脚本、已注册脚本模块、内置 UI 和 Mixin 声明。

`FrontendSemantics` 声明源、产物和附加能力。默认的 `PER_GENERATION` 会在新一代脚本中重新编译。只有结果完全取决于文件路径、源码、选项和实现版本时，才应声明 `CachePolicy.REUSABLE`。内置和外部前端共用此规则。具名注册也会加入自动候选，未具名注册仅参与自动匹配。`replaceLanguage` 只能修改自动匹配，不能改变配置指定的 ID。

如需独立提供检查，在 `registerScriptPreflights(ScriptPreflightRegistry)` 中注册 `ScriptPreflight`。不可变的 `Descriptor` 声明唯一检查 ID、修订、`SOURCE` 或 `OUTPUT` 各阶段支持的表示和方言、支持的范围以及所需能力。运行时根拥有的 worker 可能由不同脚本类型的所有者线程并发调用；只保留线程安全的纯分析数据，不要保留请求或其 schema。普通发现通过返回值报告；抛出的异常属于提供者故障。注册本身不会调度检查。

<a id="wiki-section-11"></a>
### 生命周期回调

| 方法 | 什么时候调用 |
|---|---|
| `init()` | 插件初始化完成后，启动脚本加载之前 |
| `initStartup()` | 启动脚本加载完成后 |
| `afterInit()` | 所有模组初始化完成后（NeoForge 的 `FMLLoadCompleteEvent`） |
| `beforeScriptsLoaded(ScriptType)` | 某类脚本完整加载或完整重载之前；单文件重载不触发 |
| `afterScriptsLoaded(ScriptType)` | 某类脚本完整加载或完整重载之后；单文件重载不触发 |
| `beforeRecipeLoading(RecipeLifecycleContext)` | 配方加载前，可以修改原始配方 JSON |
| `afterRecipes(RecipeLifecycleContext)` | 配方全部加载完成后 |

`LifecyclePoint` 和 `RecipeLifecyclePoint` 始终会先自动登记对应的便捷回调，再调用 `registerLifecycleHooks` / `registerRecipeLifecycleHooks`。因此覆写这两个注册钩子时即使不调用 `super`，便捷回调依然正常触发；调用了 `super` 也不会重复触发。

<a id="wiki-section-12"></a>
### 数据和资源生成

| 方法 | 作用 |
|---|---|
| `attachServerData` / `attachLevelData` / `attachPlayerData` | 给服务器、维度、玩家挂只存在内存里的自定义数据，不保存 |
| `generateData(DataGeneratorJS)` | 生成数据包内容，在脚本的 `ServerEvents.generateData` 之前运行，和脚本共用同一个 generator |
| `generateAssets(DataGeneratorJS)` | 生成资源包内容，在脚本的 `ClientEvents.generateAssets` 之前运行 |
| `generateLang(LangGeneratorJS)` | 生成语言文件条目 |
| `generatedLangs()` | 声明要为哪些语言调用 `generateLang`，默认 `en_us` |

`generateLang` 会对本轮涉及的**每种**语言各调用一次，包括其他插件和脚本要求的语言。只生成一种语言时，在回调里先判断 `generator.getLang()`：

```java
@Override
public void generateLang(LangGeneratorJS generator) {
    if (!"zh_cn".equals(generator.getLang())) return;
    // add zh_cn entries here
}
```

<a id="wiki-section-13"></a>
## 注册全局绑定

`registerBinding` 对每种脚本类型各调用一次，传入的 registry 对应其中一种类型。

```java
@Override
public void registerBinding(BindingRegistry registry) {
    // 所有脚本类型都可用
    registry.register("MyHelper", new MyHelperJS());

    // 只在客户端脚本里可用
    registry.register(ScriptType.CLIENT, "MyClientHelper", new MyClientHelperJS());

    // 绑定一个 Java 类：脚本里可以访问静态成员，也可以 new
    registry.register("MyMath", MyMath.class);
}
```

- 值可以是对象实例（脚本调用它的公开方法）或 `Class`（脚本访问静态成员）。
- **同名绑定先注册的生效。** 后注册的会被忽略，`register` 返回 `false`，日志出现 `NEKO-4001` 警告。内置插件优先级最高，所以不能用同名绑定替换 `Item`、`Ingredient` 这类内置绑定。
- 名字没有格式要求，但它是脚本的全局变量名，建议带上模组特征以免冲突。
- 专用服务器上不会收集 `CLIENT` 类型的绑定。

<a id="wiki-section-14"></a>
### 导出为 API 模块

除了全局变量，也可以把绑定只作为模块导出，让脚本用 `import` 引入：

```java
registry.register(Binding.of("MyHelper", new MyHelperJS()), exposure -> exposure.versioned());
```

```javascript
import { MyHelper } from 'nekojs/plugins/myaddon/api/version'
```

- 模块路径里的 `myaddon` 是插件所属模组的 ID，由加载器提供。
- `versioned()` 导出到 `nekojs/plugins/<modid>/api/version`；`stable()` 导出到 `nekojs/plugins/<modid>/api/stable`。必须且只能选一个。绑定分类仍保持 `version`；事件组使用独立的自定义虚拟模块，例如 `nekojs:event/versioned/<modid>`。
- 请将旧的 `nekojs/api/version/<modid>` 和 `nekojs/api/stable/<modid>` 绑定导入迁移到上述归属前置路径，旧路径不作为别名保留。官方绑定模块（`nekojs/api/version`、`nekojs/api/stable`）和普通全局绑定行为不变。这次绑定路径迁移与事件虚拟模块路由相互独立。
- `stable()` 会检查公开类型里有没有 Minecraft 或加载器的类，有就拒绝。需要暴露原生类型的类标注 `@ScriptNativeBridge` 才能通过。
- 这种写法**不会**同时创建全局变量。
- 缺少模组归属、导出名不合法或重复导出，都会报 `NEKO-4057`。

模块的用法见 [模块系统](module-system_cn#wiki-api-modules)。

<a id="wiki-section-15"></a>
### 绑定的值类型

`Binding.of(name, value)` 根据值本身推断类型。值是代理对象（如 `ProxyObject`）时，Java 反射看不到它的成员，加载前的成员检查和补全生成都会出错。这时用三参数形式指明真正承载成员的类：

```java
registry.register(Binding.of("MyBlock", new DelegatingBinding(
        new MyBlockHelperJS(),                          // 提供 of / empty
        net.minecraft.world.level.block.Block.class,    // 其余静态成员委托给它
        Set.of("of", "empty")
), MyBlockHelperJS.class));
```

`DelegatingBinding` 先在 helper 上查找列出的成员，其余转给目标类的静态成员。内置的 `Item` 绑定就是这样实现的。它只是代理对象，`Java.type(...)` 拿到的原生类上没有这些扩展方法。

`Binding.close(ScriptType)` 在该类脚本运行环境被重置或关闭时调用，不是每次 reload 都调用。

<a id="wiki-section-16"></a>
## 补全和文档

写插件时，有两种方式让绑定在编辑器里有提示和说明：

1. **注解**：在类和方法上标 `@Doc`、`@Param`、`@Return` 等。见 [注解](annotations_cn)。
2. **`registerTypeDocs`**：用代码登记，适合注解写不了的情况。

给全局绑定写说明，或指定它在声明里的类型：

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

`TypeDocsRegister` 还有几种更进阶的登记方式：

| 方法 | 用途 |
|---|---|
| `register(TypeDocCatalogEntry)` | 全局绑定的说明、示例和类型覆盖 |
| `registerManualDeclaration(ManualDeclarationCatalogEntry)` | 手写一段全局 TypeScript 声明 |
| `registerClassDeclaration(ClassDeclarationCatalogEntry)` | 用手写声明替换某个 Java 类生成的 TypeScript 声明 |
| `registerBeanAliasExclusion(...)` / `registerBeanMethodProjection(...)` | 调整 Bean 属性在声明里的样子 |

手写声明里用到 Java 类型时，要用 `withReferences` 显式指明：

```java
docs.registerManualDeclaration(ManualDeclarationCatalogEntry.of(
        "myaddon:stack", "type MyStack = StackValue;", "A script-visible item stack.", List.of())
        .withReferences(Map.of("StackValue",
                ManualDeclarationCatalogEntry.TypeReference.host(ItemStack.class))));
```

`TypeReference.host(...)` 引用 Java 类型本身；`TypeReference.input(...)` 引用这个类型的输入别名（适配器接受的所有输入形式）。

替换类声明时，Java 反射表达不了的泛型关系可以手写：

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

写类声明时注意：

- 只写类体，不要加 `declare module`。类名保持生成器的格式 `$JavaName`（嵌套类是 `$Outer$Inner`）。
- 不要重复定义 `$JavaName_` 这样的输入别名，生成器会自动提供。
- 声明里用到其他 Java 类型时，用带 `Set<Class<?>>` 的 `of` 重载列出依赖。依赖被隐藏或无法生成时报 `NEKO-4033`。
- 同一个类有多份替换时，优先级最高的生效；优先级相同但内容不同，报 `NEKO-4032`。
- 替换只影响 TypeScript 声明。声明必须和 Java 的实际行为一致，NekoJS 不会检查。

内置插件的手写声明集中在 `NekoCommonManualDeclarations`，可以作为参考。

<a id="wiki-section-17"></a>
## 自定义扩展点

如果你的插件要让**其他插件**往它这里登记内容（比如你提供一个机器框架，让别的模组注册机器），可以定义自己的扩展点。它和 NekoJS 内置钩子用的是同一套机制。全部 6 个扩展点 SPI（`NekoExtensionPoint`、`NekoExtensionContext`、`NekoExtensionHandle`、`NekoExtensionProvider`、`NekoExtensionRegistry`、`Sealable`）都位于 `com.tkisor.nekojs.api.plugin`，零 `com.tkisor.nekojs.core.plugin` 依赖。

```java
import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;

public final class MachinesPoint {
    public static final String ID = "myaddon:machines";

    // 其他插件实现这个接口来贡献内容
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

定义扩展点的插件同时实现 `NekoExtensionProvider`，在 `registerPluginExtensionPoints` 里注册它：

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
        return machines.result();   // 插件引导后可用
    }
}
```

规则：

- `NekoExtensionPoint.builder(id)` 收集所有 `NekoJSPlugin`；`NekoExtensionPoint.builder(id, Contributor.class)` 只收集匹配该子类型的插件。
- 可选元数据方法在不可变 builder 的 `initializer(...)` 之前链式调用：`dependsOn(...)` 和 `dependsOnOptional(...)`（均支持传入 `NekoExtensionPoint<?>` 实例或 ID 字符串）、`clientOnly()`、`enabledWhen(Predicate<NekoExtensionContext>)`。
- 三段收集管线通过分阶段 builder 在编译期强制顺序与完整填写：`.initializer(...)` → `.collector(...)` → `.finisher(...)` → `.build()`。三段均不可省略——必须始终显式提供 `finisher`（如需原样透传累积器可传入 `Function.identity()`）。
- 冲突处理由累积器自行决定：键控累积器在自己的注册方法里决定重复时覆盖、警告还是抛错；扩展点没有合并策略开关。如果累积器实现了 `Sealable`，`finisher` 返回后会立即调用 `seal()` 封口。
- ID 必须全局唯一（包括不能与 15 个内置的 `nekojs:*` ID 重复）且不能为空白；重复注册抛 `IllegalArgumentException`。建议命名为 `<你的 modid>:<名字>`。
- 只能在 `registerPluginExtensionPoints` 期间向传入的 `registry` 注册扩展点，冻结后注册抛 `IllegalStateException`。
- 需要在 `initializer(ctx)` 里读取前置扩展点的最终产物时，用 `dependsOn(...)`（目标可能缺失时用 `dependsOnOptional(...)`）声明依赖，再调用 `ctx.result(...)` 或 `ctx.resultOrThrow(...)`。未声明依赖而越序读取会立即抛出 `IllegalStateException`。
- `MachineCollector`、`Machine` 是你自己的类型，不是 NekoJS API。

每个内置钩子都对应 `com.tkisor.nekojs.core.plugin` 包里的一个 `XxxPoint`（全部 15 个内置扩展点由 `NekoBuiltinPointsPlugin` 注册）。直接覆写 `NekoJSPlugin` 的钩子，和实现对应的 `XxxPoint.Contributor` 接口，效果完全相同。

<a id="wiki-section-18"></a>
## 跨平台插件

- 尽量使用 NekoJS 的平台无关类型，例如用 `NekoId` 代替 Minecraft 的 `Identifier` / `ResourceLocation`。
- 运行时功能差异用 `Platform.capabilities()` 判断，不要按加载器名硬编码。
- 只适用于某个平台的插件用 `requiredMods` 或 `clientOnly` 控制加载。
- 如果要在多个平台的 Extension 接口里实现同一组方法，可以使用 Spec 接口模式，见 [注解](annotations_cn)。

<a id="wiki-section-19"></a>
## Gradle 依赖

NekoJS 目前没有发布 Maven 制品，插件直接依赖对应版本与加载器的 NekoJS 发布 jar。两个加载器均要求 GraalMC 25.5.0 或更高；NeoForge 使用 Modrinth Maven，Fabric 可使用 CurseMaven：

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

NekoJS 的公开 API 目前没有语义化版本保证。升级 NekoJS 后请重新编译并测试插件。

<a id="wiki-section-20"></a>
## 参考：内置插件

内置功能分布在几个插件里，适合作为参考：

- `common/.../core/plugin/NekoCommonBuiltinPlugin.java`：平台无关的绑定、编译器、脚本属性和类型文档。
- `src/main/java/.../core/NekoJSCorePlugin.java`：Minecraft 相关的绑定、适配器和事件。
- `NekoBuiltinPointsPlugin`：注册全部 15 个内置扩展点。
- Fabric 另有 `FabricCorePlugin`。

下一步：

- [类型适配器](type-adapters_cn)：让 Java 方法接受多种 JS 输入。
- [事件扩展](event-extensions_cn)：注册自定义事件组。
- [注解](annotations_cn)：控制成员名、可见性和补全说明。
- [Probe 类型生成](probe-type-generation_cn)：绑定怎样生成到 `.d.ts`。

<!-- wiki-nav -->

---

[上一篇: Node.js 兼容](nodejs-compatibility_cn) · [目录](Home) · [下一篇: 类型适配器](type-adapters_cn)
