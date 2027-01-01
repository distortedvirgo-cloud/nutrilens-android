package com.nutrilens.app.insights

import com.nutrilens.app.insights.ProgressVerdict.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ProgressVerdictTest {
    private val today = LocalDate.of(2026, 12, 20)

    private fun week(daysAgo: Long, rate: Double?, diary: Int = 7, protein: Int = 6, workouts: Int = 2, strength: String? = "green") =
        ProgressVerdict.Week(today.minusDays(daysAgo), rate, diary, protein, 7, workouts, 2, strength, if (strength == null) null else 1.0)

    private fun input(
        weeks: List<ProgressVerdict.Week>,
        waist: List<Pair<LocalDate, Double>> = listOf(today.minusDays(28) to 96.0, today.minusDays(14) to 95.0, today to 94.0),
        maintenance: Boolean = false
    ) = ProgressVerdict.Input(today, 0.6, weeks, waist, today.minusWeeks(6), 94.0, 91.5, maintenance)

    @Test fun `всё по плану — хорошо`() {
        val r = ProgressVerdict.evaluate(input(listOf(week(0, 0.6), week(7, 0.55))))
        assertEquals(Level.GOOD, r.level)
        assertNull(r.focus)
        assertTrue(r.sinceStart!!.contains("−2,5 кг"))
        assertTrue(r.sinceStart!!.contains("6 недель"))
    }

    @Test fun `вес почти не уходит и талия стоит — плохо, с подсказкой про дневник`() {
        val r = ProgressVerdict.evaluate(
            input(listOf(week(0, 0.05), week(7, 0.1)), waist = listOf(today.minusDays(28) to 95.0, today to 95.2))
        )
        assertEquals(Level.BAD, r.level)
        assertTrue(r.focus!!.contains("записываешь"))
    }

    @Test fun `сила падает — плохо, даже если вес уходит`() {
        val r = ProgressVerdict.evaluate(input(listOf(week(0, 0.7, strength = "red"), week(7, 0.6))))
        assertEquals(Level.BAD, r.level)
        assertTrue(r.focus!!.contains("мышцам"))
    }

    @Test fun `привычки проседают — внимание`() {
        val r = ProgressVerdict.evaluate(input(listOf(week(0, 0.6, diary = 3, protein = 2), week(7, 0.6, diary = 3, protein = 2))))
        assertEquals(Level.WATCH, r.level)
    }

    @Test fun `перерыв — вес стоит, и это хорошо`() {
        val r = ProgressVerdict.evaluate(
            input(listOf(week(0, 0.0), week(7, 0.0)), waist = listOf(today.minusDays(21) to 90.0, today to 90.3), maintenance = true)
        )
        assertEquals(Level.GOOD, r.level)
        assertTrue(r.headline.contains("держим"))
    }

    @Test fun `без чек-инов — пока рано`() {
        val r = ProgressVerdict.evaluate(input(emptyList(), waist = emptyList()))
        assertEquals(Level.UNKNOWN, r.level)
    }

    @Test fun `после паузы старые недели и весы не выдают сигнал плато`() {
        val history = listOf(week(0, 0.1), week(7, 0.1, strength = "red"), week(14, 0.0))
        val r = ProgressVerdict.evaluate(input(history).copy(stageStart = today.minusDays(5)))
        assertEquals(Level.UNKNOWN, r.level)
        assertTrue(r.items.all { it.level == Level.UNKNOWN })
        assertTrue(r.sinceStart!!.contains("6 недель"))
        val first = ProgressVerdict.evaluate(input(history).copy(stageStart = today.minusDays(7)))
        assertEquals(Level.WATCH, first.level)
        assertEquals("7 из 7 дней с едой", first.items.first { it.kind == ProgressVerdict.Kind.DIARY }.value)
    }

    @Test fun `пауза и будущие оценки не переиспользуют старые сигналы`() {
        val historical = listOf(week(0, 0.1, strength = "red"))
        val paused = ProgressVerdict.evaluate(input(historical).copy(paused = true, atMaintenance = true))
        assertEquals(Level.UNKNOWN, paused.level)
        assertTrue(paused.headline.contains("паузе"))
        val future = ProgressVerdict.evaluate(input(listOf(week(-1, 0.2), week(22, 0.1))))
        assertEquals(Level.UNKNOWN, future.level)
    }

    @Test fun `одни привычки без измерений не подтверждают изменение состава тела`() {
        val r = ProgressVerdict.evaluate(input(listOf(week(0, null, strength = null)), waist = emptyList()))
        assertEquals(Level.UNKNOWN, r.level)
        assertNull(r.focus)
    }

    @Test fun `свежий рост талии требует повторного замера, устаревшие точки не определяют итог`() {
        val recent = listOf(week(0, 0.6))
        val r = ProgressVerdict.evaluate(input(recent, listOf(today.minusWeeks(4) to 92.0, today to 94.0)))
        val waist = r.items.first { it.kind == ProgressVerdict.Kind.WAIST }
        assertEquals(Level.WATCH, waist.level)
        assertTrue(waist.hint.contains("Повтори замер"))
        val old = ProgressVerdict.evaluate(input(recent, listOf(today.minusWeeks(5) to 92.0, today.minusWeeks(2) to 94.0, today.plusDays(1) to 95.0)))
        assertEquals(Level.UNKNOWN, old.items.first { it.kind == ProgressVerdict.Kind.WAIST }.level)
    }
}
