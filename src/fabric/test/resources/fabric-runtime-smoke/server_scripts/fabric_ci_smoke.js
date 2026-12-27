import { ServerEvents, BlockEvents, EntityEvents } from "nekojs:event/versioned"
import { EntityEvents as StableEntityEvents } from "nekojs:event/stable"

const schemaRecipeId = "fabric_ci:schema_smelting_result"
const discoveredRecipeId = "fabric_ci:discovered_smelting_result"
const disabledRecipeId = "fabric_ci:condition_disabled"

ServerEvents.recipes(event => {
  if (!Array.from(RecipeSchema.jsonTypes("minecraft")).includes("crafting_shaped")
      || RecipeSchema.jsonTypes("absent_ci_namespace").size() !== 0) {
    throw new Error("RecipeSchema did not discover the active recipe serializers")
  }
  const before = event.count()
  for (const filter of [{not: null}, {and: [null]}, {or: [{not: null}]}]) {
    try {
      event.remove(filter)
      throw new Error("An incomplete recipe filter was accepted")
    } catch (error) {
      if (!String(error).includes("NEKO-5008")) throw error
    }
  }
  if (before === 0 || event.count({}) !== before) {
    throw new Error("Invalid recipe filters changed the active recipe set")
  }

  const ordinary = Item.of("minecraft:iron_sword")
  const sword = ordinary.copy()
  sword.setGlint(true)
  const extra = sword.copy()
  extra.setUnbreakable(true)
  const ingot = Item.of("minecraft:iron_ingot")
  if (!ingot.strictNBT().test(ingot) || !ingot.weakNBT().test(ingot)) {
    throw new Error("An unmodified item must match its own component ingredient")
  }
  for (const exact of [sword.strictNBT(), sword.weakNBT()]) {
    if (exact.test(ordinary) || !exact.test(sword) || exact.test(extra)) {
      throw new Error("Fabric stack ingredients must match the exact component set")
    }
    const combined = Ingredient.any(exact).or("minecraft:paper")
    if (combined.test(ordinary) || !combined.test(sword) || combined.test(extra)
        || !combined.test(Item.of("minecraft:paper")) || combined.test(Item.of("minecraft:stone"))) {
      throw new Error("An alternative erased a stack ingredient predicate")
    }
    const encoded = String(event.serializeIngredient(combined.unwrap()))
    if (!encoded.includes("nekojs:exact_stack")) {
      throw new Error("An encoded ingredient lost its stack predicate")
    }
  }
  const tagged = Ingredient.of(sword.strictNBT(), "#minecraft:planks")
  const taggedJson = String(event.serializeIngredient(tagged.unwrap()))
  if (!tagged.test(Item.of("minecraft:oak_planks")) || tagged.test(ordinary)
      || !taggedJson.includes("#minecraft:planks") || !taggedJson.includes("nekojs:exact_stack")) {
    throw new Error("A combined ingredient must retain both its item tag and its stack predicate")
  }
  if (event.getJson(disabledRecipeId) != null) {
    throw new Error("Fabric exposed a disabled datapack recipe to scripts")
  }
  event.setJson(disabledRecipeId, JSON.stringify({
    "fabric:load_conditions": { condition: "fabric:false" },
    type: "fabric_ci:absent_serializer"
  }))

  const smithing = "minecraft:netherite_sword_smithing"
  for (const smithingItem of ["minecraft:netherite_upgrade_smithing_template", "minecraft:diamond_sword",
      "#minecraft:netherite_tool_materials", "minecraft:netherite_ingot"]) {
    if (event.count({ id: smithing, input: smithingItem }) !== 1) {
      throw new Error("Missing smithing transform input " + smithingItem)
    }
  }
  const trim = "minecraft:coast_armor_trim_smithing_template_smithing_trim"
  if (event.count({ id: trim, input: "#minecraft:trimmable_armor" }) !== 1) {
    throw new Error("Missing smithing trim base")
  }

  const custom = "fabric_ci:ingredient_filter"
  event.remove({ id: custom, input: "minecraft:stone" })
  if (event.count({ id: custom }) !== 1 || event.count({ id: custom, input: "#fabric_ci:smoke_items" }) !== 0) {
    throw new Error("A Fabric custom ingredient matched its stone placeholder")
  }
  for (const customItem of ["minecraft:diamond", "minecraft:emerald", "#minecraft:planks",
      { id: "minecraft:oak_planks" }, { tag: "minecraft:planks" }, Ingredient.of("minecraft:oak_planks"),
      { id: "minecraft:oak_planks", components: { "minecraft:rarity": "epic" } }]) {
    if (event.count({ id: custom, input: customItem }) !== 1) {
      throw new Error("Missing Fabric custom ingredient input " + customItem)
    }
  }
  for (const rejectedInput of [{ id: "minecraft:stone" }, { tag: "c:stones" }, Ingredient.of("minecraft:stone"),
      { id: "minecraft:oak_planks", components: { "minecraft:rarity": "rare" } },
      'minecraft:oak_planks[minecraft:rarity="common"]',
      { match: { id: "minecraft:oak_planks" }, exact: true }]) {
    if (event.count({ id: custom, input: rejectedInput }) !== 0) {
      throw new Error("Unexpected Fabric custom ingredient match for " + rejectedInput)
    }
  }
  event.remove({ id: custom, input: "minecraft:oak_planks" })
  if (event.count({ id: custom }) !== 0) {
    throw new Error("The component ingredient did not match its base item ID")
  }

  const difference = "fabric_ci:ingredient_difference"
  event.setJson(difference, JSON.stringify({
    type: "minecraft:crafting_shapeless",
    ingredients: [{
      "fabric:type": "fabric:difference",
      base: ["minecraft:oak_planks", "minecraft:emerald"],
      subtracted: {
        "fabric:type": "fabric:components",
        base: "minecraft:oak_planks",
        components: { "minecraft:rarity": "epic" }
      }
    }],
    result: { id: "minecraft:stick" }
  }))
  if (event.count({ id: difference, input: "minecraft:oak_planks" }) !== 1) {
    throw new Error("Subtracting epic oak planks excluded ordinary oak planks")
  }
  event.remove({ id: difference, input: "#minecraft:planks" })
  if (event.count({ id: difference }) !== 0) {
    throw new Error("The difference ingredient did not match the ordinary oak planks tag")
  }

  const intersection = "fabric_ci:ingredient_intersection"
  event.remove({ id: intersection, input: "minecraft:stone" })
  if (event.count({ id: intersection, input: "minecraft:oak_planks" }) !== 1
      || event.count({ id: intersection, input: "#minecraft:planks" }) !== 1) {
    throw new Error("Only epic oak planks satisfy both parts of the intersection")
  }
  event.remove({ id: intersection, input: Ingredient.of("minecraft:oak_planks") })
  if (event.count({ id: intersection }) !== 0) {
    throw new Error("The intersection did not match a component-bearing input")
  }
  console.info("FABRIC-CI-SMOKE: recipe input filters ok")

  // The native shaped handler alone exposes handlerFields, but leaves fields empty.
  const shaped = RecipeSchema.describe("minecraft", "crafting_shaped")
  if (!shaped.exists || !Array.from(shaped.fields).some(field =>
    field.name === "pattern" && field.kind === "STRING" && field.array)) {
    throw new Error("Fabric did not discover the shaped recipe pattern field")
  }
  // The fixture supplies no minecraft:smelting schema. Raw JSON cannot accept four arguments.
  const discovered = event.recipes.minecraft.smelting("minecraft:stone", "minecraft:diorite", 0.25, 97)
    .id(discoveredRecipeId)
  const discoveredJson = JSON.parse(discovered.json().toString())
  if (discoveredJson.type !== "minecraft:smelting" || discoveredJson.experience !== 0.25 ||
      discoveredJson.cookingtime !== 97) {
    throw new Error("Fabric auto-discovered smelting schema did not encode its positional fields")
  }
  discovered.validate()

  const shortRecipe = event.recipes.minecraft.smelting("minecraft:stone", "minecraft:calcite")
    .id("fabric_ci:short_smelting")
  const shortJson = JSON.parse(shortRecipe.json().toString())
  if (shortJson.cookingtime !== 200 || shortJson.experience !== 0.1) {
    throw new Error("Fabric two-argument smelting did not use the existing shortcut defaults")
  }
  shortRecipe.validate()

  // A previously valid one-object call can contain keys beyond the inferred contract.
  const raw = event.recipes.minecraft.smelting({
    ingredient: "minecraft:granite", result: { id: "minecraft:stone" },
    group: "fabric_ci", experience: 0.25, cookingtime: 131
  }).id("fabric_ci:raw_smelting")
  if (JSON.parse(raw.json().toString()).group !== "fabric_ci") {
    throw new Error("Fabric schema discovery discarded an extra raw recipe field")
  }
  raw.validate()

  const recipe = event.recipes.fabric_ci.schema_smelting("minecraft:smooth_stone", "minecraft:andesite")
    .id(schemaRecipeId)
  const json = JSON.parse(recipe.json().toString())
  if (json.type !== "minecraft:smelting" || json.cookingtime !== 73) {
    throw new Error("Fabric recipe schema did not apply the serializer, field path, and default")
  }
  recipe.validate()

  const override = {
    type: "minecraft:smelting",
    idPrefix: "fabric_script_smelting",
    fields: {
      output: { path: "result", kind: "item_stack", role: "output" },
      input: { path: "ingredient", kind: "ingredient", role: "input" },
      time: { path: "cookingtime", kind: "int", optional: true, default: 45 }
    },
    constructors: [["output", "input"]]
  }
  event.registerSchema("fabric_ci:script_smelting", override)
  event.registerSchema("minecraft:smelting", override)
  const overridden = event.recipes.minecraft.smelting("minecraft:stone", "minecraft:tuff")
    .id("fabric_ci:overridden_smelting")
  if (JSON.parse(overridden.json().toString()).cookingtime !== 45) {
    throw new Error("A script schema did not override the discovered smelting schema")
  }
  overridden.validate()
  if (!event.recipes.hasType("fabric_ci", "script_smelting")) {
    throw new Error("Fabric event.registerSchema did not expose the registered schema on event.recipes")
  }
  const draftSchema = RecipeSchema.describe("fabric_ci", "script_smelting")
  if (!draftSchema.exists || draftSchema.type !== "minecraft:smelting") {
    throw new Error("Fabric RecipeSchema.describe did not see script-registered schema during recipes event")
  }
})

