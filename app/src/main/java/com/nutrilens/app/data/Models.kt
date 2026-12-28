package com.nutrilens.app.data

import androidx.room.Embedded
import androidx.room.Relation

data class MealWithImages(
    @Embedded val meal: MealEntity,
    @Relation(parentColumn = "id", entityColumn = "mealId")
    val images: List<MealImageEntity>
)

data class DayData(
    val meals: List<MealWithImages>,
    val waterMl: Int,
    val weight: Double?,
    val workoutDone: Boolean
)