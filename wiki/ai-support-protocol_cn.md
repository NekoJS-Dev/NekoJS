<!-- wiki-page: ai-support-protocol; locale: cn -->

> **中文** · [English](ai-support-protocol_us)

<a id="wiki-section-1"></a>
# AI 查询协议与底层接口参考

本页面向编辑器插件、MCP 客户端和命令行工具的开发者。一般的 AI 工具会自动构造请求。接入步骤和实时控制示例见 [AI 辅助脚本编写](ai-support_cn)。

<a id="wiki-section-2"></a>
## 1. API 检索工具与请求载荷

游戏内 MCP、离线 `authoring-stdio.jar` 和普通 HTTP 接口共享一套只读查询。先调用 `nekojs_context`，确认 `indexState` 为 `ready`，取出 `environmentId` 和 `snapshotId`。用 `nekojs_capabilities` 和 `nekojs_schema` 核对支持的操作和字段，再调用下表中的工具。表中的 HTTP 路径均相对于 `/api/v1/authoring`。

| 工具名 | HTTP 端点 | 用途 |
|---|---|---|
| `nekojs_resolve` | `POST /resolve` | 按名称查找符号，如绑定 `Item` 或同名类。默认精确匹配 `exact`，也支持前缀匹配 `prefix` |
| `nekojs_members` | `POST /members` | 根据 `ownerSymbolId` 列出某个符号下的方法、属性及各重载签名 |
| `nekojs_query` | `POST /query` | 使用组合条件树（`all` / `any` / `not` / `some`）筛选符号、成员或事件 |
| `nekojs_batch` | `POST /batch` | 在同一个 `scope` 下一次性批量提交 1～10 个子查询 |

<a id="wiki-section-3"></a>
### 典型调用链：`resolve` → `members`

先用 `resolve` 查找名为 `Item` 的绑定。绑定和类可能同名，请核对 `kind`。`scope` 中填写当前 `environmentId`、大写的 `scriptType`（`STARTUP`、`SERVER`、`CLIENT` 或 `TEST`）和 `language: "typescript"`。首次查询可省略 `snapshotId`，之后建议固定同一快照。`memberView` 目前只支持 `declared`。

```json
{
  "scope": {
    "environmentId": "<environmentId>",
    "snapshotId": "<snapshotId>",
    "scriptType": "SERVER",
    "language": "typescript",
    "memberView": "declared"
  },
  "name": "Item",
  "kind": "binding",
  "match": "exact",
  "select": ["symbolId", "name", "kind", "coverage", "source"],
  "page": { "size": 20 }
}
```

再把选定结果的 `symbolId` 填入 `scope.ownerSymbolId`，查询接受一个实参的 `of` 方法。这里需要 ID，不能用名称代替。`arity` 按可接受的实参数量匹配，会考虑可选参数和变长参数。每个重载单独返回一条记录。

```json
{
  "scope": {
    "environmentId": "<environmentId>",
    "snapshotId": "<snapshotId>",
    "scriptType": "SERVER",
    "language": "typescript",
    "memberView": "declared",
    "ownerSymbolId": "<ownerSymbolId>"
  },
  "name": "of",
  "kind": "method",
  "arity": { "min": 1, "max": 1 },
  "select": ["symbolId", "name", "parameters", "returnType", "callArity", "coverage"],
  "page": { "size": 20 }
}
```

<a id="wiki-section-4"></a>
### 高级条件筛选：`query` 与 `batch`

`query` 支持查询 `symbols`、`members`、`events`、`inputAdapters` 和 `declarations`。可用字段和操作符以 `nekojs_schema` 为准，拼错会报错。用 `some` 可以要求同一个参数满足多个条件。下例查找第一个参数显示类型为 `string` 的 `of` 重载。

```json
{
  "scope": {
    "environmentId": "<environmentId>",
    "snapshotId": "<snapshotId>",
    "scriptType": "SERVER",
    "language": "typescript",
    "memberView": "declared",
    "ownerSymbolId": "<ownerSymbolId>"
  },
  "from": "members",
  "where": {
    "all": [
      { "field": "name", "op": "eq", "value": "of" },
      {
        "some": {
          "path": "parameters",
          "where": {
            "all": [
              { "field": "position", "op": "eq", "value": 0 },
              { "field": "type.display", "op": "eq", "value": "string" }
            ]
          }
        }
      }
    ]
  },
  "select": ["symbolId", "name", "parameters", "returnType", "coverage"],
  "page": { "size": 20 }
}
```

用 `batch` 一次执行多条查询。子查询共用外层 `scope`，不能各自指定。收到响应后，逐条检查子结果的 `status`。

```json
{
  "scope": {
    "environmentId": "<environmentId>",
    "snapshotId": "<snapshotId>",
    "scriptType": "SERVER",
    "language": "typescript",
    "memberView": "declared"
  },
  "queries": [
    { "from": "symbols", "where": { "field": "name", "op": "eq", "value": "Item" }, "select": ["symbolId", "name", "coverage"] },
    { "from": "events", "where": { "field": "group", "op": "eq", "value": "ServerEvents" }, "select": ["symbolId", "name", "group", "coverage"] }
  ]
}
```

<a id="wiki-section-5"></a>
### 配额、分页与覆盖率契约

