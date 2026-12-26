<!-- wiki-page: ai-support; locale: cn -->

> **中文** · [English](ai-support_us)

<a id="wiki-section-1"></a>
# AI 辅助脚本编写

让 Claude Code、Cursor 或 GitHub Copilot 写整合包脚本时，AI 可能误用其他版本的写法，或引用当前实例里不存在的 API。

NekoJS 提供两种帮助。

1. **自动导出参考文档（默认开启）**。启动游戏时，把当前版本的英文手册、标准示例和 AI 规则导出到游戏目录，默认在 `.github/neko_ai/`。
2. **游戏内 MCP 服务（默认关闭）**。AI 可以查询当前整合包快照中的事件、方法和参数类型，查看脚本报错。另行授权后还可以执行重载或指定的命令。

> NekoJS 不包含大模型。请在自己的 AI 工具中引用导出的规则，或配置 MCP 连接。

<a id="wiki-section-2"></a>
## 1. 三步接入流程

先确认文档和快照对应你正在玩的实例。

1. **生成当前实例的 API 快照**。进入世界执行 `/nekojs probe`，等待内置 TypeScript 后端生成完成。如果引擎选择了其他后端，请显式执行 `/nekojs probe typescript builtin`。安装新模组或修改启动注册脚本后，重启游戏并重新生成。普通的 `/nekojs reload` 和单独的 `/nekojs probe python` 都不会刷新快照。详见 [Probe 类型生成](probe-type-generation_cn)。
2. **引用规则文件**。在 AI 工具里引用 `.github/neko_ai/AGENTS.md`，或者按下文说明为编辑器导出规则。
3. **连接 MCP**。按下文选择游戏内直连或离线独立程序。两种方式都能检索 API，只有游戏内服务能查看实时报错。

NeoForge 也可以在开服时自动运行 TypeScript Probe。请在 `nekojs/config/probe.toml` 中启用 Probe，设置 `runAtStartup = true`，并确保 `scan.mode` 不是 `NONE`。Fabric 需要手动执行命令。连接后用 `nekojs_context` 确认 `indexState` 为 `ready`。若日志提示 `NEKO-1019` 快照发布失败，查询可能仍使用上一份快照。

<a id="wiki-section-3"></a>
## 2. 导出的文档与目录结构

下表中的路径都相对于游戏目录。`[output].directory` 可更改默认导出目录 `.github/neko_ai/`，但不会移动或清理旧文件。

| 路径 | 用途说明 |
|---|---|
| `nekojs/config/ai.toml` | AI 功能总配置文件（修改后需**重启游戏**生效） |
| `nekojs/config/ai.token` | 游戏内 HTTP/MCP 服务的访问令牌（仅开启服务后生成，相当于密码） |
| `.github/neko_ai/AGENTS.md` | 给 AI 看的总入口说明（告诉 AI 怎么写 NekoJS 脚本、去哪查资料） |
| `.github/neko_ai/current.json` | 指向当前生效文档包的索引（内部使用相对路径） |
| `.github/neko_ai/bundled/<bundleId>/` | 英文手册、15 个示例场景和 Skill。请勿手动修改 |
| `.github/neko_ai/environment.json` | 当前游戏版本、加载器等环境元数据 |
| `.github/neko_ai/connection.json` | 游戏内 HTTP 和 MCP 的监听状态与地址，不含密钥 |
| `.github/neko_ai/snapshots/` | 内置 TypeScript Probe 发布的 API 快照 |

**使用提示**

- AI 工具不一定会自动读取 `.github/neko_ai/` 下的 `AGENTS.md` 和 `agents/`。使用 VS Code 或 Copilot 时，可在 `ai.toml` 里设 `[output].editor_agents = true`，把角色文件额外导出到 `.github/agents/`。
- 如果同一版本的文档包被手动修改，NekoJS 会拒绝覆盖并报错。先备份修改，再移走被改动的包，重启游戏即可重新导出。
- 在 `handbook/scripting-examples.md` 中查看每个示例的安装、触发、验证和清理步骤。文件在包内的 `examples/` 下。一次只在测试存档中试一个场景。

<a id="wiki-section-4"></a>
### 内置示例

把服务端示例复制到 `nekojs/server_scripts/authoring-examples/`，其他脚本类型放到对应脚本目录的同名子目录中。多文件示例要保留相对路径。

