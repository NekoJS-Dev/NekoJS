package com.tkisor.nekojs.api.recipe;

/// Scripts can pass recipe JSON directly. Nested wrappers are converted recursively,
/// and overloads accepting concrete types take precedence over this fallback.
///
/// ```js
/// event.custom({
///   type: 'minecraft:smelting',
///   ingredient: Ingredient.of('minecraft:cobblestone'),
///   result: Item.of('minecraft:stone'),
///   experience: 0.1,
///   cookingtime: 200
/// });
/// ```
public record RecipeJsonValue(Object value) {
}