ServerEvents.afterRecipes(event => {
  if (event.getJson(disabledRecipeId) != null) {
    throw new Error("Fabric committed a disabled script recipe")
  }
  if (event.count({ id: discoveredRecipeId }) !== 1 ||
      event.count({ id: "fabric_ci:short_smelting" }) !== 1 ||
      event.count({ id: "fabric_ci:overridden_smelting" }) !== 1 ||
      event.count({ id: "fabric_ci:raw_smelting" }) !== 1) {
    throw new Error("Fabric did not load the recipe created through the auto-discovered schema")
  }
  console.info("FABRIC-CI-SMOKE: recipe schema discovery ok")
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
})

let rejectLightning = false
let blockedBolts = 0
let admittedBolts = 0
StableEntityEvents.joinLevel("minecraft:lightning_bolt", event => {
  if (rejectLightning) blockedBolts++
  return rejectLightning
})
EntityEvents.joinLevel(event => {
  if (String(event.entity.getType()).includes("lightning_bolt")) admittedBolts++
})

let tramples = 0
let protectFarmland = false
BlockEvents.farmlandTrample(event => {
  tramples++
  return protectFarmland
})

function checkTrample(level, x, cancel) {
  const cow = level.spawnEntity("minecraft:cow", x, 100, 4)
  if (cow == null) throw new Error("Could not spawn the farmland test cow")
  const pos = cow.blockPosition()
  level.setBlock(x, 100, 4, "minecraft:farmland")
  const state = level.getBlockState(pos)
  const before = tramples
  protectFarmland = cancel
  state.getBlock().fallOn(level, state, pos, cow, 7)
  const preserved = String(level.getBlockState(pos).getBlock()) === String(state.getBlock())
  if (tramples !== before + 1 || preserved !== cancel || cow.getHealth() !== 6) {
    throw new Error("Unexpected farmland event count, conversion or fall damage for cancel=" + cancel)
  }
}

