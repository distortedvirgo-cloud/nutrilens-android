package com.nutrilens.app.insights

import com.nutrilens.app.data.BodyMeasurementEntity
import com.nutrilens.app.data.FatBurnProgramCodec
import com.nutrilens.app.data.WeightEntity
import com.nutrilens.app.data.calibrationStatus
import com.nutrilens.app.insights.FatBurnPlanner.DayValue
import com.nutrilens.app.insights.FatBurnPlanner.Pace
import com.nutrilens.app.insights.FatBurnProgram.PhaseType
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class CutCalibrationTest {
    private val start = LocalDate.of(2026, 12, 12)
    private val pause = LocalDate.of(2026, 12, 29)
    private val back = LocalDate.of(2027, 1, 9)
    private val today = back.plusDays(7)
    private val original = FatBurnProgram.create(start, 19.0, 15.0, 80.0, true)
    private val paused = FatBurnProgram.pause(original, pause)
    private val resumed = FatBurnProgram.resume(paused, back)
    private fun sample(day: Long, number: Double) = DayValue(back.plusDays(day), number)
    private val weights = listOf(sample(2, 82.0), sample(4, 82.0), sample(7, 82.0))
    private val fat = listOf(sample(2, 21.0), sample(7, 21.4))

    @Test fun oldPausedProgramRecoversWithoutHolidayMeasurements() {
        val oldJson = """{"startDate":"2026-12-12","pausedSince":"2026-12-29","startWeight":80,
            "startFat":19,"target":15,"phases":[{"type":"block","startDate":"2026-12-12","plannedWeeks":8}]}"""
        val old = FatBurnProgramCodec.decode(oldJson)!!
        assertTrue(old.paused)
        val pre = pause.minusDays(1)
        val snapshot = CutCalibration.capture(
            old, pre,
            listOf(DayValue(pre, 79.0), sample(-1, 87.0), sample(0, 88.0)),
            listOf(DayValue(pre.minusDays(6), 18.0), DayValue(pre, 18.0), sample(-1, 12.0)), null
        )
        assertEquals(79.0, snapshot.pauseWeightKg!!, 0.001)
        assertEquals(18.0, snapshot.pauseFatPercent!!, 0.001)
        assertNull(snapshot.pauseCalories)
        assertEquals(snapshot, FatBurnProgramCodec.decode(FatBurnProgramCodec.encode(snapshot)))
    }

    @Test fun holidaySpikeCannotSetWeightFatOrCompleteTheGoal() {
        val result = calibrationStatus(resumed, today,
            listOf(-5L, 0, 1, 7, 8).map { WeightEntity(back.plusDays(it).toString(), if (it == 7L) 80.0 else 90.0) },
            listOf(-18L, -15, -3, 0, 1, 7, 10).map {
                BodyMeasurementEntity(date = back.plusDays(it).toString(), fatPercent = 14.0)
            })
        assertEquals(1, result.weightCount)
        assertEquals(1, result.fatCount)
        assertFalse(result.weightReady)
        assertNull(result.stableWeight)
        assertNull(result.confirmFat)
        assertNull(result.fatChange(back))
        assertFalse(FatBurnProgram.onCheckIn(resumed, today, result.trendFat, 0,
            80.0, true, confirmFat = result.confirmFat).changed)
    }

    @Test fun freshMeasurementsMustBeIndependentConsistentAndRecent() {
        fun state(body: List<DayValue>, scale: List<DayValue> = weights) =
            CutCalibration.status(resumed, today, scale, body)
        assertNull(state(listOf(sample(5, 21.0), sample(7, 21.0))).confirmFat)
        assertNull(state(listOf(sample(2, 19.0), sample(7, 22.0))).confirmFat)
        assertNull(state(listOf(sample(2, 0.0), sample(7, 19.0))).confirmFat)
        assertFalse(state(fat, listOf(sample(2, 82.0), sample(2, 82.2), sample(6, 81.7))).weightReady)
        assertFalse(state(fat, listOf(sample(4, 82.0), sample(5, 82.2), sample(7, 81.7))).weightReady)
        val daily = state(fat + sample(6, 21.2))
        assertEquals(21.4, daily.confirmFat!!, 0.001)
        assertEquals(0.4, daily.fatChange(back)!!, 0.001)
        assertNull(daily.fatChange(today))
        val stale = CutCalibration.status(resumed, today.plusDays(8), weights, fat)
        assertNull(stale.confirmFat)
        assertFalse(stale.weightReady)
        val beforeNewBlock = CutCalibration.status(original, start.plusDays(1), weights,
            listOf(DayValue(start.minusDays(4), 14.0), DayValue(start, 14.0)))
        assertNull(beforeNewBlock.confirmFat)
    }

    @Test fun confirmedGainAdjustsRemainingScheduleWithoutResettingTheClock() {
        val state = CutCalibration.status(resumed, today, weights, fat)
        assertTrue(state.weightReady)
        assertEquals(82.0, state.stableWeight!!, 0.001)
        assertEquals(21.2, state.trendFat!!, 0.001)
        val adjusted = CutCalibration.project(resumed, today, state.trendFat!!, state.stableWeight!!, true, Pace.NORMAL)
        assertEquals(original.startDate, adjusted.startDate)
        assertEquals(original.startFat, adjusted.startFat, 0.0)
        assertEquals(original.target, adjusted.target, 0.0)
        assertEquals(today, adjusted.calibratedAt)
        assertEquals(24, FatBurnProgram.daysInPhase(adjusted, today))
        assertTrue(FatBurnProgram.forecast(adjusted, today)!!.weeksLow > FatBurnProgram.forecast(resumed, today)!!.weeksLow)
        assertEquals(PhaseType.BREAK, adjusted.phases[1].type)
        assertEquals(PhaseType.MAINTENANCE, adjusted.phases.last().type)
        assertEquals(adjusted, FatBurnProgramCodec.decode(FatBurnProgramCodec.encode(adjusted)))
        assertEquals(adjusted, CutCalibration.project(adjusted, today, 21.2, 82.0, true, Pace.NORMAL))
    }

    @Test fun freshProgressCanShortenTheForecastAndConfirmedGoalEndsTheCut() {
        val fast = CutCalibration.project(resumed, today, 16.0, 78.0, true, Pace.FAST)
        assertEquals(1, fast.blockCount)
        assertTrue(fast.currentPhase!!.plannedWeeks < resumed.currentPhase!!.plannedWeeks)
        val achieved = CutCalibration.status(resumed, today, weights, listOf(sample(3, 15.3), sample(7, 15.1)))
        val next = FatBurnProgram.onCheckIn(resumed, today, achieved.trendFat, 0, 82.0, true, confirmFat = achieved.confirmFat)
        assertEquals(PhaseType.MAINTENANCE, next.program.currentPhase!!.type)
        val maintaining = CutCalibration.project(next.program, today, 20.0, 82.0, true, Pace.NORMAL)
        assertEquals(next.program.phases, maintaining.phases)
        assertEquals(20.0, maintaining.calibratedFatPercent!!, 0.0)
        assertFalse(maintaining.inActiveBlock)
    }

    @Test fun anotherPauseResetsReadinessAndDoesNotDiscardFinishedBlocks() {
        val plan = FatBurnProgram.create(start, 28.0, 15.0, 80.0, true)
        val rest = FatBurnProgram.onCheckIn(plan, start.plusWeeks(8), 25.0, 0, 77.0, true).program
        assertEquals(PhaseType.BREAK, rest.currentPhase!!.type)
        val at = start.plusWeeks(9)
        val update = CutCalibration.project(rest, at, 25.2, 77.0, true, Pace.GENTLE)
        assertEquals(rest.phases.take(2), update.phases.take(2))
        assertEquals(7, FatBurnProgram.breakDaysLeft(update, at))
        val next = FatBurnProgram.resume(FatBurnProgram.pause(update, at), at.plusDays(9))
        assertEquals(7, FatBurnProgram.breakDaysLeft(next, at.plusDays(9)))
        assertNull(next.calibratedAt)
        assertNull(next.calibratedFatPercent)
        assertFalse(next.inActiveBlock)
    }

    @Test fun remainingScheduleRespectsPaceHistoryAndRecoveryAcrossBodySizes() {
        for (pace in Pace.entries) for (male in listOf(true, false)) for (elapsed in listOf(0, 7, 24, 49)) {
            val target = if (male) 14.0 else 22.0
            val p = FatBurnProgram.create(start, target + 9, target, 80.0, male, pace)
            for (gap in listOf(0.6, 1.0, 2.5, 4.0, 10.0, 20.0)) {
                val at = start.plusDays(elapsed.toLong())
                val projection = CutCalibration.project(p, at, target + gap, 80.0, male, pace)
                assertEquals(elapsed, FatBurnProgram.daysInPhase(projection, at))
                assertEquals(PhaseType.MAINTENANCE, projection.phases.last().type)
                assertEquals(target, projection.phases.dropLast(1).last().targetFat!!, 0.0)
                projection.phases.dropLast(1).forEachIndexed { index, phase ->
                    if (index % 2 == 0) {
                        assertEquals(PhaseType.BLOCK, phase.type)
                        assertTrue(phase.plannedWeeks in 3..8)
                    } else {
                        assertEquals(PhaseType.BREAK, phase.type)
                        assertEquals(2, phase.plannedWeeks)
                    }
                }
            }
        }
    }

    @Test fun missingDiaryIsNotEvidenceOfProteinDeficiencyOrMuscleLoss() {
        val review = CheckInPlanner.review(emptyList(), 7, 2150.0, 150.0, 2, null)
        assertEquals(FatBurnPlanner.MuscleSignal.YELLOW, review.signal)
        assertTrue(review.signalNote.contains("неполному дневнику"))
        val complete = CheckInPlanner.review((1L..7L).map {
            CheckInPlanner.Day(today.minusDays(it), 2100.0, 60.0, false)
        }, 7, 2150.0, 150.0, 2, null)
        assertEquals(FatBurnPlanner.MuscleSignal.RED, complete.signal)
    }

    private fun planInput() = FatBurnPlanner.Input(
        male = true, heightCm = null, weightKg = 82.0,
        weights = weights, dailyCalories = emptyList(),
        fatPercent = 21.2, targetFatPercent = 15.0, previousCalories = 2700.0,
        today = today, phaseStart = back, tdeeHint = 2700.0
    )

    @Test fun resumeRestoresCutNotMaintenanceAndNeverMakesUpHolidaySurplus() {
        val normal = FatBurnPlanner.resumePlan(planInput(), 2100.0)
        assertTrue(normal.calories in 1950.0..2250.0)
        assertTrue(normal.calories >= normal.floor)
        val noSnapshot = FatBurnPlanner.resumePlan(planInput(), null)
        assertTrue(noSnapshot.calories < 2500.0)
        val pausedPlan = CutCalibration.capture(original, pause, emptyList(), emptyList(), 2100.0)
        assertEquals(2100.0, pausedPlan.pauseCalories!!, 0.0)
        assertEquals(pausedPlan, FatBurnProgramCodec.decode(FatBurnProgramCodec.encode(pausedPlan)))
    }

    @Test fun recalibrationUpdatesMacrosWithoutAutomaticCalorieCutsAndHonorsFloor() {
        val ctx = FatBurnPlanner.CheckInContext(
            previousProtein = 140.0, previousFat = 70.0, previousCarbs = 200.0, trendWeeklyPercent = null,
            diaryDays = 1, diaryNeeded = 5, periodDays = 7, signal = FatBurnPlanner.MuscleSignal.GREEN,
            hungerHighTwice = false, previousFlatWeeks = 0, daysInPhase = 7, refreshMacros = true
        )
        val input = planInput().copy(previousCalories = 2150.0)
        val update = FatBurnPlanner.checkIn(input, ctx)
        assertEquals(2150.0, update.plan.calories, 0.0)
        assertEquals(FatBurnPlanner.compute(input).protein, update.plan.protein, 0.0)
        assertNull(update.ratePercent)
        val low = FatBurnPlanner.checkIn(input.copy(previousCalories = 1200.0), ctx.copy(refreshMacros = false))
        assertTrue(low.plan.calories >= low.plan.floor)
        assertTrue(low.changed)
    }
}
