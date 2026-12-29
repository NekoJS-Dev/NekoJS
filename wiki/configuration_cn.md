<!-- wiki-page: configuration; locale: cn -->

> **中文** · [English](configuration_us)

<a id="wiki-section-1"></a>
# 配置参考

NekoJS 的配置文件都在游戏目录下的 `nekojs/config/` 里。大多数人不需要改任何配置，用默认值就能正常写脚本。

<a id="wiki-section-2"></a>
## 有哪些配置文件

| 文件 | 管什么 | 详细说明 |
|---|---|---|
| `nekojs/config/engine.toml` | 脚本权限、模块和 JSX 选项、错误日志、脚本包同步、实验功能 | 本页 |
| `nekojs/config/probe.toml` | 代码补全声明怎么生成 | [Probe 类型生成](probe-type-generation_cn) |
| `nekojs/config/ai.toml` | AI 辅助资料导出、本地 HTTP/MCP 服务 | [AI 辅助脚本编写](ai-support_cn) |

`engine.toml` 和 `probe.toml` 在第一次启动时自动创建。以后缺少的键也会自动补上，并附带英文说明注释。

Probe 默认把声明文件写到游戏目录下的 `.neko_probe/`。重新生成会覆盖对声明文件的手动修改。对于脚本目录里的 `jsconfig.json`，Probe 会更新它管理的配置项并保留其他自定义设置。如果无法安全合并，Probe 会保留原文件并报告 `NEKO-4068`。

<a id="wiki-section-3"></a>
## engine.toml 的默认内容

```toml
allowThreads = false
allowReflection = false
allowAsm = false
allowFsWriteOutsideNekojs = false
enableEsmAuthoring = true
conciseScriptErrorLogs = true
jsxAutomaticRuntime = false
scriptMemberValidation = true

[typeChecking]
mode = "warn"

[packSync]
mode = "off"
allowUnsigned = false

[mixinjs]
enabled = false
```

| 键 | 默认值 | 作用 |
|---|---|---|
| `allowThreads` | `false` | 允许脚本自己创建后台线程。可能造成卡顿或资源泄漏。 |
| `allowReflection` | `false` | 允许脚本用 Java 反射绕过访问限制、修改私有数据。 |
| `allowAsm` | `false` | 允许脚本直接操作 Java 字节码。用错可能导致严重崩溃。 |
| `allowFsWriteOutsideNekojs` | `false` | 允许 `fs` 写入和删除游戏目录下的任何位置，而不只是 `nekojs/`。游戏目录以外仍然禁止，`nekojs/config/` 也仍然不能写。 |
| `enableEsmAuthoring` | `true` | 支持 `import` / `export` 写法。只有需要纯 CommonJS `require` 行为时才关掉。见 [模块系统](module-system_cn)。 |
| `conciseScriptErrorLogs` | `true` | 错误日志只显示和脚本源码有关的简短信息。改成 `false` 会输出完整堆栈，适合排查疑难问题。 |
| `jsxAutomaticRuntime` | `false` | JSX 改用 automatic 方式编译，从内置模块 `nekojs/jsx-runtime` 导入。默认是 classic 方式。见 [TypeScript 与 JSX](typescript-and-jsx_cn)。 |
| `scriptMemberValidation` | `true` | 执行预检查，但不是完整的类型检查。关闭不会绕过流水线配置校验、编译、授权或沙箱检查。 |
| `typeChecking.mode` | `"warn"` | 在加载 TS 和 TSX 时提示局部类型冲突。`"off"` 关闭这些提示。显式请求的 `Schema.of<T>()` 仍然生效。 |
| `packSync.mode` | `"off"` | 默认关闭。两端均设为 `all` 才会加载[服务器脚本包](script-packs_cn)。服务端设为 `hashOnly` 时只发哈希，客户端设为该值时不运行远端脚本 |
| `packSync.allowUnsigned` | `false` | 默认由服务端跳过未签名包，客户端也会拒收。双方都允许时才可使用未签名包。签名无效的包始终被拒绝 |
| `mixinjs.enabled` | `false` | 启用 MixinJS。见 [MixinJS](mixinjs_cn)。 |

<a id="wiki-section-4"></a>
## 修改后怎么生效

1. 关闭游戏或专用服务器。
2. 编辑 `nekojs/config/engine.toml`。
3. 重新启动。

`engine.toml` 只在启动时读取一次，`/nekojs reload` 不会重新读它。

启动后，游戏日志里会出现 `Engine config loaded. Unsafe features enabled: false`（开了权限开关时是 `true`），说明配置已读取。

编写 TOML 时注意：

- 布尔值不加引号：写 `allowThreads = true`，不要写 `"true"`。
- 没有表头的键（比如 `allowThreads`）必须放在第一个 `[...]` 表头之前。写在 `[mixinjs]` 下面就变成了 `mixinjs.allowThreads`，不会生效。
- 同一个表头不要写两次。
- 引擎配置无法读取、格式错误、流水线字段无效或所选组合不兼容时，NekoJS 会以 `NEKO-1030` 停止脚本初始化，不再静默使用默认值。这本身不会退出游戏进程。

