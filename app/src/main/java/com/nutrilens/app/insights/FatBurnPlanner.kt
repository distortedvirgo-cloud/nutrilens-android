package com.nutrilens.app.insights

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Адаптивный план режима «Сжигание жира»: калории и БЖУ считаются сами и
 * подстраиваются под реальные вес и еду. Чистый Kotlin без Android, БД и UI —
 * все константы здесь, чтобы алгоритм было легко подкрутить и проверить.
 *
 * Идея: формула (Кэтча — Макардла) даёт только стартовую оценку расхода.
 * Когда накопилось 2–3 недели записей, расход считается по факту: сколько ел
 * минус то, что ушло весом (1 кг ≈ 7700 ккал). Так план «видит» твой обмен,
 * а не среднего человека.
 */
object FatBurnPlanner {
    /**
     * Неделя между пересчётами: вес скачет от воды, дневные решения — шум.
     * С 3.22 план сам по таймеру не пересчитывается — только на недельном чек-ине
     * (см. [checkIn]), при включении режима и смене цели.
     */
    const val RECALC_DAYS = 7L

    /** Окно данных для фактического расхода. */
    const val WINDOW_DAYS = 21L
    const val MIN_LOGGED_DAYS = 10
    const val MIN_WEIGH_INS = 4
    const val MIN_SPAN_DAYS = 10L

    /** День с записями меньше 800 ккал — скорее недозаписан, в расчёт не идёт. */
    const val MIN_DAY_KCAL = 800.0
    const val KCAL_PER_KG = 7700.0

    /** Для адаптации считаем только достаточно заполненные дни. Сам дневник не меняется. */
    fun hasEnoughFood(kcal: Double, goal: Double): Boolean =
        kcal.isFinite() && kcal >= maxOf(MIN_DAY_KCAL, 0.70 * goal)

    /** Снижение оправдано только если план действительно опробован. */
    fun caloriesOnPlan(days: List<DayValue>, goal: Double, needed: Int): Boolean {
        val ratios = days.mapNotNull { day ->
            val target = day.goal?.takeIf { it > 0 } ?: goal
            if (target > 0 && hasEnoughFood(day.value, target)) day.value / target else null
        }
        return ratios.count { it in 0.90..1.10 } >= needed && ratios.average() in 0.90..1.10
    }

    /** После первого плана калории меняются не больше чем на ±150 за пересчёт. */
    const val MAX_STEP_KCAL = 150.0
    const val DEFAULT_ACTIVITY = 1.4

    /**
     * Темп (3.28): бережный 0,4%, обычный 0,6%, быстрый 0,8% веса в неделю. Не выбран —
     * мужчинам обычный, женщинам бережный. Ближе к цели — на треть медленнее (не ниже 0,3%).
     */
    enum class Pace(val rate: Double, val key: String, val title: String) {
        GENTLE(0.004, "gentle", "Бережный"),
        NORMAL(0.006, "normal", "Обычный"),
        FAST(0.008, "fast", "Быстрый");

        companion object {
            fun of(key: String?): Pace? = entries.firstOrNull { it.key == key }
            fun default(male: Boolean): Pace = if (male) NORMAL else GENTLE
        }
    }

    private const val NEAR_TARGET_RATE_MIN = 0.003

    /**
     * Первые дни этапа вес гуляет от воды и гликогена (в перерыве набирается, в новом блоке
     * уходит) — они не идут в темп. Темп этапа оцениваем, когда после них набралось ≥ 10 дней.
     */
    const val WATER_DAYS = 5L
    const val EARLY_PHASE_DAYS = 15

    /** Прибавки (мышцы, голод, быстрый темп) не поднимают план выше расхода минус 10%. */
    const val MIN_DEFICIT_SHARE = 0.10

    /**
     * Средний темп за два чек-ина ниже 75% цели — план чуть снижается. Среднее, а не «две недели
     * подряд»: недельный темп по весам гуляет на ±0,2%, и серия «подряд» рвётся шумом.
     */
    const val SLOW_SHARE = 0.75

    /** Снижать снова — не раньше чем через 2 чек-ина после прошлого снижения: правке нужно время. */
    const val CUT_GAP_CHECKINS = 2