// A loaded chunk is not necessarily tracking entities yet. Pin chunk (0, 0) and wait for it to tick.
let ticks = 0
let forced = false
ServerEvents.tickPost(event => {
  const level = event.server.overworld()
  if (++ticks === 1) forced = level.setChunkForced(0, 0, true)
  if (ticks < 400 && !level.isPositionTickingWithEntitiesLoaded(0)) return
  try {
    if (ticks >= 400) throw new Error("Timed out waiting for the lightning test chunk")
    for (const cancel of [false, true, false]) {
      rejectLightning = cancel
      const bolt = level.spawnLightning(0.5, 100.0, 0.5)
      if (cancel) {
        if (bolt != null) throw new Error("A rejected lightning bolt returned an entity")
        continue
      }
      const spawned = bolt == null ? null : level.getEntity(bolt.getId())
      if (spawned == null || String(spawned.getUUID()) !== String(bolt.getUUID())) {
        throw new Error("The lightning bolt was not found in the server level")
      }
    }
    if (blockedBolts !== 1 || admittedBolts !== 2) {
      throw new Error("Unexpected lightning admissions or cancellations")
    }
    checkTrample(level, 4, false)
    checkTrample(level, 7, true)
    console.info("FABRIC-CI-SMOKE: farmland conversion and fall damage ok")
    console.info("FABRIC-CI-SMOKE: spawnLightning ok, bolt=true")
  } catch (e) {
    console.info("FABRIC-CI-SMOKE: spawnLightning rejected: " + e)
    throw e
  } finally {
    if (forced) level.setChunkForced(0, 0, false)
    // Let Gradle observe a normal server shutdown and propagate failures during teardown.
    event.server.halt(false)
    console.info("FABRIC-CI-SMOKE: shutdown requested")
  }
})
