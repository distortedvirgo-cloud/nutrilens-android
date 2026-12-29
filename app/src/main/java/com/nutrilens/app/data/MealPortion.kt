package com.nutrilens.app.data

import kotlin.math.abs

internal const val MANUAL_NUTRITION = "КБЖУ указаны вручную."
internal const val MISSING_MACROS = "БЖУ указаны не полностью."
internal const val MISSING_ENERGY = "Нет данных о калорийности."
internal const val CHECK_ESTIMATE = "Проверьте оценку."
internal const val EDITED_PORTION = "Порция изменена вручную."
private const val RECIPE = "Из книги рецептов"
private val servingSize = Regex("""^Из книги рецептов · ([0-9]+(?:[.,][0-9]+)?) (г|порц[.])""")

internal fun portionNumber(value: Double): String =
    java.math.BigDecimal.valueOf(value).setScale(2, java.math.RoundingMode.HALF_UP)
        .stripTrailingZeros().toPlainString().replace('.', ',')

internal fun parsePortionNumber(text: String): Double? {
    val cleaned = text.trim().replace(',', '.')
    if (!cleaned.matches(Regex("""(?:[0-9]+(?:[.][0-9]*)?|[.][0-9]+)"""))) return null
    return cleaned.toDoubleOrNull()?.takeIf { it.isFinite() }
}

internal val MealItemEntity.knowsEnergy: Boolean
    get() = MISSING_ENERGY !in breakdown

internal val MealItemEntity.knowsMacros: Boolean
    get() = MISSING_MACROS !in breakdown && (protein + fat + carbs > 0 || calories == 0.0)

internal val MealEntity.energyConflict: Boolean
    get() {
        val estimate = 4 * protein + 9 * fat + 4 * carbs
        return MISSING_MACROS !in aiThoughts && estimate > 0 && abs(estimate - calories) > maxOf(30.0, calories * 0.25)
    }

/** Снимок для редактирования. Любой пересчёт начинается с исходных значений, округление только в UI. */
internal data class MealPortion(val meal: MealEntity, val items: List<MealItemEntity>) {
    val fromRecipe: Boolean get() = meal.aiThoughts.startsWith(RECIPE)
    private val serving get() = servingSize.find(meal.aiThoughts)?.groupValues

    // У рецепта веса ингредиентов до приготовления не равны весу готового блюда.
    val grams: Double? get() = if (fromRecipe) {
        serving?.takeIf { it[2] == "г" }?.let { parsePortionNumber(it[1]) }?.takeIf { it > 0 }
    } else {
        items.takeIf { list -> list.isNotEmpty() && list.all { it.weightG > 0 } }
            ?.sumOf { it.weightG }?.takeIf { it.isFinite() }
    }

    private fun servingNote(factor: Double): String? {
        if (!fromRecipe) return null
        val values = serving ?: return RECIPE
        val amount = parsePortionNumber(values[1])?.times(factor)?.takeIf { it.isFinite() } ?: return RECIPE
        return "$RECIPE · ${portionNumber(amount)} ${values[2]}"
    }

    fun scaled(factor: Double): MealPortion? {
        if (factor <= 0 || !factor.isFinite()) return null
        if (factor == 1.0) return this
        val changed = meal.copy(
            calories = meal.calories * factor, protein = meal.protein * factor,
            fat = meal.fat * factor, carbs = meal.carbs * factor,
            aiThoughts = (listOfNotNull(servingNote(factor)) +
                listOf(MANUAL_NUTRITION, CHECK_ESTIMATE, MISSING_MACROS).filter { it in meal.aiThoughts } +
                EDITED_PORTION).joinToString(" "),
            reasoning = "", healthNote = null
        )
        val rows = items.map { item ->
            item.copy(
                weightG = item.weightG * factor,
                calories = item.calories * factor, protein = item.protein * factor,
                fat = item.fat * factor, carbs = item.carbs * factor,
                portionBasis = EDITED_PORTION,
                // Старая разбивка может содержать исходные граммы и калории.
                breakdown = listOf(MISSING_ENERGY, MISSING_MACROS)
                    .filter { it in item.breakdown }.joinToString(" ")
            )
        }
        if (rows.any { !validAmounts(it.weightG, it.calories, it.protein, it.fat, it.carbs) }) return null
        return MealPortion(changed, rows).takeIf { validAmounts(changed.calories, changed.protein, changed.fat, changed.carbs) }
    }

    fun byWeight(weightG: Double): MealPortion? = grams?.let { scaled(weightG / it) }

    fun manual(calories: Double, protein: Double, fat: Double, carbs: Double): MealPortion? {
        if (!validAmounts(calories, protein, fat, carbs)) return null
        if (meal.calories == calories && meal.protein == protein && meal.fat == fat && meal.carbs == carbs) return this
        // По сумме КБЖУ нельзя определить вклад каждого продукта. Имена и веса сохраняются.
        val updated = meal.copy(
            calories = calories, protein = protein, fat = fat, carbs = carbs,
            aiThoughts = listOfNotNull(servingNote(1.0), MANUAL_NUTRITION).joinToString(" "), confidenceScore = 0.0,
            reasoning = "", healthNote = null, healthScore = null
        )
        return MealPortion(updated, items.map { it.copy(
            calorieDensity = 0.0, calories = 0.0, protein = 0.0, fat = 0.0, carbs = 0.0,
            portionBasis = "", breakdown = "$MISSING_ENERGY $MISSING_MACROS"
        ) })
    }

    fun refinementContext(): String = buildString {
        appendLine("Название: ${meal.name}")
        servingNote(1.0)?.let { appendLine("$it. Веса ингредиентов могут быть до приготовления.") }
        if (MANUAL_NUTRITION in meal.aiThoughts) appendLine("Итог пользователь ввёл вручную. Сохрани его, если правка его не меняет.")
        if (EDITED_PORTION in meal.aiThoughts) appendLine("Пользователь изменил размер порции. В расчёте учтена съеденная часть, фото может показывать больше.")
        append("КБЖУ: ${portionNumber(meal.calories)} ккал")
        if (MISSING_MACROS in meal.aiThoughts) append(", $MISSING_MACROS")
        else append(", Б ${portionNumber(meal.protein)} / Ж ${portionNumber(meal.fat)} / У ${portionNumber(meal.carbs)}")
        if (items.isNotEmpty()) append("\nПо продуктам:")
        items.forEach { item ->
            append("\n- ${item.name}")
            if (item.weightG > 0) append(" ${portionNumber(item.weightG)} г")
            if (item.knowsEnergy && item.calories > 0) append(", ${portionNumber(item.calories)} ккал")
            if (item.knowsMacros && item.protein + item.fat + item.carbs > 0) {
                append(" (Б${portionNumber(item.protein)} Ж${portionNumber(item.fat)} У${portionNumber(item.carbs)})")
            }
        }
    }

    private fun validAmounts(vararg amounts: Double) = amounts.all { it >= 0 && it <= Int.MAX_VALUE.toDouble() }
}