    /** Красный сигнал мышц столько недель подряд — прибавки не помогают, нужен перерыв или белок/силовые. */
    const val RED_STOP_WEEKS = 3

    /** Значение на дату: вес (кг) или калории за день. */
    data class DayValue(val date: LocalDate, val value: Double, val goal: Double? = null)

    data class Input(
        val male: Boolean,
        /** Формуле Кэтча — Макардла рост не нужен; оставлен для будущих формул. */
        val heightCm: Double?,
        val weightKg: Double,
        val weights: List<DayValue>,
        val dailyCalories: List<DayValue>,
        /** Последний процент жира из замеров; null — замеров нет. */
        val fatPercent: Double?,
        val targetFatPercent: Double,
        val activity: Double = DEFAULT_ACTIVITY,
        /** Калории прошлого плана; null — это первый план. */
        val previousCalories: Double? = null,
        val previousDate: LocalDate? = null,
        val today: LocalDate,
        /** Выбранный темп; null — по умолчанию для пола. */
        val pace: Pace? = null,
        /** Начало текущего этапа программы: темп считается только внутри этапа. */
        val phaseStart: LocalDate? = null,
        /** Расход прошлого плана — пока окно захватывает прошлый этап, он надёжнее «факта». */
        val tdeeHint: Double? = null,
        val hintObserved: Boolean = false
    )

    /** Хватает ли данных для фактического расхода и чего не хватает. */
    data class DataStatus(
        val loggedDays: Int,
        val weighIns: Int,
        val spanDays: Int,
        val enough: Boolean
    ) {
        /** Что ещё нужно, по-русски; null — данных хватает. */
        val missingText: String?
            get() {
                if (enough) return null
                val parts = mutableListOf<String>()
                val needDays = maxOf(MIN_LOGGED_DAYS, CheckInPlanner.scaled(5, spanDays)) - loggedDays
                if (needDays > 0) parts += "ещё $needDays ${plural(needDays, "день", "дня", "дней")} с достаточно полным дневником между взвешиваниями"
                val needWeighIns = MIN_WEIGH_INS - weighIns
                if (needWeighIns > 0) {
                    parts += "ещё $needWeighIns ${plural(needWeighIns, "взвешивание", "взвешивания", "взвешиваний")}"
                } else if (spanDays < MIN_SPAN_DAYS) {
                    parts += "взвешивания хотя бы за $MIN_SPAN_DAYS дней (сейчас $spanDays)"
                }
                return if (parts.isEmpty()) null else "Нужно " + parts.joinToString(" и ")
            }
    }

    data class Plan(
        val calories: Double,
        val protein: Double,
        val fat: Double,
        val carbs: Double,
        val tdee: Double,
        val bmr: Double,
        val baseTdee: Double,
        /** true — расход по твоим данным, false — по формуле. */
        val observed: Boolean,
        /** Целевой темп, % веса в неделю. */
        val targetWeeklyPercent: Double,
        /** Фактический темп потери, % веса в неделю (плюс — худеешь); null — мало данных. */
        val actualWeeklyPercent: Double?,
        val note: String,
        val date: LocalDate,
        val nextDate: LocalDate,
        val data: DataStatus,
        /** Процента жира ещё нет — взяли типичный (25% мужчинам, 32% женщинам). */
        val assumedFat: Boolean,
        /** Безопасный минимум калорий (обмен в покое, не ниже 1500/1200) — ниже план не опускается. */
        val floor: Double = 0.0
    )

    /**
     * Целевой темп, доля веса в неделю: 0,6%, а ближе к цели (3 п.п. и меньше) или уже
     * сухо (меньше 15% мужчинам / 23% женщинам) — бережнее, 0,4%. Тот же темп берёт
     * программа с этапами (FatBurnProgram), когда оценивает длину блоков.
     */
    fun weeklyRate(fatPercent: Double, targetFatPercent: Double, male: Boolean, pace: Pace? = null): Double {
        val base = (pace ?: Pace.default(male)).rate
        val nearTarget = fatPercent - targetFatPercent <= 3.0 || fatPercent < (if (male) 15.0 else 23.0)
        return if (nearTarget) maxOf(NEAR_TARGET_RATE_MIN, base * 2 / 3) else base
    }

