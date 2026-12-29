package com.nutrilens.app.ui

import com.nutrilens.app.insights.effectiveDailyGoal
import com.nutrilens.app.insights.effectiveMacroGoals
import android.app.Application
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nutrilens.app.ai.GeminiTools
import com.nutrilens.app.data.NutriLensDatabase
import com.nutrilens.app.data.SettingsRepository
import com.nutrilens.app.data.latestFatPercent
import com.nutrilens.app.insights.FatBurnPlanner
import com.nutrilens.app.insights.Trend
import com.nutrilens.app.insights.calcStreak
import com.nutrilens.app.insights.waterNormaMl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import androidx.compose.animation.AnimatedContent
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material3.Icon
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.EggAlt
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.LocalDining
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.MonitorWeight
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.nutrilens.app.ui.theme.Motion
import com.nutrilens.app.ui.theme.NutriTheme
import com.nutrilens.app.ui.theme.macroPalette
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

// ---------- Модель данных отчёта ----------

data class DayStat(
    val date: LocalDate,
    val kcal: Double,
    val goal: Double,
    val protein: Double,
    val fat: Double = 0.0,
    val carbs: Double = 0.0
)

data class ReportState(
    val period: Int = 7,
    val days: List<DayStat> = emptyList(),
    val monthly: List<DayStat> = emptyList(),
    /** Сглаженный тренд веса за период (посчитан по истории подлиннее, чтобы «разогреться»). */
    val weightTrend: List<Trend.Point> = emptyList(),
    /** Темп по тренду, % веса в неделю (плюс — худеешь); null — мало взвешиваний. */
    val weeklyLossPercent: Double? = null,
    val hasWater: Boolean = false,
    val waterAvgMl: Int = 0,
    val waterNormMl: Int = 0,
    val goal: Double = 2000.0,
    val streak: Int = 0,
    val overDays: Int = 0,
    val avgKcal: Double = 0.0,
    val avgProtein: Double = 0.0,
    val adherencePct: Int = 0,
    val recentAvg: Double = 0.0,
    val recentGoal: Double = 0.0,
    val recentData: String = "",
    val loaded: Boolean = false
)

class ReportViewModel(application: Application) : AndroidViewModel(application) {
    private val db = NutriLensDatabase.getInstance(application)
    private val settingsRepo = SettingsRepository(db.settingsDao())
    private val periodDays = MutableStateFlow(7)
    private val today = MutableStateFlow(LocalDate.now())
    val period: StateFlow<Int> = periodDays.asStateFlow()

    private val _state = MutableStateFlow(ReportState())
    val state: StateFlow<ReportState> = _state.asStateFlow()

    private val _aiLoading = MutableStateFlow(false)
    val aiLoading: StateFlow<Boolean> = _aiLoading.asStateFlow()

    private val _aiText = MutableStateFlow<String?>(null)
    val aiText: StateFlow<String?> = _aiText.asStateFlow()

    private val _aiError = MutableStateFlow<String?>(null)
    val aiError: StateFlow<String?> = _aiError.asStateFlow()

    init {
        viewModelScope.launch {
            val changes = db.observeChanges("meals", "weights", "water", "workouts")
            val goals = settingsRepo.observe().map { it.effectiveDailyGoal }.distinctUntilChanged()
            combine(periodDays, today, goals, changes) { period, date, goal, _ ->
                Triple(period, date, goal)
            }.collectLatest { (period, date, goal) ->
                val report = withContext(Dispatchers.Default) { load(period, date, goal) }
                if (_state.value.recentData != report.recentData || _state.value.goal != goal) {
                    _aiText.value = null
                    _aiError.value = null
                }
                _state.value = report
            }
        }
    }

    fun onDayChanged(date: LocalDate) { today.value = date }

    fun setPeriod(days: Int) {
        periodDays.value = days
    }

