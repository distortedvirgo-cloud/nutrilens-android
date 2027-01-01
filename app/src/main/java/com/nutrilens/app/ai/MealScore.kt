package com.nutrilens.app.ai

import com.nutrilens.app.data.MISSING_MACROS
import com.nutrilens.app.data.MealEntity
import kotlin.math.abs
import kotlin.math.roundToInt

/** A rough macro balance for entries without an AI assessment. These broad scoring
 * bands are not dietary targets. A larger serving with the same ratios scores the same.
 * Keep in sync with web/src/ai/mealScore.ts. */
internal fun macroBalance(kcal: Double, protein: Double, fat: Double, carbs: Double): Int? {
    if (!kcal.isFinite() || kcal <= 0 || protein < 0 || fat < 0 || carbs < 0) return null
    val energy = atwaterKcal(protein, fat, carbs)
    if (!energy.isFinite() || energy <= 0 || abs(energy - kcal) > maxOf(8.0, kcal * .20)) return null
    val p = protein * 4 / energy * 100
    val f = fat * 9 / energy * 100
    val c = carbs * 4 / energy * 100
    // Score the distance in percentage points outside the bands, without abrupt cliffs.
    val penalty = (16 - p).coerceAtLeast(0.0) * 1.5 +
        (8 - f).coerceAtLeast(0.0) + (f - 42).coerceAtLeast(0.0) * .7 +
        (15 - c).coerceAtLeast(0.0) + (c - 65).coerceAtLeast(0.0) * .55
    return (90 - penalty).roundToInt().coerceIn(0, 90)
}

internal fun healthScoreOf(meal: MealEntity): Int? {
    meal.healthScore?.let { return it.coerceIn(0, 100) }
    if (MISSING_MACROS in meal.aiThoughts) return null
    return macroBalance(meal.calories, meal.protein, meal.fat, meal.carbs)
}

internal data class MealScore(val score: Double?, val note: String?)

/** Only on a new analysis. The model assesses the role of the food and portion in
 * context. A name match (e.g. "бургер с салатом") is never evidence by itself. */
internal fun mealScore(result: MealAnalysisResult, balance: Int?): MealScore {
    val ai = result.healthScore?.takeIf { it.isFinite() && it >= 0 }?.coerceAtMost(100.0)?.roundToInt()
    val original = MealScore(ai?.toDouble(), result.healthNote)
    if (ai == null || ai < 55 || balance == null || balance < 80 || ai >= balance) return original
    val portion = when (result.balanceSupport) {
        "vegetables" -> "овощей"
        "fruit" -> "фруктов или ягод"
        "legumes" -> "бобовых"
        else -> return original
    }
    // Move a conservative assessment towards the macro score, never below the AI score.
    val adjusted = ((ai + 2 * balance) / 3.0).roundToInt()
    return MealScore(adjusted.toDouble(), "Учтены баланс БЖУ и заметная порция $portion.")
}
