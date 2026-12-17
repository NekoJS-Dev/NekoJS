# Probe 类型生成功能清单（重写参考）

2026/12/10 注：这份清单是在一个多月之前检查得到的，这期间有十几个混杂的提交涉及到了`probe`包，只从提交信息来看大体结构或许没有明显变动。

> 时间：`2026/11/2`
> 范围：`common/src/main/java/com/tkisor/nekojs/probe/**`（含 `events/`、`ir/`、`backend/`、`types/`）。
> 目的：在重写（`probe2`）之前，逐层盘点原有实现承担的功能、隐式契约与验证方式。
> 本文只描述**现状**，不含重写设计方案。

## 1. 总体定位与数据流

Probe 把运行期的 NekoScriptCatalog（事件、绑定、适配器、注册表等）+ Java 反射结果，
渲染成脚本作者编辑器可用的类型声明产物（TypeScript `.d.ts`、Python `.pyi`），
并顺带维护编辑器配置（jsconfig / pyrightconfig / VS Code settings / snippets）与 AI agent 模板。

一次 probe 运行的固定流水线（`ProbeCoordinator.runProbe`，`ProbeCoordinator.java:179-298`）：

```
readConfig()                       # probe.toml（mtime+size 戳缓存，ProbeConfigService）
  └─ enabled / scan.mode=NONE 检查 → 直接返回失败结果
ProbeClassCollector.collect()      # 种子 BFS 类收集（确定性排序）
probe.assign_type 事件             # 全局类型重定向映射（有监听器才触发）
建共享线程池
ProbeIrBuilder.buildAndMutateIr()  # 并行 TypeReflector 反射 → assign → modify_type 事件
probe.add_global / probe.snippets  # ProbeOverrides（globals + snippets）
externalArtifacts.generate()       # .github/agents 模板 + WorkspaceGenerator 基础配置
逐 backend 串行 generate():
  render(ctx) → 内存 Map<相对路径, 文本>
  ProbeOutputCommitter.commitInPlace()  # 逐文件就地同步 + 陈旧文件清理
  backend.contributeEditorConfig()      # 合并 jsconfig/pyright/vscode 片段
诊断汇总（GenerateResult + warnings）
```

关键结构约定：

| 组件 | 职责 |
|---|---|
| `ProbeCoordinator` | 一次 probe 运行的流程编排；静态 facade 兼容旧调用点；`runProbe` 互斥（fail-fast 不排队） |
| `ProbeContext` | 传给 backend 的不可变上下文：snapshot / collectedClasses / config / paths / languageId / languageDir / ir / overrides / sharedPool |
| `ProbeBackend` | 单语言生成器接口：`render()` 只产内存 Map，`generate()` 默认负责落盘与提交 |
| `ProbeBackendRegistry` | `(languageId, name)` 二维登记；bootstrap lock 时冲突 fail-fast；bootstrap 注入全局单例 |
| `ProbeBackendSelector` | `/nekojs probe` 子命令的 backend 解析（默认 `typescript:builtin`、per-language 配置、all、补全） |
| `NekoProbeBuiltinPlugin` | 自注册插件，经 `ProbeBackendsPoint` 扩展点注册内置 TS/Python backend |

## 2. 编排层

### ProbeCoordinator（`ProbeCoordinator.java`）

- 实例状态：`NekoJSPaths`、`ProbeExternalArtifacts`、`ProbeConfigService`、`AtomicBoolean running`。
- **静态 facade**（`config()/reloadConfig()/setEnabled/isEnabled/ensureConfigFile/run/...`）委托惰性单例
  `defaultCoordinator()`，保持旧的命令层与测试调用点不变；实例方法供隔离测试用临时目录。
- `runProbe(snapshot, backends)`（`ProbeCoordinator.java:179`）：
  - 空 backends → failure；占用中 → 每个 backend 返回 `"probe already running"`（不排队）。
  - `enabled=false` → `"probe disabled in probe.toml"`；`scan.mode=NONE` → `"probe disabled (scan mode=NONE)"`，均不写盘。
  - 共享收集 → assign 事件 → 共享线程池（`min(cores, 8)` 固定池）→ IR 构建 → overrides → 外部副作用 → 逐 backend 串行。
  - **输出目录去重**：同一次运行里两个 backend 指向同一目录时，后跑者跳过并记 failure（避免陈旧文件清理互删）。
  - backend 异常转 failure；editor-config 贡献失败只降级为 warning（产物已提交）。
  - 共享 runWarnings 追加到每个 backend 结果的 warnings 头部。
- `runStartupProbeIfConfigured()`（`ProbeCoordinator.java:312`）：`runAtStartup=true` 时各平台 ServerStarted
  跑一次默认 TS backend；任何失败只记日志，不影响开服。
- `resetEditorConfigsInternal()`：逐 backend 删其整体拥有的编辑器配置文件，再由
  `WorkspaceGenerator.createWorkspaceConfigs()` 重建出厂基础配置。
- `collectClasses(snapshot, cfg)`：委托 collector 的确定性集合（FQN 字典序）。

### ProbeContext（`ProbeContext.java`）

- 接口 + 不可变 `record Of`；多档便捷构造兼容旧调用方。
- `ir()`：任一 backend `requiresIr()` 或 modify/assign 有监听器时由协调器构建；否则 null。
- `sharedPool()`：整次 probe 唯一线程池，backend 内部并行渲染共用；backend 之间由协调器串行。

### ProbeBackend（`ProbeBackend.java`）

- 契约：实现只需 `render(ctx)` 产出「相对输出目录的路径 → UTF-8 文本」，**不碰磁盘**；
  `generate()` 默认实现负责校验相对路径合法性、调 `ProbeOutputCommitter.commitInPlace` 落盘、
  日志与 `GenerateResult`（含 outputDir、warnings）。
- 其它成员：`languageId()/name()/priority()`、`requiresIr()`、
  `contributeEditorConfig()`、`resetEditorConfig()`、`outputDir(paths, config)`
  （优先 `[languages.<id>].outputDir`，回退 `baseDir/<languageId>`）。
- `GenerateResult`：success/filesGenerated/durationMs/message/outputDir/warnings；
  事件监听器抛异常、editor-config 失败等降级信息进 warnings（此前只进日志，调用方无从感知）。

### ProbeBackendRegistry（`ProbeBackendRegistry.java`）

- 二维登记 `(languageId, name)`；`register` 记录来源（mod id / 类名）供冲突诊断；
  同键冲突不立即抛，`lock()` 时 fail-fast（带中英双语冲突横幅）。
- bootstrap 期 `setInstance` 注入；完整 reload 的二次 bootstrap 整体替换单例（可重入，不崩溃）。
- 查询：`backendsFor`（priority 降序）、`defaultBackend`、`backend(lang, name)`、`languages`、`allBackends`、`registrars`。

### ProbeBackendSelector（`ProbeBackendSelector.java`）

- 语义（三平台命令层共用的公共实现）：
  - 无参默认：只跑 `("typescript","builtin")`——`"builtin"` 是跨层字符串契约
    （各平台 `NekoJSCommands` 按字符串查默认 backend，名字不可改，见 `NekoProbeBuiltinPlugin.java:13-16`）。
  - `<语言>`：`probe.toml [languages.<lang>].backend` 优先精确选取，回退该语言 priority 最高者。
  - `<语言> <名字>`：精确选取；`all`：跨语言全量；另有补全候选方法。

### 扩展点：ProbeBackendsPoint（`core/plugin/ProbeBackendsPoint.java`）

- 扩展点 `nekojs:probe_backends`，accumulator 即 `ProbeBackendRegistry` 本身；
  finisher = `lock()` + 全局单例注入；`MergePolicy.failFast`。
- 内置与第三方 backend 走同一 `NekoJSPlugin.registerProbeBackends` 钩子。

## 3. 配置层

### ProbeConfig（`ProbeConfig.java`）

- record：`enabled, runAtStartup, baseDir, scan, languages`。
- `ScanConfig`：`includePackages / extraIncludePackages / excludePackages / forceScanMods / maxDepth / mode`。
  - 默认 exclude 镜像 `ClassFilter` 整包黑名单（nekojs core、java.desktop UI、JNDI/RMI、JDBC、Graal/Truffle）——
    脚本无法 `Java.type` 加载这些前缀，生成声明只会误导（`ProbeConfig.java:68-74`）。
  - `ScanMode`：`SMART`（默认，白名单 + forceScanMods）/ `FULL`（跳过白名单，仅受 exclude 与 maxDepth 约束）/ `NONE`（不扫描，probe 返回失败）。
