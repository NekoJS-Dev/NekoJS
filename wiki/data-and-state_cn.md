<!-- wiki-page: data-and-state; locale: cn -->

> **中文** · [English](data-and-state_us)

<a id="wiki-section-1"></a>
# 数据、状态与持久化

写整合包脚本经常需要“存点东西”：小到临时计数器，大到玩家的任务进度、物品的专属绑定信息或全局配置文件。不同方案的**存活时间、存档隔离性和联机同步能力**完全不同，选错会导致重启丢数据或多人服串档。

<a id="wiki-section-2"></a>
## 1. 一张表选对存储方案

| 你的需求 | 推荐方案 | 数据存在哪 / 保留多久 |
|---|---|---|
| 同一类脚本的多个文件共享临时变量 | `global` | 进程内存；reload 保留，**关游戏清空** |
| 单人游戏下跨脚本类型共享临时变量 | `shared` | 进程内存；仅限单机同一进程，**关游戏清空** |
| 跨存档通用的本地配置文件或持久化记录 | `JsonIO` | 写入 `nekojs/data/*.json` 磁盘文件，**永久保留** |
| 绑定在某个玩家或生物身上的进度/属性 | `entity.pdata()` | 随实体 NBT 一起写进**当前世界存档**，自动同步给周围客户端 |
| 绑定在某件具体物品上的自定义属性 | `stack.pdata()` | 存入物品栈的 `minecraft:custom_data` 组件，**跟着物品走** |
| 服务端把状态数值推给客户端画 HUD/UI | `ClientData` → `clientData` | 客户端内存；reload 保留，**退出世界或断连清空** |
| 客户端与服务端互相发指令/触发动作 | `Network` + `NetworkEvents` | 即时网络包，**不保存**，收到时在回调里处理 |

> 以上各对象的完整方法签名也可查阅 [全局绑定](global-bindings_cn)。

<a id="wiki-section-3"></a>
## 2. `global` 与 `shared`：纯内存临时共享

默认每个脚本文件的变量只在文件内部可见。要跨文件共享内存变量，挂在 `global` 或 `shared` 上（注意：不要往标准 JS 的 `globalThis` 上挂，不会跨文件共享）：

```javascript
// server_scripts/counter.js
global.loads = (global.loads ?? 0) + 1
shared.mode = 'cooperative'
console.info('服务端脚本已加载次数：' + global.loads)
```

- `global` 按脚本类型隔离。同一类脚本共享一份，服务端和客户端脚本各有一份。
- `shared` 供同一游戏进程内的不同脚本类型使用。单人游戏的客户端和服务端在同一个进程内，多人游戏的服务端和每个客户端各有独立的 `shared`。

<a id="wiki-section-4"></a>
### 何时清空数据

- 成功重载后保留数字、字符串和布尔值等基本值。上例中每次执行 `/nekojs reload` 都会让 `global.loads` 增加 1。上一代脚本创建的 JS 对象、数组和函数会被清除。需要跨重载保留的复杂数据可以先转成 JSON 字符串。
- 切换存档时，仍在同一运行时中的值会保留。请勿用 `global` 保存单个世界的进度。
- 关闭游戏后会清空内存数据。需要持久化时使用 `JsonIO` 或 PData。

整类重载在提交前失败时，候选脚本对 `global` 和 `shared` 顶层键的赋值会被丢弃。直接修改已有对象的内部属性（例如 `global.box.v = 2`）仍会影响旧脚本。需要回滚时，先创建新对象，再给顶层键赋值。

<a id="wiki-section-5"></a>
## 3. `JsonIO`：读写本地 JSON 文件

如果你想保存重启游戏后依然存在的全局配置或统计记录，用 `JsonIO` 把数据写进 `nekojs/data/` 目录：

```javascript
// server_scripts/visits.js
const saved = JsonIO.read('example_store/visits.json')
const visits = saved === null ? 0 : JSON.parse(saved.toString()).visits

JsonIO.write('example_store/visits.json', { visits: visits + 1 })
```

- **读取 `JsonIO.read(path)`**：文件不存在时返回 `null`；存在时返回 JSON 包装值，调用 `.toString()` 再 `JSON.parse(...)` 即可拿到普通 JS 对象。
- **写入 `JsonIO.write(path, value)`**：支持普通对象、数组、字符串、数字、布尔值或 `null`（自动创建父文件夹）。写入采用**原子替换**，就算中途断电也不会留下写坏一半的残损文件。