    /**
     * Множитель активности по средним шагам за 2 недели (нужно ≥ 7 дней с шагами);
     * null — данных мало, берём из «О себе».
     */
    fun activityFromSteps(steps: List<Int>): Double? {
        val days = steps.filter { it > 0 }
        if (days.size < 7) return null
        val avg = days.average()
        // Бывшие ступени меняли расход сразу на сотни ккал из-за одного шага.
        return (1.55 + (avg - 9000.0) / 25000.0).coerceIn(1.35, 1.75)
    }

    /** Пора ли пересчитать: плана нет, прошла неделя или дата из будущего (сменили часы). */
    fun isDue(planDate: LocalDate?, today: LocalDate): Boolean {
        if (planDate == null) return true
        val days = ChronoUnit.DAYS.between(planDate, today)
        return days >= RECALC_DAYS || days < 0
    }

    /** Через сколько дней следующий пересчёт (0 — уже сегодня). */
    fun daysUntilNext(planDate: LocalDate, today: LocalDate): Int =
        (RECALC_DAYS - ChronoUnit.DAYS.between(planDate, today)).coerceIn(0L, RECALC_DAYS).toInt()

    /**
     * Активность из текста «О себе»: онбординг пишет «активность низкая/средняя/высокая»
     * (те же множители, что в его норме). Не нашли — 1,4.
     */
    fun activityFromText(userContext: String): Double {
        val m = Regex("активность\\s+(низкая|средняя|высокая)", RegexOption.IGNORE_CASE).find(userContext)
            ?: return DEFAULT_ACTIVITY
        return when (m.groupValues[1].lowercase()) {
            "низкая" -> 1.3
            "средняя" -> 1.5
            "высокая" -> 1.7
            else -> DEFAULT_ACTIVITY
        }
    }

    /** Достаточно ли данных за окно — без расчёта плана (для подсказок в UI). */
    fun dataStatus(input: Input): DataStatus = window(input).status

    /** После паузы шаг ограничен относительно прежнего дефицита, а не поддержания. */
    fun resumePlan(input: Input, priorCalories: Double?): Plan {
        val base = compute(input.copy(previousCalories = priorCalories, previousDate = null))
        return base.copy(note = "Вернулись к плану по данным до паузы. Уточню его на чек-ине по новым замерам.")
    }