- 包规则双形态：字面前缀（`fqn.startsWith(rule + ".")`）与 `re:` 正则（对 fqn **全匹配**，
  编译结果含负缓存，非法正则 warn 一次且永不命中）——`matchesPackageRule`。
- `effectiveIncludePackages(platformPkgs)`：`includePackages` 非空则**完全覆盖**默认；否则
  `java` + `com.tkisor.nekojs` + 平台注入包；最后追加 `extraIncludePackages`。
- `forcedPackages()`：`forceScanMods` 解析（`re:` 原样、含 `.` 视为包前缀、否则查内置 modId 表
  `minecraft/neoforge/forge/java`，未知 mod id debug 后忽略）；exclude 始终优先。
- per-language `LanguageConfig(backend, outputDir)`。

### ProbeConfigLoader（`ProbeConfigLoader.java`）

- `CommentedFileConfig` + autosave + 缺键写默认值与英文注释（与 `SandboxConfigLoader` 同模式）；
  任何异常回退 `defaultConfig()`；文件存在但损坏时 warn。
- `isRelevantClassDefault(fqn)`：供不便拿 ProbeContext 的旧路径（如 `EventDeclarationGenerator`）过渡使用。
- `setEnabled(path, enabled)`：命令写 `enabled` 用。

### ProbeConfigService（`ProbeConfigService.java`）

- mtime+size 双因子缓存戳自动重读（只 mtime 会漏同戳不同内容）；load 后重取戳
  （autosave 可能创建文件）；`reloadConfigCache`、`applyEnabled`（写盘失败 warn——命令看似成功但未持久化）。

## 4. 收集层：ProbeClassCollector（`ProbeClassCollector.java`）

- 种子（depth 0）：事件类型 + dispatch key 类型、绑定 Java 类型 + 代理绑定 `extraDocTypes`、
  authored `classDeclarations` 的目标类及其 imports（通过扫描过滤后入队）。
- BFS 可达闭包：generic superclass / interfaces / 类型变量 bound / public 构造器参数与其 bound /
  public 方法返回值、参数、方法类型变量 bound（`TypeReflector.declarationMethods`）/ public 字段 /
  `ParameterizedType` raw+实参 / `GenericArrayType` 组件 / wildcard 上界。
  - 函数式接口的实参 wildcard 跟随上下界（回调签名把 wildcard 投影成具体 host 参数类型）。
  - 数组维度不增加深度，直接看组件类型；其它嵌套类型变量不展开。
- 深度上限 `scan.maxDepth`（≤0 兜底 5）；primitive、`Object` 跳过。
- 过滤顺序：exclude 始终生效 → FULL 直通 → SMART 走 `isRelevantClass` + forceScanMods 前缀。
- 确定性：反射顺序无规范保证，返回前按 FQN 字典序排序（产物可复现的关键不变量）。
- 签名依赖加载失败（`RuntimeException | LinkageError`）：报 `[NEKO-4029]` warning、继续收集其它类型；
  中断（`InterruptedException`）不吞——恢复中断标志并中止，避免半截 IR 提交到磁盘（`ProbeIrBuilder.java:64-70`）。

## 5. IR 构建（`ProbeIrBuilder` + `ir/` 模型）

### ProbeIrBuilder（`ProbeIrBuilder.java`）

- **固定顺序契约**：先 `probe.assign_type`（全局类型重定向，标 mutated）→ 再 `probe.modify_type`
  （参数级编辑）；modify 显式设置的槽不被 assign 二次覆盖
  （回归：`ProbeCoordinatorHardeningTest#assignTypeAppliedBeforeModifyTypeExplicitEdit`）。
- 反射阶段并行（每类一个任务），按**原始 BFS 收集顺序**汇总进 LinkedHashMap，保证 IR 顺序稳定；
  assign/modify 仍在 map 建完后串行（事件触发顺序不变）。
- 单类反射失败 → `[NEKO-4029]` warning + 跳过（该类声明缺失）；VM 级错误（`VirtualMachineError`/`ThreadDeath`）向上抛。
- 事件监听器抛异常 best-effort 继续，但把「部分应用」写入 warnings。
- `fireAssignType` / `fireOverrides`（add_global + snippets，各有监听器才触发）。

### IR 数据模型（`ir/`）

| 类型 | 语义 |
|---|---|
| `TypeDecl` | 语言中性、mutable 的类声明节点：`kind(CLASS/INTERFACE/ENUM)`、`sourceClass`、`fqn`、`typeParams`、`superType`、`interfaces`、`constructors/methods/fields`、`docs`、`hidden`、`renameTo`、`mutated`（modify_type 触及标记，backend 据此重渲染覆盖缓存）；`beanGetterForField`/`beanFieldWriteType` 表达 Graal「同名 Bean getter 优先于公开字段」的读写规则 |
| `TypeDecl.TypeParam` | 类级泛型参数；`bounds()` 保证显式编辑后反射的次要 bound 不再复现 |
| `MethodDecl` | 方法/构造器/Bean 访问器；`sourceMethod`（编辑后保留 Java 声明身份）、`explicitlyEdited`（区分继承副本的有意编辑）、`renameTo`、`params`、`returnType`、`typeParams`+`typeParameterBounds`、`isStatic/isConstructor/isGetter/isSetter/property/setterParamType`、`hidden`、`docs`、`overloads`（`@Overload` 手写重载，参数/返回值是 TS 片段原样输出） |
| `MethodDecl.MethodParam` | `name`、`type`、`varargs`、`optional`（渲染 `name?: type`） |
| `FieldDecl` | 普通字段/静态常量/枚举常量；`sourceField`、`renameTo`、`type`、`isStatic/isFinal/isEnumConstant/hidden`、`docs` |
| `TypeSlot` | 类型槽双轨：`sourceType`（原始 Java `JavaType`）+ `ref`（语言中性 `ApiTypeRef`）+ `overridden`。TS 默认渲染走 `sourceType`（与旧 `ClassDeclGenerator` 逐字一致，零回归）；Python 与编辑后走 `ref` |
| `AnnotatedDocs` | 把 `@Doc/@Param/@Return/@DeprecatedNekojs` 注解读成 IR doc 行、`@Overload` 读成重载节点；方法文档组合顺序 = 段落 → `@param` 行（声明序）→ 单行 `@returns` → `@deprecated`（对齐 JSDoc）；无注解类保持空 docs，渲染器整体跳过（未注解类字节级不变） |
| `ConstructorInputTypes` | 把构造器局部类型变量投影成可用输入 bound（递归展开，防环）；类/方法类型变量不动 |
| `TypeReflector` | 见下 |

### TypeReflector（`ir/TypeReflector.java`，704 行）——反射核心

`reflect(Class<?>)` 产出一个 `TypeDecl`：

- **kind 判定**：enum/interface/class；类级 `@Doc` → docs；`typeParametersOf`（bound 过滤 `Object`）；
  非接口保留 `superType`（跳过 `Object`）；接口列表逐个成 `TypeSlot`。
- **成员收集按 kind 分派**：
  - CLASS：public 构造器、public 字段（static/final 标志）、方法 + Bean 访问器推断。
  - INTERFACE：public 声明方法（过滤 bridge/synthetic——协变覆盖的实现细节会产生「同参不同返回」非法重载）、
    `public static final` 字段。
  - ENUM：枚举常量（type = 自身类）+ 非常量公开字段 + 方法——**后两者仅供 import 收集**，
    renderer 的 `renderEnum` 只发常量（固定骨架）。
- **`declarationMethods(cls)`（public static，反射与依赖收集共用）**：
  - 先按 `compareCandidates` 确定性排序（非 synthetic/bridge 优先 → 「名|参数类型→返回类型」字典序）。
  - 接口：子接口自己的重载在 TS 中隐藏父接口重载集 → 重发**真实继承的实例重载**（带上下文泛型）；
    多父接口契约不同时 TS 要求显式成员。
  - 类：TS `implements` 不继承 Java 接口默认方法/重载 → 通过 `getMethods` 收集实际继承成员，
    含「被实现接口显式重申的 Object 方法」、静态同名成员、以及 Bean getter 可能拥有的子类公开字段读取；
    经过**不动点循环**关闭属性名集合后再配对写入（与反射顺序无关）；
    再补「子类声明某重载会隐藏继承的同名重载」所需的父类实际重载。
  - `covariantInterfaceMethods`：同签名组内保留真实重载、只选最具体的协变返回类型。