改了 `jsxAutomaticRuntime` 之后，再执行一次 `/nekojs probe`，让编辑器的 `jsconfig.json` 跟着更新。

<a id="language-pipelines"></a>
<a id="wiki-section-5"></a>
## 脚本语言流水线

在 `nekojs/config/engine.toml` 中，每个扩展名都有独立的 `frontend`。首次运行会写入默认值，已有文件只补缺少的项。修改已有表里的值即可，保存后重启游戏或专用服务器。

例如，安装了注册 `exampleaddon:jsx` 的模组后，可以只切换 JSX。请把示例 ID 改成已安装插件注册的前端 ID。

```toml
[languagePipelines.".ts"]
frontend = "nekojs:typescript"

[languagePipelines.".jsx"]
frontend = "exampleaddon:jsx"

[languagePipelines.".tsx"]
frontend = "nekojs:tsx"
```

未指定前端时，`.js`、`.mjs`、`.cjs` 默认使用 `nekojs:javascript`，`.ts`、`.mts`、`.cts` 使用 `nekojs:typescript`，`.jsx` 使用 `nekojs:jsx`，`.tsx` 使用 `nekojs:tsx`，`.py` 使用 `nekojs:python`。每个扩展名都可以单独配置。ES 模块用 `.mts`，CommonJS 用 `.cts`。安装插件不会改变这些选择。其他扩展名在没有指定 ID 时使用最后一个匹配的注册项。指定的前端缺失或不支持该扩展名时，启动会报告 `NEKO-1030` 和可用前端，修复后再重启。

这些选项用于用户脚本和开发环境的 MixinJS 工作区声明。插件在注册脚本模块时可以为每个模块指定前端。内置的 Node 模块和错误面板也各自指定了前端，切换用户脚本的编译器不会影响它们。离线工具默认只加载随包插件。

省略 `sourceChecks` 或 `outputChecks` 时使用该阶段的默认检查。声明 JavaScript 源码的前端默认检查原文，其他生成 JavaScript 的前端默认检查产物。空数组只关闭对应阶段。检查按列表顺序运行，检查器必须支持声明的输入、能力和两种检查范围。普通提示不影响执行。检查器抛出异常时，重载失败并保留原来的脚本。

流水线还能为目标语言指定 Probe 后端。下面的配置保留默认 JavaScript 前端，并指定内置 TypeScript 声明后端。

```toml
[languagePipelines.".js"]
probe = { language = "typescript", backend = "builtin" }
```

前端与 backend 必须有一项相同的编写能力。多个扩展名可以指向同一对语言和 backend，但不能为同一目标语言指定不同的 backend。引擎所选 backend 的输出目录不能重叠。选择优先级和重启要求见 [Probe 命令](probe-type-generation_cn#wiki-section-3)。

<a id="wiki-section-6"></a>
## 安全建议

- 只运行你信任的脚本和脚本包。
- `allowThreads`、`allowReflection`、`allowAsm`、`allowFsWriteOutsideNekojs` 都是放宽限制的开关。只在确实需要时打开，不要为了消除一条报错就开。
- 会连接陌生服务器的客户端，保持 `packSync.allowUnsigned = false`。
- 开启 MixinJS 不需要同时打开 `allowAsm` 或 `allowReflection`。
- 脚本不能修改 `nekojs/config/` 里的文件。
- AI 服务的访问令牌保存在 `nekojs/config/ai.token`。不要把它提交到代码仓库，也不要随整合包分发。

<a id="wiki-section-7"></a>
## 旧版配置

**旧文件位置。** 早期版本把引擎配置放在 `config/nekojs-engine.toml`。只有 `nekojs/config/engine.toml` 不存在时，NekoJS 才会读取旧文件，并在日志里提示迁移。旧文件只读，不会被自动移动或修改。请手动把内容搬到 `nekojs/config/engine.toml`，然后删掉旧文件。

**已移除的动态注册。** `dynamicRegistry.enabled` 已退役。引擎正常写回配置时会移除整个 `[dynamicRegistry]` 表。请在启动脚本中用 [StartupEvents.registry](registering-new-content_cn) 注册内容，然后完整重启游戏或专用服务器。

**已删除的键。** `scriptEvaluationTimeoutSeconds`、`scriptStatementLimit`、`scriptRunawayTimeoutSeconds`、`prependRequirePatch`、`useNekoScriptLoader`、`useNativeEsmLoader` 已经不再使用，启动时会自动从文件里删掉。现在脚本没有执行超时：脚本里的死循环会让游戏卡住，需要自己避免。

如果脚本出错，先看 [常见问题](faq_cn) 和 [错误码参考](error-reference_cn)。

<!-- wiki-nav -->

---

[上一篇: 快速开始](quick-start_cn) · [目录](Home) · [下一篇: 常见问题](faq_cn)