    fun compute(input: Input): Plan {
        val w = input.weightKg
        val assumedFat = input.fatPercent == null
        val fatPct = input.fatPercent ?: if (input.male) 25.0 else 32.0

        // 1–2. Сухая масса и базовый расход по формуле.
        val lean = w * (1 - fatPct / 100)
        val bmr = 370 + 21.6 * lean
        val baseTdee = bmr * input.activity

        // 3. Фактический расход — только когда данных достаточно.
        val win = window(input)
        val slope = win.slopeKgPerDay
        val meanKcal = win.meanKcal
        val windowObserved = win.status.enough && slope != null && meanKcal != null
        // На старте этапа держим расход прошлого плана, пока в текущем мало данных.
        val hint = input.tdeeHint?.takeIf { !windowObserved && win.crossesPhase && it > 0 }
        val observed = windowObserved || (hint != null && input.hintObserved)
        val tdee = when {
            hint != null -> hint.coerceIn(baseTdee * 0.75, baseTdee * 1.30)
            // Клэмп защищает от недозаписанной еды и скачков воды.
            windowObserved ->
                (meanKcal - slope * KCAL_PER_KG).coerceIn(baseTdee * 0.75, baseTdee * 1.30)
            else -> baseTdee
        }

        // 4. Целевой темп и дефицит.
        val rate = weeklyRate(fatPct, input.targetFatPercent, input.male, input.pace)
        val deficit = (w * rate * KCAL_PER_KG / 7).coerceIn(tdee * 0.15, tdee * 0.25)

        // 5. Калории не ниже обмена в покое и бытового минимума.
        val floor = ceil(maxOf(bmr, if (input.male) 1500.0 else 1200.0) / 10.0) * 10.0
        var calories = (tdee - deficit).coerceAtLeast(floor)

        // 6. Защита темпа. Снижение при плато обсуждаем только по итогам чек-ина.
        val actualWeekly = slope?.let { -it * 7 / w * 100 }
        var guardNote: String? = null
        if (actualWeekly != null && actualWeekly > 1.0) {
            calories += 100
            guardNote = "Вес уходит слишком быстро — добавил калорий, чтобы сберечь мышцы"
        }

        // 7. Стабильность: после первого плана — не больше ±150 ккал за пересчёт.
        val prev = input.previousCalories?.takeIf { it > 0 }
        var limited = false
        // Первый план по данным не поднимаем резко выше того, что человек реально ел:
        // «быстрое похудение» чаще значит неполный дневник, а не огромный расход.
        if (prev == null && windowObserved) calories = minOf(calories, meanKcal + MAX_STEP_KCAL)
        if (prev != null) {
            val bounded = calories.coerceIn(prev - MAX_STEP_KCAL, prev + MAX_STEP_KCAL)
            limited = abs(bounded - calories) > 1.0
            calories = bounded
        }
        // Нижняя граница важнее плавности: безопасность прежде всего.
        calories = round10(calories.coerceAtLeast(floor))

        // 8. БЖУ: белок от сухой массы держит мышцы, жиры — для гормонов, остальное — углеводы.
        val protein = round5(2.6 * lean)
        val fat = round5(0.8 * w).coerceAtLeast(45.0)
        val carbs = round5((calories - protein * 4 - fat * 9) / 4).coerceAtLeast(50.0)

        val note = guardNote ?: when {
            prev == null && hint != null -> "План от расхода прошлого этапа ≈ ${tdee.roundToInt()} ккал"
            prev == null && observed -> "Первый план по твоим данным: расход ≈ ${tdee.roundToInt()} ккал"
            prev == null -> "Первый план по формуле — уточню, когда накопятся записи"
            abs(calories - prev) < 10 -> "Темп в норме — план без изменений"
            calories > prev -> "Добавил ${(calories - prev).roundToInt()} ккал по твоим данным" +
                if (limited) " (не больше $MAX_STEP_INT за раз)" else ""
            else -> "Снизил на ${(prev - calories).roundToInt()} ккал по твоим данным" +
                if (limited) " (не больше $MAX_STEP_INT за раз)" else ""
        }

        return Plan(
            calories = calories,
            protein = protein,
            fat = fat,
            carbs = carbs,
            tdee = round10(tdee),
            bmr = bmr,
            baseTdee = baseTdee,
            observed = observed,
            targetWeeklyPercent = rate * 100,
            actualWeeklyPercent = actualWeekly,
            note = note,
            date = input.today,
            nextDate = input.today.plusDays(RECALC_DAYS),
            data = win.status,
            assumedFat = assumedFat,
            floor = floor
        )
    }

    // ---------- Недельный чек-ин: единственное место, где план меняется ----------

    /** Шаг правки калорий на чек-ине: маленький, чтобы не качать вес водой. */
    const val CHECKIN_STEP_KCAL = 100.0

    /** Сигнал «мышцы под защитой»: силовые, белок и спокойный темп. */
    enum class MuscleSignal { GREEN, YELLOW, RED }

    data class CheckInContext(
        val previousProtein: Double?,
        val previousFat: Double?,
        val previousCarbs: Double?,
        /** Темп по сглаженному тренду, % веса в неделю (плюс — худеешь); запасной, если по наклону тренда не готов. */
        val trendWeeklyPercent: Double?,
        val diaryDays: Int,
        val diaryNeeded: Int,
        val periodDays: Int,
        val signal: MuscleSignal,
        /** Голод на 5 из 5 два чек-ина подряд. */
        val hungerHighTwice: Boolean,
        /** Сколько прошлых чек-инов подряд вес стоял при полном дневнике. */
        val previousFlatWeeks: Int,
        /** Чек-ин в «водной фазе» цикла (3.27): «вес стоит» не считается, решение — через неделю. */
        val waterPhase: Boolean = false,
        /** Дней в текущем блоке; null — программы нет. Первые [EARLY_PHASE_DAYS] темп не оцениваем. */
        val daysInPhase: Int? = null,
        /** Сколько чек-инов назад план снижали (99 — давно или никогда). */
        val checkInsSinceCut: Int = 99,
        /** Прошлых чек-инов подряд с темпом ниже 75% цели. */
        val previousSlowWeeks: Int = 0,
        /** Прошлых чек-инов подряд с красным сигналом мышц. */
        val previousRedWeeks: Int = 0,
        /** Темп, по которому решал прошлый чек-ин этого этапа; null — не было. */
        val previousRatePercent: Double? = null,
        val refreshMacros: Boolean = false
    )