- **`reflectClassMethod`**：非本类声明的方法用 `inheritedSignature`（`FunctionalInterfaceResolver.resolve`，
  失败抛 `[NEKO-4029]`）恢复上下文签名；字节码注入抹掉 Signature 属性时，
  仅当**所有匹配接口一致同意**同一 in-scope 契约才恢复泛型，歧义保持 raw
  （`interfaceMethodContract` / `interfaceReturnContract`）。
- **Bean 配对**：getter 候选（非 static、0 参、`getXxx/isXxx`）每属性**只选一个** Bean 别名
  （`processedProperties`），其余保留为真实方法；setter 标记 `isSetter` 但保留可调用签名；
  `findSetterParamSlot` 优先本类声明的 setter，再按确定性比较选继承候选。属性名大小写归一用 `Locale.ROOT`。
- **JS 名**：`jsName = JavaMemberIndex.remapName(method, null, name)`——`@Remap/@RemapByPrefix`
  与运行时 Graal remapper 语义一致；`@HideFromJS` → null → `hidden=true`；
  remap 名写入 `renameTo`（Java 原名保留供排序/编辑）。
- **varargs**：末参数拍平为组件类型（必须走 `getParameterizedType()` 保泛型下界，
  `p.getType()` 只给 raw 数组会丢实参）；参数名无 `@param` 名时为 `arg<i>`。
- **确定性排序**（反射顺序无规范保证）：constructors 按参数键、fields 按名、methods 按
  「名|参数键→返回键」；varargs/optional 参与排序键（否则 `of(int)` 与 `of(int...)` 键相同 → 跨 JVM 抖动）。
- **`toRef(Type)`——probe 的唯一类型映射**（TS/Python 渲染均以此为准）：
  参数化类型 → `SYMBOL(raw)` **携带完整实参**（语法糖由各语言渲染器决定）；
  有界 wildcard → 上界、无界 → `any`；`String/char→string`、`boolean→boolean`、
  浮点→`float`、其它数值/原始类型→`int`、`Object→object`、数组→`array`、
  类型变量→`typeVariable(name)`、未知形态→`any`。

## 6. 落盘与编辑器配置

### ProbeOutputCommitter（`ProbeOutputCommitter.java`）

- **为什么不做目录级 rename**：probe 输出目录被 VS Code / TS 语言服务长期占用，
  目录 rename 在 Windows 上会 `AccessDeniedException`（句柄不释放，重试无用），故改为逐文件就地同步：
  1. 内容相同的文件跳过（不 touch，减少编辑器重载与抢锁）；先比字节数再比内容。
  2. 内容变化的覆盖写（4 次退避重试；Windows 上编辑器内存映射锁表现为带「用户映射区域」的 IOException，同样重试）。
  3. 本次不再产出的旧文件删除；删不掉只记 warning（不整次失败）。
  4. 清理空目录与历史遗留 `<outputDir>.staging` / `<outputDir>.old`。
- `firstIllegalRelativePath`：拒绝 null/空白、绝对路径、`..` 段、非法字符——backend 不应拥有任意文件系统写权限。
- `commitInPlace` 返回 `CommitReport(written, unchanged, deleted, warnings)`。
- 已知代价（注释明示）：中途单文件写失败会让输出目录停在「部分更新」状态，失败信息点名具体文件。
- `deleteRecursive`：walk 流必须 try-with-resources 关闭（句柄泄漏会锁目录导致后续删除失败）；
  失败路径收集后 warn 一次并抛出。

### EditorConfigContributor（接口，`EditorConfigContributor.java`）

- 解耦「backend 声明贡献什么」与「写到哪/如何合并」，便于单测用记录式实现断言贡献内容。
- 合并槽：`mergeJsConfigPaths`（probe 拥有的 paths 键替换、用户键保留）、
  `mergeJsConfigIncludes` / `mergeJsConfigTypeRoots`（probe 管理条目刷新 + 用户条目保留）、
  `mergeJsConfigTypeAcquisition`（整体替换，禁 ATA 联网拉 @types）、
  `mergePyrightExtraPaths`、`mergeVscodePythonExtraPaths`、
  通用 `mergeVscodeSettings`（`VscodeSettingMerge`：SET / SET_IF_ABSENT / MERGE_OBJECT / EXTEND_STRING_ARRAY）、
  `mergeVscodeSnippets`（probe 拥有的片段名替换，用户片段保留）。

### FileEditorConfigContributor（`FileEditorConfigContributor.java`）

- Gson JsonObject round-trip，只改 probe 拥有的键；文件不存在则创建；损坏文件从空重建（不抛，避免一次手误永久阻断 probe）。
- **幂等且每次 probe 重新合并**：paths/include/typeRoots 始终指向 backend 真实输出目录
  （修复过 stale 指向旧 `.neko_probe/@package` 的问题）。
- `reconcileJsxRuntime`：JSX 运行时键（jsx/jsxFactory/jsxFragmentFactory/jsxImportSource）
  每次校正到引擎配置（`ClassFilter.INSTANCE.config().jsxAutomaticRuntime()`）当前值，
  取值来自 `JSConfigModel` 模板，保证与 WorkspaceGenerator 新建的 jsconfig 一致。
- `refreshManagedEntries`：数组型键按「刷新 probe 管理条目 + 保留用户条目」合并；
  include 管理条目 = 含 `.neko_probe/` 或标准脚本 glob；typeRoots 管理条目 = 含 `.neko_probe/` 或以 `node_modules/@types` 结尾。
- `relativePosix`：先 `NekoJSPaths.canonicalForm` 规范化再 relativize
  （防 Windows 8.3 短名与长名混用产生爬到盘根的垃圾相对路径）。
- 合并失败走 `Diagnostics.report("probe-editor-config", WARN, ...)`，不中断 probe。

### 外部副作用与附属产物

- `ProbeExternalArtifacts`：协调器在逐 backend 生成前执行一次；`DEFAULT` =
  `.github/agents/*.agent.md` 模板 + `WorkspaceGenerator.createWorkspaceConfigs()`；
  `NONE` 供隔离测试。
- `AgentTemplateGenerator`：写 3 个 VS Code custom agent 模板
  （explore/planner/survey），内容是面向 AI 的 probe 产物使用说明
  （`.neko_probe` 布局、`java:` 路径规则、`$` 前缀、类型包装 `_` 别名、`@special` 禁入等）——
  属于**静态模板文本**，与生成流水线无数据耦合。

## 7. TypeScript 后端

### TypeScriptProbeBackend（`backend/typescript/TypeScriptProbeBackend.java`，748 行）

`ProbeBackend` 的 TS 实现；`languageId()="typescript"`、`name()="builtin"`、`requiresIr()=true`（IR 是唯一渲染源）。
`render()` 纯内存产出 `Map<相对路径, 文本>`，落盘走接口默认 `generate`。

render 内部阶段顺序（`TypeScriptProbeBackend.java:95-242`）：

1. 一次性初始化：`applyBuiltinGetterOverrides()`（反射加载 `RecipeEventJS` 覆盖 `recipes` getter → `DocumentedRecipes`，
   类缺失时 WARN 不崩）、`setCovariantTypeParameters(fastutilResultVariance())`（19 个 fastutil 接口的 `V` 显式协变，
   规避 TS 5.8 递归方差推断）、设置 beanAliasExclusions/beanMethodProjections、收集 `interfaceClassBindings`
   （emit 且 staticClass 的接口绑定 + `extraDocTypes`）。
2. 种子类 = `ctx.collectedClasses()` + 通过扫描过滤的 adapter 目标类。
3. **声明闭包 do-while 到不动点**：`aliasEligibleClasses = classes − hidden` → `AdapterAliasGenerator.prepare` →
   hostImports `includeReference` → `FunctionalInterfaceAliasGenerator.prepare`（渲染降级进 warnings）→
   `TypeScriptDeclarationClosure.expand`，直到集合不再变化。
4. `prepareClassInheritance()`（冻结 IR、重渲染受继承影响的类缓存）→ `manualReferences.validateGeneratedTypes()`。
5. 产出 `@special/dependencies.json`（`TreeMap` 排序的 unavailable 清单；非空打 `[NEKO-4048]` WARN）。
6. 构建 `PackageTree`（仅 `hasDeclaration || hidden` 的类入树）→ `authored.validateGeneratedImports()` →
   **并行渲染包声明**（用 `ctx.sharedPool()`，否则 `min(cpu,8)`）；任一包任务失败即抛异常硬失败
   （注释点名：吞掉会把残缺输出同步成"成功"）。
