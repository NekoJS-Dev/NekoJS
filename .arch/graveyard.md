<!-- arch-grower：本文件由 .arch/records.json 生成，请勿手改；用 arch verify / open / rescope / legacy 等命令维护 -->
# 废弃分支与踩坑记录 (Graveyard)

- ❌ [节点 platform_version_tree / Forge 1.20.1 support in the shared Stonecutter version tree] 废弃原因：Forge 1.20.1 APIs diverge by an entire era from the 1.21.1/26.x shared source tree; guards and replacements cannot bridge it without maintaining a separate codebase (settings.gradle.kts:11-12).
  - GY-01 · 2026-11-30
- ❌ [节点 platform_version_tree / Separate common-api Gradle module for public contract isolation] 废弃原因：Replaced by keeping com.tkisor.nekojs.api.* inside common/ and enforcing zero Minecraft/loader imports via guardLint and :common:checkCommonIsolation (ADR-0007, settings.gradle.kts:14-16).
  - GY-02 · 2026-11-30
- ❌ [节点 registry_content_resources / Runtime DynamicRegistry hot-registration (RegistrySurgery + 2PC configuration/play sync)] 废弃原因：Removed across common, NeoForge, and Fabric by user decision due to high maintenance cost of mutating frozen BuiltInRegistries via reflection across MC versions and loaders; startup static RegistryEvents and datapack builders remain the supported content registration path.
  - GY-03 · 2026-12-03
