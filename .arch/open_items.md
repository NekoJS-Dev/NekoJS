<!-- arch-grower：本文件由 .arch/records.json 生成，请勿手改；用 arch verify / open / rescope / legacy 等命令维护 -->
# 待办项 (Open Items)

## 未关闭

- [OI-03] ProbeOutputCommitter atomicity & AI index coverage: ProbeOutputCommitter updates files in place (not directory-atomic despite stale Javadoc), and the AI authoring member index covers TypeScript declarations only (not Python .pyi).
  - 作用域：probe_authoring_gates · 待决策 · 用户处理 · 登记：2026-11-30
- [OI-12] Fabric release JAR packaging: decide when to promote nekojs-fabric-* from CI-only artifacts into public release workflows (GitHub Release / CurseForge / Modrinth).
  - 作用域：platform_version_tree · 待决策 · 用户处理 · 登记：2026-12-02
- [OI-13] Fabric 26.4: measure client recovery time after the pack scheduling change. Normal sessions and isolated queue checks do not establish recovery time.
  - 作用域：script_network_pack_sync · 调研 · 代理处理 · 登记：2026-12-14
- [OI-15] Fabric 26.4: which pack changes actually alter client resources? Compare mounted and generated output on join, logout and rollback, including removed resources, before narrowing reloads.
  - 作用域：script_network_pack_sync, datagen_and_packs · 调研 · 代理处理 · 登记：2026-12-14
- [OI-16] Root CI builds the version matrix without an explicit NekuJS verification task. Determine which addon checks should run in .github/workflows/ci-build.yml and verify coverage for the independently packaged NeoForge 1.21.1 addon (follow-up to OI-05).
  - 作用域：probe_authoring_gates, nekujs_addon · 调研 · 代理处理 · 登记：2026-12-12
- [OI-17] Probe 声明过期检测：启动时检查 NekoJS、Minecraft、加载器、已安装模组版本及插件注册的 API 是否变化。环境未变时复用已有声明；发现声明过期时，默认提示用户执行 /nekojs probe，还是按配置自动重新生成？保持脚本预检和运行时不依赖生成文件。
  - 作用域：probe_type_generator · 待决策 · 用户处理 · 登记：2026-12-12

## 已解决

- [OI-01] Fabric feature parity & release inclusion: Fabric currently lacks FluidBuilder, dynamic registry adapter, villager trade mutation, JSX client UI host, ClientRenderEvents, MixinWorkspace startup prep, SpecCoverageProcessor wiring, and is excluded from release JAR packaging.
  - 作用域：platform_version_tree · 解决：2026-12-02
  - 结论：Closed 4 of 8 items (JSX client UI host in 56e4d0d2; VillagerTradeDomainOwner, ClientRenderEvents, and SpecCoverageProcessor fab26 wiring in Fabric Wave 1). Split the remaining 4 items cleanly into focused open items: Fabric FluidBuilder design, Fabric MixinWorkspace + DynamicRegistry transport, and Fabric release JAR packaging.
- [OI-02] Unwired script-layer recipe schema API: RecipeTypeDefinitionStorage.replaceScript is documented as the highest-precedence layer (event.registerSchema), but has no production caller in inspected sources.
  - 作用域：events_gameplay_recipes · 解决：2026-12-02
  - 结论：Wired event.registerSchema(typeId, def) and event.registerSchema(namespace, name, def) on 26.x/1.21.1/Fabric RecipeEventJS, switched RecipeNamespaceProxy to Supplier-backed live definitions, added thread-local script draft isolation + atomic replaceScript commit on RecipeManagerMixin, hardened RecipeTypeDefinitionJsonLoader with [NEKO-5210], and verified across all 5 nodes.
- [OI-04] UI Inspector pixel capture: JsxHostAdapter.inspect currently returns viewport metadata (neoforge-viewport-meta) without wired pixel screenshot capture.
  - 作用域：client_ui_rendering · 解决：2026-12-02
  - 结论：Wired real framebuffer screenshot capture across all 5 nodes: added zero-AWT pure-Java UiPngEncoder + PixelRect projection, extended InspectorScreenshot with optional PNG bytes/Base64/writePng, added McClientCompat.mainRenderTarget across 1.21.1/26.1/26.2/Fabric, wired sync (1.21.1) and async Vulkan/GL-safe (26.x) UiPlatform.captureFramebuffer, and added captureScreenshot/inspectWithScreenshot/saveScreenshot with layout-revision invalidation and injectable headless backend on JsxHostAdapter.
- [OI-05] Stale docs/comments & CI wiring checks: settings.gradle.kts still mentions zero Graal imports in api.*, NekoPluginExtensionProvider Javadoc says 14 points (manifest has 15), CommonStableEvents Javadoc says 80 events/8 groups (actual 88/9), and root CI omits addons/nekujs.
  - 作用域：probe_authoring_gates · 解决：2026-12-12
  - 结论：Settings now explicitly permits GraalJS in common. NekoExtensionProvider documents 15 points and CommonStableEvents documents 88 events in 9 groups. Root CI still lacks explicit NekuJS coverage, tracked separately in OI-13.