**使用约束与避坑：**
1. **路径限制**：只能写相对于 `nekojs/data/` 的正斜杠路径（如 `mymod/settings.json`），严禁使用盘符、绝对路径、反斜杠 `\`、`.` 或 `..`。
2. **避开原版数据包保留目录名**：`nekojs/data/` 同时也是内置数据包根目录！**千万不要**把自定义文件放进 `recipe/`、`tags/`、`loot_table/` 这类原版数据包同名目录下，否则 Minecraft 会试图把它当数据包解析并报错。
3. **跨存档共用**：这里的文件跟着游戏实例走，**不按世界存档隔离**。需要区分存档时，请自己在文件名里拼上世界标识。
4. **体积上限**：嵌套最多 64 层、最多 10,000 个节点、文本总长约 100 万字符；超限、包含函数或循环引用都会直接报错。

<a id="wiki-section-6"></a>
## 4. `PData` 随实体与物品存档

`PData` 是附加在实体（玩家、生物）或物品栈上的一块专属 NBT 数据，由游戏存档自动持久化。键名强烈建议带上你自己的命名空间前缀（如 `'mymod:mana'`），防止与其他脚本或模组撞名。

<a id="wiki-section-7"></a>
### 玩家与生物实体（`entity.pdata()`）

```javascript
import { PlayerEvents } from "nekojs:event/versioned";

// server_scripts/visits.js
PlayerEvents.loggedIn(event => {
  // NeoForge 用 event.entity，Fabric 用 event.player
  const player = event.entity ?? event.player
  const data = player.pdata()

  const visits = data.getInt('example:visits') + 1
  data.putInt('example:visits', visits)
  player.sendMessage('这是你第 ' + visits + ' 次进入世界！')
})
```

- **常用读写方法**：
  - 读取：`getInt`、`getLong`、`getDouble`、`getString`、`getBoolean`、`getCompound` 等。键不存在时默认返回 `0`、`''` 或 `false`；需要区分“没存过”还是“值恰好为 0”时，先调 `data.contains(key)`。
  - 写入与清理：`putInt`、`putString`、`putBoolean`、`putCompound`、`remove(key)`、`clear()`。注意 `getCompound` 拿到的是副本，改完里面内容后要 `putCompound` 写回。
  - 用 `data.edit(tag => { tag.putInt('a', 1); tag.putString('b', 'x') })` 批量修改。回调编辑的是副本。直接通过 `data` 或嵌套编辑写入的其他键会保留，包括同一个复合标签内不同的子键。列表按整体处理。同一个键发生冲突时，以外层编辑对该键的改动为准。如果回调抛错，副本会被丢弃，已经单独提交的修改仍然保留。

**保存对象和列表**

玩家、实体和物品栈都支持以下写法。`put(key, value)` 递归地把普通对象转成 `CompoundTag`，把数组转成 `ListTag`。`putList(key, array)` 要求顶层为数组或原生 `ListTag`。

```javascript
const data = player.pdata()
data.putList('example:items', [{id: 'a', count: 1}, {id: 'b', count: 1}])
const items = data.getList('example:items')
items[0].count++
data.putList('example:items', items)
data.put('example:bag', {name: 'tools', items})
```

`getList(key)` 返回独立的 JS 数组，嵌套的对象和数组也会复制。键不存在或类型不符时返回空数组。修改后用 `putList` 写回。需要保留原生 NBT 数值类型时用 `get(key)` 取标签副本。

同一个列表里的元素必须具有相同的 NBT 类型。布尔值按字节保存，读回为 0 或 1。混合类型列表、空值、循环引用或超出限制的结构会报 `NEKO-5368`，原值保持不变。

**实体同步与可见性**

在服务端先设置规则，再写入数据。玩家和实体默认使用 `public`，向追踪该实体的客户端和玩家本人同步。`owner` 只允许玩家本人接收，且只能用于玩家。`server` 只保存在服务端。规则按顶层键生效，覆盖整个嵌套对象或列表。

```javascript
const data = player.pdata()
data.setVisibility('example:quest', 'owner')
    .setVisibility('example:roll', 'server')
    .setSyncInterval(5)
