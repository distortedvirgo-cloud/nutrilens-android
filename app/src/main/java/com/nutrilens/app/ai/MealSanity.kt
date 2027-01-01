package com.nutrilens.app.ai

import com.nutrilens.app.data.CHECK_ESTIMATE
import com.nutrilens.app.data.MISSING_ENERGY
import com.nutrilens.app.data.MISSING_MACROS
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun atwaterKcal(protein: Double, fat: Double, carbs: Double): Double =
    protein * 4 + fat * 9 + carbs * 4

private fun Double.valid() = isFinite() && this >= 0
private fun Double.clean() = if (valid()) this else 0.0
private fun round1(v: Double) = (v * 10).roundToInt() / 10.0
private fun close(a: Double, b: Double) = abs(a - b) <= maxOf(3.0, b * .05)
private fun mismatch(kcal: Double, macros: Double) =
    macros > 0 && kcal > 0 && abs(kcal - macros) > maxOf(30.0, kcal * .25)

private fun AnalyzedItemResult.hasMacros() = protein.valid() && fat.valid() && carbs.valid()
private fun AnalyzedItemResult.fromSource() = nutritionSource == "label" || nutritionSource == "user"

/** Explicit nutrition per 100 g only. Never scale estimated portion macros a second time. */
private fun AnalyzedItemResult.withLabelMacros(): AnalyzedItemResult {
    if (!fromSource() || !weightG.valid() || weightG == 0.0) return this
    fun scaled(per100: Double?, fallback: Double) =
        per100?.takeIf { it in 0.0..100.0 }?.let { it * weightG / 100 } ?: fallback
    return copy(protein = scaled(proteinPer100g, protein), fat = scaled(fatPer100g, fat),
        carbs = scaled(carbsPer100g, carbs))
}

private fun conflictFor(item: AnalyzedItemResult, total: Double): Boolean {
    val expected = item.weightG * item.calorieDensity / 100
    return expected > 0 && total > 0 && !close(item.calories, expected) && close(total, expected)
}

private data class Row(
    val source: AnalyzedItemResult,
    val item: AnalyzedItemResult,
    val conflict: Boolean,
    val unusual: Boolean
)

private fun checkItem(input: AnalyzedItemResult): Row {
    val r = input.withLabelMacros()
    val weight = r.weightG.clean()
    val density = r.calorieDensity.clean()
    val portion = (weight * density / 100).clean()
    val macros = if (r.hasMacros()) atwaterKcal(r.protein, r.fat, r.carbs).clean() else 0.0
    // Never infer calories from a subset of P/F/C. The reference table is advisory only.
    val kcal = when {
        r.calories.clean() > 0 -> r.calories
        portion > 0 -> portion
        else -> macros
    }
    val conflict = portion > 0 && !close(kcal, portion)
    val ref = if (!r.fromSource() && weight > 0) referenceFor(r.name) else null
    val typical = (ref?.kcal ?: 0.0) * weight / 100
    val unusual = typical > 0 && kcal > 0 && abs(kcal - typical) > maxOf(40.0, .4 * typical)
    val notes = buildList {
        if (kcal <= 0) add(MISSING_ENERGY)
        if (!r.hasMacros()) add(MISSING_MACROS)
        when (r.nutritionSource) {
            "label" -> add("По этикетке.")
            "user" -> add("По вашим данным.")
            else -> if (ref != null) add("Оценка ИИ сверена со справочником USDA.")
        }
        if (!conflict && kcal > 0 && r.hasMacros() && r.breakdown.isNotBlank()) add(r.breakdown.trim())
    }
    val item = r.copy(
        name = r.name.trim(),
        weightG = if (weight <= 0 && density > 0) (kcal / density * 100).clean() else weight,
        calorieDensity = density, calories = kcal,
        protein = r.protein.clean(), fat = r.fat.clean(), carbs = r.carbs.clean(),
        breakdown = notes.joinToString(" ")
    )
    return Row(r, item, conflict, unusual)
}

internal fun sanitizeItem(item: AnalyzedItemResult): AnalyzedItemResult = checkItem(item).item

/** Keep the model total unless the detail is complete and has independent support.
 * This is mirrored in web/src/ai/mealSanity.ts and tested with the same fixtures. */