- [OI-06] 1.21.1 vs 26.x parity gaps from Track C: 1.21.1 TagEventJS constructor omits BuilderTags.flushInto(), 1.21.1 ModificationDomainOwner lacks block modifications/sync, and 1.21.1 NekoJSClient omits PostEffectDomainOwner.applyInitialPlan().
  - 作用域：events_gameplay_recipes · 解决：2026-12-02
  - 结论：Resolved across 1.21.1: BuilderTags/TaggableBuilder (6 builders) wired into TagEventJS.flushInto(), BlockModification + ModificationSyncWire + login sync enabled in 1.21.1 ModificationDomainOwner, and NekoJSClient now invokes PostEffectDomainOwner.applyInitialPlan(); verified via :1.21.1:test and :1.21.1:platformGateTest.
- [OI-07] Additional Fabric parity gaps from Track C: Fabric lacks TagEventJS/TagLoaderMixin, PostEffect implementation, binary NBT I/O codec (NBT_BINARY_IO capability), and several NeoForge type adapters (sized ingredient/fluid, JsonObject, Fireworks).
  - 作用域：platform_version_tree · 解决：2026-12-02
  - 结论：Closed all portable Fabric parity items from Track C: TagEventJS/TagLoaderMixin and MinecraftNbtBinaryCodec (NBT_BINARY_IO) landed in 05b2aeda; JsonObjectAdapter, Fireworks.CODEC, and Registries.class auto-adapters plus PostEffect + ShaderManagerMixin + GameRenderer.setPostEffect AW landed in Fabric Wave 1. Remaining 4 adapters (SizedIngredient, FluidStack, FluidIngredient, SizedFluidIngredient) are NeoForge-only types.
- [OI-08] Managed surface & capability resolver caveats: JsApiSurfaceResolver does not read ApiContribution.scriptTypes and initializes empty moduleExports; CapabilityResolver ignores provider priority and rejects MULTIPLE eligible providers.
  - 作用域：plugin_runtime · 解决：2026-12-07
  - 结论：Removed unused third-party registerApiSurface hook, dead api/capability/* provider resolver (keeping CapabilityStatus), dead api/module/*, dead api/contract/* (extracting live ContractEvent), empty FrozenApiRegistry.moduleExports, and LegacySurfaceAdapter; fixed JsApiSurfaceResolver to filter ApiContribution.scriptTypes per EnvironmentKey and prune orphaned global members.
- [OI-09] In-game live client smoke test of unified JSX Error Dashboard, ClientUI.region, and Tag/BlockModification reloads on 1.21.1 NeoForge and 26.1.2/26.2.0 Fabric
  - 作用域：client_ui_rendering · 解决：2026-12-14
  - 结论：NeoForge 1.21.1 and Fabric 26.1.2 / 26.2 passed the dashboard and ClientUI.region checks on the original CI #210 JARs. All three originals exposed a block restoration bug. Local routing candidates passed all 27 tag and block stages on both client and integrated server. Separate TCP sessions are outside OI-09. See docs/verification/ci-210-follow-up.md.
- [OI-10] Fabric FluidBuilder API design & parity: NeoForge FluidBuilder couples to FluidType/BaseFlowingFluid; decide Fabric FlowingFluid + FluidVariantAttributes + FluidRenderingRegistry mapping and shared golden impact.
  - 作用域：platform_version_tree · 解决：2026-12-03
  - 结论：Closed as NeoForge-only: Fabric API 0.155.2+26.1.2 and 0.159.0+26.2 provide no native fluid registration/FluidType API (only Transfer FluidVariantAttributes and client FluidRenderingRegistry over vanilla FlowingFluid). Per user architectural decision, Fabric will not emulate FluidBuilder.
- [OI-11] Fabric MixinWorkspace auto-prep & DynamicRegistry hot-sync: enable automatic MixinPreparation/MixinBootstrapGuard on Fabric (handling stale auto-jars in mods/) and port DynamicRegistry 2PC configuration/play sync transport with fabric-registry-sync-v0 verification.
  - 作用域：sync_persistence_mixin · 解决：2026-12-03
  - 结论：Completed Fabric MixinWorkspace automatic startup preparation (26.1.2/26.2.0-fabric: managed fabric.mod.json omits depends, MixinBootstrapGuard checks MixinLibrarySelection, FabricPlatform filters unselected NekoJS-Mixin-Managed jars, verified across all 5 nodes) and retired/removed DynamicRegistry per user decision.
- [OI-14] Fabric 26.4: verify that remote block properties do not persist after disconnect into a single-player world in the same process. Check both the client and the integrated server.
  - 作用域：modification_and_tags, script_network_pack_sync · 解决：2026-12-14
  - 结论：The revised local Fabric 26.4 candidate restored block properties on remote disconnect and on both sides of a single-player world opened in the same client process. See docs/verification/ci-210-follow-up.md#combined-local-checks.