| 场景 | 包内文件 | 怎么触发 | 应该看到 |
|---|---|---|---|
| 登录欢迎 | `server/player-login.js` | `/nekojs reload server` 后重新登录 | 登录时收到欢迎消息 |
| 配方 | `server/recipes.js` | `/nekojs reload server` | 木棍配方被替换，新增燧石和玻璃配方 |
| 物品标签 | `server/item-tags.js` | `/nekojs reload server` 后再执行原版 `/reload` | 物品标签 `nekojs_example:stones` 含石头、不含花岗岩 |
| 方块标签 | `server/block-tags.js` | `/nekojs reload server` 后再执行原版 `/reload` | 方块标签 `nekojs_example:stones` 含石头 |
| 注册新内容 | `startup/registry.js` | 保持客户端与服务端的启动脚本一致并重启 | 红宝石物品和方块 |
| 物品组件 | `server/item-components.js` | `/nekojs reload server`，看日志 | 记录损耗为 2 的铁剑和 4 个石头，不发给玩家 |
| 共享状态与定时器 | `startup/shared-config.js` + `server/state-and-timer.js` | 先重启，再 `/nekojs reload server` | 共享的问候语、递增的计数、延迟日志 |
| 客户端 UI | `client/counter.tsx` | 仅 NeoForge 26.x，`/nekojs reload client` | 计数界面，按按钮数字增加 |
| 控件 | `client/controls.tsx` | 仅 NeoForge 26.x，`/nekojs reload client` | 开关、滑块、选择器和输入框 |
| 表单与对话框 | `client/forms-and-dialogs.tsx` | 仅 NeoForge 26.x，`/nekojs reload client` | 输入校验、确认对话框、只读预览 |
| 多窗口 | `client/workspace.tsx` | 仅 NeoForge 26.x，`/nekojs reload client` | Notes/Tools/Preview 三个窗口，可最小化 |
| CommonJS | `modules/hello.cjs` + `modules/lib/message.cjs` | `/nekojs reload server`，保持相对路径 | 日志输出 `Hello, NekoJS!` |
| 断言测试 | `test/assertions.js` | `/nekojs test` | 三个断言通过 |
| 日志 | `greeting.js` | `/nekojs reload server` | 一条加载日志 |
| 事件订阅 | `event-subscription.js` | `/nekojs reload server` | 观察配方事件，不修改配方 |

**登录欢迎**

把下例保存为 `nekojs/server_scripts/authoring-examples/player-login.js`。使用 Fabric 时，请将 `event.entity` 改成 `event.player`。

```javascript
import { PlayerEvents } from "nekojs:event/versioned";

PlayerEvents.loggedIn(event => {
    event.entity.sendMessage("Welcome to NekoJS!");
});
```

执行 `/nekojs reload server`，然后重新登录。登录时会收到 `Welcome to NekoJS!`，已经在线的玩家不会收到。

**替换木棍配方并添加新配方**

在测试存档中，将下例保存为 `nekojs/server_scripts/authoring-examples/recipes.js`。

```javascript
import { ServerEvents } from "nekojs:event/versioned";

ServerEvents.recipes(event => {
    event.remove({ id: "minecraft:stick" });
    event.shaped(Item.of("minecraft:stick", 4), ["P", "P"], {
        P: Ingredient.of("minecraft:oak_planks")
    }).id("nekojs_example:sticks");
    event.shapeless(Item.of("minecraft:flint"), [
        Ingredient.of("minecraft:gravel"),
        Ingredient.of("minecraft:gravel")
    ]).id("nekojs_example:flint");
    event.smelting(Item.of("minecraft:glass"), Ingredient.of("minecraft:sand"), 0.1, 200)
        .id("nekojs_example:glass");
});
```

执行 `/nekojs reload server` 后，两块竖放的橡木木板合成 4 根木棍，两块沙砾无序合成 1 个燧石，熔炉把沙子烧成玻璃。删除文件并重新执行命令即可恢复原版木棍配方。

<a id="wiki-section-5"></a>
## 3. 连接 MCP 查询服务（二选一）

两种方式都有七个只读工具。先用 `nekojs_context`、`nekojs_capabilities` 和 `nekojs_schema` 查看环境与支持的查询。再用 `nekojs_resolve` 查找符号、`nekojs_members` 列出成员和重载、`nekojs_query` 筛选条件或 `nekojs_batch` 一次提交多条查询。