fun finalizeMeal(result: MealAnalysisResult): MealAnalysisResult {
    val rows = result.items.map(::checkItem).filter { it.item.name.isNotBlank() || it.item.calories > 0 }
    val items = rows.map { it.item }
    val sum = items.sumOf { it.calories }
    val total = result.calories.clean()
    val full = result.protein.valid() && result.fat.valid() && result.carbs.valid()
    val energy = if (full) atwaterKcal(result.protein, result.fat, result.carbs).clean() else 0.0
    val duplicate = items.distinctBy { Triple(foodKey(it.name), it.weightG, it.calories) }.size < items.size
    val consistent = !duplicate && rows.isNotEmpty() && rows.size == result.items.size &&
        rows.all { it.item.calories > 0 && !it.conflict }
    val drift = total > 0 && sum > 0 && abs(total - sum) > maxOf(30.0, total * .10)
    val completeMacros = consistent && rows.all { it.source.hasMacros() }
    val macroSum = items.sumOf { atwaterKcal(it.protein, it.fat, it.carbs) }
    val backed = completeMacros && macroSum > 0 && !mismatch(sum, macroSum)
    // In particular, a missing row, a repeat or one zero-valued ingredient cannot erase a total.
    val useSum = consistent && drift && (
        (energy > 0 && close(energy, sum) && !close(energy, total)) ||
            (backed && mismatch(total, energy) && items.size > 1)
        )
    val calories = when {
        useSum -> sum
        total > 0 -> total
        consistent -> sum
        energy > 0 -> energy
        else -> 0.0
    }
    // A single row can contain nutrition for 100 g despite a correct meal total.
    // Keep the usable weight when the total is corroborated by weight × density.
    val single = items.singleOrNull()
    val confirmsPortion = single != null && conflictFor(single, total) && foodKey(single.name) == foodKey(result.name)
    val useMacros = backed && close(sum, calories) &&
        (useSum || mismatch(calories, energy) || (full && energy == 0.0))
    val canFill = consistent && !drift && close(sum, calories)
    fun macro(value: Double, field: (AnalyzedItemResult) -> Double): Double = when {
        useMacros -> items.sumOf(field)
        value.valid() -> value
        canFill && rows.all { field(it.source).valid() } -> items.sumOf(field)
        else -> Double.NaN
    }
    val p = macro(result.protein) { it.protein }
    val f = macro(result.fat) { it.fat }
    val c = macro(result.carbs) { it.carbs }
    val missing = !p.valid() || !f.valid() || !c.valid()
    val conflict = rows.any { it.conflict }
    val question = result.clarification.trim().take(160)
    val reason = when {
        duplicate -> "Одинаковые позиции могут быть разными ракурсами. Уточните число порций."
        conflict -> "Вес и калорийность на 100 г расходятся с порцией. Уточните вес или этикетку."
        useSum || useMacros -> "Итог пересчитан по составу. Проверьте порции."
        rows.any { it.item.calories <= 0 } -> "Часть состава без калорий. Учтена общая оценка блюда."
        drift -> "Сумма продуктов расходится с итогом. Проверьте состав и порции."
        !missing && mismatch(calories, atwaterKcal(p, f, c)) -> "Калории расходятся с БЖУ. Уточните состав."
        rows.any { it.unusual } -> "Для продукта «${rows.first { it.unusual }.item.name}» сохранена оценка ИИ. Она отличается от справочной. Уточните вес или способ приготовления."
        else -> question
    }
    val warning = listOf(reason, if (missing) MISSING_MACROS else "").filter { it.isNotBlank() }
    val confidence = result.confidenceScore.clean()
    val name = result.name.trim().ifBlank {
        items.map { it.name }.filter { it.isNotEmpty() }.joinToString(", ").ifBlank { "Приём пищи" }
    }
    val balance = if (duplicate || conflict || drift || missing || rows.any { it.item.calories <= 0 }) null
        else macroBalance(calories, p, f, c)
    val assessment = mealScore(result, balance)
    return result.copy(
        name = name,
        calories = calories.clean().roundToInt().toDouble(),
        protein = round1(p.clean()), fat = round1(f.clean()), carbs = round1(c.clean()),
        confidenceScore = if (confidence == 0.0) 0.0 else confidence.coerceIn(1.0, if (warning.isEmpty()) 10.0 else 5.0),
        healthScore = assessment.score, healthNote = assessment.note, balanceSupport = "",
        aiThoughts = if (warning.isEmpty() || calories <= 0) result.aiThoughts
            else CHECK_ESTIMATE + " " + warning.joinToString(" "),
        // A contradictory detail table is more confusing than a single marked estimate.
        items = when {
            confirmsPortion -> listOf(single.copy(calories = total, protein = p.clean(),
                fat = f.clean(), carbs = c.clean(), breakdown = if (missing) MISSING_MACROS else "По весу порции."))
            (drift && !useSum) || conflict || (duplicate && !close(sum, calories)) -> emptyList()
            else -> items
        }
    )
}

fun isNoFood(result: MealAnalysisResult): Boolean =
    result.items.isEmpty() && result.calories <= 0.0 && result.name.contains("не найден", ignoreCase = true)

internal const val NO_ENERGY_ERROR = "Не удалось определить калорийность. Уточните состав или вес порции."
const val NO_FOOD_ERROR = "Еда на фото не найдена"

internal fun MealAnalysisResult.requireMeal() {
    if (calories.isFinite() && calories > 0) return
    if (items.isNotEmpty() || !isNoFood(this) && name.isNotBlank()) {
        throw RuntimeException(NO_ENERGY_ERROR)
    }
    val why = aiThoughts.trim().take(160)
    throw RuntimeException(if (why.isEmpty()) NO_FOOD_ERROR else "$NO_FOOD_ERROR: $why")
}
