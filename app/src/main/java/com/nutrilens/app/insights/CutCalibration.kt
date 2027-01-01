package com.nutrilens.app.insights

import com.nutrilens.app.insights.FatBurnPlanner.DayValue
import com.nutrilens.app.insights.FatBurnProgram.PhaseType
import com.nutrilens.app.insights.FatBurnProgram.Program
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Данные для недельного решения, без изменения записей дневника. Вес и процент
 * жира — разные сигналы. Прибавка на весах не превращается автоматически в жир.
 */
object CutCalibration {
    const val SETTLING_DAYS = 2L
    private const val FAT_WINDOW = 21L
    private const val MAX_GAP_PERCENT = 2.0

    data class Status(
        val weightPoints: List<Trend.Point>,
        val weightReady: Boolean,
        val fatCount: Int,
        val trendFat: Double?,
        val confirmFat: Double?,
        val latestFat: Trend.Point?,
        val comparisonFat: Trend.Point?
    ) {
        val stableWeight: Double? get() = weightPoints.lastOrNull()?.trend?.takeIf { weightReady }
        val weightCount: Int get() = weightPoints.size

        /** Только новое измерение, а не одна и та же пара каждый чек-ин. */
        fun fatChange(since: LocalDate): Double? {
            val current = latestFat ?: return null
            val previous = comparisonFat ?: return null
            return if (current.date > since && confirmFat != null) current.raw - previous.raw else null
        }
    }

    fun status(
        program: Program?,
        today: LocalDate,
        weights: List<DayValue>,
        fat: List<DayValue>
    ): Status {
        val resume = program?.resumedAt?.plusDays(SETTLING_DAYS)
        val weightStart = maxOf(today.minusDays(90), resume ?: LocalDate.MIN)
        val points = Trend.smooth(weights.filter { it.date in weightStart..today && it.value in 30.0..300.0 })
        val ready = resume == null || (points.size >= 3 && points.last().date >= today.minusDays(7) &&
            ChronoUnit.DAYS.between(points.first().date, points.last().date) >= 4)
        val start = maxOf(today.minusDays(FAT_WINDOW - 1), resume ?: LocalDate.MIN,
            program?.currentPhase?.startDate ?: LocalDate.MIN)
        val tape = Trend.smoothByCount(fat.filter { it.date in start..today && it.value in 3.0..60.0 })
        val last = tape.lastOrNull()
        // При ежедневных записях сравниваем разнесённые во времени точки.
        val prior = last?.let { latest -> tape.lastOrNull { it.date <= latest.date.minusDays(3) } }
        val confirmed = if (last != null && prior != null && last.date >= today.minusDays(7) &&
            abs(last.raw - prior.raw) <= MAX_GAP_PERCENT) maxOf(last.raw, prior.raw) else null
        return Status(points, ready, tape.size, last?.trend, confirmed, last, prior)
    }

    /**
     * Снимок на случай, когда паузу нажали до обновления приложения. Используем
     * только историю до неё. Данные новой версии сохраняются при нажатии «Пауза».
     */
    fun capture(
        program: Program,
        date: LocalDate,
        weights: List<DayValue>,
        fat: List<DayValue>,
        calories: Double?
    ): Program {
        val state = status(program, date, weights, fat)
        val weight = state.stableWeight ?: program.pauseWeightKg ?: program.startWeight
        val estimate = if (state.weightReady && state.confirmFat != null) state.trendFat else null
        val baseline = estimate ?: program.calibratedFatPercent ?: program.pauseFatPercent
            ?: program.currentPhase?.startFat ?: program.startFat
        return program.copy(
            pauseWeightKg = weight.takeIf { it in 30.0..300.0 },
            pauseFatPercent = baseline.takeIf { it in 3.0..60.0 },
            pauseCalories = calories?.takeIf { it.isFinite() && it > 0.0 }
        )
    }

    /** Пересчитываем оставшуюся часть пути. Часы блока не сбрасываются. */
    fun project(
        p: Program,
        today: LocalDate,
        fat: Double,
        weight: Double,
        male: Boolean,
        pace: FatBurnPlanner.Pace?
    ): Program {
        val phase = p.currentPhase ?: return p
        if (p.paused || p.completed || fat !in 3.0..60.0 || weight !in 30.0..300.0) return p
        val calibrated = p.copy(calibratedAt = today, calibratedFatPercent = fat)
        // Поддержание тоже учитывает замеры, но само не запускает новый дефицит.
        if (phase.type == PhaseType.MAINTENANCE || fat <= p.target + FatBurnProgram.TARGET_TOLERANCE) return calibrated
        val stages = p.phases.take(p.current).toMutableList()
        val nextIndex = phase.index + 1
        if (phase.type == PhaseType.BREAK) {
            stages += phase
            stages += FatBurnProgram.planBlocks(fat, p.target, weight, male, nextIndex, pace)
        } else {
            val spent = FatBurnProgram.daysInPhase(p, today) / 7
            val capacity = FatBurnProgram.BLOCK_WEEKS - spent
            if (capacity <= 0) return calibrated
            val need = FatBurnProgram.estimateWeeks(weight, fat, p.target, male, pace)
            if (need <= capacity) {
                val total = (spent + need).coerceIn(FatBurnProgram.MIN_BLOCK_WEEKS, FatBurnProgram.BLOCK_WEEKS)
                stages += phase.copy(plannedWeeks = total, targetFat = p.target)
            } else {
                val goal = FatBurnProgram.roundHalf(fat - (fat - p.target) * capacity / need)
                    .coerceIn(p.target + FatBurnProgram.TARGET_TOLERANCE, fat)
                stages += phase.copy(plannedWeeks = FatBurnProgram.BLOCK_WEEKS, targetFat = goal)
                stages += FatBurnProgram.Phase(PhaseType.BREAK, phase.index, FatBurnProgram.BREAK_WEEKS)
                val tail = FatBurnProgram.planBlocks(goal, p.target, weight, male, nextIndex, pace)
                // Даже краткий остаток после обязательного отдыха требует подтверждения цели.
                stages += tail.ifEmpty { listOf(FatBurnProgram.Phase(
                    PhaseType.BLOCK, nextIndex, FatBurnProgram.MIN_BLOCK_WEEKS, p.target
                )) }
            }
        }
        stages += FatBurnProgram.Phase(PhaseType.MAINTENANCE, 1, FatBurnProgram.MAINTENANCE_WEEKS, p.target)
        return calibrated.copy(phases = stages)
    }
}