7. 依次渲染：事件 → recipe 事件 → 绑定 → side 根 index → `@special` → `@manual`(+references) →
   managed → registry builders → globals。
8. finally `indexFileGenerator.clearCaches()`。

产物布局（`.neko_probe/typescript/` 下）：

| 路径 | 内容 |
|---|---|
| `@package/index.d.ts`、`@package/<pkg>/index.d.ts` | 反射类声明 + import |
| `@side-only/<side>/index.d.ts`、`.../events/index.d.ts`、`.../bindings/index.d.ts` | 各 ScriptType 的事件/绑定全局声明 |
| `@side-only/server/events/recipes/index.d.ts` | recipe builder + `DocumentedRecipes` |
| `@special/index.d.ts`、`@special/types/index.d.ts`、`@special/dependencies.json` | 注册表字面量联合、modId/recipeId 等特殊类型、不可用依赖清单 |
| `@manual/index.d.ts`、`@manual/references.d.ts`、`@manual/globals.d.ts` | 手写声明、显式引用、`probe.add_global` 全局 |
| `@nekojs/managed/<side>/index.d.ts` | managed surface 派生声明 |
| `@registry-builders/index.d.ts`、`@event-builders/index.d.ts` | registry builder 接口与事件依赖命名空间 |

编辑器配置贡献：4 个脚本目录 + `.neko_probe` 根的 jsconfig（`java:*`、`@side-only/<env>`、`@special` 路径别名；
include = 脚本 glob + 各声明目录 `*.d.ts`；typeRoots；`typeAcquisition=false`）；snippets 合并。
`resetEditorConfig` 删 5 个 jsconfig + snippets，不碰共享的 `.vscode/settings.json`。

### 各生成器职责（`backend/typescript/`）

| 类 | 职责与关键规则 |
|---|---|
| `IndexFileGenerator`（613 行） | 包模块声明核心：缓存单次反射的类声明/引用（IR 唯一路径），生成每个 `@package/<pkg>/index.d.ts` 与根 index。import 按包 `TreeMap` + 包内字典序（反射顺序无规范保证）；默认包（无 `.`）类无法模块导入则跳过；别名优先级 = 适配器输入别名 > 枚举字面量别名 > 函数式接口别名 > 回退别名表（COLLECTION_INPUT/HOST_INPUT/Optional/Iterator/Stream/4 个 NON_GENERIC）；隐藏类过滤 import/别名/capture view；改名后 `appendCanonicalExports` 保留 `export type $Canonical = $Renamed` 转发；枚举别名常量序 = `decl.fields` 序，不截断；import 收集仅 SYMBOL 且非同包，数组递归组件防 `[LFoo;` 描述符泄漏；`declaredNames` 传入 `TypeScriptImportNames` 保证 import 不偷走本地声明名 |
| `EventDeclarationGenerator`（227 行） | `EventCatalogEntry` → `@side-only/<side>/events/index.d.ts`：空 module 壳 + `declare global { namespace <group> {...} }` 按 group 分组；payload interface 按 member kind（WRITABLE/READ_ONLY/METHOD）渲染；事件重载区分 `scriptDefined`（`post` + 调用式）、泛型事件填 `<any,...>`、`dispatchable && dispatchKeyType` 追加 `(extra: keyType, handler)` 重载；签名类是**独立于主扫描的依赖根**，闭包阶段再套用排除/hide |
| `BindingDeclarationGenerator`（139 行） | `BindingCatalogEntry` → `@side-only/<side>/bindings/index.d.ts`：`declare global { let X: T }`；typeOverride 优先 → `staticClass ? typeof $X : $X` → `any`；`extraDocTypes()` 交叉 `& typeof $Extra`（DelegatingBinding）；typeOverride 别名去重防悬空 |
| `ManagedApiDeclarationGenerator`（253 行） | managed surface 快照 → `@nekojs/managed/<side>/index.d.ts`，**纯模型渲染不反射**；只渲染 `kind=="global"` 符号（按 qualifiedName 排序），`kind=="member"` 按 owner 分组为 `interface $Owner`；多签名交叉 `(…) => T & (…) => T`；构造签名 `{ new (…): T }`；`JsonInput/NbtInput` 按需注入；varargs → `...name: T[]` |
| `RecipeEventDeclarationGenerator`（475 行） | recipe 命名空间 → recipes 事件声明：每个 schema 类型的 builder 类（链式 setter 返回 `this`）+ `DocumentedRecipes` 嵌套对象（handler 方法先发、schema 方法同名去重）；schema 类型发「命名对象参数 + 位置参数」双形态重载；字段 kind → TS 类型映射（`Platform.recipeFieldKindPackage` 版本差异、注册表别名优先）；`safeParamName`/`safeMethodName` 处理保留字与非法标识符；`capitalize` 必须 `Locale.ROOT`（防 tr 区 `i→İ` 产物漂移）。**现状事实**：`builderClassName` 恒返回 `"$RecipeJsonBuilder"`（与自身注释矛盾） |
| `RegistryBuilderTsRenderer`（82 行） | `RegistryBuilderSurfaceEntry` → TS interface（与 Python 侧同源同构，golden 共用）；按 `builderName` 去重；`renderEventDependencies` 按 `typescriptBuilderNamespace` 分组生成 `type RegistrySugar = ...` + `declare namespace` |
| `JavaTypeScriptProjection`（86 行） | 转换边界上 Java `JavaType` → `ApiTypeRef` 修正：`Object` → `unknown`（Graal 的 Object 可能是原始值/null）；wildcard 取上界；raw 泛型使用点补 `n × any`；ARRAY 递归；`scalarAlternatives` 静态表（标量类沿接口链找 sealed 平台类型，按 `compatibilityKey` 排序保证确定性） |
| `TypeScriptImportNames`（104 行） | 按 Java 身份分配私有 import 局部名：保留名 = 本包已声明符号 + 从 extraImports 文本**词法解析**的标识符（解码 `\uXXXX`、跟踪引号）；优先级 authored > fqn > exportedName；冲突改名 `$NekoImport<name>` 递增；不变量：从不产生重复本地绑定 |
| `TypeScriptDeclarationClosure`（114 行） | 声明级依赖闭包：`pending = TreeSet`（出队字典序）、hidden 跳过、excluded → `unavailable["excluded"]`；authored 替换的 imports 不可用 → `[NEKO-4033]` 硬失败；反射失败 → `unavailable` + `[NEKO-4038]` WARN 继续；`mutated` 类追加编辑后 SYMBOL import；新引用**排序后**入队（跨 JVM 包成员序稳定）；每类每轮至多反射一次 |
| `ManualDeclarationReferences`（96 行） | 解析手写声明的显式类型引用（不解析任意 TS）：产出 `@manual/references.d.ts`；同名别名类型不一致 → `[NEKO-4051]`；引用目标不可用 → `[NEKO-4033]`；渲染成 `import("java:<pkg>").<Name>` 内联形式，`input` 引用走输入放宽渲染 |
| `AuthoredClassDeclarations`（84 行） | 手写替换声明（`ClassDeclarationCatalogEntry`）的选择与依赖校验：active 条目（非 hidden 非 excluded）的 imports 排序后入闭包种子；已生成条目的每个 import 必须有声明否则 `[NEKO-4033]`；`enumAliasType` 只读枚举常量字段造轻量 `TypeDecl` |
| `EventPayloadDeclarations`（`probe/` 根，59 行） | 不反射事件宿主类，把显式 `type_docs` payload 关联解析成 `eventType → EventPayload`；同 eventType 多 builder 合并去重；`builderNames` `distinct().sorted()` |

### 渲染核心与别名生成器（`ir/TypeScript*` + `backend/typescript/*Alias*`）

**协作与共享状态**（`TypeScriptProbeBackend.java:37-45`）：backend 持有**同一个** `TypeAliasRegistry` 实例，
依次注入 `AdapterAliasGenerator`、`FunctionalInterfaceAliasGenerator`、`TypeScriptClassRenderer`、`IndexFileGenerator`。
每轮 `render()`：`aliasRegistry.clear()`（恢复默认表，防上一轮别名泄漏）→ fixpoint 循环
（adapter 两遍 prepare → hostImports 扩闭包 → functional prepare → 扩闭包 → `declarations.expand`）→
`prepareClassInheritance()`（`setClassDeclarations` 冻结编辑后 IR，返回受影响类集合按 `TreeSet` 重渲染）→
包渲染 → finally `clearCaches()`。**枚举输入别名是惰性读取**（`TypeAliasRegistry` 长注释）：
逐类注册会因共享 IR 并行预声明的调度顺序不同导致「参数是否被放宽」随运行抖动，故在查询点反射判定并缓存。

