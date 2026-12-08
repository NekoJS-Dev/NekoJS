# PR 检查清单

> 完整命令与约定见 [docs/agents/coding.md](../docs/agents/coding.md)。

## 通用

- [ ] 新增/修改的代码注释、Java `///` 文档注释与单测断言提示使用英文；消息文本优先走 i18n（玩家 UI/聊天/命令），不支持 i18n 的日志/异常/编译器诊断统一使用英文
- [ ] 未新增 javac 警告，且无调试残留或无关格式化混入
- [ ] 行尾符合 `.gitattributes`（仓库内统一 LF）
- [ ] 提交信息符合 `fix|feat|refactor|build|docs(<scope>): <description>` 格式

## 按改动范围勾选

- [ ] **`common` / `com.tkisor.nekojs.api.*`**：跑 `./gradlew :common:check`（确认零 MC/Loader import；新依赖与 MC/Loader 无关）
- [ ] **Probe / 声明生成**：跑 `./gradlew :common:check` 与 `npm run test:probe-types`；若更新了 golden（`:common:regenerateGoldens`），已人工审阅 diff 并重跑 `:common:check`
- [ ] **事件组 / 绑定 / 适配器**：跨加载器中立载荷放共享树，加载器专属实现放守卫内或节点目录；受影响节点编译与测试通过
- [ ] **版本节点 / Stonecutter 守卫 / 打包**：优先使用公开 API，内部访问优先走 Mixin（NeoForge 与 Fabric 权限差异可用 `accesstransformer.cfg` / `accesswidener` 对齐），非必要不使用反射；跑 `./gradlew guardLint` 与受影响节点 `:<node>:build`（改共享树或 loader 守卫时覆盖 NeoForge + Fabric 两侧）
- [ ] **构建脚本 / 依赖 / 节点列表**：依赖统一进 `gradle/libs.versions.toml`；节点增删已同步 `settings.gradle.kts` 与 `.github/workflows/ci-build.yml`
- [ ] **新增或修改 `NEKO-xxxx` 诊断码**：已同步更新 `wiki/error-reference_us.md` 与 `wiki/error-reference_cn.md`
