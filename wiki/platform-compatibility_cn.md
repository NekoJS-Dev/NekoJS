<!-- wiki-page: platform-compatibility; locale: cn -->

> **中文** · [English](platform-compatibility_us)

<a id="wiki-section-1"></a>
# 平台与兼容性

本页以 **NekoJS 1.2.0-beta-1** 的九个发布节点为准。NeoForge 与 Fabric 已共享多数脚本功能，但加载器原生 API、可选集成、事件语义及验证覆盖仍有差异；支持某个功能不等于所有版本的行为完全相同。

<a id="wiki-section-2"></a>
## 开发目标与下载

| 加载器 | Minecraft | Stonecutter 节点 | Java | Fabric API 最低版本 | 发布 CI 构建 |
|---|---|---|---|---|---|
| NeoForge | 1.21.1 | `1.21.1` | 21 | — | [通过](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047366912) |
| NeoForge | 26.1.2 | `26.1.2` | 25 | — | [通过](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047367024) |
| NeoForge | 26.2.0 | `26.2.0` | 25 | — | [通过](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047366764) |
| NeoForge | 26.3.0 | `26.3.0` | 25 | — | [通过](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047366771) |
| NeoForge | 26.4.0 | `26.4.0` | 25 | — | [通过](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047366751) |
| Fabric | 26.1.2 | `26.1.2-fabric` | 25 | 0.155.2+26.1.2 | [通过](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047366991) |
| Fabric | 26.2 | `26.2.0-fabric` | 25 | 0.159.0+26.2 | [通过](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047366832) |
| Fabric | 26.3 | `26.3.0-fabric` | 25 | 0.169.0+26.3 | [通过](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047367736) |
| Fabric | 26.4 | `26.4.0-fabric` | 25 | 0.169.3+26.4 | [通过](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047366753) |

