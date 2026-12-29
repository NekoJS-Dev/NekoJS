<!-- arch-grower：本文件由 .arch/records.json 生成，请勿手改；用 arch verify / open / rescope / legacy 等命令维护 -->
# 已验证现实事实与硬约束 (Ground Truth)

## 作用域 · global

- [GT-01] common/ (including com.tkisor.nekojs.api.*) has zero Minecraft or mod-loader dependencies while explicitly allowing Graal imports. -> 架构约束：Never import net.minecraft, net.minecraftforge, net.neoforged, net.fabricmc, or com.mojang in common/; verified by :common:checkCommonIsolation, guardLint, and CommonIsolationPrefixAgreementTest.
  - 来源：common/build.gradle#L154-L201 · 日期：2026-11-30
- [GT-27] Stage Wave 3 refactor complete: lifted AbstractTaggedGateBuilder + StageGateSupport, switched StageBucket/StageStore/ClientStageMirror hot-path reads to lock-free volatile Snapshots with off-lock per-UUID player persistence loading and locked bucket publish/full-snapshot capture, switched StageGateEnforcer to single-pass denied*Rule lookups, decomposed StageRuntime into 5 package-private collaborators (StageResourceReloadCoordinator, StageRegionGuard, PeriodicStageEnforcer, StageFeedbackThrottler, StageNotificationSender), consolidated NeoForge/Fabric JEI sync into JeiStageVisibilityCoordinator, collapsed 3 1.21.1 loot/mining mixin duplicates into src/main with Stonecutter guards, and fixed Fabric drop-denial item loss, 1.21.1 FontSet leak, unregistered registry key NPEs, and TYPE_FULL atomic gate decode. -> 架构约束：Keep StageWireProtocol TYPE_FULL decoding gates before mutating ClientStageMirror; guard BuiltInRegistries.*.getKey() for null in MinecraftStageRegistryAccess and JeiStageVisibilityCoordinator; hold StageStore.lock when publishing loaded player buckets or capturing paired player+server snapshots; gate allowInteractEntity in Fabric ServerGamePacketListenerMixin before posting script events.
  - 来源：Wave 3 Stage 5x dev-inherit + 5x 1:1 dsh-sol-xhigh ACP review + full Gradle/guardLint/probe-types verification · 日期：2026-12-11 · 取代：GT-26

## 作用域 · core_hub

- [GT-02] NekoRuntimeRoot is the sole runtime owner with no static global getter; ordinary reload switches script generations without rebuilding NekoPluginRuntime. -> 架构约束：Keep root-owned resources (PluginRuntime, shared Engine, module cache, state stores) separate from generation-owned Contexts/listeners; route SERVER/CLIENT/TEST reloads through transactional candidate preflight and owner-thread commit.
  - 来源：common/src/main/java/com/tkisor/nekojs/core/lifecycle/NekoRuntimeRoot.java · 日期：2026-11-30

## 作用域 · plugin_runtime

- [GT-03] NekoBuiltinPointsPlugin registers 15 built-in Extension Points collected in Kahn topological order before sealing NekoPluginRuntime. -> 架构约束：Every new collection hook on NekoJSPlugin must pair with a Point in NekoBuiltinPointsPlugin and pass PluginHookPairingTest; direct lifecycle hooks remain separate from collection channels.
  - 来源：common/src/main/java/com/tkisor/nekojs/core/plugin/NekoBuiltinPointsPlugin.java · 日期：2026-11-30
- [GT-14] Removed unused third-party registerApiSurface hook, dead api/capability/* provider resolver (keeping CapabilityStatus), dead api/module/*, dead api/contract/* (extracting live ContractEvent), empty FrozenApiRegistry.moduleExports, and LegacySurfaceAdapter; fixed JsApiSurfaceResolver to filter ApiContribution.scriptTypes per EnvironmentKey and prune orphaned global members. -> 架构约束：Managed API Surface is core-only (CoreManagedApiBootstrap -> JsApiSurfaceResolver -> FrozenApiRegistry -> ScriptEnvironmentFactory/Probe); third-party plugins publish modules via BindingRegistry/EventGroup (ApiModuleInstaller) and custom Java channels via NekoExtensionPoint.
  - 来源：待办项 OI-08 · 日期：2026-12-07
- [GT-15] All production sources under com.tkisor.nekojs.api.** (common, shared src, fabric, and versions/*/src/main) have zero non-comment references to com.tkisor.nekojs.core.*, enforced permanently by guardLint Rule 11 and PluginHookPairingTest FQN checks. -> 架构约束：Never import or FQN-reference com.tkisor.nekojs.core.* from any com.tkisor.nekojs.api.** main source; plugin hooks on NekoJSPlugin must expose pure api.* contracts such as ScriptCompilerRegistrar.
  - 来源：stonecutter.gradle.kts#guardLint-Rule-11 · 日期：2026-12-07