    data class CheckInPlan(
        val plan: Plan,
        val changed: Boolean,
        /** Темп, по которому принималось решение (по наклону веса внутри этапа); null — данных мало. */
        val ratePercent: Double?,
        /** Недель подряд «вес стоит» с учётом этой. */
        val flatWeeks: Int,
        /** Недель подряд темп ниже 75% цели (включая «стоит»). */
        val slowWeeks: Int = 0,
        /** Недель подряд красный сигнал мышц. */
        val redWeeks: Int = 0
    )

    /**
     * Решение чек-ина (3.28). Темп — по наклону веса внутри этапа. Правила по порядку:
     * неполный дневник — без изменений; красный сигнал мышц или голод 5 дважды — +100,
     * но не выше «расход − 10%» и не дольше 3 недель подряд; начало этапа — темп не оцениваем;
     * быстрее 1% — +100 (с тем же потолком); водная фаза цикла — ждём; вес стоит 3 недели —
     * дальше не режем (программа уйдёт в перерыв); средний темп ниже 75% цели за два чек-ина при соблюдении плана —
     * −50…100, но не чаще раза в 2 чек-ина. Шаг ±150 и безопасный минимум сохраняются.
     */
    fun checkIn(input: Input, ctx: CheckInContext): CheckInPlan {
        val base = compute(input)
        val early = ctx.daysInPhase != null && ctx.daysInPhase < EARLY_PHASE_DAYS
        val rate = if (early) null else base.actualWeeklyPercent ?: ctx.trendWeeklyPercent
        val prev = input.previousCalories?.takeIf { it > 0 }
            ?: return CheckInPlan(base, true, rate, 0) // плана ещё не было — первый план как обычно

        val target = base.targetWeeklyPercent
        val diaryOk = ctx.diaryDays >= ctx.diaryNeeded
        val periodStart = input.today.minusDays(ctx.periodDays.toLong())
        val tested = diaryOk && caloriesOnPlan(
            input.dailyCalories.filter { it.date >= periodStart && it.date < input.today &&
                (input.phaseStart == null || it.date >= input.phaseStart) },
            prev, ctx.diaryNeeded
        )
        val canReduce = tested && base.actualWeeklyPercent != null
        val flatNow = rate != null && rate < FLAT_PERCENT
        // Темп для «ниже цели» — среднее с прошлым чек-ином, если он был.
        val avgRate = rate?.let { r -> ctx.previousRatePercent?.let { (r + it) / 2 } ?: r }
        val slowNow = avgRate != null && avgRate < target * SLOW_SHARE
        // Водная фаза цикла: неделя «ниже цели» не засчитывается, но и счётчики не сбрасываем.
        val flatWeeks = when {
            canReduce && flatNow && ctx.waterPhase -> ctx.previousFlatWeeks
            canReduce && flatNow -> ctx.previousFlatWeeks + 1
            else -> 0
        }
        val slowWeeks = when {
            canReduce && slowNow && ctx.waterPhase -> ctx.previousSlowWeeks
            canReduce && slowNow -> ctx.previousSlowWeeks + 1
            else -> 0
        }
        val redWeeks = if (ctx.signal == MuscleSignal.RED) ctx.previousRedWeeks + 1 else 0

        fun result(plan: Plan, changed: Boolean) = CheckInPlan(plan, changed, rate.takeIf { canReduce && !ctx.waterPhase }, flatWeeks, slowWeeks, redWeeks)

        fun keep(note: String): CheckInPlan {
            val calories = maxOf(prev, base.floor)
            val refresh = ctx.refreshMacros || calories != prev
            val protein = if (refresh) base.protein else ctx.previousProtein ?: base.protein
            val fat = if (refresh) base.fat else ctx.previousFat ?: base.fat
            val carbs = if (!refresh && ctx.previousCarbs != null) ctx.previousCarbs
                else round5((calories - protein * 4 - fat * 9) / 4).coerceAtLeast(50.0)
            return result(
                base.copy(calories = calories, protein = protein, fat = fat, carbs = carbs,
                    note = if (calories > prev) "Поднял калории до нового расчётного минимума" else note),
                changed = calories > prev
            )
        }

        fun shift(delta: Double, note: String): CheckInPlan {
            val bounded = (prev + delta).coerceIn(prev - MAX_STEP_KCAL, prev + MAX_STEP_KCAL)
            val calories = round10(bounded.coerceAtLeast(base.floor))
            val carbs = round5((calories - base.protein * 4 - base.fat * 9) / 4).coerceAtLeast(50.0)
            // Минимум важнее правила: если упёрлись в него — честно говорим.
            val floorNote = if (delta < 0 && calories > bounded + 1) ". Ниже не опускаю — это безопасный минимум" else ""
            return result(
                base.copy(calories = calories, carbs = carbs, note = note + floorNote),
                changed = abs(calories - prev) >= 10
            )
        }

        // Прибавка с потолком: дефицит не исчезает из-за прибавок, сколько бы их ни было.
        val ceiling = round10(base.tdee * (1 - MIN_DEFICIT_SHARE))
        fun boost(note: String): CheckInPlan {
            val room = ceiling - prev
            if (room < 10) {
                return keep(
                    "Калории уже почти на уровне расхода — дальше не добавляю. " +
                        "Если легче не становится, лучше 2 недели перерыва, чем дефицит без дефицита"
                )
            }
            val step = minOf(CHECKIN_STEP_KCAL, room)
            return shift(step, note.replace("{n}", "${step.roundToInt()}"))
        }

        fun cut(amount: Int, note: String): CheckInPlan =
            if (ctx.checkInsSinceCut < CUT_GAP_CHECKINS) {
                keep("Темп ниже цели, но план недавно уже снижал — жду неделю, пока правка сработает")
            } else shift(-amount.toDouble(), note)

        // Неполный дневник — данных о еде нет, любое решение было бы гаданием.
        if (!diaryOk) {
            return keep(
                "Еда записана ${ctx.diaryDays} из ${ctx.periodDays} дней — план оставил прежним: " +
                    "по неполному дневнику не видно, как он работает"
            )
        }
        if (ctx.signal == MuscleSignal.RED) {
            if (redWeeks >= RED_STOP_WEEKS) {
                return keep(
                    "Сигнал мышц красный $redWeeks-ю неделю — прибавки калорий тут не помогут. " +
                        "Добери белок и силовые; если сейчас не до этого — поставь программу на паузу"
                )
            }
            return boost("Мышцам не хватает поддержки — добавил {n} ккал")
        }
        if (ctx.hungerHighTwice) {
            return boost("Голод на максимуме вторую неделю — добавил {n} ккал, так легче держаться")
        }
        if (early) {
            return keep("Начало этапа: вес гуляет из-за воды и гликогена — темп оценю с третьей недели, план без изменений")
        }
        if (rate == null) return keep("Пока мало взвешиваний, чтобы увидеть темп, — план без изменений")
        if (rate > 1.0) {
            return boost("Вес уходит быстрее 1% в неделю — добавил {n} ккал, чтобы сберечь мышцы")
        }
        if (slowNow && !tested) {
            return keep("Питание за период отличается от плана. Калории не снижаю.")
        }
        if (slowNow && base.actualWeeklyPercent == null) {
            return keep("Для снижения калорий нужно хотя бы 4 взвешивания за 10 дней или дольше.")
        }
        if (slowNow && ctx.waterPhase) {
            return keep("Вес выше из-за воды перед циклом или в первые дни — это нормально. Решение по калориям — на следующей неделе")
        }
        if (flatWeeks >= 3) {
            return keep(
                "Вес стоит $flatWeeks-ю неделю — дальше не урезаю. Попробуй 1–2 недели поесть " +
                    "на поддержке (≈ ${round10(base.tdee).roundToInt()} ккал), потом продолжим"
            )
        }
        if (slowNow) {
            val pct = fmtPercent(avgRate)
            val goal = fmtPercent(target)
            return if (ctx.previousRatePercent != null) {
                // Вес совсем не уходит — шаг побольше, уходит медленно — поменьше.
                val amount = if (avgRate < target * 0.3) 100 else 50
                cut(amount, "Темп $pct% в неделю за две недели при цели $goal% — снизил на $amount ккал")
            } else {
                keep("Темп $pct% в неделю при цели $goal% — если так же через неделю, чуть снижу калории")
            }
        }
        return keep("Темп ${fmtPercent(rate)}% в неделю при цели ${fmtPercent(target)}% — план без изменений")
    }