    /** «Оценка от ИИ»: statsInsight по последним активным дням. */
    fun loadAiAssessment() {
        if (_aiLoading.value) return
        viewModelScope.launch {
            val settings = settingsRepo.get()
            if (settings.apiKey.isBlank() && settings.nanoApiKey.isBlank()) {
                _aiError.value = "Сначала добавьте ключ Gemini в настройках"
                return@launch
            }
            val current = _state.value
            if (current.recentData.isBlank()) {
                _aiError.value = "Пока недостаточно данных для оценки"
                return@launch
            }
            _aiLoading.value = true
            _aiError.value = null
            try {
                val goals = effectiveMacroGoals(settings, db.weightDao().latest()?.weight, db.latestFatPercent())
                val assessment = GeminiTools.statsInsight(
                    settings,
                    settings.effectiveDailyGoal,
                    current.recentData,
                    Triple(goals.protein, goals.fat, goals.carbs)
                )
                if (_state.value.recentData == current.recentData && _state.value.goal == current.goal) {
                    _aiText.value = assessment
                }
            } catch (e: Exception) {
                _aiError.value = e.message ?: "Не удалось получить оценку"
            }
            _aiLoading.value = false
        }
    }

    private suspend fun load(period: Int, today: LocalDate, goal: Double): ReportState {
        val start = today.minusDays((period - 1).toLong())
        val fmt = DateTimeFormatter.ISO_LOCAL_DATE

        val byDate = db.mealDao().dailyNutrition(start.format(fmt), today.format(fmt)).associateBy { it.date }
        val days = (0 until period).map { offset ->
            val date = start.plusDays(offset.toLong())
            val totals = byDate[date.format(fmt)]
            DayStat(
                date = date,
                kcal = totals?.calories ?: 0.0,
                goal = totals?.goal ?: goal,
                protein = totals?.protein ?: 0.0,
                fat = totals?.fat ?: 0.0,
                carbs = totals?.carbs ?: 0.0
            )
        }

        val withMeals = days.filter { it.kcal > 0 }
        val overDays = withMeals.count { it.kcal > it.goal * 1.05 }

        // Год: 12 месячных корзин — средняя калорийность активного дня в месяце.
        val monthly = if (period >= 365) {
            val byMonth = withMeals.groupBy { YearMonth.from(it.date) }
            (11 downTo 0).map { back ->
                val ym = YearMonth.from(today).minusMonths(back.toLong())
                val list = byMonth[ym].orEmpty()
                DayStat(
                    date = ym.atDay(1),
                    goal = if (list.isEmpty()) goal else list.map { it.goal }.average(),
                    kcal = if (list.isEmpty()) 0.0 else list.sumOf { it.kcal } / list.size,
                    protein = if (list.isEmpty()) 0.0 else list.sumOf { it.protein } / list.size,
                    fat = if (list.isEmpty()) 0.0 else list.sumOf { it.fat } / list.size,
                    carbs = if (list.isEmpty()) 0.0 else list.sumOf { it.carbs } / list.size
                )
            }
        } else {
            emptyList()
        }

        val adherence = if (withMeals.isEmpty()) 0
        else (100.0 * withMeals.count { it.kcal in (it.goal * 0.8)..(it.goal * 1.05) } / withMeals.size).roundToInt()
        val recentThree = withMeals.takeLast(3)
        val recentAvg = if (recentThree.isEmpty()) 0.0
        else recentThree.sumOf { it.kcal } / recentThree.size
        val recent = withMeals.takeLast(14)
        val names = if (recent.isEmpty()) emptyMap() else {
            db.mealDao().namesForDays(recent.map { it.date.toString() }).groupBy({ it.date }, { it.name })
        }
        val recentData = recent.joinToString("\n") { d ->
            "${d.date}: ${d.kcal.roundToInt()} ккал при цели ${d.goal.roundToInt()} ккал " +
                "(Б:${d.protein.roundToInt()} Ж:${d.fat.roundToInt()} У:${d.carbs.roundToInt()}). " +
                "Ел: ${names[d.date.toString()].orEmpty().joinToString(", ").ifBlank { "—" }}"
        }

        val streak = calcStreak(db.mealDao().allDates().toSet(), today)
        val weights = db.weightDao().since(start.minusDays(60).format(fmt)).filter { it.date <= today.toString() }
        val trendAll = Trend.smooth(weights.mapNotNull { w ->
            runCatching { FatBurnPlanner.DayValue(LocalDate.parse(w.date), w.weight) }.getOrNull()
        })
        val weightTrend = trendAll.filter { it.date >= start }
        val water = db.waterDao().between(start.format(fmt), today.format(fmt)).sortedBy { it.date }
        val waterAvg = if (water.isEmpty()) 0 else water.sumOf { it.ml } / water.size
        // Норма относится к тем же дням, что и выпитый объём. Измерение действует с даты записи.
        val workouts = db.workoutDao().between(start.format(fmt), today.format(fmt))
            .filter { it.done }.mapTo(mutableSetOf()) { it.date }
        var weight = db.weightDao().latestOnOrBefore(start.toString())?.weight
        val periodWeights = weights.filter { it.date >= start.toString() }
        var index = 0
        val waterDates = water.map { it.date }.ifEmpty { listOf(today.toString()) }
        val waterNorm = waterDates.map { date ->
            while (index < periodWeights.size && periodWeights[index].date <= date) {
                weight = periodWeights[index++].weight
            }
            waterNormaMl(weight, date in workouts)
        }.average().roundToInt()

        return ReportState(
            period = period,
            days = days,
            monthly = monthly,
            hasWater = water.isNotEmpty(),
            weightTrend = weightTrend,
            weeklyLossPercent = Trend.weeklyLossPercent(trendAll),
            waterAvgMl = waterAvg,
            waterNormMl = waterNorm,
            goal = goal,
            streak = streak,
            overDays = overDays,
            avgKcal = if (withMeals.isEmpty()) 0.0 else withMeals.sumOf { it.kcal } / withMeals.size,
            avgProtein = if (withMeals.isEmpty()) 0.0
            else withMeals.sumOf { it.protein } / withMeals.size,
            adherencePct = adherence,
            recentAvg = recentAvg,
            recentGoal = if (recentThree.isEmpty()) goal else recentThree.map { it.goal }.average(),
            recentData = recentData,
            loaded = true
        )
    }
}