- [GT-32] CoreManagedApiBootstrap supplies the managed API. JsApiSurfaceResolver filters contributions by script type and prunes orphaned global members for each EnvironmentKey. NekoScriptCatalog exposes read-only observations. -> 架构约束：Validate symbol and signature type closure and legacy global collisions before freezing each environment. Keep catalog snapshots downstream of the runtime.
  - 来源：common/src/main/java/com/tkisor/nekojs/core/api/JsApiSurfaceResolver.java#L54 · 日期：2026-12-12 · 取代：GT-09

## 作用域 · script_engine_sandbox

- [GT-04] NekoSharedHostAccess uses HostAccess.ALL for semi-trusted scripts; ClassFilter only gates class lookup, and SandboxPolicy protects nekojs/config/ and gameDir write bounds. -> 架构约束：Never treat ClassFilter as an object-capability sandbox; preserve SandboxPolicy write bans on nekojs/config/ and keep virtual/prepared module sources read-only.
  - 来源：common/src/main/java/com/tkisor/nekojs/core/NekoSharedHostAccess.java · 日期：2026-11-30

## 作用域 · events_gameplay_recipes

- [GT-06] EventGroups freeze after bootstrap and publish stable (88 events across 9 groups) and versioned views over the same underlying bus; RecipeManagerMixin replays script edits from cached raw JSON. -> 架构约束：Keep event groups out of automatic globals (import via nekojs:event/stable or nekojs:event/versioned), keep filtering distinct from native cancellation, and always replay recipes from immutable source JSON copies.
  - 来源：common/src/main/java/com/tkisor/nekojs/api/event/EventPublication.java · 日期：2026-11-30
- [GT-10] Item/block modifications and client post-effects are collected as inert generation-scoped declarations, preflighted without side effects, and applied from NekoJS-owned baselines at commit. -> 架构约束：Never mutate live items, blocks, or shader managers during collection or preflight; restore only NekoJS-owned baselines before applying the committed declaration sequence.
  - 来源：common/src/main/java/com/tkisor/nekojs/core/modification/ModificationCandidatePlan.java · 日期：2026-11-30

## 作用域 · client_ui_rendering

- [GT-07] JSX client screens belong to a CLIENT script generation; candidate roots stay hidden until commit, host-tree updates are transactional, and textures are capped at 16 MiB / 8192px / 16M pixels. -> 架构约束：Run UI mutations and texture uploads only on the client owner thread (or explicit enqueue); never expose uncommitted candidate screens or live guest handles through UiInspector.
  - 来源：src/main/java/com/tkisor/nekojs/client/ui/JsxHostAdapter.java · 日期：2026-11-30

## 作用域 · sync_persistence_mixin

- [GT-08] PackSyncClient verifies hashes, trust signatures, counts, and byte limits before staging synced packs; PDataSyncService maintains a revisioned read-only client mirror; NbtFileStore and StagePersistence fail closed. -> 架构约束：Never bypass pack trust/rollback staging, never accept stale PData revisions, and never silently treat corrupt persistence files or failed atomic writes as empty defaults.
  - 来源：common/src/main/java/com/tkisor/nekojs/core/pack/sync/PackSyncClient.java · 日期：2026-11-30
- [GT-12] ClientData sync is strictly S2C (key <= 256 chars, JSON <= 32,768 chars, last-write-wins, JsonNull occupies key slot) and updates common ClientDataStore.SHARED on the client main thread. -> 架构约束：Keep ClientData storage and read bindings in common/ free of Minecraft types; drop malformed JSON without throwing across the network thread and clear state on world exit.
  - 来源：common/src/main/java/com/tkisor/nekojs/wrapper/clientdata/ClientDataStore.java · 日期：2026-11-30