- 默认每页 20 条，最多 100 条。将响应中的 `page.nextCursor` 原样填入下次请求的 `page.cursor`，其余查询条件保持不变。游标自签发起 15 分钟后过期。
- `select` 最多选 32 个字段。`batch` 每次接受 1～10 条查询。单次请求和响应各限 64 KiB。若超限，请减少字段或缩小分页。
- 索引查询只读，目前仅覆盖 TypeScript 声明。无法查询 Python 成员、执行脚本、写入文件或任意反射 Java 类。
- 手写声明、继承成员和特殊事件签名可能未被完整索引。即使返回 HTTP 200，也请检查 `coverage`。覆盖不完整时，空结果不能证明 API 不存在，请查看本地生成的 `.d.ts` 声明文件。

<a id="wiki-section-6"></a>
## 2. 离线 `authoring-stdio.jar` 进程契约

用 Java 21 或更高版本运行与模组版本一致的独立程序。启动示例见 [AI 辅助脚本编写](ai-support_cn)。

- 使用 UTF-8，每行一个 JSON-RPC 对象，每帧不超过 64 KiB。初始化流程与下文 MCP 示例相同，省去 HTTP 请求头。不要发送批量数组，也不要在包装脚本中向 `stdout` 写日志。
- `--game-dir` 指向游戏根目录。程序优先使用 `--ai-dir` 指定的游戏内相对路径，其次读取 `nekojs/config/ai.toml` 的 `[output].directory`。没有配置时先查 `.github/neko_ai/environment.json`，缺失时才尝试旧路径 `nekojs/ai/environment.json`。
- `--help` 将用法写入 `stderr`，退出码为 0。启动参数非法或导出的 `environment.json` 缺失、无效时，程序将原因写入 `stderr`，退出码为 2。仅缺少快照时仍可读取手册和上下文，索引状态为 `not-ready`。

<a id="wiki-section-7"></a>
## 3. 纯 HTTP JSON 接口

在 `nekojs/config/ai.toml` 中设置 `[http].enabled = true` 并重启游戏。普通 HTTP 接口使用 `[mcp].port`，只提供查询，不能执行实时控制操作。每次请求都要携带 `Authorization: Bearer <token>`。

| 请求方式 | 路径（相对于 `/api/v1/authoring/`） |
|---|---|
| `GET` | `context`、`capabilities`、`schema` |
| `POST`（`Content-Type: application/json`） | `resolve`、`members`、`query`、`batch`、`errors`、`operation_status` |

> 服务端拒绝 URL 查询参数，请把筛选条件放在 POST 的 JSON 请求体中。

在游戏目录中使用 POSIX shell。先查询当前实例和快照 ID，替换上文 `resolve` 示例里的占位符并保存为 `request.json`，再发送最后一个请求。

```sh
TOKEN="$(tr -d '\r\n' < nekojs/config/ai.token)"
BASE='http://127.0.0.1:8767/api/v1/authoring'

curl --fail-with-body -H "Authorization: Bearer $TOKEN" "$BASE/context"
curl --fail-with-body -H "Authorization: Bearer $TOKEN" "$BASE/capabilities"
curl --fail-with-body -H "Authorization: Bearer $TOKEN" "$BASE/schema"
curl --fail-with-body -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' --data-binary @request.json "$BASE/resolve"

unset TOKEN
```

<a id="wiki-section-8"></a>
## 4. 手动调试 Streamable HTTP MCP 握手

游戏内 MCP 使用 **MCP 2025-11-25** 和 Streamable HTTP，返回 JSON。服务不支持旧版 SSE、`prompts` 或资源订阅。`GET /mcp` 返回 `405`。

1. 向 `http://127.0.0.1:8767/mcp` 发送 `POST` 请求，调用 `initialize`。每次 POST 都要带上 `Authorization: Bearer <token>`、`Content-Type: application/json` 和 `Accept: application/json, text/event-stream`。
   ```json
   {
     "jsonrpc": "2.0",
     "id": 1,
     "method": "initialize",
     "params": {
       "protocolVersion": "2025-11-25",
       "capabilities": {},
       "clientInfo": { "name": "local-authoring-client", "version": "1" }
     }
   }
   ```
2. 保存响应头中的 `Mcp-Session-Id`，后续每次请求都带上它和 `MCP-Protocol-Version: 2025-11-25`。
3. 发送 `{"jsonrpc":"2.0","method":"notifications/initialized"}`。收到 `HTTP 202` 后可用 `tools/list` 查看工具，或按下例调用工具。
   ```json
   {
     "jsonrpc": "2.0",
     "id": 2,
     "method": "tools/call",
     "params": { "name": "nekojs_context", "arguments": {} }
   }
   ```
   > 检查 `isError` 和可用的 `structuredContent`。错误详情也可能在 `content` 中。用 `resources/read` 读取手册时，请使用 `resources/list` 返回的 `nekojs://docs/<bundleId>/<path>`。
4. 调试结束后，带上认证、会话和协议版本请求头向 `/mcp` 发送 `DELETE`。成功时返回 `204`。服务端最多保留 32 个会话，闲置 30 分钟后自动过期。

<!-- wiki-nav -->

---

[上一篇: JSX 进阶控件与工作区](jsx-client-ui-advanced_cn) · [目录](Home)