// ---------- Экран ----------

@Composable
fun ReportScreen(
    onOpenLeaderboard: () -> Unit = {},
    viewModel: ReportViewModel = androidx.lifecycle.viewmodel.compose.viewModel(),
    bodyFatViewModel: BodyFatViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
) {
    ObserveCurrentDay(viewModel::onDayChanged)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val aiLoading by viewModel.aiLoading.collectAsStateWithLifecycle()
    val aiText by viewModel.aiText.collectAsStateWithLifecycle()
    val aiError by viewModel.aiError.collectAsStateWithLifecycle()
    val period by viewModel.period.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 120.dp)
    ) {
        ScreenHeader(title = "Прогресс", subtitle = "Как проходит твой период")

        // Состав тела не зависит от периода и от наличия еды — поэтому над переключателем.
        BodyCompositionSection(modifier = Modifier.staggeredIn(1), viewModel = bodyFatViewModel)
        // Фото прогресса (3.25): по желанию, только в режиме «Сжигание жира».
        BodyPhotosSection(modifier = Modifier.staggeredIn(1).padding(bottom = 16.dp))
        // Режим «Сжигание жира»: история недельных чек-инов — тоже вне периода.
        // Режим «Сжигание жира»: дни цветом по оценке и засчитанные недели программы.
        // Программа (3.24): путь этапов — блоки, перерывы, удержание и прогноз вилкой.
        ProgramTimelineSection(modifier = Modifier.staggeredIn(1))
        ProgramWeeksSection(modifier = Modifier.staggeredIn(1))
        CheckInHistorySection(modifier = Modifier.staggeredIn(1))

        // Выбранный период живёт во ViewModel — переключатель не сбрасывается
        // при возврате на вкладку.
        SegmentedSwitcher(
            options = listOf(7 to "Неделя", 30 to "Месяц", 365 to "Год"),
            selected = period,
            onSelect = { viewModel.setPeriod(it) },
            modifier = Modifier
                .fillMaxWidth()
                .staggeredIn(1)
        )
        Spacer(Modifier.height(18.dp))

        AnimatedContent(
            targetState = when {
                !state.loaded -> 0
                state.days.none { it.kcal > 0 } && state.weightTrend.isEmpty() && !state.hasWater -> 1
                state.days.none { it.kcal > 0 } -> 3
                else -> 2
            },
            transitionSpec = {
                fadeIn(tween(Motion.Medium, delayMillis = 60)) togetherWith fadeOut(tween(Motion.Short))
            },
            label = "reportState"
        ) { mode ->
            when (mode) {
                0 -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 80.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(32.dp)
                    )
                }
                1 -> EmptyReport()
                3 -> Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (state.weightTrend.isNotEmpty()) WeightCard(state.weightTrend, state.weeklyLossPercent)
                    if (state.hasWater) WaterCard(state.waterAvgMl, state.waterNormMl)
                    LeaderboardEntryCard(onClick = onOpenLeaderboard)
                }
                else -> Column {
                    SummaryGrid(state)
                    Spacer(Modifier.height(16.dp))
                    if (state.period >= 365) {
                        CalorieCard(
                            state,
                            days = state.monthly,
                            title = "Средние калории по месяцам",
                            labelMode = 2
                        )
                    } else {
                        CalorieCard(state, days = state.days, labelMode = if (state.days.size <= 7) 0 else 1)
                    }
                    Spacer(Modifier.height(16.dp))
                    NarrativeCard(state)
                    Spacer(Modifier.height(16.dp))
                    WeightCard(state.weightTrend, state.weeklyLossPercent)
                    Spacer(Modifier.height(16.dp))
                    WaterCard(state.waterAvgMl, state.waterNormMl)
                    Spacer(Modifier.height(16.dp))
                    LeaderboardEntryCard(onClick = onOpenLeaderboard)
                    Spacer(Modifier.height(20.dp))
                    GlowButton(
                        text = if (aiLoading) "ИИ изучает статистику…" else "Оценка от ИИ",
                        icon = Icons.Rounded.AutoAwesome,
                        onClick = viewModel::loadAiAssessment,
                        enabled = !aiLoading,
                        modifier = Modifier.fillMaxWidth()
                    )
                    aiError?.let { err ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            err,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (aiLoading) {
                        Spacer(Modifier.height(16.dp))
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    AnimatedVisibility(
                        visible = aiText != null,
                        enter = fadeIn(tween(Motion.Long)) + expandVertically(tween(Motion.Long, easing = Motion.Emphasized))
                    ) {
                        Column {
                            Spacer(Modifier.height(12.dp))
                            AiResultCard(aiText.orEmpty(), title = "Оценка от ИИ")
                        }
                    }
                }
            }
        }
    }
}