data.putInt('example:level', 10)
data.putList('example:quest', [{id: 'mine', count: 2}])
data.putInt('example:roll', 42)
```

- 规则和同步间隔随实体存档及玩家重生保留。`remove` 和 `clear` 只清数据。用 `setVisibility(key, 'public')` 恢复公开。修改可见性不能收回过去已发出的内容。
- `setSyncInterval(ticks)` 设置该实体两次常规同步之间的最少 tick 数，默认 1。连续写入会合并。每 tick 最多处理 256 个待同步实体。首次追踪、重生和可见性变化会刷新快照。`sync()` 可立即请求完整同步。
- 常规同步只发送变化和删除的顶层键，列表修改会替换整个列表。没有可见变化时不发包，若增量包更大则发送完整快照。
- 按每个接收范围分别计算完整快照的二进制大小。超过 **32,768 字节** 时记录 `NEKO-3010` 并清除该范围的客户端副本。服务端保留原数据，数据缩小后下次同步会恢复。
- 实体客户端副本只读，写入会报 `NEKO-4013`。物品栈走原版组件同步，不能设置上述规则。联机时请同时更新客户端和服务端。

<a id="wiki-section-8"></a>
### 物品栈（`stack.pdata()`）

```javascript
const stack = Item.of('minecraft:paper')
stack.pdata().putString('example:owner', 'Steve')
```

- 物品 PData 底层存放在原版 `minecraft:custom_data` 数据组件中——无论物品被丢在地上、放进箱子还是交易给别的玩家，数据始终跟着这件物品走（前提是该 `ItemStack` 确实放进了世界或背包，而不只是内存里的临时变量）。
- **慎用 `clear()`**：其他模组或原版数据包也可能往 `minecraft:custom_data` 里写字段。平时删除自己的数据请用 `remove('mymod:key')`；调用 `clear()` 会把整个 `custom_data` 组件连同别人的数据一锅端掉！
- 修改物品数据请始终在**服务端脚本**进行，客户端改物品不会同步回服务端真实背包。

<a id="wiki-section-9"></a>
## 5. `ClientData` 从服务端向客户端推送状态

最适合“服务端算好数值（如自定义法力值、副本倒计时、全局阶段），推给客户端画 HUD 或 JSX 界面”：

```javascript
import { PlayerEvents } from "nekojs:event/versioned";

// 服务端：server_scripts/status.js
PlayerEvents.loggedIn(event => {
  const player = event.entity ?? event.player
  // 推给单个玩家（若要广播给所有在线玩家，用 ClientData.sync(key, value)）
  ClientData.syncTo(player, 'example:status', { ready: true, score: 10 })
})
```

```javascript
// 客户端：client_scripts/status.js
function readStatus() {
  if (!clientData.has('example:status')) return null
  return clientData.get('example:status') // 不存在时返回 null；另有 keys() 和 size()
}
```

- 同名 key 再次推送会覆盖旧值。`key` 最长 256 字符；`value` 必须是可 JSON 序列化的数据（序列化后上限 32,768 字符，超限直接报错）。
- 客户端脚本 reload 不会丢失 `clientData`，但**玩家退出世界或断线重连时会全部清空**——所以记得在 `PlayerEvents.loggedIn` 里给刚进服的玩家补发一次初始状态。

<a id="wiki-section-10"></a>
## 6. `Network` 和 `NetworkEvents` 收发自定义消息

当需要“客户端按下某按钮通知服务端办事”或“服务端触发客户端播放一次性特效”这类动作型通信时，按频道名（最长 64 字符）收发网络包：

```javascript
// 客户端发送：client_scripts/refresh.js
Network.sendToServer('example:refresh', { page: 1 })
```

```javascript
import { NetworkEvents } from "nekojs:event/versioned";

// 服务端接收并处理：server_scripts/refresh.js
NetworkEvents.server('example:refresh', event => {
  // event.player 为真实发包玩家，event.data 为自动转好的 NBT 数据
  ClientData.syncTo(event.player, 'example:status', { ready: true })
})
```

- **发送端**：客户端调 `Network.sendToServer(channel, data)`；服务端调 `Network.sendToPlayer(player, channel, data)` 或 `Network.sendToAll(channel, data)`（`data` 可传普通 JS 对象或 `null`）。
- **接收端**：服务端用 `NetworkEvents.server(channel, cb)`，客户端用 `NetworkEvents.client(channel, cb)`。
- ⚠️ **服务端防作弊铁律**：任何来自客户端的消息都可能被外挂伪造！服务端处理 `NetworkEvents.server` 时，**永远以 `event.player` 判定是谁发的包**（别信 `event.data` 里写的玩家名），并务必校验该玩家当前是否有权限、发包频率是否异常、数值是否越界。

<a id="wiki-section-11"></a>
## 7. 注意事项

- 修改后的数据会自动同步，一般无需手动调用 `markDirty()` 或 `sync()`。`sync()` 可立即请求同步。这两种方法都不会将数据写入磁盘。
- 注册新内容后需要重启游戏。详见[脚本基础](script-basics_cn)。
- **旧版 Fabric 存档兼容提示**：极早期 Fabric 版本曾把实体 PData 多包了一层存进 `NekoJSPersistentData` 同名子复合标签下。新版不会强行改写旧档结构；若升级后发现读不到老存档数据，可先检查 `data.getCompound('NekoJSPersistentData')`，备份存档后再做迁移。

<!-- wiki-nav -->

---

[上一篇: 全局绑定](global-bindings_cn) · [目录](Home) · [下一篇: Python 脚本](python-scripts_cn)
