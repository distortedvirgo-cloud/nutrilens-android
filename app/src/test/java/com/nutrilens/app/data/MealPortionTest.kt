package com.nutrilens.app.data

import org.junit.Assert.*
import org.junit.Test

class MealPortionTest {
    private val lunch = MealPortion(
        MealEntity("m", "2026-02-03", "12:45", "Обед", 600.0, 40.0, 20.0, 65.0,
            aiThoughts = "Съедено 400 г", reasoning = "Итого 600 ккал", dailyGoalSnapshot = 2200.0),
        listOf(
            MealItemEntity("a", "m", "Первая часть", 150.0, calories = 240.0, protein = 20.0,
                fat = 8.0, carbs = 22.0, calorieDensity = 160.0, breakdown = "150 г × 160 ккал/100 г"),
            MealItemEntity("b", "m", "Вторая часть", 250.0, calories = 360.0, protein = 20.0,
                fat = 12.0, carbs = 43.0)
        )
    )

    @Test fun halfPortionScalesTheMealAndItsIngredients() {
        val half = requireNotNull(lunch.scaled(0.5))
        assertEquals(half, lunch.byWeight(200.0))
        assertEquals(300.0, half.meal.calories, 1e-9)
        assertEquals(20.0, half.meal.protein, 1e-9)
        assertEquals(10.0, half.meal.fat, 1e-9)
        assertEquals(32.5, half.meal.carbs, 1e-9)
        assertEquals(half.meal.calories, half.items.sumOf { it.calories }, 1e-9)
        assertEquals(75.0, half.items.first().weightG, 1e-9)
        assertEquals(160.0, half.items.first().calorieDensity, 1e-9)
        assertEquals(lunch.meal.dailyGoalSnapshot, half.meal.dailyGoalSnapshot)
        assertFalse(half.refinementContext().contains("600 ккал"))
        assertFalse(half.items.first().breakdown.contains("150 г"))
        assertTrue(half.refinementContext().contains("32,5"))
    }

    @Test fun weightRequiresEveryItemButPercentCanScaleWithoutGrams() {
        val unknown = lunch.copy(items = lunch.items.map { it.copy(weightG = 0.0) })
        assertNull(unknown.grams)
        assertNull(unknown.byWeight(200.0))
        assertEquals(450.0, unknown.scaled(0.75)!!.meal.calories, 1e-9)
        assertNull(lunch.copy(items = emptyList()).byWeight(200.0))
        assertEquals(0.5, parsePortionNumber("0,5")!!, 1e-9)
        assertNull(parsePortionNumber("1.2.3"))
        listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { assertNull(lunch.scaled(it)) }
    }

    @Test fun manualOverrideDoesNotReuseOldIngredientCaloriesOrMacros() {
        val hand = requireNotNull(lunch.manual(300.0, 20.0, 10.0, 32.5))
        assertFalse(hand.meal.energyConflict)
        assertTrue(lunch.manual(300.0, 40.0, 20.0, 65.0)!!.meal.energyConflict)
        assertEquals(lunch.grams, hand.grams)
        assertTrue(hand.items.none { it.knowsEnergy || it.knowsMacros })
        assertFalse(hand.refinementContext().contains("240 ккал"))
        assertFalse(hand.refinementContext().contains("Б0"))
        assertTrue(hand.scaled(0.5)!!.items.none { it.knowsEnergy || it.knowsMacros })
    }

    @Test fun preserveMissingValuesAndAvoidRoundingDrift() {
        val unknown = lunch.copy(
            meal = lunch.meal.copy(aiThoughts = "$CHECK_ESTIMATE $MISSING_MACROS"),
            items = lunch.items.map { it.copy(breakdown = MISSING_ENERGY) })
        val scaled = unknown.byWeight(133.3)!!
        assertTrue(scaled.meal.aiThoughts.contains(MISSING_MACROS))
        assertFalse(scaled.items.first().knowsEnergy)
        assertEquals(600.0, scaled.byWeight(400.0)!!.meal.calories, 1e-9)
        assertEquals(lunch, lunch.scaled(1.0))
    }

    @Test fun recipeUsesTheCookedWeightOnly() {
        val cooked = lunch.copy(meal = lunch.meal.copy(aiThoughts = "Из книги рецептов · 200 г"))
        assertEquals(200.0, cooked.grams!!, 1e-9)
        val half = cooked.byWeight(100.0)!!
        assertEquals(300.0, half.meal.calories, 1e-9)
        assertEquals(100.0, half.grams!!, 1e-9)
        assertEquals(100.0, half.manual(350.0, 25.0, 15.0, 30.0)!!.grams!!, 1e-9)
        val servings = lunch.copy(meal = lunch.meal.copy(aiThoughts = "Из книги рецептов · 1,5 порц."))
        assertNull(servings.grams)
        assertNull(servings.scaled(0.5)!!.grams)
    }
}
