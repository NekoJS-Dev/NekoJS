<!-- wiki-page: quick-start; locale: cn -->

> **中文** · [English](quick-start_us)

<a id="wiki-section-1"></a>
# 快速开始

本页带你装好 NekoJS，写出第一个脚本，改一个配方，再加一个新物品。全程大约 15 分钟。

<a id="wiki-section-2"></a>
## 1. 安装

请按 Minecraft 版本和加载器选择对应的文件。

- 从 [GitHub Releases](https://github.com/NekoJS-Dev/NekoJS/releases) 或 [CurseForge](https://www.curseforge.com/minecraft/mc-mods/nekojs) 下载 **NekoJS**。从 `1.2.0-beta-1` 起，Fabric 用户选用文件名以 `nekojs-fabric-` 开头的 JAR，NeoForge 用户选用以 `nekojs-neoforge-` 开头的 JAR。
- **[Graal](https://www.curseforge.com/minecraft/mc-mods/graal)**：NekoJS 的前置，负责真正执行 JavaScript。两个加载器均要求 **GraalMC 25.5.0 或更高**。当前固定下载为 [Modrinth 上的 NeoForge 版本](https://modrinth.com/mod/bjcrgPcA/version/O8qtoV6d) 和 [CurseForge 上的 Fabric 版本（文件 9555615）](https://www.curseforge.com/minecraft/mc-mods/graal/files/9555615)。
- 使用 Fabric 时还需要安装 **[Fabric API](https://www.curseforge.com/minecraft/mc-mods/fabric-api)**。

将下载的 JAR 放进 `mods/` 文件夹，启动游戏。

> 每个 Minecraft 版本与加载器组合只提供一个 NekoJS 模组 jar，客户端和专用服务器使用同一个文件，不再提供单独的 `-server` jar。

> NekoJS 不内嵌 ICU4J。两个加载器当前固定的 GraalMC 25.5.0 均包含供 GraalJS 使用的重定位 ICU，因此该运行时不需要单独安装 ICU 库。

> Graal 版本太低时，脚本里一用正则表达式就会报 `No language for id regex found`。看到这条报错就去升级 Graal。

<a id="wiki-section-3"></a>
## 2. 认识 nekojs 文件夹

第一次启动后，游戏目录下会多出一个 `nekojs/` 文件夹。前四个目录分别对应四种脚本类型。

```text
nekojs/
├── startup_scripts/   # 启动脚本：注册新物品、方块。改了要重启游戏
├── server_scripts/    # 服务端脚本：改配方、监听游戏事件。用 /nekojs reload 生效
├── client_scripts/    # 客户端脚本：HUD、按键、界面。用 /nekojs reload client 生效
├── test_scripts/      # 测试脚本：只在执行 /nekojs test 时运行
├── assets/            # 资源：材质、模型、语言文件
├── data/              # 数据包内容
├── packs/             # 可选：把脚本打包分发，见“脚本包”
└── config/            # 配置文件，见“配置参考”
```

脚本文件可以是 `.js`、`.ts`、`.jsx`、`.tsx`、`.mjs`、`.cjs` 或 `.py`。新手用 `.js` 就好。

> 把脚本放错目录是最常见的“脚本没反应”原因。改配方必须放在 `server_scripts`，注册物品必须放在 `startup_scripts`。区别见 [脚本基础](script-basics_cn)。

<a id="wiki-section-4"></a>
## 3. 第一个脚本

新建 `nekojs/server_scripts/hello.js`：

```javascript
console.info('Hello, NekoJS!')
```

进入一个世界。如果世界已经打开，执行：

```text
/nekojs reload
```

然后打开游戏目录下的 `logs/nekojs/server.log`，可以看到 `Hello, NekoJS!`。每种脚本都有自己的日志文件：`startup.log`、`server.log`、`client.log`、`test.log`。

> 保存服务端脚本后，执行 `/nekojs reload` 并等到命令报告最终结果。

<a id="wiki-section-5"></a>
## 4. 改一个配方

新建 `nekojs/server_scripts/recipes.js`：

```javascript
import { ServerEvents } from "nekojs:event/versioned";

ServerEvents.recipes(event => {
  // 删除所有产出木棍的配方
  event.remove({ output: 'minecraft:stick' })

  // 新增：1 个圆石合成 4 根木棍
  event.shaped(Item.of('minecraft:stick', 4), [
    'C'
  ], {
    C: 'minecraft:cobblestone'
  }).id('nekojs:cobble_to_sticks')
})
```

执行 `/nekojs reload`，等待配方重载成功。在工作台里放一个圆石，就能合成出 4 根木棍，原来的木棍配方都没了。

如果命令报告配方回放失败，请查看 `/nekojs error`，修复后再重载。如果合成正常而 JEI 之类的配方查看器仍显示旧配方，可尝试重新进入世界。想恢复原样，删掉这个文件再重载一次。

更多写法见 [配方系统](recipe-system_cn)。

<a id="wiki-section-6"></a>
## 5. 添加一个新物品

注册新物品必须写在**启动脚本**里。新建 `nekojs/startup_scripts/items.js`：

```javascript
import { StartupEvents } from "nekojs:event/versioned";

StartupEvents.registry('item', event => {
  event.create('mymod:cool_gem', build => {
    build.maxStackSize = 16
    build.rarity = 'rare'
    build.texture('mymod:item/cool_gem')
  })
})
```

**重启游戏**（启动脚本不能 reload），然后执行 `/give @s mymod:cool_gem`。

`build.texture(...)` 会让 NekoJS 生成物品模型。还需要自己提供材质和名称，否则会看到紫黑格子和翻译键 `item.mymod.cool_gem`。

- 材质：放一张 PNG 到 `nekojs/assets/mymod/textures/item/cool_gem.png`
- 名称：在 `nekojs/assets/mymod/lang/zh_cn.json` 写入 `{ "item.mymod.cool_gem": "酷炫宝石" }`

> 物品一旦在存档里用过，就不要随便删掉它的注册脚本，否则存档里的这些物品会丢失。建议先在测试世界里试。

更多写法见 [注册新内容](registering-new-content_cn)。

<a id="wiki-section-7"></a>
## 6. 开启代码补全

NekoJS 能根据你当前的游戏（包括装了哪些模组）生成类型声明，让 VS Code 提示有哪些事件、方法和物品 ID。

1. 在游戏里执行 `/nekojs probe`，等待 TypeScript 声明生成完成。
2. 用 VS Code **打开 `nekojs/server_scripts` 这个文件夹**（不是整个游戏目录）。
3. 打开上面的 `recipes.js`，保留 `import { ServerEvents } from "nekojs:event/versioned"`，再输入 `ServerEvents.` 查看补全。

加了新模组或注册了新内容之后，再执行一次 `/nekojs probe` 刷新。

用 Python 时，请执行 `/nekojs probe python` 生成 Python 声明，单独的 `/nekojs probe` 只生成 TypeScript 声明。在每个 `.py` 文件顶部写 `from nekojs import *` 供编辑器补全，转译器会移除这行。事件组需通过本地 JavaScript 模块导入，详见 [Python 脚本](python-scripts_cn)。

<a id="wiki-section-8"></a>
## 7. 接下来

- [脚本基础](script-basics_cn)：四种脚本的区别、加载顺序、出错了怎么查。
- [命令](commands_cn)：所有 `/nekojs` 命令。
- [事件参考](event-reference_cn)：可以监听哪些游戏事件。
- [全局绑定](global-bindings_cn)：`Item`、`Text`、`JsonIO` 等可以直接用的工具。
- [常见问题](faq_cn)：遇到问题先来这里。

<!-- wiki-nav -->

---

[上一篇: 平台与兼容性](platform-compatibility_cn) · [目录](Home) · [下一篇: 配置参考](configuration_cn)
