<!-- wiki-page: script-basics; locale: cn -->

> **中文** · [English](script-basics_us)

<a id="wiki-section-1"></a>
# 脚本基础

写 NekoJS 脚本前，先搞清三件事：**脚本该放进哪个文件夹、改完怎么让它生效、写错了去哪看报错**。

<a id="wiki-section-2"></a>
## 1. 四种脚本目录与分工

NekoJS 根据文件所在的目录决定脚本在什么时机运行、能调用哪些 API：

| 目录 | 运行时机 | 主要用途 | 能用的 API 范围 | 改完怎么生效 |
|---|---|---|---|---|
| `startup_scripts/` | 游戏启动时（仅运行一次） | 注册新物品、方块、实体、能力、生物 AI | 服务端 + 客户端（专用服无客户端 API） | **必须重启游戏** |
| `server_scripts/` | 进入存档或服务端启动时 | 改配方、标签或掉落表，监听玩家与世界事件，注册命令 | 服务端 | `/nekojs reload server` |
| `client_scripts/` | 客户端启动时（专用服不跑） | 画 HUD、写 JSX 界面、自定义按键、改物品悬浮提示 | 仅客户端 API | `/nekojs reload client` |
| `test_scripts/` | 手动执行测试命令时 | 编写自动化断言，验证配方或脚本逻辑是否符合预期 | 仅服务端 API | `/nekojs test` |

可以按修改的内容选择目录。

- **注册新物品或方块**用 `startup_scripts/`。
- **改玩法规则或服务端数据**（配方、掉落、右键事件）用 `server_scripts/`。
- **改画面显示或键鼠操作**（HUD、弹窗、快捷键）用 `client_scripts/`。

> 事件组需要从事件模块导入，而且只能在支持的脚本类型中使用。例如，客户端脚本不能订阅 `ServerEvents.recipes`。详见[事件参考](event-reference_cn)和[全局绑定](global-bindings_cn)。

<a id="wiki-section-3"></a>
## 2. 支持的脚本文件后缀

在散装脚本目录内，NekoJS 也会发现 `lib/` 里的脚本，但会跳过 `node_modules/` 和 `.d.ts` 文件。工具模块里应避免在顶层重复注册监听器。

| 扩展名 | 说明 |
|---|---|
| `.js` | 标准 JavaScript（新手首选） |
| `.mjs` / `.cjs` | 显式声明为 ES Module / CommonJS 模块（详见 [模块系统](module-system_cn)） |
| `.ts` | TypeScript。加载时擦除类型标注，并提示能确定的局部类型冲突。 |
| `.jsx` / `.tsx` | 带 JSX 语法的脚本，常用于写客户端界面（详见 [TypeScript 与 JSX](typescript-and-jsx_cn)） |
| `.py` | NekoJS 内置支持的 Python 子集，电脑无需安装 Python（详见 [Python 脚本](python-scripts_cn)） |

<a id="wiki-section-4"></a>
## 3. 让修改生效（热重载规则）

在编辑器里保存文件后，还需手动应用修改。

| 修改内容 | 操作 |
|---|---|
| 服务端脚本 | `/nekojs reload server`（等同于 `/nekojs reload`） |
| 客户端脚本 | `/nekojs reload client`（NeoForge 和 Fabric 上按 F3+T 通常也会重载客户端脚本） |
| 测试脚本 | `/nekojs test` |
| 启动脚本 | 重启游戏或专用服务端。`/nekojs reload startup` 会被拒绝 |

> 调试时可用 `/nekojs reload server recipes.js` 指定相对路径，按 Tab 补全。引用该模块的其他入口也可能重跑。文件重载允许部分生效，日常修改建议重载整类。

<a id="wiki-section-5"></a>
### 重载报错时会发生什么？

整类重载时，如果新脚本在提交前出现语法错误或顶层异常，**上一次成功加载的脚本继续运行**。如果回执提示已提交，但旧资源清理或配方回放失败，新脚本已经生效。请先检查回执和日志中指出的阶段，再决定是否重试。

> 已写入的文件、已经发给玩家的物品以及已有对象内部的修改都不会自动撤销。

<a id="wiki-section-6"></a>
### 为什么改了配方，JEI / REI 里没变？