- [GT-23] MixinJS ABI 3 (carrier FORMAT 4) completes pure SpongePowered Mixin coverage across all 9 NeoForge/Fabric nodes (including 26.4.0 and 26.4.0-fabric): INJECT (HEAD, TAIL, RETURN+ordinal, INVOKE+shift, FIELD+opcode+shift, <init> constructors, @Mixin priority), MODIFY_ARG (HEAD @ModifyVariable / INVOKE @ModifyArg), MODIFY_CONSTANT (@ModifyConstant int/long/float/double/String), and REDIRECT (@Redirect on INVOKEVIRTUAL/INVOKEINTERFACE/INVOKESTATIC with automatic original-call fallback when disabled or unchanged). -> 架构约束：Keep REDIRECT restricted to INVOKEVIRTUAL/INVOKEINTERFACE/INVOKESTATIC (reject INVOKESPECIAL and <init> calls), reject HEAD on <init> constructors, and validate every INVOKE/FIELD/RETURN-ordinal/CONSTANT hook against target bytecode before carrier generation.
  - 来源：common/src/main/java/com/tkisor/nekojs/core/mixin/MixinPlan.java · 日期：2026-12-11 · 取代：GT-21

## 作用域 · platform_version_tree

- [GT-13] Closed as NeoForge-only: Fabric API 0.155.2+26.1.2 and 0.159.0+26.2 provide no native fluid registration/FluidType API (only Transfer FluidVariantAttributes and client FluidRenderingRegistry over vanilla FlowingFluid). Per user architectural decision, Fabric will not emulate FluidBuilder. -> 架构约束：Keep FluidBuilder NeoForge-only unless Fabric introduces a native fluid registration API; do not fabricate a custom vanilla FlowingFluid wrapper on Fabric.
  - 来源：待办项 OI-10 · 日期：2026-12-03
- [GT-22] Stonecutter 0.9.7 (Gradle 9.8.2 + Fabric Loom 1.19.7) builds 9 nodes (NeoForge 1.21.1/26.1.2/26.2.0/26.3.0/26.4.0 and Fabric 26.1.2-fabric/26.2.0-fabric/26.3.0-fabric/26.4.0-fabric) from one tree, with src/fabric raw and versions/<node> taking override precedence. -> 架构约束：Use IPlatform and ServiceLoader compat facades (McPlatformCompat/McClientCompat/McVersionCompat) or node overrides instead of inline version guards; never load McClientCompat on a dedicated server.
  - 来源：settings.gradle.kts#L28-L45 · 日期：2026-12-11 · 取代：GT-05

## 作用域 · platform_facades, neoforge_nodes, fabric_nodes