/** Детерминированный вывод по периоду (как нарратив в веб-версии). */
@Composable
private fun NarrativeCard(state: ReportState) {
    FreshCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp)) {
            Text(
                "Итоги периода",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(12.dp))
            // Доля дней в цели — горизонтальная шкала с анимированным заполнением.
            val adherence by animateFloatAsState(
                (state.adherencePct / 100f).coerceIn(0f, 1f),
                tween(Motion.ExtraLong, easing = Motion.Emphasized),
                label = "adherence"
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    "${state.adherencePct}%",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "дней в диапазоне 80–105% · ${state.days.count { it.kcal > 0 }} активных",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
            ProgressTrack(fraction = adherence)
            if (state.overDays > 0) {
                Spacer(Modifier.height(10.dp))
                Text(
                    "Дней выше 105% цели · ${state.overDays}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (state.recentAvg > 0) {
                val delta = state.recentAvg - state.recentGoal
                val line = when {
                    kotlin.math.abs(delta) <= 60 ->
                        "По последним записям: ${state.recentAvg.roundToInt()} ккал — держитесь цели"
                    delta > 0 ->
                        "По последним записям: ${state.recentAvg.roundToInt()} ккал — на ${delta.roundToInt()} ккал выше цели"
                    else ->
                        "По последним записям: ${state.recentAvg.roundToInt()} ккал — на ${-delta.roundToInt()} ккал ниже цели"
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SummaryGrid(state: ReportState) {
    val c = NutriTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SummaryCard(
            icon = Icons.Rounded.LocalDining,
            value = "${state.avgKcal.roundToInt()}",
            label = "ккал в среднем",
            accent = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f).staggeredIn(2)
        )
        SummaryCard(
            icon = Icons.Rounded.EggAlt,
            value = "${state.avgProtein.roundToInt()} г",
            label = "белка в среднем",
            accent = macroPalette().protein,
            modifier = Modifier.weight(1f).staggeredIn(3)
        )
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SummaryCard(
            icon = Icons.Rounded.LocalFireDepartment,
            value = "${state.streak}",
            label = "дней подряд",
            accent = c.warnTo,
            modifier = Modifier.weight(1f).staggeredIn(4)
        )
        SummaryCard(
            icon = Icons.AutoMirrored.Rounded.TrendingUp,
            value = "${state.overDays}",
            label = "выше 105% цели",
            accent = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.weight(1f).staggeredIn(5)
        )
    }
}

@Composable
private fun SummaryCard(
    icon: ImageVector,
    value: String,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(Radius.Tile),
        color = accent.copy(alpha = tintAlpha()),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.height(10.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                color = accent
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * labelMode: 0 — дни недели, 1 — даты, 2 — месяцы.
 * Цвет зависит от цели на дату записи, пунктир показывает текущую цель.
 * Бары «вырастают» снизу при каждой смене данных.
 */
@Composable
private fun CalorieCard(
    state: ReportState,
    days: List<DayStat>,
    title: String = "Калории по дням",
    labelMode: Int = 0
) {
    val c = NutriTheme.colors
    val grow = remember { Animatable(0f) }
    LaunchedEffect(days) {
        grow.snapTo(0f)
        grow.animateTo(1f, tween(Motion.ExtraLong, easing = Motion.Emphasized))
    }
    FreshCard(Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LegendDot(c.brandFrom, "80–105% цели")
                Spacer(Modifier.width(12.dp))
                LegendDot(c.warnFrom, "ниже")
                Spacer(Modifier.width(12.dp))
                LegendDot(MaterialTheme.colorScheme.tertiary, "выше")
            }
            Spacer(Modifier.height(14.dp))

            val okFrom = c.brandFrom
            val okTo = c.brandTo
            val warn = c.warnFrom
            val over = MaterialTheme.colorScheme.tertiary
            val goalColor = MaterialTheme.colorScheme.onSurfaceVariant
            val track = MaterialTheme.colorScheme.surfaceContainer

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
                    .semantics {
                        contentDescription = "График калорий, цель ${state.goal.roundToInt()} ккал"
                    }
            ) {
                val n = days.size
                if (n == 0) return@Canvas
                val slot = size.width / n
                val maxVal = (maxOf(state.goal, days.maxOf { it.kcal }) * 1.15).coerceAtLeast(1.0)
                val hFor = { v: Double -> (v / maxVal * size.height).toFloat() }
                val radius = CornerRadius(8.dp.toPx(), 8.dp.toPx())

                days.forEachIndexed { i, day ->
                    val barW = (slot * 0.58f).coerceAtMost(28.dp.toPx())
                    val x = i * slot + (slot - barW) / 2
                    // Лёгкая «волна»: бары справа догоняют левые.
                    val local = ((grow.value * 1.3f) - i.toFloat() / n * 0.3f).coerceIn(0f, 1f)
                    val h = hFor(day.kcal).coerceAtLeast(if (day.kcal > 0) 6f else 0f) * local
                    drawRoundRect(
                        color = track,
                        topLeft = Offset(x, 0f),
                        size = Size(barW, size.height),
                        cornerRadius = radius
                    )
                    if (h > 0f) {
                        val top = size.height - h
                        val brush = when {
                            day.kcal > day.goal * 1.05 -> SolidColor(over)
                            day.kcal < day.goal * 0.8 -> SolidColor(warn)
                            else -> Brush.verticalGradient(listOf(okFrom, okTo), startY = top, endY = size.height)
                        }
                        drawRoundRect(
                            brush = brush,
                            topLeft = Offset(x, top),
                            size = Size(barW, h),
                            cornerRadius = radius
                        )
                    }
                }

                // Линия цели — поверх баров.
                val goalY = size.height - hFor(state.goal)
                drawLine(
                    color = goalColor.copy(alpha = 0.7f),
                    start = Offset(0f, goalY),
                    end = Offset(size.width, goalY),
                    strokeWidth = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                )
            }
            Spacer(Modifier.height(8.dp))
            Row {
                days.forEachIndexed { i, day ->
                    val label = when (labelMode) {
                        0 -> day.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale("ru"))
                        2 -> day.date.month.getDisplayName(TextStyle.SHORT, Locale("ru"))
                        else -> if (i % 5 == 0 || i == days.size - 1) {
                            "${day.date.dayOfMonth}.${day.date.monthValue}"
                        } else ""
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        maxLines = 1
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Пунктир — текущая цель ${state.goal.roundToInt()} ккал",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Легенда графика: цвет + подпись (цвет — не единственный носитель смысла). */
@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.width(5.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Вес: главная цифра — сглаженный тренд («тренд 81,4 кг»), последнее взвешивание —
 * вторым планом; линия — тренд, бледные точки — реальные взвешивания.
 * Так скачки воды не пугают, а темп в неделю считается по тренду.
 */
@Composable
private fun WeightCard(trend: List<Trend.Point>, weeklyLossPercent: Double?) {
    FreshCard(Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Вес",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                if (trend.size >= 2) {
                    val delta = trend.last().trend - trend.first().trend
                    val sign = if (delta > 0) "+" else ""
                    val deltaColor = if (delta > 0) MaterialTheme.colorScheme.tertiary
                    else MaterialTheme.colorScheme.primary
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = deltaColor.copy(alpha = 0.12f)
                    ) {
                        Text(
                            "${sign}${"%.1f".format(delta)} кг",
                            style = MaterialTheme.typography.labelLarge,
                            color = deltaColor,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                }
            }
            val last = trend.lastOrNull()
            if (last != null) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    DisplayNumber("%.1f".format(last.trend), size = 30, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "кг · тренд",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 3.dp)
                    )
                }
                Text(
                    "Последнее взвешивание ${"%.1f".format(last.raw)} кг" +
                        (weeklyLossPercent?.let { r ->
                            " · " + if (r >= 0) "−${"%.1f".format(r)}% в неделю" else "+${"%.1f".format(-r)}% в неделю"
                        } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (trend.size < 2) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Rounded.MonitorWeight, MaterialTheme.colorScheme.secondary, size = 36)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "Запишите вес хотя бы дважды, чтобы увидеть динамику",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Spacer(Modifier.height(14.dp))
                TrendLineChart(trend.map { it.trend }, MaterialTheme.colorScheme.secondary, raw = trend.map { it.raw })
            }
        }
    }
}

/**
 * Линия тренда (вес, процент жира): прорисовывается слева направо, под ней —
 * мягкая заливка, снизу мин/макс. Общая для «Веса» и «Состава тела».
 * [raw] — сырые измерения той же длины, что [values]: тогда линия — сглаженный
 * тренд, а реальные числа — бледные точки (видно шум, но смотришь на тренд).
 */
@Composable
internal fun TrendLineChart(values: List<Double>, line: Color, unit: String = "", raw: List<Double>? = null) {
    val surface = MaterialTheme.colorScheme.surface
    val draw = remember { Animatable(0f) }
    LaunchedEffect(values) {
        draw.snapTo(0f)
        draw.animateTo(1f, tween(Motion.ExtraLong + 300, easing = Motion.Emphasized))
    }
    if (values.isEmpty()) return
    val dots = raw?.takeIf { it.size == values.size }
    val all = if (dots != null) values + dots else values
    Column {
        Canvas(modifier = Modifier.fillMaxWidth().height(130.dp)) {
            val minW = all.min()
            val maxW = all.max()
            val span = (maxW - minW).coerceAtLeast(1.0)
            val pad = 10.dp.toPx()
            val xFor = { i: Int ->
                if (values.size == 1) size.width / 2
                else pad + i * (size.width - pad * 2) / (values.size - 1)
            }
            val yFor = { w: Double ->
                size.height - pad - ((w - minW) / span * (size.height - pad * 2)).toFloat()
            }
            val path = Path().apply {
                values.forEachIndexed { i, v ->
                    val p = Offset(xFor(i), yFor(v))
                    if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
                }
            }
            val area = Path().apply {
                addPath(path)
                lineTo(xFor(values.size - 1), size.height)
                lineTo(xFor(0), size.height)
                close()
            }
            clipRect(right = size.width * draw.value) {
                drawPath(
                    area,
                    Brush.verticalGradient(listOf(line.copy(alpha = 0.22f), line.copy(alpha = 0f)))
                )
                drawPath(
                    path, line,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                if (dots != null) {
                    dots.forEachIndexed { i, v ->
                        drawCircle(line.copy(alpha = 0.35f), radius = 3.5.dp.toPx(), center = Offset(xFor(i), yFor(v)))
                    }
                    val last = values.size - 1
                    val end = Offset(xFor(last), yFor(values[last]))
                    drawCircle(line, radius = 5.dp.toPx(), center = end)
                    drawCircle(surface, radius = 2.5.dp.toPx(), center = end)
                } else {
                    values.forEachIndexed { i, v ->
                        val center = Offset(xFor(i), yFor(v))
                        drawCircle(line, radius = 5.dp.toPx(), center = center)
                        drawCircle(surface, radius = 2.5.dp.toPx(), center = center)
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                "мин %.1f".format(values.min()) + unit,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Text(
                "макс %.1f".format(values.max()) + unit,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun WaterCard(avgMl: Int, normMl: Int) {
    val c = NutriTheme.colors
    val fraction by animateFloatAsState(
        if (normMl > 0) (avgMl.toFloat() / normMl).coerceIn(0f, 1f) else 0f,
        tween(Motion.ExtraLong, easing = Motion.Emphasized),
        label = "reportWater"
    )
    FreshCard(Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.WaterDrop, c.water, size = 40)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Вода",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(8.dp))
                ProgressTrack(
                    fraction = fraction,
                    brush = c.waterGradient,
                    track = c.water.copy(alpha = tintAlpha() + 0.06f)
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "В среднем $avgMl мл из ~$normMl мл в день",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun EmptyReport() {
    FreshCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 40.dp, horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            IconBadge(Icons.Rounded.Insights, MaterialTheme.colorScheme.primary, size = 64)
            Spacer(Modifier.height(16.dp))
            Text(
                "Пока нет данных за период",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Добавьте пару приёмов пищи — и здесь появится статистика",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** Вход в лидерборд из «Прогресса»: соревнование — часть прогресса. */
@Composable
private fun LeaderboardEntryCard(onClick: () -> Unit) {
    val c = NutriTheme.colors
    FreshCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(Space.Card)) {
            IconBadge(Icons.Rounded.EmojiEvents, c.warnTo, size = 40)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Лидерборд", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    "Кто точнее вписывается в план — день, неделя, месяц",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