    /** Ниже этого темпа (% в неделю) вес «стоит». */
    const val FLAT_PERCENT = 0.2

    private fun fmtPercent(v: Double): String =
        String.format(java.util.Locale.ROOT, "%.1f", v).replace('.', ',').replace("-0,0", "0,0")

    private const val CHECKIN_STEP_INT = 100

    private const val MAX_STEP_INT = 150

    private class Window(
        val status: DataStatus,
        val slopeKgPerDay: Double?,
        val meanKcal: Double?,
        /** Окно начинается раньше этапа — «факт» расхода смешивает два режима. */
        val crossesPhase: Boolean
    )

    /**
     * Данные за последние 21 день. Калории — без сегодняшнего дня (он ещё не закончен),
     * взвешивания — включая сегодня. Темп — отдельно: только взвешивания этапа после
     * первых [WATER_DAYS] дней, нужно ≥ 4 взвешиваний на ≥ 10 днях.
     */
    private fun window(input: Input): Window {
        val start = input.today.minusDays(WINDOW_DAYS)
        val phase = input.phaseStart?.plusDays(WATER_DAYS)
        val from = maxOf(start, phase ?: start)
        val weighIns = input.weights
            .filter { it.date >= from && it.date <= input.today && it.value in 30.0..300.0 }
            .distinctBy { it.date }
            .sortedBy { it.date }
        val first = weighIns.firstOrNull()?.date ?: from
        val last = weighIns.lastOrNull()?.date ?: first
        val span = ChronoUnit.DAYS.between(first, last).toInt()
        // Сравниваем только еду от первого утреннего веса до утра последнего взвешивания.
        val baseline = input.previousCalories ?: input.tdeeHint ?: (
            370 + 21.6 * input.weightKg * (1 - (input.fatPercent ?: if (input.male) 25.0 else 32.0) / 100)
        ) * input.activity
        val counted = input.dailyCalories.filter { day ->
            day.date >= first && day.date < last &&
                hasEnoughFood(day.value, day.goal?.takeIf { it > 0 } ?: baseline)
        }.distinctBy { it.date }
        val rateReady = weighIns.size >= MIN_WEIGH_INS && span >= MIN_SPAN_DAYS
        val enough = rateReady && counted.size >= maxOf(MIN_LOGGED_DAYS, CheckInPlanner.scaled(5, span))
        val status = DataStatus(counted.size, weighIns.size, span, enough)
        val rate = if (rateReady) slope(weighIns) else null
        val mean = if (counted.isNotEmpty()) counted.map { it.value }.average() else null
        return Window(status, rate, mean, phase != null && phase.isAfter(start))
    }

    /** Повторная медиана наклонов. Один скачок веса от воды не задаёт весь тренд. */
    private fun slope(points: List<DayValue>): Double {
        fun List<Double>.median(): Double {
            val values = sorted()
            return (values[lastIndex / 2] + values[size / 2]) / 2
        }
        return points.map { a ->
            points.mapNotNull { b ->
                val days = ChronoUnit.DAYS.between(a.date, b.date)
                if (days == 0L) null else (b.value - a.value) / days
            }.median()
        }.median()
    }

    private fun round10(v: Double): Double = ((v / 10).roundToInt() * 10).toDouble()

    private fun round5(v: Double): Double = ((v / 5).roundToInt() * 5).toDouble()

    private fun plural(n: Int, one: String, few: String, many: String): String {
        val m10 = n % 10
        val m100 = n % 100
        return when {
            m10 == 1 && m100 != 11 -> one
            m10 in 2..4 && (m100 < 12 || m100 > 14) -> few
            else -> many
        }
    }
}
