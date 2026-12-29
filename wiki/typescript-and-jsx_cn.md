<!-- wiki-page: typescript-and-jsx; locale: cn -->

> **中文** · [English](typescript-and-jsx_us)

<a id="wiki-section-1"></a>
# TypeScript 与 JSX

脚本支持 TypeScript（`.ts`、`.mts`、`.cts`）和 JSX（`.jsx`、`.tsx`）。将脚本放进对应目录即可运行，无需安装 TypeScript 或手动编译。`.mts` 使用 ES 模块，`.cts` 使用 CommonJS。`.d.ts`、`.d.mts` 和 `.d.cts` 只供编辑器读取。

<a id="wiki-section-2"></a>
## TypeScript

新建 `nekojs/server_scripts/typed_recipes.ts`：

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

执行 `/nekojs reload` 生效，和 `.js` 文件一样。

**加载时默认提示能确定的局部类型冲突。** 比如 `const speed: number = "8"` 会触发 `NEKO-1034`。脚本仍然运行，`speed` 仍是字符串。检查范围包括显式注解、`satisfies`、简单对象和数组、同一文件内的函数调用和返回值。classic 和 automatic 两种模式都会检查本地 TSX 组件的属性和子元素。动态值、断言和未解析的导入类型可能没有提示。 检查还覆盖能确定的参数数量、重载、泛型约束、空值、简单 `typeof` 分支以及解构参数组件和静态成员组件。

在 [引擎配置](configuration_cn) 的 `[typeChecking]` 下设置 `mode = "off"` 可以关闭提示。要检查整个项目，执行 `/nekojs probe` 后用 VS Code 打开脚本目录。 从本仓库开发时，安装仓库依赖后可在根目录运行 `npm run check:scripts -- <脚本目录>`。该命令用 TypeScript 检查跨文件引用，优先读取 `tsconfig.json`，其次读取 Probe 生成的 `jsconfig.json`。它只读脚本，不执行脚本或生成 JS。

<a id="wiki-section-3"></a>
### 支持的写法

| 写法 | 运行时怎么处理 |
|---|---|
| 类型标注、`type`、`interface`、泛型、联合类型 | 去掉 |
| `as`、`satisfies`、非空断言 `x!` | 去掉 |
| `import type`、`export type`、`import { x, type T }` | 去掉类型部分，保留普通导入。只代表类型的名字应使用 `export type` 导出 |
| `declare`、`declare module`、`declare global` | 去掉 |
| 可选参数 `name?: T`、函数重载签名、`implements` | 去掉 |
| `public`、`private`、`protected`、`readonly`、`abstract`、`override` | 去掉修饰符，保留 `static` |
| 参数属性 `constructor(public x: number)` | 在其他实例字段之前定义，在构造器中赋值。派生类需要一条独立的顶层 `super(...)` 语句 |
| `enum`、`const enum` | 生成普通对象。数值成员支持反向查找，字符串成员只保留从名称到值的映射 |
| `namespace` | 同名声明共用一个对象。导出的可变成员保持同步，内部赋值和外部赋值都能被另一侧读取 |
| `class Counter { accessor value: number = 0 }` | 为每个实例生成私有存储以及读取和写入方法。加上 `static` 时，存储属于类 |

<a id="wiki-section-4"></a>
### 装饰器、资源释放与模块语法

支持标准类装饰器，以及公开方法、字段、getter、setter 和 accessor 的装饰器，包括 `addInitializer`。请使用具名的公开成员。私有名 `#name`、计算属性名、参数、构造器和环境声明上的装饰器会被拒绝。

```typescript
function registered(target: Function) {
  console.log(target.name)
}

@registered
class Machine {}
```

`using` 会在退出作用域时按声明的逆序释放资源。`await using` 可以写在异步函数或 ES 模块顶层。若模块顶层使用 `using`，请把静态导入、函数和类声明以及导出列表放在它前面。CommonJS 入口支持 `import mod = require("mod")` 和 `export = value`。`as` 断言和类型声明不会校验运行时数据。

<a id="wiki-section-5"></a>
### 共享类型

