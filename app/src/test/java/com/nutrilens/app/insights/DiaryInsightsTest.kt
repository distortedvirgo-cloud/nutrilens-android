package com.nutrilens.app.insights

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class DiaryInsightsTest {
    private val today = LocalDate.of(2026, 1, 1)

    @Test
    fun streakStartsTodayOrYesterdayAndStopsAtFirstGap() {
        val history = (1L..220).mapTo(mutableSetOf()) { today.minusDays(it).toString() }
        assertEquals(220, calcStreak(history, today))
        assertEquals(221, calcStreak(history + today.toString(), today))
        assertEquals(1, calcStreak(history - today.minusDays(2).toString(), today))
        assertEquals(0, calcStreak(history - today.minusDays(1).toString(), today))
    }

    @Test
    fun automaticCarbsUseRemainingCaloriesAndRespectManualGoals() {
        assertEquals(MacroGoals(180.0, 67.0, 169.0), effectiveMacroGoals(null, null, null, 2000.0, 100.0))
        assertEquals(MacroGoals(100.0, 80.0, 220.0), effectiveMacroGoals(100.0, 80.0, null, 2000.0, 100.0))
        assertEquals(0.0, effectiveMacroGoals(250.0, 100.0, null, 1800.0, null).carbs, 0.0)
        assertEquals(170.0, effectiveMacroGoals(100.0, 80.0, 170.0, 2000.0, null).carbs, 0.0)
    }

    @Test
    fun waterTargetUsesFallbackAndTrainingAllowance() {
        assertEquals(2000, waterNormaMl(null, false))
        assertEquals(2000, waterNormaMl(0.0, false))
        assertEquals(2950, waterNormaMl(70.0, true))
    }
}