<a id="wiki-section-6"></a>
### 方式一：游戏运行时直连（推荐边开游戏边写脚本）

直接连接游戏内置的 MCP 服务，无需安装额外程序。查看实时报错和启用重载都用这种方式。

1. 在 `nekojs/config/ai.toml` 的 `[mcp]` 下启用服务。
   ```toml
   [mcp]
   enabled = true
   ```
2. **重启游戏**并保持运行。打开 `.github/neko_ai/connection.json`，确认 `"listening": true`，记下 `mcp` 地址（默认为 `http://127.0.0.1:8767/mcp`）。
3. 从 `nekojs/config/ai.token` 读取令牌，用它替换下例中的 `<token>`。
4. 在 AI 工具中添加 **Streamable HTTP** 类型的 MCP 服务器。使用 `mcpServers` 的客户端可参考下例。

```json
{
  "mcpServers": {
    "nekojs": {
      "url": "http://127.0.0.1:8767/mcp",
      "headers": {
        "Authorization": "Bearer <token>"
      }
    }
  }
}
```

> 连上后在 AI 工具的 MCP 列表里看到 `nekojs_context` 等工具即代表成功。关闭游戏后该服务会随之停止。

<a id="wiki-section-7"></a>
### 方式二：游戏关闭时离线使用（独立 stdio 程序）

独立的 `authoring-stdio` 程序由 AI 工具按需启动。它读取上次导出的快照，也能提供自带的英文手册。关闭游戏后仍可使用，不需要端口或令牌。

**前置条件**

- 电脑上装有 **Java 21 或更高版本**。
- 与模组版本一致的 `nekojs-<version>-authoring-stdio.jar`。请勿放入 `mods/`。从源码构建时，运行 `:common:authoringStdioJar`，然后在 `common/build/libs/` 下获取。
- 至少启动过一次游戏，让 NekoJS 导出 `environment.json`。查询 API 还需要成功执行一次 `/nekojs probe`。

可用以下命令启动。请把 JAR 和游戏目录换成实际的绝对路径。

```sh
java -jar D:/Tools/nekojs-1.2.0-beta-1-authoring-stdio.jar --game-dir D:/Games/MyModpackInstance
```

使用 `mcpServers` 的客户端可以直接配置相同的启动参数。

```json
{
  "mcpServers": {
    "nekojs": {
      "command": "java",
      "args": [
        "-jar",
        "D:/Tools/nekojs-1.2.0-beta-1-authoring-stdio.jar",
        "--game-dir",
        "D:/Games/MyModpackInstance"
      ]
    }
  }
}
```

**路径与快照**

- `--game-dir` 指向**包含 `nekojs/` 文件夹的游戏根目录**。不要填 `nekojs/` 本身或 `saves/` 下的存档。Windows 路径可用正斜杠 `/`，省去 JSON 转义。
- 如果 AI 工具找不到 `java`，把 `"command"` 改成 Java 21 或更高版本的 `java.exe` 完整路径。
- 离线模式使用上次导出的快照。模组或启动注册脚本变动后，请在游戏内重新执行 `/nekojs probe`。如果更改了 `ai.toml` 的导出目录、`--ai-dir` 参数或游戏环境，请重启辅助程序。

<a id="wiki-live-results"></a>
<a id="wiki-section-8"></a>
## 4. 让 AI 读取实时报错与执行重载

通过游戏内 MCP 可以查询实时诊断，按需启用控制工具。独立 stdio 程序不支持这些操作。

<a id="wiki-section-9"></a>
### 查看实时报错与测试结果

以下只读查询无需生成 API 快照，也不用开启控制开关。连接游戏内 MCP 后，可用 `nekojs_context` 的 `liveQueries` 确认哪些查询可用。

| 工具 | 参数示例 | 返回内容 |
|---|---|---|
| `nekojs_errors` | `{"scriptType":"SERVER","limit":25}` | 当前的脚本错误，包括错误 ID、脚本类型、文件、行列号和简短消息。两个参数都可省略，默认 25 条，最多 100 条 |
| `nekojs_operation_status` | `{"operationId":"<UUID>"}` | 某次重载或命令的后续状态。需要完整 UUID，查询不会重新执行操作 |