| 类 | 职责与关键规则 |
|---|---|
| `TypeScriptClassRenderer`（1038 行） | 类/接口/枚举块渲染核心。`render` 分派：hidden→`""`；CLASS 有 static 投影 → `renderStaticShadowingClass`（Java static 字段隐藏时发无 extends 的 class + 分离 interface 合并实例面）。类体顺序：doc → `export class $Name<...>` → `extends/implements`（`isHeritageSafe` 过滤：原始关键字、含 `\|`、含 `=>` 者**省略而非失败**——assign_type/modify_type 可把父槽改成 union/回调）→ 构造器 → 静态字段 → 实例字段与 Bean → 静态方法 → 实例方法。interface：extends 同样过滤；有 class value 时追加 `export const $Name: { static 成员 }`（TS interface 只描述实例，Java.type 的静态成员在单独值上）。enum：class 骨架（常量 `static X` + `name/ordinal/toString/values/valueOf`）+ `interface extends parents` 合并实例面。**Bean**：字段有 getter → `get x(): Read; set x(v: Write);`（读可被 getterOverrides 覆盖、写类型取 `beanFieldWriteType`）；getterOverride 只发读属性；Bean 别名让位真实成员（非法标识符/同名冲突/`beanAliasExclusions`）；继承 Bean 属性仅当编辑过的祖先链上已有同型 data property；`projectsBeanMethod`（catalog 方法→属性投影）命中后该方法不再以方法形式发出。**重载**：组内有「带 overloads 且有 inheritedOwner」时只发一次交集声明 `name: Owner["selector"] & {…}`；`@Overload` 手写片段原样拼接（不走 renderSlot、不参与 import 收集）。**参数**：varargs/optional → `?`；构造器参数走 `ConstructorInputTypes.project` + `renderJavaTypeInput`（TS 构造器不能声明自己的类型参数）。**类型渲染**：输入侧优先级 = registeredAlias > scalar alternatives（`Object→unknown` 修正、标量类 `(scalar \| host)`）> functional alias > collection alias > 无参别名 > `java.lang.Character→string` > `$Simple<args>`；输出位保持宿主类型，仅叠加 capture facet（"Keep the concrete return first"）。多 bound 每个加括号；`Comparable<T>` 同型 bound → `(host \| string \| number \| boolean)`；fastutil 协变接口加 `out `（mutated 类除外） |
| `TypeScriptMethodSelectors`（338 行） | 同名 field/method 成员选择：可见声明按 **TreeMap** 排序（种子家族发现与下游声明序）；`fieldConflicts` 家族（无关类的同名字段不得影响本层级）；对继承成员 `specialize` 出替换副本；BFS 向下得 `fieldActive`、向上扩 `unsafe`；`names()` = `[effectiveName]` 或 `[effectiveName, selector]`（selector 形如 `name(java.lang.Foo,java.lang.Bar)`），unsafe 只发 selector；`addBridgeContracts` 仅当**真实编译器 bridge 存在**才补契约；「隐藏的最近声明仍阻断同签名的更远继承」 |
| `TypeScriptCaptureViews`（323 行） | capture 导航视图：`$OptionalView/$StreamView/$ListView/$CollectionView/$SequencedCollectionView/$ListIteratorView` + 每包 `$NekoCapture*Input`；命名先按包预留占用名再按 key 排序分配（冲突加 `$1` 后缀）；仅单类型参数非 hidden 源建 view；按方法名分组，任一成员 `edited()`（overloads/参数改动等）→ **整组跳过交原生继承**；未编辑组参数做 `input()` 投影并**笛卡尔积**展开多签名，可 capture 的返回换 `View<arg>`；`input()`：witness 成员、`Collector.accumulator` 约束形状、`captureInputShape` 双形态 `[host, callable]`（带 `NON_EXECUTABLE` guard）；producer-only SAM 保持普通别名（保留 `Optional.empty()` 等上下文实例化） |
| `TypeScriptCaptureReturns`（137 行） | 返回侧 capture bound 收集（仅 `Optional`/`Stream` 容器）：eligible = 未编辑、非 static、sourceMethod 非空；沿继承递归（泛型实参按位绑定），`sameSignature` 先比反射参数、不等再经 `FunctionalInterfaceResolver` 解析比擦除；**最近声明拥有其签名**（含 hide 与显式编辑）；authored/hidden 无恢复契约 |
| `TypeScriptInheritedMethods`（157 行） | `specialize(receiver, owner, method)`：方法类型变量与接收者重名 → 加数字后缀；owner/receiver 各解析一次配对 `sourceBindings`；复制 MethodDecl 全字段；`slot()` 判 `overridden = 已编辑 \|\| source==null \|\| toRef(source)!=ref`（编辑过的层级实参可故意与 Java 父签名不同） |
| `TypeScriptStaticInheritance`（93 行） | static 字段隐藏投影：仅 CLASS；父链存在同名非 hidden static 字段 → `Projection(methods)`；lineage 只沿 superType 链（不跨 interface）；跳过未编辑的继承副本；hidden 参与去重但不加入（「隐藏声明仍在更远祖先上隐藏同签名」）；依据：「Graal 继承可调用 static 方法，但子类 class value 不继承父 static 字段」 |
| `AdapterAliasGenerator`（272 行） | `$Foo_` 输入别名：`prepare` **两遍**（先登记 `targetType→$Foo_`，再渲染形状）；只对本轮会生成的目标注册（防悬空引用）；形状分派：`SelfValue` 顶层不放宽（否则 `$Foo_ = $Foo_ \| …` 自引用成环）、`Union` 恒加括号、`Registry/Tag/Namespace→RegistryTypes.*`、`Template→模板字符串`、`Raw→原样 ts`；`hostImports()` 按**插入序**快照（`Set.copyOf` 迭代序跨 JVM 会破坏确定性） |
| `FunctionalInterfaceAliasGenerator`（539 行） | SAM 别名：`MAX_EXPANSIONS_PER_INTERFACE=12`；可见类名排序后逐个（确定性）；`Iterable` 跳过（Graal 走 iterator interop）；别名 `$Foo_<Host0, CallbackArg…, CallbackResult>` 三分支 = callable \| `$Foo<Host…>`（`[Symbol.hasInstance]?: never` guard）\| `NoInfer<{ "<samName>": cb }>`；**sealed 接口只保留 host 分支**；`renderInputType` 防递归（同 alias 深度 ≤12，超限回退 host）；`renderJavaTypeInput` 输入方向规则：普通宿主容器**不**放宽不变型实参（转换属于外层参数或回调返回值）；`toRef`：SAM 上类型变量 → `any`、wildcard 按 callbackReturn/Argument 方向取界 |
| `TypeAliasRegistry`（306 行） | 共享别名表：默认表 = 集合别名（`$List/$Collection/$Set/$Iterable/$Iterator/$Map`，Map 的输入类型特殊处理）+ 标量类映射（`String→string`、`Integer→number`…、`Object→unknown`）；视图方法 `withReferences/withTypeVariables/withRawValueReferences`（不改共享状态）；`clear()` 每轮恢复默认；**显式 class alias > functional alias**（`registerFunctionalInterfaceAlias` 条件注册）；`getCollectionAlias` 双轨（hostArgs/inputArgs，实参不能 join 后再按 `, ` 拆）；枚举回退别名 `$Simple_`（内部类 `$Parent$Child_`）惰性缓存 |

## 8. Python 后端

### PythonProbeBackend（`backend/python/PythonProbeBackend.java`，774 行）

- `languageId()="python"`、`name()="builtin"`、`requiresIr()=true`（Python 无旧路径，IR 为空直接抛异常失败）。
- 只消费 `overrides().globals()`（snippets 忽略——**snippets 当前仅 TS 消费**）。
- `renderFiles` 流水线：按包 `TreeMap` 分组（默认包跳过）→ **hidden 类从 `availableFqns` 剔除**
  （引用处降级 `Any`、自身模块渲染空串）→ 构造 `ApiTypeRefPyRenderer`/`PythonClassRenderer` →
  别名阶段（adapter 别名 ∪ 枚举别名 = wideningAliases，供事件 dispatch key 放宽）→
  **先预留各包公开 import/别名名，再分配跨包 helper 名**（确定性关键）→ 依次写文件。