类型可以放在单独的文件里，用 `import type` 引入：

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
console.info(`配置版本 ${config.version}`)
```

开启 ES 模块时，即使文件里只有 `import type` 或 `export interface`，文件也会作为 ES 模块执行。类型导入不会加载对应文件。显式使用 `module.exports` 或 `exports` 的 CommonJS 脚本仍可使用类型声明。

在 TypeScript 中通过相对路径导入 `./base.js` 时，先查找实际文件，缺失时依次尝试 `base.ts`、`base.tsx`。同样，`.mjs`、`.cjs` 缺失时会分别尝试 `.mts`、`.cts`。也可以直接写源文件的扩展名。多文件写法见[模块系统](module-system_cn)。

`import defer * as tools from './tools.ts'` 会在链接时检查依赖，首次读取 `tools` 的普通导出属性时才执行同步模块。含顶层 `await` 的依赖会提前执行。延迟导入和普通导入共享同一个模块实例。

**校验 JSON 数据**时，在定义类型的同一个文件里直接导入 `Schema`，把生成的校验器作为普通值导出。需要开启 ES 模块。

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

`safeParse` 成功时返回 `{ ok: true, value }`，其中 `value` 是保留额外 JSON 字段的副本。失败时返回 `{ ok: false, issues }`。`parse` 直接返回副本，失败时抛出带 `issues` 的异常。校验不会强转类型。可选字段可以省略，显式传入 `undefined` 仍会失败。

支持字符串、布尔值、有限数字、`null`、常量枚举、有限模板字面量、对象、数组、含可选项或末尾剩余数组的元组，以及可解析的本地泛型和递归结构。普通联合逐一检查分支。具有互不重叠的必填字面量标签的对象联合可直接按标签选择分支。`Record` 支持字符串索引和有限字面量键，`Partial`、`Required`、`Readonly`、`Pick`、`Omit` 可用于能静态确定字段的对象。`any`、函数和无法解析的外部类型会触发 `NEKO-1035`。其他文件可直接导入 `machine`。

每个校验器的描述最多包含 2,048 个节点。一个文件生成的校验描述合计最多 4,194,304 个 UTF-16 代码单元。多处校验相同数据时，建议只调用一次 `Schema.of<T>()`，再复用返回的校验器。单次校验最多处理 65,536 个值，字段路径最多 64 层，最多返回 20 条问题。

<a id="wiki-section-6"></a>
### 补全里的 Java 类型

`/nekojs probe` 生成的类型里，有几个地方和普通 TypeScript 习惯不同：

- Java 的 `Object` 显示成 `unknown`。用之前要先判断类型，例如 `if (typeof value === 'string')`。
- 参数类型是 `List`、`Collection`、`Iterable` 时，可以直接传 JavaScript 数组。
- 参数类型是 `Set` 时，不能传数组，要传一个真正的 Java `Set`。

<a id="wiki-section-7"></a>
## JSX

JSX 是在 JavaScript 里写类似 HTML 标签的语法。`.jsx` 和 `.tsx` 文件里可以用：

```jsx
// client_scripts/tree.jsx
const tree = (
  <panel title="状态">
    <label text="生命值" />
    <label text="饥饿值" />
  </panel>
)
console.info(tree.type)                // panel
console.info(tree.props.title)         // 状态
console.info(tree.children.length)     // 2
```

**JSX 生成界面数据树。** 要在 Minecraft 中挂载交互界面，请看 [JSX 客户端 UI](jsx-client-ui_cn)。

支持常见的 JSX 写法：元素、自闭合标签、片段 `<>...</>`、属性展开 `{...props}`、表达式 `{x}`、`{cond && <A/>}`、`{list.map(...)}`、组件 `<Foo/>`、`<Foo.Bar/>`。文本里的 `&amp;`、`&lt;` 之类的 HTML 实体会被解码。

<a id="wiki-section-8"></a>
### 默认方式（classic）

默认情况下，每个 JSX 元素会被编译成一次 `globalThis.__nekoJsxFactory(type, props, ...children)` 调用，片段编译成 `globalThis.__nekoJsxFragment(...children)`。

NekoJS 已经提供了这两个函数，返回上面例子里那样的对象（有 `type`、`props`、`children`）。想要别的结构，可以自己替换：

```javascript
globalThis.__nekoJsxFactory = (type, props, ...children) => ({ type, props, children })
globalThis.__nekoJsxFragment = (...children) => children
```

<a id="wiki-section-9"></a>
### automatic 方式（可选）

在 `nekojs/config/engine.toml` 里设置：

```toml
jsxAutomaticRuntime = true
```

重启游戏，再执行一次 `/nekojs probe` 更新编辑器配置。

开启后，JSX 会从内置模块 `nekojs/jsx-runtime` 导入 `jsx`、`jsxs` 和 `Fragment`，写法和 React 17 之后的 JSX 一样。这个模块随 NekoJS 提供，不需要往 `node_modules` 里放任何东西。[JSX 客户端 UI](jsx-client-ui_cn) 用的就是这个模块。 外部 TypeScript 工具使用 `react-jsxdev` 和 `jsxImportSource: "nekojs"` 时，内置的 `nekojs/jsx-dev-runtime` 提供 `jsxDEV` 和相同的 `Fragment`。

在文件开头的块注释中写 `/** @jsxRuntime classic */` 或 `/** @jsxRuntime automatic */` 可以单独选择模式。在 classic 模式下，`/** @jsx Kit.create */` 指定元素工厂，`/** @jsxFrag Kit.Fragment */` 让工厂接收片段类型。在 automatic 模式下，`/** @jsxImportSource my-ui */` 从 `my-ui/jsx-runtime` 导入辅助函数。

两种方式的区别如下。

| | classic（默认） | automatic |
|---|---|---|
| 编译成 | `__nekoJsxFactory(...)` | `jsx(...)` / `jsxs(...)` |
| 子元素 | 作为额外参数传入 | 放在 `props.children` 里 |
| 显式 `key` 属性 | 在 props 里传给工厂 | 单独作为第三个参数传给工厂 |
| 自定义工厂 | 可替换两个全局函数 | 使用 `nekojs/jsx-runtime` 模块 |

内置工厂把 `key` 存在节点的 `key` 字段上。组件收到的 `props` 里没有 `key`。如果组件也需要这个值，请用另一个属性名传入。

属性、展开属性和 `key` 按源码从左到右求值，然后计算子元素。升级时请检查有副作用的表达式。例如，`i` 初值为 `0` 时，`<label key={i++}>{i++}</label>` 在 automatic 模式下得到的键是 `"0"`，子元素是 `1`。显式 `key` 的值为 `undefined` 时，内置运行时会使用展开属性提供的 `key`。

<a id="wiki-section-10"></a>
## 编辑器设置

`/nekojs probe` 会在脚本目录生成 `jsconfig.json`，让 VS Code 认识 TypeScript 和 JSX。JSX 相关设置跟随 `jsxAutomaticRuntime`：

| 设置 | classic（默认） | automatic |
|---|---|---|
| `jsx` | `react` | `react-jsx` |
| `jsxFactory` / `jsxFragmentFactory` | `__nekoJsxFactory` / `__nekoJsxFragment` | 不设置 |
| `jsxImportSource` | 不设置 | `nekojs` |

这几项由 NekoJS 管理。手动改了也会在下次 probe 时被改回来。

想让 `.js` 文件也检查类型，在文件第一行写：

```javascript
// @ts-check
```

补全和 probe 的更多说明见 [Probe 类型生成](probe-type-generation_cn)。

<a id="wiki-section-11"></a>
## 接下来

- [JSX 客户端 UI](jsx-client-ui_cn) 在 NeoForge 和 Fabric 客户端创建游戏界面。
- [模块系统](module-system_cn)：多文件、npm 包、`java:` 导入。
- [全局绑定](global-bindings_cn)：可以直接使用的工具。

<!-- wiki-nav -->

---

[上一篇: 模块系统](module-system_cn) · [目录](Home) · [下一篇: JSX 客户端 UI](jsx-client-ui_cn)