开启 `[http].enabled` 后，也可向 `errors` 和 `operation_status` 两个 HTTP 接口发送 POST 请求。

`nekojs_context` 中的 `testRunReport` 记录最近一次测试结果，包括 `passed` 和 `failed`。尚无报告时，该字段为 `null`。如果运行时没有执行任何断言，`assertionsPassed` 为 `null`，`overallPassed` 为 `false`。只有执行成功且至少一个断言通过、没有断言失败时，`overallPassed` 才为 `true`。

<a id="wiki-live-controls"></a>
<a id="wiki-section-10"></a>
### 允许 AI 重载脚本或执行命令（默认关闭）

在 `nekojs/config/ai.toml` 的 `[control]` 下只打开需要的选项。以下示例同时允许重载脚本和执行 `list` 命令。普通 HTTP 接口不能执行这些操作。

> **请先备份脚本和存档。** 命令和重载会真实改动当前世界。建议只在测试存档中使用。

```toml
[mcp]
enabled = true

[control]
reload = true
commands = true
command_allowlist = ["list"]
```

修改后重启游戏并重新连接。用 `tools/list` 检查可用工具，查看 `nekojs_context` 中的 `liveControls.reloadTypes` 确认当前可以重载哪些脚本。

| 工具 | 参数示例 | 作用 |
|---|---|---|
| `nekojs_reload_scripts` | `{"type":"server","timeoutMs":5000}` | 整类重载 `server`、`client` 或 `test` 脚本 |
| `nekojs_execute_game_command` | `{"command":"list","timeoutMs":5000}` | 执行一条白名单内的服务端命令 |

- **可用环境**。命令、`server` 和 `test` 重载要求服务器正在运行，进入单人世界也可以。`client` 只要求有可用的客户端。不能单文件重载。改动 `startup` 脚本后请完整重启。
- **重载结果**。`server` 重载会重新应用配方，并处理脚本数据包的变动。修改标签后还应执行原版 `/reload`。分别检查 `committed`（脚本是否生效）和 `postprocessingSucceeded`（后续处理是否成功）。
- **命令白名单**。移除可选的前导 `/` 后，命令首词必须精确匹配。`list` 和 `minecraft:list` 是两个不同的词。命令以权限等级 2 执行，没有玩家实体。需要玩家或更高权限的命令会失败。白名单不限制参数。允许 `execute` 也会允许它能执行的子命令，请谨慎选择。
- **并发与超时**。同一时刻只执行一个控制操作。`timeoutMs` 是等待时长，取 1 到 8000 的整数，默认 5000 毫秒。超时后检查 `effects`。`"none"` 表示排队时已超时，操作未开始。`"unknown"` 表示操作可能仍在运行或已经完成，请用 `operationId` 调用 `nekojs_operation_status` 或在游戏内核实，避免重复执行。

使用后请关掉不再需要的开关并重启游戏。更多说明见文档包内的 `handbook/live-controls.md`。

<a id="wiki-section-11"></a>
## 5. 配置文件与常见状态码速查

<a id="wiki-section-12"></a>
### `nekojs/config/ai.toml` 完整默认配置

```toml
[output]
directory = ".github/neko_ai"
editor_agents = false

[documentation]
enabled = true
agents = "create-if-missing"

[api]
enabled = true

[http]
enabled = false

[mcp]
enabled = false
host = "127.0.0.1"
port = 8767

[control]
commands = false
reload = false
command_allowlist = []
```

- `[output].directory` 必须是游戏目录内的相对路径。`[documentation].enabled` 控制手册、示例和 Skill 导出。`agents` 接受 `"create-if-missing"` 或 `"off"`。
- `[api].enabled = false` 会关闭 `resolve`、`members`、`query` 和 `batch` 索引查询。手册、`context`、`capabilities` 和 `schema` 仍可读取。
- `[http]` 和 `[mcp]` 单独启用，共用 `[mcp].port`，两者都不影响离线程序。`host` 只允许 `127.0.0.1`，端口范围为 1 到 65535。配置无效或端口占用时请查看日志中的 `NEKO-1019`。修改配置后须重启游戏。

<a id="wiki-section-13"></a>
### 常见报错与拒绝码排查