产物布局（`.neko_probe/python/` 下）：

| 路径 | 内容 |
|---|---|
| `nekojs/__init__.pyi` | 全局绑定 + 事件组入口 + add_global 声明（`from nekojs import *` 目标，`__all__` 框定） |
| `nekojs/py.typed`、`nekojs/README.md` | PEP 561 marker、用法说明 |
| `nekojs/_java/<pkg>/__init__.pyi` | 每个 Java 包（含祖先包，`TreeSet` 保证每层有 `__init__.pyi`） |
| `nekojs/_events/<side>/__init__.pyi` | 每个有事件的 ScriptType 一份 |
| `nekojs/_registry_builders/__init__.pyi` | typed Builder 契约（Protocol） |

### 各类职责

| 类 | 职责与关键规则 |
|---|---|
| `PythonClassRenderer`（711 行） | 类/接口/枚举渲染。**静态/实例混名** → `_NekoStatic_<类>_<方法>` Protocol + `_NekoMeta_<类>` metaclass（继承最近有 class-bindings 的已收集祖先，否则 `type`）；**同名字段+方法** → `_NekoMember_` Protocol + `@property` 联合；字段：静态 → `ClassVar[...]`，Bean 字段 → `@property`+setter（写类型 `beanFieldWriteType`），继承字段投影须与最近继承投影比较后才省略；构造器 >1 个时每个加 `@overload`；**同名 def 必须全部 `@overload`**（否则 Pylance reportRedeclaration）；**基类排序**：Python 要求直接子类先于祖先 → 按已收集祖先关系拓扑选择（hidden/缺失不推断），`isBaseSafe` 排除 CALLBACK/UNION/`Any`/`\|` 结果；**Bean 冲突**：getter/setter 与字段/方法冲突则退化为真实 accessor 方法；varargs → `*name: T`、optional → `name: T = ...`；**非 Python 标识符成员整体省略**（不改名）、40 个关键字追加 `_`；docs：无 docs → `: ...`，有 docs → docstring + `...`，`"""`→`'''` |
| `ApiTypeRefPyRenderer`（122 行） | 类型投影：PRIMITIVE → `str/bool/int/float/Any`；TYPE_VARIABLE → `Any`（泛型展平）；ARRAY → `list[…]`；UNION → `A \| B`；SYMBOL 不在 availableFqns → `Any`（防悬空），单实参 java.util 集合/Stream → `list[实参]`；CALLBACK → `<Callable名>[…, Any]` |
| `PythonEventRenderer`（199 行） | 事件 stub：`EventPayloadDeclarations.resolve` 取显式 payload → payload Protocol 类（WRITABLE/`readonly`/METHOD+`@overload`）→ 按 group 分组（保持 catalog 出现序）每组一个 `<Group>Type` 类；事件三形态：scriptDefined（嵌套类 `__call__` + `post`）、dispatch 型（两个 `@staticmethod @overload`）、普通（单 `@staticmethod`）；dispatch key 有适配器别名则用别名放宽输入；**编译期 import TS 侧 `EventDeclarationGenerator`（镜像对象）** |
| `PythonImports`（59 行） | 分配模块局部导入名：撞 reserved → `_NekoImport_<名>`；imports 用 `TreeMap`（输出顺序确定） |
| `PythonEditorConfig`（165 行） | 向**游戏根、nekojs 根、四个脚本目录、游戏目录**各写 `pyrightconfig.json` extraPaths + 同目录 `.vscode/settings.json`（Pylance 只读工作区根配置，双写互为兜底）；嵌套含 `.py` 的目录再各写一份（扫描深度 ≤8、忽略 .git/node_modules/build 等）；`reset` 只删 6 份 pyrightconfig，不碰共享 `.vscode/settings.json` |
| `RegistryBuilderPyRenderer`（67 行） | `class <builderName>(Protocol)`，与 `RegistryBuilderTsRenderer` **消费同一份条目**（golden 共用）；成员名保持 JS 面 verbatim；嵌套 builder 递归 |

- **registry 字面量**：`REGISTRY_LITERAL_LIMIT=512`——空 → `str`；≥512 → `str` + 行尾注释（与 TS 一致避免产物爆炸）；
  否则排序后 `Literal["a", …]`，转义**先反斜杠后引号**（对齐 TS `generateSpecialTypes`）；tag 未采集 → 回退 `str`。
- **`renderInputShape`**：`TemplateValue→str`（Python 无模板字面量类型）、`RawValue→null 跳过`（原始 TS 片段无法表达）、
  `HostValue` 未收集 → null + debug 日志。

## 9. 脚本事件扩展面（`probe/events/`）

- `ProbeEvents`（`events/ProbeEvents.java`）：事件组 `ProbeEvents`，4 条总线，**全部 `ScriptType.SERVER`**
  （probe 命令在服务端线程执行；STARTUP Context 归客户端线程会触发 GraalJS 单线程访问异常）：
  `modifyType`、`assignType`、`addGlobal`、`snippets`。组由 `NekoJSCorePlugin`（`src/` 树）注册。
  **冻结契约**（`ProbeEventsSurfaceGoldenTest`）：成员恰为这 4 条、均 SERVER、非 scriptDefined、非 dispatchable；
  唯一 post 来源是 probe 管线（`ProbeIrBuilder`），不创建通用运行时事件或第二 bus。
- **触发时机**：每次 probe 运行按固定顺序各 post 一次——`assign_type`（IR 构建前收集映射）→ 反射建 IR →
  应用 assign → `modify_type` → `add_global` → `snippets` → 各 backend 渲染；有监听器才 post；
  probe 禁用或 `scan.mode=NONE` 时整体不触发；监听器抛异常 → 记 error + warnings（不中断），
  线程中断则立即中止（不提交半截产物）。
- `ProbeModifyTypeEventJS`：持有本次 probe 全部 `TypeDecl`（fqn → decl）；`hasClass`/`forClass`
  （不在收集范围返回 null，脚本应判空）；类型构造辅助 `type/array/union`——含 `.` 的字符串当 Java FQN（SYMBOL），
  否则当原始类型名；`override(slot, newType)` 保留原 `sourceType` 存档并置 `overridden=true`；
  `collectEditedSymbolFqns` 收集被编辑槽位的 SYMBOL 供 IndexFileGenerator 合并 import（剔同包自导入）。
  文件 import 了 TS 侧 `IndexFileGenerator`（仅 javadoc 提及，属对 TS 子包的编译期耦合）。
- `ClassEditor`（296 行）：链式编辑器，任一操作置 `decl.mutated`（backend 据此只重渲染触及的类），
  匹配到目标的成员另置 `explicitlyEdited=true`（TS 侧区分「显式编辑的继承拷贝」与反射拷贝）。
  类级：`hide/setDoc/renameClass/changeSuper`；方法级：`renameMethod/hideMethod/setMethodDoc/
  changeReturnType/changeParamType(下标或参数名)/renameParam/removeParam/markOptional/addParam/
  addMethod/addStaticMethod`；字段级：`hasField/renameField/hideField/changeFieldType/setFieldDoc`。
  **语义约束**：按名操作作用于所有同名重载；找不到目标静默 no-op（DEBUG 日志，可 `hasMethod/hasField` 预判）；
  可选参数必须居尾（`validateOptionalParamsTrail`，含 varargs，否则编辑期 `IllegalStateException`
  ——异常由事件外层 catch 记录，不中断游戏）；`addMethod` 的 paramSpecs 为 `"type"` 或 `"name:type"`。
- `ProbeAssignTypeEventJS`：`assign(javaFqn, typeDesc)` 收集全局重定向；`applyTo(TypeDecl, map)`
  遍历 super/interfaces/构造器/方法(返回、setterParamType、参数、类型参数 bounds)/字段做 SYMBOL 替换，
  置 `overridden=true` + `d.mutated=true`；**modify_type 显式设置的槽优先，不被 assign 二次覆盖**。
- 数据结构：`ProbeOverrides(globals, snippets)`（record，`empty()`，经 `ProbeContext.overrides()` 传递，永不 null）；
  `GlobalDecl(name, ApiTypeRef)`（语言中性，TS → `declare const`、Python → 顶层注解）；
  `Snippet(name, prefix, body, description)`（VSCode `.code-snippets` 字段，**当前仅 TS 消费**）。
