package com.nutrilens.app.ai

import com.nutrilens.app.data.MealEntity
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class MealScoreTest {
    @Test fun sharedAssessmentCases() {
        val json = checkNotNull(javaClass.getResourceAsStream("/meal-score-cases.json"))
            .bufferedReader().use { it.readText() }
        for (case in mealJson.parseToJsonElement(json).jsonArray) {
            val row = case.jsonObject
            val raw = mealJson.decodeFromJsonElement<MealAnalysisResult>(row.getValue("input"))
            val result = finalizeMeal(raw)
            val entry = MealEntity("id", "2026-01-01", "12:30", raw.name, result.calories,
                result.protein, result.fat, result.carbs, result.aiThoughts, healthScore = result.healthScore?.toInt())
            assertEquals(raw.name, row.getValue("stored").jsonPrimitive.intOrNull, entry.healthScore)
            assertEquals(raw.name, row.getValue("shown").jsonPrimitive.intOrNull, healthScoreOf(entry))
            row["note"]?.let { assertTrue(raw.name, result.healthNote.orEmpty().contains(it.jsonPrimitive.content)) }
            assertEquals(raw.name, result.healthScore, finalizeMeal(result).healthScore)
            val plain = finalizeMeal(raw.copy(healthScore = null, healthNote = null, balanceSupport = ""))
            assertEquals(raw.name, plain, result.copy(healthScore = null, healthNote = null))
        }
    }

    @Test fun promptSeparatesMealQualityFromCertaintyAndDietGoals() {
        val prompt = buildMealAnalysisPrompt("сушка", "курица с овощами")
        for (anchor in listOf("balance_support", "95–100", "confidence_score", "перекуса", "режима сушки")) {
            assertTrue(anchor, prompt.contains(anchor))
        }
    }
}
