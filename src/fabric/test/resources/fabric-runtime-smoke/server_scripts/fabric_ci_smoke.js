import { ServerEvents } from "nekojs:event/versioned"

const schemaRecipeId = "fabric_ci:schema_smelting_result"

ServerEvents.recipes(event => {
  const recipe = event.recipes.fabric_ci.schema_smelting("minecraft:smooth_stone", "minecraft:andesite")
    .id(schemaRecipeId)
  const json = JSON.parse(recipe.json().toString())
  if (json.type !== "minecraft:smelting" || json.cookingtime !== 73) {
    throw new Error("Fabric recipe schema did not apply the serializer, field path, and default")
  }
  recipe.validate()

  event.registerSchema("fabric_ci:script_smelting", {
    type: "minecraft:smelting",
    idPrefix: "fabric_script_smelting",
    fields: {
      output: { path: "result", kind: "item_stack", role: "output" },
      input: { path: "ingredient", kind: "ingredient", role: "input" },
      time: { path: "cookingtime", kind: "int", optional: true, default: 45 }
    },
    constructors: [["output", "input"]]
  })
  if (!event.recipes.hasType("fabric_ci", "script_smelting")) {
    throw new Error("Fabric event.registerSchema did not expose the registered schema on event.recipes")
  }
  const draftSchema = RecipeSchema.describe("fabric_ci", "script_smelting")
  if (!draftSchema.exists || draftSchema.type !== "minecraft:smelting") {
    throw new Error("Fabric RecipeSchema.describe did not see script-registered schema during recipes event")
  }
})

ServerEvents.afterRecipes(event => {
  if (event.count({ id: schemaRecipeId }) !== 1) {
    throw new Error("Fabric did not load the recipe created through the JSON schema")
  }
  const committedSchema = RecipeSchema.describe("fabric_ci", "script_smelting")
  if (!committedSchema.exists || committedSchema.type !== "minecraft:smelting") {
    throw new Error("Fabric did not commit event.registerSchema into RecipeTypeDefinitionStorage")
  }
  console.info("FABRIC-CI-SMOKE: recipe JSON schema ok")
})

if (typeof ServerEvents.started !== "function") {
  throw new Error("Fabric smoke bindings are unavailable")
}

if (typeof ServerEvents.tags !== "function") {
  throw new Error("Fabric ServerEvents.tags binding is unavailable")
}

ServerEvents.tags("minecraft:item", event => {
  event.add("fabric_ci:smoke_items", "minecraft:stone")
  console.info("FABRIC-CI-SMOKE: ServerEvents.tags ok")
})

if (!Platform.capabilities().includes("nbt-binary-io")) {
  throw new Error("Fabric Platform.capabilities() is missing nbt-binary-io")
}

if (typeof VillagerTrades === "undefined" || typeof VillagerTrades.query !== "function") {
  throw new Error("Fabric VillagerTrades binding is unavailable")
}
if (typeof ServerEvents.tradeDeclaration !== "function" || typeof ServerEvents.tradeReload !== "function") {
  throw new Error("Fabric ServerEvents.tradeDeclaration / tradeReload bindings are unavailable")
}
ServerEvents.tradeDeclaration(event => {
  event.add("minecraft:farmer/level_1", {
    cost: "1x minecraft:emerald",
    result: "4x minecraft:apple",
    maxUses: 12,
    xp: 2
  })
})
ServerEvents.tradeReload(event => {
  event.getTotal()
})

ServerEvents.started(event => {
  console.info("FABRIC-CI-SMOKE: server started")
  const tradeQuery = VillagerTrades.query()
  if (String(tradeQuery.getStatus()) !== "ACTIVE" || tradeQuery.getTotal() < 1) {
    throw new Error("Fabric VillagerTrades startup commit failed: " + VillagerTrades.describe())
  }
  console.info("FABRIC-CI-SMOKE: VillagerTrades ok (" + VillagerTrades.describe() + ")")
  const nbtPath = "fabric_ci/smoke_roundtrip.nbt"
  NBT.write(nbtPath, { name: "fabric_smoke", count: 42 })
  const roundtrip = NBT.read(nbtPath)
  if (roundtrip == null) {
    throw new Error("Fabric NBT binary round-trip returned null")
  }
  const fields = {}
  for (const entry of roundtrip.entries()) {
    fields[entry.key()] = entry.value().scalar()
  }
  if (fields.name !== "fabric_smoke" || fields.count !== 42) {
    throw new Error("Fabric NBT binary round-trip mismatch: " + roundtrip.toSnbt())
  }
  console.info("FABRIC-CI-SMOKE: NBT binary round-trip ok")
  // 票 31 AC：真实兼容面调用。level.spawnLightning 经运行时 Graal remapper 解析到
  // inject.MixinLevel 注入的 LevelExtension#neko$spawnLightning，再经共享树 McVersionCompat
  //（ServiceLoader provider = 节点 override Fabric26xVersionCompat）取闪电实体类型。
  // provider 缺失时这里会得到 McVersionCompat 静态初始化失败（ExceptionInInitializerError，
  // 潜伏崩溃）——不允许静默通过：先打出明确 rejection 标记再抛出，CI 以 ok 标记判定。
  try {
    const level = event.server.overworld()
    const bolt = level.spawnLightning(0.5, 100.0, 0.5)
    console.info("FABRIC-CI-SMOKE: spawnLightning ok, bolt=" + (bolt != null))
  } catch (e) {
    console.info("FABRIC-CI-SMOKE: spawnLightning rejected: " + e)
    throw e
  }
})