- **写回方式**：事件对象**直接就地修改共享 IR**（无中间 diff 层）；`add_global/snippets` 走收集器
  → `ProbeIrBuilder.fireOverrides` 打包 → `ProbeContext.overrides()`。

## 10. 触发时机与包外集成

### 调用方清单

- **命令**（`src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java:666-700`）：
  `/nekojs probe`（默认 `typescript:builtin`）、`probe all`、`probe list`、`probe reload`、
  `probe reset_config`（重置编辑器配置后立即重跑默认 probe）、`probe enable|disable`、
  `probe <language> [name]`（带补全）；`runProbe` 输出逐 backend 结果摘要（文件数/耗时/输出目录/警告）。
  **三平台各有一份**：NeoForge 根 `src/main`、Fabric `src/fabric/.../FabricNekoJSCommands.java`、
  `versions/1.21.1` 节点；26.x 节点经 stonecutter 复用根源（build 生成副本非手写）。
- **生命周期（无文件监听/reload 自动触发）**：
  1. mod init → `WorkspaceGenerator.setupWorkspace()` → `ProbeCoordinator.ensureConfigFile()`
     ——**只生成 probe.toml，不跑生成**（NeoForge `NekoJSMod:161`、Fabric `NekoJSFabricMod:141`）。
  2. `ServerStarted` → `runStartupProbeIfConfigured()`（`enabled && runAtStartup && mode!=NONE` 才跑，
     失败只记日志；`runAtStartup` 默认 false）——NeoForge `ServerEventListener:56` 两处调用；
     **Fabric 侧未找到调用方**（重写时值得确认的现状缺口）。
  3. `/nekojs probe` 命令 → 静态 `ProbeCoordinator.run` → 实例 `runProbe`（`AtomicBoolean` fail-fast 互斥）。
  - 配置变更（mtime+size 自动重读）**只影响下次运行**，不触发生成。
- **扩展点**：`ProbeBackendsPoint`（`nekojs:probe_backends`，ID 是 observable 契约）收集
  `NekoJSPlugin.registerProbeBackends`，registry-as-accumulator + finisher（`lock()`+`setInstance`），
  内置与第三方同路径；`NekoProbeBuiltinPlugin` 经 `@RegisterNekoJSPlugin` 自注册，
  **Fabric 无注解扫描**——`FabricPluginLoader.BUILTIN_PLUGINS` 显式列出它（唯一注册点）。
- **事件组注册**：`ProbeEvents.GROUP` 由 `src/main/java/com/tkisor/nekojs/core/NekoJSCorePlugin.java:118`
  注册（`:301-306` 另注册 TypeDoc 示例条目）；post 点全部在 `probe` 包内。
- **输入源**：`NekoScriptCatalog.snapshot(...)` 提供 scriptTypes/bindings/events/adapters/recipeNamespaces/
  hostExtensions/snippets/typeDocs/manualDeclarations/classDeclarations/registryBuilderSurfaces/
  registryTypes/modIds/outputLayout/managedApis/legacySurface/beanAliasExclusions/beanMethodProjections
  （`api/catalog/NekoScriptCatalogSnapshot.java`）。
- **包外依赖方**：`WorkspaceGenerator`（ensureConfigFile）、`ProbeBackendsPoint`/`NekoBuiltinPointsPlugin`、
  `NekoJSPlugin` 钩子、`PluginHookPairingTest`/`NekoPluginExtensionPointTest` 配对断言；
  `AgentTemplateGenerator` 唯一调用方是 `ProbeExternalArtifacts.DEFAULT`；
  **`common-api-processor` 对 probe 零引用**；`probe2` 目前无任何包外引用（空骨架）。
- **跨源根注意**：`MinecraftTypeDocsPlugin` 与 3 个 probe 测试（`MinecraftTypeDocsPluginTest`、
  `NeoForgeManualTypeReferencesTest`、`SectionPosDeclarationProjectionTest`）住在**根 src 树**的
  `com.tkisor.nekojs.probe` 包下——重写 scope 不能只看 `common` 源根。
- **规范源约束**（架构层面）：`NormativeApiContract`（`api/contract/`）是唯一规范源，
  manifest/Probe/declaration 是派生或观测物——重写不得制造第二规范源
  （`docs/architecture-refactor/implementation-tickets/09-managed-surface.md`）。

## 11. 产物落点与测试 / golden 契约

### 运行时产物（游戏目录，不入 git）

| 落点 | 决定方 |
|---|---|
| `<gameDir>/.neko_probe/`（baseDir 默认 `.neko_probe`） | `ProbeConfig.defaultConfig()` + `NekoJSPaths` |
| `<baseDir>/<languageId>/`（可被 `[languages.<id>].outputDir` 覆盖） | `ProbeBackend.outputDir` 默认实现 |
| TS 内部布局 `@package/**`、`@side-only/**`、`@special/**`、`@manual/**`、`@nekojs/managed/**`、`@registry-builders`、`@event-builders` | `TypeScriptProbeBackend.render` |
| Python 布局 `nekojs/{__init__.pyi, py.typed, README.md, _java/**, _events/**, _registry_builders/**}` | `PythonProbeBackend.renderFiles` |
| 各脚本目录 `jsconfig.json`（WorkspaceGenerator 只写缺失）、`.neko_probe/jsconfig.json`、`.vscode/nekojs.code-snippets`、`pyrightconfig.json`（root/game/四脚本根 + 嵌套 `.py` 目录）、`.vscode/settings.json` 合并键 | 每次 probe 后 `FileEditorConfigContributor` 幂等合并 |
| `<baseDir 父级>/.github/agents/*.agent.md`、`nekojs/config/probe.toml`、`README.txt` 中的 probe 说明 | `ProbeExternalArtifacts` / `ProbeConfigLoader` autosave / `WorkspaceGenerator` |

### git 跟踪的 golden（重写的行为基线）

- `common/src/test/resources/nekojs/probe/`：`legacy-tree/**`（约 50 个 `index.d.ts`）、
  `legacy-bindings.expected.d.ts`、`legacy-events.expected.d.ts`、`probe-events.expected.d.ts`。
- `common/src/test/probe-ts/`：`generated/{index,jsx-runtime}.d.ts` + 消费方
  `managed-api-usage.ts`、`community-probe-usage.ts`、`jsx-primitive-props.tsx` + 两个 tsconfig。
- `common/src/test/resources/nekojs/dynamic/`：dynamic registry 事件/builder golden。
- 根树 `src/test/resources/golden/`：`events-declared/<node>.<side>-events.d.ts`（15 个）、
  `registry/startup-builders*.d.ts`、`query/*.d.txt`。
- `common/build/probe-ts-*`、`build/community-probe-types` 是**不提交**的测试中间产物（`.gitignore` `**/build/`）。

### 测试契约（`common/src/test/.../probe/` 共 78 个测试类，按主题）