先确认服务端报告配方重载成功，再尝试实际合成。若能合成，但 JEI、REI 等客户端配方查看器仍显示旧列表，可以重新进入存档刷新缓存。

<a id="wiki-section-7"></a>
## 4. 控制加载顺序与跨文件传值

<a id="wiki-section-8"></a>
### 调整文件加载顺序

同一类型的散装脚本默认按路径排序。要让某个脚本先运行，请在文件开头、任何代码之前加上属性注释。

```javascript
// priority: 100
```

- `priority` 数字越大越先加载（默认为 `0`，支持负数）。
- 如果只需要排在某个特定文件后面，写 `// after: lib/init.js`。
- 代码之后的属性注释不会生效。完整列表见[脚本属性](script-properties_cn)。

<a id="wiki-section-9"></a>
### 在不同文件之间共享变量（`global` 与 `shared`）

每个脚本文件都有独立的作用域，顶层 `const` / `let` 定义的变量不会污染其他文件。需要跨文件读写内存数据时：

- **`global`**：在**同一种脚本类型**内部共享（例如所有 `server_scripts/` 共用一个 `global`，所有 `client_scripts/` 共用另一个 `global`，两边互不可见）。
- **`shared`**：在**同一个游戏进程内的所有脚本类型**之间共享（仅单人游戏能让服务端脚本写、客户端脚本读；多人联机时服务端与玩家客户端不在同一台机器进程上，绝不能用 `shared` 传数据）。

```javascript
// server_scripts/a.js
global.counter = global.counter ?? 0

// server_scripts/b.js
import { ServerEvents } from "nekojs:event/versioned";

ServerEvents.tickPost(event => {
  global.counter++
})
```

> `global` 和 `shared` 里的基础值在 reload 后依然保留，但**关掉游戏就没了**。需要存进存档、写本地文件或联机同步，请看 [数据、状态与持久化](data-and-state_cn)。

<a id="wiki-section-10"></a>
## 5. 脚本出错了怎么查？

遇到脚本没反应或报错时，可以按以下顺序排查。

1. 游戏内执行 `/nekojs error`，快速查看当前有没有报错摘要。
2. 以玩家身份执行 `/nekojs view_all_errors` 查看错误列表。NeoForge 会打开错误面板，Fabric 会在聊天中显示。
3. 打开游戏目录下的专用日志 `logs/nekojs/<类型>.log`（分为 `startup.log`、`server.log`、`client.log`、`test.log`）。

日志会精确标出出错的文件、行号、列号以及对应的代码行：

```text
> 12 |   event.shapd('minecraft:stone', ...)
     |         ^
```

报错的影响取决于执行阶段。

- **整类重载**在提交前失败时保留上一次正常运行的脚本。
- **散装启动脚本**出错时，检查启动日志里失败的文件。修改后重启游戏。
- **普通事件回调**抛错通常会记入日志，其他监听器仍可执行。配方回放等操作还会把失败报告给命令调用方。

<a id="wiki-section-11"></a>
### 加载前的拼写提示

加载前的成员检查可以提示常见的 API 拼写错误。遇到误报时，可在 `nekojs/config/engine.toml` 中设 `scriptMemberValidation = false` 关闭提示。

<a id="wiki-section-12"></a>
### 避免阻塞游戏

不要在同步回调里写没有退出条件的循环。顶层 `await` 会等待异步操作完成，务必让 Promise 能够结束。每个 tick 都会运行的代码也要尽量简短。

<a id="wiki-section-13"></a>
## 6. 下一步看什么

- [脚本属性](script-properties_cn)：`priority`、`modloaded`、`disable`、`after` 的全部用法。
- [脚本 API 约定](script-api-style_cn)：事件、绑定、Builder 与读写属性的设计规律。
- [全局绑定](global-bindings_cn)：`Item`、`Text`、`JsonIO` 等开箱即用的全局工具。
- [命令](commands_cn)：所有 `/nekojs` 调试与管理命令。

<!-- wiki-nav -->

---

[上一篇: 常见问题](faq_cn) · [目录](Home) · [下一篇: 脚本 API 约定](script-api-style_cn)
