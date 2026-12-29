package com.nutrilens.app.ai

import kotlinx.serialization.Serializable

/** USDA SR Legacy, edible portion per 100 g. A hint only, never a replacement for a meal. */
@Serializable
internal data class FoodReference(
    val names: List<String>,
    val kcal: Double,
    val protein: Double,
    val fat: Double,
    val carbs: Double
)

private val spaces = Regex("\\s+")
internal fun foodKey(name: String): String =
    name.trim().lowercase().replace('ё', 'е').replace(spaces, " ")

private val byName: Map<String, FoodReference> by lazy {
    // Missing or unreadable packaged data must never block a photo or a correction.
    runCatching {
        val text = FoodReference::class.java.getResourceAsStream("/nutrilens/foods.json")
            ?.bufferedReader()?.use { it.readText() } ?: return@runCatching emptyMap()
        buildMap {
            for (food in mealJson.decodeFromString<List<FoodReference>>(text)) {
                for (name in food.names) put(foodKey(name), food)
            }
        }
    }.getOrDefault(emptyMap())
}

internal fun referenceFor(name: String): FoodReference? = byName[foodKey(name)]

private val grams = Regex("""(?:^\d+(?:[.,]\d+)?\s*(?:г|гр)\.?\s+|\s+\d+(?:[.,]\d+)?\s*(?:г|гр)\.?$)""")

/** Only an exact, stand-alone ingredient, optionally with its weight. No fuzzy matching. */
internal fun referenceHint(note: String): String {
    val matches = note.lineSequence().take(20).mapNotNull { line ->
        referenceFor(foodKey(line).replace(grams, ""))
    }.distinct().take(5).toList()
    if (matches.isEmpty()) return ""
    return "Ориентиры USDA на 100 г съедобной части, только при точном совпадении продукта и приготовления. " +
        "Уточнения пользователя и этикетка важнее. Не добавляй эти продукты к списку еды.\n" +
        matches.joinToString("\n") {
            "${it.names.first()} — ${it.kcal} ккал, Б ${it.protein}, Ж ${it.fat}, У ${it.carbs} г"
        } + "\n"
}
