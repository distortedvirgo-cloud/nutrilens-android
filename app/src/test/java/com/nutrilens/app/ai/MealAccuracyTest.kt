package com.nutrilens.app.ai

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class MealAccuracyTest {
    @Test fun sharedCases() {
        val text = checkNotNull(javaClass.getResourceAsStream("/meal-cases.json")).bufferedReader().use { it.readText() }
        val cases = mealJson.parseToJsonElement(text).jsonArray
        for (test in cases) {
            val row = test.jsonObject
            val title = row.getValue("title").jsonPrimitive.content
            val expected = row.getValue("expected").jsonArray.map { it.jsonPrimitive.double }
            val meal = finalizeMeal(mealJson.decodeFromJsonElement<MealAnalysisResult>(row.getValue("input")))
            assertEquals(title, expected, listOf(meal.calories, meal.protein, meal.fat, meal.carbs))
            assertEquals(title, row.getValue("warn").jsonPrimitive.boolean, meal.confidenceScore <= 5)
            assertEquals(title, expected.first() > 0, runCatching { meal.requireMeal() }.isSuccess)
        }
    }

    @Test fun strictReferenceMatching() {
        assertEquals(130.0, referenceFor("  РИС  отварной ")!!.kcal, 0.0)
        assertEquals(365.0, referenceFor("рис сухой")!!.kcal, 0.0)
        assertTrue(referenceHint("200 г рис варёный").contains("130"))
        assertTrue(referenceHint("рис с курицей 200 г").isEmpty())
        assertTrue(referenceHint("рис").isEmpty())
        assertTrue(referenceHint("рис отварной 200 г с маслом").isEmpty())
        assertFalse(buildMealAnalysisPrompt("", "рис отварной", currentResultContext = "Рецепт").contains("Ориентиры USDA"))
    }
}