| 状态码 / 提示 | 含义与原因 | 解决办法 |
|---|---|---|
| `INDEX_NOT_READY` / `not-ready` | 还没有生成过 API 快照 | 进游戏成功执行一次 `/nekojs probe` |
| `INDEX_DISABLED` / `disabled` | API 索引查询已关闭 | 在 `ai.toml` 中设 `[api].enabled = true`，重启游戏并执行 `/nekojs probe` |
| `INDEX_UNAVAILABLE` / `unavailable` | 快照文件损坏，或游戏环境已变更 | 重新进游戏跑一次 `/nekojs probe`（若用离线 stdio，再重启该辅助程序） |
| `SCOPE_CONFLICT` / `SNAPSHOT_EXPIRED` | AI 缓存了旧的实例 ID 或过期快照 | 让 AI 重新调用一次 `nekojs_context` 刷新上下文 |
| `RESPONSE_TOO_LARGE` | 响应超过 64 KiB | 减少字段、缩小分页或读取本地 `.d.ts` 声明文件 |
| `CONTROL_DISABLED` | 未开启对应的实时控制开关 | 检查 `ai.toml` 中 `[control]` 下的 `reload` 或 `commands`，修改后重启游戏 |
| `COMMAND_NOT_ALLOWED` | 命令首词不在白名单中 | 核对 `command_allowlist`，只允许确实需要的命令，修改后重启游戏 |
| `CONTROL_BUSY` | 上一个实时操作还没跑完 | 稍等片刻，或用 `nekojs_operation_status` 查看进度 |
| `CONTROL_TIMEOUT` | 等待操作结果超时 | 查看 `effects`，使用 `nekojs_operation_status` 确认操作状态后再决定是否重试 |
| `LIVE_RUNTIME_REQUIRED` | 命令或重载缺少运行中的目标环境，或是通过 stdio 请求了控制操作 | 连接游戏内 MCP，执行命令或重载服务端脚本前先启动服务器 |
| `LIVE_STATE_UNAVAILABLE` | 用离线 stdio 查询实时报错或操作记录 | 连接游戏内 MCP |
| `STALE_RUNTIME` | 操作期间世界关闭或运行环境发生变化 | 重新连接并检查实际状态，再决定是否重试 |
| `RELOAD_UNAVAILABLE` / `RESTART_REQUIRED` | 无可用客户端，或请求重载 `startup` | `client` 需要运行中的客户端，`startup` 需要重启游戏 |
| `UNSUPPORTED_RELOAD` | 不支持的重载类型 | 选择 `server`、`client` 或 `test` |
| `RELOAD_NOT_COMMITTED` | 新脚本未提交 | 检查 `/nekojs error` 和脚本日志，上一版脚本仍在运行 |
| `RELOAD_POSTPROCESSING_FAILED` | 新脚本已生效，配方或资源等后续处理失败 | 检查 `/nekojs error` 和日志，核对配方及资源状态 |
| `TEST_ASSERTIONS_FAILED` | `/nekojs test` 已跑完，但有测试断言没过 | 查看测试报告修复未通过的断言 |

> **查不到某个方法？** 部分手写声明和继承成员可能未被完全索引。`coverage` 标明覆盖不完整时，空结果不能证明 API 不存在。请检查本地 TypeScript 输出目录中的 `.d.ts` 声明文件。

<a id="wiki-section-14"></a>
## 6. 安全须知与协议开发参考

- 服务仅供本机 `127.0.0.1` 使用，不提供 TLS 加密或多用户认证。请勿通过端口转发、隧道或反向代理公开服务。
- 任何能读取 `nekojs/config/ai.token` 的本机程序都能访问已启用的服务。请把令牌文件加入 `.gitignore`，并避免在聊天、截图、日志或公开仓库中泄露它。
- 自行开发编辑器插件、命令行工具或调试报文时，请查阅 [AI 查询协议与底层接口参考](ai-support-protocol_cn)。

AI 写好脚本后，请在游戏里验证实际效果。另见 [脚本基础](script-basics_cn)、[TypeScript 和 JSX](typescript-and-jsx_cn)、[命令](commands_cn) 和 [错误与日志参考](error-reference_cn)。

<!-- wiki-nav -->

---

[上一篇: 事件参考](event-reference_cn) · [目录](Home) · [下一篇: 命令](commands_cn)