| 组 | 代表测试 | 守护内容 |
|---|---|---|
| A golden 对比 | `ProbeOutputCompatibilityTest`、`LegacyProbeTreeTest`、`LegacyProbeCompatibilityTest`、`ProbeTypeScriptFixtureWriterTest`、`ProbeEventsSurfaceGoldenTest`、`DynamicRegistryEventsDeclarationGoldenTest`、`JsxRuntimeProbeDeclarationGoldenTest`、`TypeScriptNoopIrGoldenTest` | 产物与录制基线逐字一致、无多余文件（`LegacyProbeTreeTest` 额外断言 golden 外仅允许 `@nekojs/managed/` 前缀）、事件面冻结；`TypeScriptNoopIrGoldenTest` C1 = 未编辑 IR 与旧 ClassDeclGenerator 路径**逐字节一致** |
| B 协调器硬化 | `ProbeCoordinatorHardeningTest`（7 条失败路径：并发互斥、同 outputDir 跳过、坏 backend 隔离、editor-config 异常只进 warnings、毒丸 IR 时旧输出完整保留、`.staging/.old` 清理、assign 先于 modify）、`ProbeCoordinatorInstanceTest`、`ProbeBackendRenderTest`、`ProbeOutputCommitterTest` | render 纯内存不触盘、失败保留旧输出、路径越界拒绝 |
| C 配置 | `ProbeConfigTest`、`ProbeScanModeTest`、`FileEditorConfigContributorTest/MergeTest`、`TypeScriptProbeBackendEditorConfigTest` | 默认白名单逐字复现旧行为、`re:` 正则、SMART/FULL/NONE、probe 管理键替换且用户键保留 |
| D 注册表/扩展点 | `ProbeBackendRegistryTest`、`NekoProbeBuiltinPluginTest` | priority、同键 lock 冲突 fail-fast、两 builtin 注册 |
| E 事件面 | `ProbeEventsSurfaceGoldenTest`、`events/ProbePhase5EventsTest`、`events/ModifyTypeEditorTest`、`TypeScriptEventImportTest` | 4 成员冻结、编辑操作、payload import 冲突 |
| F 捕获视图 | `ProbeCompleteCaptureViewTest`、`ProbeCaptureReturnContractTest`、`ProbeStreamCaptureReturnTest`、`ProbeWildcardOptionalCaptureTest`、`ProbeWildcardCollectionTest`、`ProbeConstableValueProjectionTest` | 生成 fixture 后由严格 tsc 消费 |
| G TS 投影 | `ir/TypeScript*` 全套、`ir/TypeReflector*Test`、`TypeScriptClassBoundsTest`、`TypeScriptMethodBoundsTest`、`AdapterAliasGeneratorTest`、`FunctionalInterfaceAliasGeneratorTest` 等 | 泛型边界、重载、Bean、bridge 过滤、JS 名重映射与 Graal remapper 一致 |
| H Python | `PythonProbeBackendIntegrationTest`、`PythonRendererTest`、`PythonBeanMemberCollisionTest`、`PythonFieldMethodCollisionTest`、`PythonDeclarationAttributionTest`、`PythonDeclarationDeterminismParityTest`（两遍逐字节一致）、`RegistryBuilderDeclarationParityTest`（TS/Python parity） | 模块组织、碰撞处理、确定性 |
| I 收集/可用性 | `ProbeDeclarationCollectionTest`、`ProbeUnavailableTypeTest`（TypeNotPresent、OOM 上抛） | BFS 种子、过滤、失败语义 |

### npm 严格消费链与 CI 顺序

- `npm run test:probe-types`（`package.json:5`，typescript 5.8.3）= ① `tsc -p common/src/test/probe-ts/tsconfig.json --noEmit`
  （strict、`skipLibCheck:false`，消费**提交的** golden）→ ② `tsconfig.community.json`（`java:* → build/community-probe-types/@package/*`）
  → ③ 约 30 个 `tsc -p common/build/probe-ts-*/tsconfig.json` 子脚本（消费 **Gradle 测试期间写出**的 fixture）。
  **顺序契约：先跑 `:common:test` 产出 fixture，再跑 npm 链**。
- CI（`.github/workflows/ci-build.yml:134`）：`npm ci` → `:common:check :common-api-processor:test` →
  `guardLint` → `nbtSmokeTest` → `npm run test:probe-types` → 五节点 `build`。
  `docs/agents/coding.md:144` 把该链列为 Script API/Probe 变更的验证项（typecheck ≠ 运行时行为）。

### 显式再生成（REGENERATE）流程

- 入口：`./gradlew :common:regenerateGoldens`（`common/build.gradle:173-184`，只含
  `com.tkisor.nekojs.probe.*`，设系统属性 `nekojs.golden.regenerate=true`）。
- 机制：golden 测试检测开关 → 实际产物写回 `src/test/resources` 源树
  （`ProbeGoldenSupport.resourceDir` 做 build→src 映射，否则写副本会被 processTestResources 覆盖）→
  `Assumptions.assumeTrue(false)` 跳过断言；**普通运行只读**。
- 流程与红线见 `docs/architecture-refactor/baseline/2026-09-12-managed-surface/REGENERATE.md`：
  regenerate 后必须 `npm run test:probe-types`；逐文件审阅旧新 diff 并留痕；
  **手工编辑基线文件（而非修输入再 regenerate）视为无效变更**；根树 `golden/query`、`golden/registry`
  暂不支持开关，走手工比对（已登记债）。

## 12. 隐式契约与不变量汇总（重写红线）

1. **确定性输出（跨 JVM 字节级可复现）**——任何新增遍历都要选有序容器：
   反射集合排序（FQN 序、`methodKey` 含 varargs `[]`/optional `?` 标志）、import 按包 `TreeMap` + 包内字典序、
   闭包 `pending=TreeSet`、`hostImports` 插入序快照（`Set.copyOf` 序跨 JVM 抖动）、
   枚举别名**惰性**注册（规避并行调度顺序）、`capitalize`/属性名大小写用 `Locale.ROOT`（防 tr 区漂移）、
   别名/helper 名分配顺序固定（先预留公开名再分配跨包 helper）；事件组/成员保持 catalog 出现序。
   验证：`ProbeOutputCompatibilityTest.repeatedGenerationProducesIdenticalFileHashes`、
   `PythonDeclarationDeterminismParityTest`、`TypeScriptClassRendererTest` 两次渲染一致。
2. **固定顺序契约**：`assign_type` 先于 `modify_type`（modify 显式编辑不被 assign 二次覆盖）；
   IR 顺序 = BFS 收集序（并行反射按原索引汇总）；事件在 map 建完后串行触发；
   backend 间串行、backend 内并行，**整次运行共享一个线程池**（`min(cores,8)`）。
3. **失败语义**：render 不触盘，渲染失败旧输出完整保留；中断不可吞（恢复标志并中止，不提交半截产物）；
   VM 错误上抛；单类反射/扫描失败 → `[NEKO-4029]` warning + 省略该类（其余继续）；
   硬失败不降级：authored/manual 依赖不可用 `[NEKO-4033]`、loader 中断 `[NEKO-4039]`、
   包渲染任务失败（吞掉会把残缺输出同步成"成功"）；编辑期校验（可选参数居尾）抛异常优于产出非法声明。
4. **双轨渲染**：`overridden==false && sourceType!=null` → TS 走旧 `TypeConverter` 路径（零回归）；
   `overridden` 或合成槽 → 走 `ref`；**Python 恒渲染 `ref`**；`TypeParam.bounds()` 编辑后不复活次要上界。
5. **单一渲染路径**：类声明与 import 只能来自 `TypeReflector → TypeDecl → renderer`；
   `ClassDeclarationCatalogEntry` 是唯一允许绕过 IR 的 authored 路径；重写不得重新引入直接反射渲染。
6. **输入/输出方向不变量**：输入位（参数、构造器、setter 写类型）应用输入别名（adapter/SAM/集合放宽）；
   返回位保持宿主类型，仅叠加 capture facet；普通宿主容器不放宽不变型实参。
7. **hidden/mutated/explicitlyEdited 语义**：hidden 类不渲染、不发 import/别名、闭包跳过（但 TS 仍进 PackageTree、
   Python 从 availableFqns 剔除降级 Any）；mutated 决定重渲染与 import 合并；explicitlyEdited 区分继承副本编辑；
   父查找永不越过 hidden/authored 去反射。
8. **命名冲突处理**：`TypeScriptImportNames`/`PythonImports` 撞名改 `$NekoImport/_NekoImport` 前缀递增，
   **本地声明名永不被 import 偷走**；view/别名冲突加 `$1` 后缀；改名后保留 `$Canonical` 转发；
   非法标识符：TS JSON 加引号 / Python 成员整体省略、关键字加 `_`。
9. **跨层字符串与公共契约**：`("typescript","builtin")`、`("python","builtin")` 是三平台命令的字符串契约；
   扩展点 ID `nekojs:probe_backends`、`NekoJSPlugin.registerProbeBackends` 钩子、
   `ProbeCoordinator` 静态 facade 签名、`ProbeBackend` 的 render/generate 接口契约、
   `.neko_probe` 布局（被 jsconfig paths、agent 模板、README 共同引用）、
   `ProbeEvents.GROUP` 四成员冻结——均是包外依赖的公开面。
10. **golden 红线**：普通测试永不写 golden；基线变更必须走 `regenerateGoldens` + 旧新 diff 审阅留痕；
    手工编辑基线无效；`:common:check`（含 isolation）不能被 `:common:test` 替代。
11. **性能与生命周期**：probe 有性能基线实践（`docs/architecture-refactor` ticket 02/37 的采样与门槛），
    重写需对照旧态；`runProbe` 互斥 fail-fast、backend 实例（注册表单例）携带每轮清理的可变渲染缓存
    ——并发运行会互相破坏，是互斥存在的原因。