- [GT-18] Consolidated 16 duplicated per-version Fabric tests into src/fabric/test/java (-2,367 LOC) and added NeoForge 26.3.0 (26.3.0.119, ModDevGradle 2.0.150) + Fabric 26.3.0-fabric (Loader 0.20.1, Fabric API 0.169.0+26.3, JEI 31.25.0.136) for a 7-node matrix. Eliminated all org.lwjgl.glfw imports from 26.x shared src/main & src/test via InputConstants + McClientCompat (SDL3 scancodes, KeyEvent#shortcutKey() for layout-independent Ctrl/Cmd+A/C/V/X, SDL3 modifier masks, TextInputManager lifecycle), adapted Blaze3D->RenderPearl, ShaderManager PipelineCache.<init> @ModifyArg, Enderman rename, BlockTransformer tool modification, DataComponents.COOKING_FUEL/COMPOSTABLE, and 26.3 datapack recipe/loot/trade registries. -> 架构约束：Keep 26.x shared src/main and src/test free of org.lwjgl.glfw imports (route modifiers, keyName, shortcutKey, and TextInputManager through McClientCompat + InputConstants); keep shared Fabric tests in src/fabric/test/java rather than per-version copies; do not use @ModifyArg on NEW injection points (target <init> INVOKE instead).
  - 来源：Stage 1 commit 95228d35 + MC 26.3.0 port; 7-node :build + :common:check + guardLint + npm run test:probe-types + test:probe-native-jsx + verify-active-node-sources.py · 日期：2026-12-10
- [GT-24] Added MC 26.4 nodes (NeoForge 26.4.0.16-beta, Fabric API 0.169.3+26.4, JEI 32.2.0.2) on Gradle 9.8.2 + Fabric Loom 1.19.7, expanding the matrix to 9 nodes: adapted AddressArgument to SerializableArgument, isolated raw unpreprocessed src/fabric via FabricArgumentTypes/FabricClientHooks/FabricEntityRendererRegistration, adopted RenderPassLayouts, ExternalTextureProvider, and Permissions.COMMANDS_*, unified fluids without FluidType on 26.4, and updated VillagerTradeDomainOwner to ReferenceSets. -> 架构约束：Keep raw unpreprocessed src/fabric isolated from 26.4 API changes through FabricArgumentTypes, FabricClientHooks, and FabricEntityRendererRegistration; use SerializableArgument for AddressArgument, RenderPassLayouts/ExternalTextureProvider/Permissions.COMMANDS_* on 26.4, unified fluids without FluidType on 26.4, and ReferenceSets in VillagerTradeDomainOwner.
  - 来源：9-node :check + :common:check + :guardLint + nekojs-ci-gates.py + probe-types · 日期：2026-12-11

## 作用域 · fabric_nodes

- [GT-19] MC 26.3 changed several Mixin targets on Fabric/shared nodes: removed Player#drop(ItemStack,boolean) in favor of ServerPlayer/LivingEntity#drop(ItemStack,boolean,Prediction) (death drops bypass drop via Inventory#dropAll->createItemStackToDrop), replaced FarmlandBlock.turnToDirt with instance method turnToBaseBlock, changed LavaFluid#spreadTo from LevelAccessor#setBlock to setBlockAndUpdate, split ServerGamePacketListenerImpl#handleMovePlayer position checks into handlePlayerPositionChange(DDDFFZZ)V, and changed NaturalSpawner#spawnMobsForChunkGeneration param 2 from Holder to BlockPos. Fixed in commit c1166c51 and verified green on GitHub Actions run #48559643466 (all 3 Fabric runtime smokes passed). -> 架构约束：Keep 26.3.0-fabric overrides for MixinServerPlayerItemDrop, MixinLivingEntityItemToss, MixinFarmlandBlock, and MixinLavaFluid (and omit MixinPlayerItemToss from versions/26.3.0-fabric nekojs-fabric.mixins.json); guard MixinRegionMovementStageGate with //? if >=26.3 for handlePlayerPositionChange; target NaturalSpawner#spawnMobsForChunkGeneration by name without descriptor.
  - 来源：commit c1166c51 + CI run #48559643466 · 日期：2026-12-10

## 作用域 · platform_version_tree, client_ui_rendering

- [GT-28] On all nine CI #210 loader/version pairs, the same unmodified JAR ran a dedicated server and a Linux offscreen client. ClientUI.region handled input and returned framebuffer pixels before and after a client script reload on both loaders. -> 架构约束：Keep the shared JSX host client-only. A mounted region must support input and pixel capture through the version adapter and reject input after disposal.
  - 来源：docs/verification/ci-210.md#graphical-client · 日期：2026-12-14

## 作用域 · modification_and_tags, script_network_pack_sync

- [GT-29] An integrated server and its client share registry objects. Replaying a committed block change on the local client captured an already modified value as the restoration baseline. -> 架构约束：The integrated server owns the shared baseline. Suppress only the duplicate internal modification replay on memory connections; retain normal script messages and updates to remote clients.
  - 来源：docs/verification/ci-210-follow-up.md#tags-and-block-properties · 日期：2026-12-14

## 作用域 · neoforge_nodes, core_hub_out

- [GT-30] NeoForge loads CLIENT scripts early for key registration. Repeating execution in the initial resource pass ran top-level code twice on 26.4 even though only one key was registered. -> 架构约束：Reuse a successful early load for initial resource generation. Preserve asset and language generation and keep later resource and explicit client reloads effective.
  - 来源：docs/verification/ci-210-follow-up.md#client-startup · 日期：2026-12-14

## 作用域 · script_network_pack_sync, datagen_and_packs

- [GT-31] Across four Fabric 26.4 script-only loopback sessions per build, skipping eight empty resource reloads reduced median voluntary logout to an enabled Back button from 6,882 ms to 110 ms. A separate offline client retained the last good translations after a language listener failed. -> 架构约束：Skip a connection reload only when both previous and current client assets are provably empty. Reload nonempty or uncertain layers normally. Preserve both language outputs on listener failure; retire keys only after successful collection.
  - 来源：docs/verification/fabric-empty-resource-refresh.md · 日期：2026-12-14

## 作用域 · registry_content_resources

- [GT-33] The managed provider resolver was removed. Native startup registration uses NeoForge capability plans or Fabric API lookups. Platform capability flags describe feature availability separately. -> 架构约束：Validate native targets and reject duplicate providers for the same target and capability within a registration batch before committing it.
  - 来源：src/main/java/com/tkisor/nekojs/wrapper/event/registry/CapabilityRegistrationPlan.java#L53, src/fabric/java/com/tkisor/nekojs/wrapper/event/registry/CapabilityRegistryEventJS.java#L72 · 日期：2026-12-12 · 取代：GT-11

## 作用域 · nbt_and_type_adapters

- [GT-34] Both NeoForge and Fabric provide binary NBT I/O via MinecraftNbtBinaryCodec. Portable NbtValue excludes native Minecraft types and long arrays. -> 架构约束：Require finite floats and doubles and homogeneous lists. Enforce NbtBinaryLimits when bridging native binary NBT.
  - 来源：common/src/main/java/com/tkisor/nekojs/api/data/NbtValue.java#L19, src/main/java/com/tkisor/nekojs/platform/nbt/MinecraftNbtBinaryCodec.java, src/fabric/java/com/tkisor/nekojs/platform/FabricPlatform.java#L154 · 日期：2026-12-12

## 作用域 · node_compat_shims, probe_type_generator, extension_point_bootstrap

- [GT-37] Bundled and external script modules are registered through the same plugin hook. The selected frontend describes the authored source once. The public contracts supply Probe, cross-language constructor binding, aliases and re-exports. A runtime test checks all bundled exports against those contracts and a consumer type-checks them. -> 架构约束：Keep declarations with module source. Generate TypeScript and Python from immutable contracts without running guest code. Do not restore a separate Node file list, a parallel declaration registry or checked-in declaration copies. Preserve plugin type traversal, lexical type scopes and declaration origins.
  - 来源：common/src/test/java/com/tkisor/nekojs/core/compiler/ScriptModuleContractTest.java, common/src/test/java/com/tkisor/nekojs/probe/ScriptModuleProbeTest.java, common/src/test/probe-ts/module-contracts.ts · 日期：2026-12-29 · 取代：GT-17

## 作用域 · script_compilers, module_pipeline, node_compat_shims

- [GT-38] Bundled and external frontends register on one empty registry. User files and development MixinJS declarations use per-extension engine settings. Each packaged module, bootstrap or UI resource independently binds a frontend after registration freezes. Public routes are locked before the first bootstrap. Declared dependencies and static imports determine installation order. -> 架构约束：Reject invalid or missing frontend IDs before startup. Keep the public module registry independent of Node initialization and guest values local to each context. Only REUSABLE providers can share transforms across generations. Keep generation-specific preflight, one compilation path per dialect, exact source coordinates, one VLQ codec and stable code and maps across type warning policies.
  - 来源：common/src/test/java/com/tkisor/nekojs/core/plugin/LanguageFrontendPluginTest.java, common/src/test/java/com/tkisor/nekojs/core/module/CompilerHostTest.java, common/src/test/java/com/tkisor/nekojs/core/module/ScriptModuleCatalogTest.java · 日期：2026-12-29 · 取代：GT-36

## 已被取代（focus / export-task 默认不展示）

- [GT-05] Stonecutter 0.9.7 builds 5 nodes (NeoForge 1.21.1/26.1.2/26.2.0 and Fabric 26.1.2/26.2.0) from one tree, with src/fabric raw and versions/<node> taking override precedence. -> 架构约束：Use IPlatform and ServiceLoader compat facades (McPlatformCompat/McClientCompat/McVersionCompat) or node overrides instead of inline version guards; never load McClientCompat on a dedicated server.
  - 作用域：platform_version_tree · 由 GT-22 取代
- [GT-09] Managed API contributions via registerApiSurface must match the owning plugin's verified contract and identity; NekoScriptCatalog is a read-only observation snapshot, not the normative contract. -> 架构约束：Validate symbol/type closure and legacy-global collisions in JsApiSurfaceResolver before freezing per-environment registries; never treat catalog snapshots as mutable runtime truth.
  - 作用域：plugin_runtime · 由 GT-32 取代
- [GT-11] CapabilityResolver enforces a single eligible provider per environment (zero -> unavailable, >1 -> failure); portable NbtValue excludes native Minecraft types and long arrays with finite floats/doubles and homogeneous lists. -> 架构约束：Validate environment containment and provider uniqueness before activating capabilities; bound native NBT binary codecs with NbtBinaryLimits.
  - 作用域：registry_content_resources · 由 GT-33 取代
- [GT-16] Compiler pipeline flattened to single IScriptCompiler track (27 hollow Lexer/Parser/Lowering/IR shell classes removed); CJS mode skips NekoEsmParser for all languages (.js/.cjs/.ts/.jsx/.tsx/custom); SourceMap/VLQ unified in SourceMapVlq with O(N) Emitter & composeRewrittenSourceMap; NekoSourceLexerBase upgraded to O(1) 3-state forward CharSequence scanning; PythonEmitter uses zero-reflection exhaustive Java 21 switch traversal and linear argument emission. -> 架构约束：Do not reintroduce hollow Lexer/Parser/Lowering/IR wrapper layers around String transpilers, duplicate VLQ codecs, backward line-rescanning regex heuristics, or reflective PythonNode record traversal; preserve com.tkisor.nekojs.api.compiler.* contracts and NekoSourceMapBuilder.identity() per-column contract.
  - 作用域：script_compilers, module_pipeline · 由 GT-35 取代
- [GT-17] Replaced NodeModuleTypeDocs.java's 1,088-line runtime TSExtractor with 14 canonical static .d.ts resources under common/src/main/resources/nekojs/node/types/, gated by strict tsc --noEmit (tsconfig.node-types.json in npm run test:probe-types) and a GraalJS 1-to-1 runtime export parity test in NodeModuleTypeDocsTest; removed demo modules/example.ts from production modules.list; pruned dead host methods, unused record fields, NekoNodeStats constant stubs, and NekoNodeFS readFileBuffer double-copy across core/node/ (-1,425 net Java LOC). -> 架构约束：Do not reintroduce a hand-written Java TS-to-.d.ts extractor for static built-in Node/JSX modules, duplicate checked-in JSX .d.ts goldens, or demo modules in production nekojs/node/modules.list; keep nekojs/node/types/*.d.ts strictly synced with runtime modules via tsconfig.node-types.json and NodeModuleTypeDocsTest.
  - 作用域：node_compat_shims, script_compilers · 由 GT-37 取代
- [GT-20] MixinJS ABI 2 (carrier FORMAT 3) supports INVOKE injection points (with bytecode-validated target and ordinal), modifyArg at HEAD (@ModifyVariable argsOnly=true) and INVOKE (@ModifyArg), and exact 64-bit long/BigInt ABI across all NeoForge (1.21.1, 26.1.2, 26.2.0, 26.3.0) and Fabric (26.1.2-fabric, 26.2.0-fabric, 26.3.0-fabric) nodes using pure SpongePowered Mixin without MixinExtras. -> 架构约束：Keep carrier generation strictly on standard SpongePowered Mixin annotations (@Inject/@ModifyArg/@ModifyVariable), validate INVOKE targets against method bytecode before emitting carriers, and convert J descriptors via fitsInLong()/asLong() before double fallback.
  - 作用域：sync_persistence_mixin · 由 GT-21 取代
- [GT-21] MixinJS ABI 3 (carrier FORMAT 4) completes pure SpongePowered Mixin coverage across all 7 NeoForge/Fabric nodes: INJECT (HEAD, TAIL, RETURN+ordinal, INVOKE+shift, FIELD+opcode+shift, <init> constructors, @Mixin priority), MODIFY_ARG (HEAD @ModifyVariable / INVOKE @ModifyArg), MODIFY_CONSTANT (@ModifyConstant int/long/float/double/String), and REDIRECT (@Redirect on INVOKEVIRTUAL/INVOKEINTERFACE/INVOKESTATIC with automatic original-call fallback when disabled or unchanged). -> 架构约束：Keep REDIRECT restricted to INVOKEVIRTUAL/INVOKEINTERFACE/INVOKESTATIC (reject INVOKESPECIAL and <init> calls), reject HEAD on <init> constructors, and validate every INVOKE/FIELD/RETURN-ordinal/CONSTANT hook against target bytecode before carrier generation.
  - 作用域：sync_persistence_mixin · 由 GT-23 取代
- [GT-25] Stage gating system (api/stage, core/stage, src/stage, mixin/stage, FabricJeiStagePlugin) hardened to Fail-Fast and GT-08 fail-closed (-239 net LOC): removed broad catch(Throwable) swallowing, StagePersistence/StageWireProtocol silent fallbacks, StageReadView.hasAll(null) fail-open, FabricJeiStagePlugin BuiltInRegistries fallback injection, and hot-path double lookups / Class.getName FakePlayer scans. -> 架构约束：Keep StagePersistence and StageWireProtocol strictly fail-closed ([NEKO-4072]), keep api/stage and core/stage constructors/resolvers Fail-Fast without silent default fallbacks, and use ClassValue/single-pass locked*Rule lookups in StageGateEnforcer.
  - 作用域：gameplay_systems · 由 GT-26 取代
- [GT-26] Stage gating system refactored across API/Core/Runtime (60 modified files + 6 new shared utilities: AbstractGateBuilder, StageEventSupport, AtomicFiles, StageJsonCodec, StageBucket, TargetRuleIndex; net -821 LOC). Enforces Fail-Fast contracts (registries, scope, stage names, exact BigDecimal integer JSON decoding, strict ATOMIC_MOVE), unified volatile snapshots (DefinitionTable, VisibilitySnapshot, StageSnapshot), O(1) pre-merged TargetRuleIndex, RecipeFilter reuse, and StablePlayerEvent blank-UUID clientReadOnly(StageHandle.EMPTY) safety. -> 架构约束：AbstractGateBuilder must stay public abstract for Probe TS extends + GraalJS reflection; StageHandle.clientReadOnly(null) fails fast so blank-UUID client StablePlayerEvent passes StageHandle.EMPTY; AtomicFiles enforces strict ATOMIC_MOVE fail-closed.
  - 作用域：gameplay_systems · 由 GT-27 取代
- [GT-35] The registry selects a compiler, language and revision together. Explicit extension lists limit automatic selection. BuiltinFrontend owns the language metadata and delegates to per-file parsers. TypeScript and TSX can emit local findings. Python binding and lowering use the same physical positions. Both paths print JavaScript through MappedWriter and SourceMapVlq. CommonJS skips ESM parsing. -> 架构约束：Keep one compilation path per dialect. Type warnings must leave generated JavaScript and maps unchanged. Only built-in compiler identities qualify for shared transform reuse. Keep per-column identity maps, one VLQ codec, forward lexical scanning and exhaustive Python syntax traversal without reflection.
  - 作用域：script_compilers, module_pipeline · 由 GT-36 取代
- [GT-36] Bundled and external plugins register named language frontends on the same empty registry. Each extension resolves independently from engine.toml after registration freezes. User modules, Node scripts, built-in UI and managed MixinJS share that selection. Frontends receive compilation policies and can report mapped warnings and authored errors. TypeScript and TSX support local checks. Python binding uses the same source positions as lowering. CommonJS skips ESM parsing. -> 架构约束：Resolve explicit and default frontend IDs before startup. Reject missing or incompatible IDs. Share transforms across generations only for providers declaring REUSABLE and retain generation-specific preflight. Keep a single compilation path per dialect, exact coordinates, one VLQ codec and unchanged JavaScript and maps when toggling type warnings.
  - 作用域：script_compilers, module_pipeline · 由 GT-38 取代