九个 JAR 均可从 [GitHub Releases](https://github.com/NekoJS-Dev/NekoJS/releases/tag/v1.2.0-beta-1) 下载；[CurseForge](https://www.curseforge.com/minecraft/mc-mods/nekojs) 也已完成五个 NeoForge 和四个 Fabric 文件的发布流程。Fabric 的四个文件稍后从同一个 release 提交 `c58b33fd` 补发。两个加载器都需要安装 [Graal](https://www.curseforge.com/minecraft/mc-mods/graal)，Fabric 还需要安装 [Fabric API](https://www.curseforge.com/minecraft/mc-mods/fabric-api)。安装步骤见[快速开始](quick-start_cn)。

<a id="wiki-section-3"></a>
## 功能对照

NeoForge 列适用于 1.21.1 和全部四个 26.x NeoForge 节点；Fabric 列适用于全部四个 26.x Fabric 节点。✅ 表示有实际实现，❌ 表示不支持或已移除。此表不是逐项实机认证；渲染、不同模组组合等仍应在目标环境验证。

| 功能 | NeoForge | Fabric |
|---|---|---|
| 修改配方（`ServerEvents.recipes`） | ✅ | ✅ |
| [JSON 配方 schema](recipe-system_cn#wiki-recipe-schema-json)（`recipe_types`）及 `event.registerSchema` | ✅ | ✅ |
| 自动扫描生成配方 schema | ✅ | ❌ beta-1；[beta-2 起支持](recipe-system_cn#wiki-recipe-schema-json) |
| 启动时注册物品、方块、实体（`StartupEvents.registry`） | ✅ | ✅ 核心 builder；不含 NeoForge 专属类型/成员 |
| 修改标签（`ServerEvents.tags`）及 builder 标签 | ✅ | ✅ |
| 修改已有物品、方块属性（`ItemEvents.modification`、`BlockEvents.modification`） | ✅ | ✅ |
| 生成数据包、资源包和语言（`ServerEvents.generateData`、`ClientEvents.generateAssets`、`ClientEvents.lang`） | ✅ | ✅ |
| 独立的类型化资源绑定（`Assets`） | ✅ 仅 26.x（1.21.1 ❌） | ❌；使用上述事件 |
| 流体注册（`FluidBuilder`）、`Fluid` / `FluidIngredient` 和流体配方字段 | ✅ | ❌ NeoForge 专属 API |
| HUD / 屏幕绘制（`ClientEvents.hud`、`screenRender`） | ✅ | ✅ |
| 注册式 HUD / 世界绘制（`ClientEvents.hudRender`、`worldRender`） | ✅ | ✅ |
| 后处理着色器（`ClientEvents.postEffects`、`PostEffects`） | ✅ | ✅ |
| JSX 界面（`ClientUI.screen`、`ClientUI.region`） | ✅ 含 1.21.1 | ✅ |
| 村民交易（`ServerEvents.tradeDeclaration`、`tradeReload`、`VillagerTrades`） | ✅ | ✅ |
| JEI 脚本事件（`RecipeViewerEvents`） | ✅ 需装 JEI | ❌（Stage 集成另见下一行） |
| JEI 中的 Stage 物品/配方可见性 | ✅ 需装 JEI | ✅ 需装 JEI |
| 只读注册表查询（`Registry.get`、`exists`、`all`、`has`、`tag`） | ✅ 内建注册表 | ✅ 内建注册表 |
| NeoForge Data Map（`DataMap`、`Registry.get(...).dataMapIds/dataMapValue`） | ✅ | ❌ 无 `DataMap`；查询返回空列表 / null |
| 能力系统（`Capabilities`） | ✅ | ✅ 存储及能量互通有差异，见下文 |
| 二进制 NBT 读写（`NBT.read` / `NBT.write`） | ✅ | ✅ |
| PData 持久化及实体/玩家 PData 自动同步 | ✅ | ✅ |
| 错误面板（`/nekojs view_all_errors`） | ✅ 图形界面（玩家） | ✅ 图形界面（玩家） |
| 运行中动态注册（旧 `/nekojs registry`） | ❌ 已移除 | ❌ 已移除 |

两个加载器都提供脚本加载、模块、reload、Probe、网络自定义通道等核心功能。两边的 `Platform.capabilities()` 均报告 `recipe-schema-aware`、`recipe-hot-reload`、`tags`、`resource-packs`、`client-screens`、`client-renderers`、`nbt-binary-io` 和 `capabilities` 等能力标志。能力标志并不保证所有原生方法或第三方集成都可用，例如 Fabric 1.2.0-beta-1 支持 JSON schema，但不支持自动扫描，JEI Stage 集成也不代表支持 `RecipeViewerEvents`。

<a id="wiki-section-4"></a>
## 需要注意的差异

<a id="wiki-section-5"></a>
### 附魔

请在 `nekojs/data/` 下用目标 Minecraft 版本的数据包格式定义附魔，包括 NeoForge 1.21.1。九个节点的 `StartupEvents.registry` 均不开放附魔注册表；不要把内部 builder 类型或补全中的类型名当作可注册的入口。新增注册对象仍需重启游戏，旧动态注册命令已移除。

<a id="wiki-section-6"></a>
### 能力系统（Capabilities）

两边均提供存储与查询能力，但原生对象、事务及互通语义并非完全相同：

- NeoForge 使用原生的能力系统，能和其他模组的物品、流体、能量存储互通。
- Fabric 的物品和流体使用 Fabric Transfer API，可以和其他 Fabric 模组互通。**能量**使用 NekoJS 自己的接口，因为 Fabric 没有统一的能量标准，所以无法直接和其他模组的能量系统互通。
- Fabric 上流体数量的单位是 droplet（1000 mB = 81000 droplets）。创建储罐时输入的容量仍然用 mB。

<a id="wiki-section-7"></a>
### 物品拾取事件

`ItemEvents.canPickUp` 在两个平台上均可通过 `return true` 阻止拾取。NeoForge 也可直接调用原生载荷的 `event.setCanPickup(TriState.FALSE)`；不要在 Fabric 上依赖这个 NeoForge 专属方法。详见 [事件参考](event-reference_cn#wiki-item-events)。

<a id="wiki-section-8"></a>
### 原版 /reload 和 F3+T

修改服务端脚本后，优先使用 `/nekojs reload server`；修改客户端脚本后使用 `/nekojs reload client`（本地客户端），需要重新生效的客户端资源再按 F3+T。两个加载器的原版 `/reload` 都会重新读取数据包，包括 `recipe_types` JSON，并重放配方、标签、数据生成等已注册的处理。NeoForge 的原版数据重载还会尝试重载服务端脚本；Fabric 不应依赖原版 `/reload` 重新读取脚本文件。两个加载器的 F3+T 正常都会重载客户端脚本并更新生成资源；内部自动资源刷新可能特意跳过重复脚本加载。

<a id="wiki-section-9"></a>
### 其他

- NekuJS（KubeJS 兼容插件）是单独安装的扩展，只支持 NeoForge 1.21.1。
- [MixinJS](mixinjs_cn) 在两个加载器上都是实验功能，默认关闭，使用前请阅读它的页面。
- `Registry` 查询内建注册表，不是任意世界动态注册表的通用查询器。Fabric 没有 NeoForge Data Map；不能用空结果判断内建注册表没有内容。
- 错误面板在玩家执行命令时使用图形界面，内置 JSX 面板失败时回退为原生图形界面；无玩家的服务端命令源则输出文本。

<a id="wiki-section-10"></a>
## 怎么判断一个功能能不能用

1. 看 [事件参考](event-reference_cn) 和 [全局绑定](global-bindings_cn) 里的具体用法；如果旧平台标注与本页冲突，以本页的 beta-1 范围及目标环境为准。
2. 在当前游戏里执行 `/nekojs probe`，以该环境新生成的补全和实际执行结果为准；旧声明或类型存在本身不能证明可执行。
3. 写跨平台脚本时，只依赖本页标为两边都支持的功能。

> 关于 Cleanroom 1.12.2：它由另一个独立分支维护，本 Wiki 的内容不适用于它。

<a id="wiki-section-11"></a>
## 给贡献者

本页依据 [release 源码](https://github.com/NekoJS-Dev/NekoJS/tree/c58b33fdbb29a1dad1476f4105196aff9fbe4f84)、[九节点 release CI](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530) 和 [Fabric 补发 CI](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49698854014)，包括 [05b2aeda（标签、NBT、方块修改）](https://github.com/NekoJS-Dev/NekoJS/commit/05b2aeda)、[524af350（资源生成）](https://github.com/NekoJS-Dev/NekoJS/commit/524af350)、[54c59dfe（移除动态注册）](https://github.com/NekoJS-Dev/NekoJS/commit/54c59dfe)。

- 正式 release CI 的九个节点通过构建、测试与检查；五个 NeoForge 节点还运行 NBT smoke，四个 Fabric 节点通过制品检查及开发服务端 smoke（启动、配方 schema、spawnLightning 等），NeoForge 26.1.2 另通过 GameTest smoke。
- [CI #210 的九节点游戏内测试](https://github.com/NekoJS-Dev/NekoJS/blob/c58b33fdbb29a1dad1476f4105196aff9fbe4f84/docs/verification/ci-210.md)覆盖服务器、客户端绘制、JSX region、空错误面板等；[后续定向测试](https://github.com/NekoJS-Dev/NekoJS/blob/c58b33fdbb29a1dad1476f4105196aff9fbe4f84/docs/verification/ci-210-follow-up.md)记录了修复、局部复测及仍待验证的 Fabric 26.4 客户端恢复时间和资源刷新范围。这些是较早的基线或本地候选测试，并非最终 beta JAR 的逐项实机认证。
- [Fabric 历史移植台账](https://github.com/NekoJS-Dev/NekoJS/blob/c58b33fdbb29a1dad1476f4105196aff9fbe4f84/docs/fabric-port-status.md)保留早期缺口记录，不能直接当作当前兼容性表。

<!-- wiki-nav -->

---

[上一篇: 首页](home_cn) · [目录](Home) · [下一篇: 快速开始](quick-start_cn)
