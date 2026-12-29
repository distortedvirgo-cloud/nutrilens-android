package com.nutrilens.app.ui

import com.nutrilens.app.insights.effectiveDailyGoal
import androidx.compose.material.icons.rounded.Refresh
import android.app.Application
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.MonitorWeight
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.RestaurantMenu
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material.icons.rounded.TrackChanges
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.nutrilens.app.ui.theme.LocalReducedMotion
import com.nutrilens.app.ui.theme.Motion
import com.nutrilens.app.ui.theme.NutriTheme
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.LinearEasing
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import android.view.HapticFeedbackConstants
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.room.withTransaction
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.nutrilens.app.bg.AnalysisScheduler
import com.nutrilens.app.data.AnalysisJobEntity
import com.nutrilens.app.data.AnalysisJobRepository
import com.nutrilens.app.data.FavoriteEntity
import com.nutrilens.app.data.FavoriteRepository
import com.nutrilens.app.data.MealEntity
import com.nutrilens.app.data.MealItemEntity
import com.nutrilens.app.data.MealRepository
import com.nutrilens.app.data.MealPortion
import com.nutrilens.app.data.CHECK_ESTIMATE
import com.nutrilens.app.data.MANUAL_NUTRITION
import com.nutrilens.app.data.MISSING_MACROS
import com.nutrilens.app.data.EDITED_PORTION
import com.nutrilens.app.data.energyConflict
import com.nutrilens.app.data.knowsEnergy
import com.nutrilens.app.data.portionNumber
import com.nutrilens.app.data.parsePortionNumber
import com.nutrilens.app.data.MealWithImages
import com.nutrilens.app.data.NutriLensDatabase
import com.nutrilens.app.data.RefinementJobEntity
import com.nutrilens.app.data.RefinementJobRepository
import com.nutrilens.app.data.SettingsEntity
import com.nutrilens.app.data.SettingsRepository
import com.nutrilens.app.data.WaterRepository
import com.nutrilens.app.data.WeightRepository
import com.nutrilens.app.insights.InsightContext
import com.nutrilens.app.insights.buildInsights
import com.nutrilens.app.insights.calcStreak
import com.nutrilens.app.insights.effectiveMacroGoals
import com.nutrilens.app.insights.fatGoalProtein
import com.nutrilens.app.data.latestFatPercent
import com.nutrilens.app.data.FatBurnPlanSync
import com.nutrilens.app.data.isCheckInDue
import com.nutrilens.app.data.fatBurnProgramState
import com.nutrilens.app.data.DayActivityEntity
import com.nutrilens.app.data.DayActivityRepository
import com.nutrilens.app.data.StepsSource
import com.nutrilens.app.data.scoreDays
import com.nutrilens.app.data.scorePlan
import com.nutrilens.app.insights.DayScore
import com.nutrilens.app.steps.StepsSync
import com.nutrilens.app.insights.getDayTotals
import com.nutrilens.app.insights.greeting
import com.nutrilens.app.insights.nextMealFocus
import com.nutrilens.app.insights.waterNormaMl
import com.nutrilens.app.ui.theme.macroPalette
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.combine
import com.nutrilens.app.data.QuickActions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

class DashboardViewModel(application: Application) : AndroidViewModel(application) {

    private val database = NutriLensDatabase.getInstance(application)
    private val mealRepository = MealRepository(
        database.mealDao(),
        database.waterDao(),
        database.weightDao(),
        database.workoutDao()
    )
    private val settingsRepository = SettingsRepository(database.settingsDao())
    private val waterRepository = WaterRepository(database.waterDao())
    private val weightRepository = WeightRepository(database.weightDao())
    private val favoriteRepository = FavoriteRepository(database.favoriteDao())
    private val analysisJobRepository = AnalysisJobRepository(database.analysisJobDao())
    private val refinementJobRepository = RefinementJobRepository(database.refinementJobDao())
    private val dayActivityRepository = DayActivityRepository(database.dayActivityDao())

    init {
        // Виджет в лаунчере обновляется только по явному запросу — освежаем при открытии.
        com.nutrilens.app.widget.WidgetUpdater.refresh(application)
    }

    val favorites: StateFlow<List<FavoriteEntity>> = favoriteRepository.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Блюда, которые ИИ сейчас анализирует в фоне (QUEUED/RUNNING). */
    val activeJobs: StateFlow<List<AnalysisJobEntity>> = analysisJobRepository.observeActive()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Уточнения («Поправить») в работе — индикатор прямо на карточке блюда. */
    val refiningJobs: StateFlow<List<RefinementJobEntity>> = refinementJobRepository.observeActive()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val failedRefinements: StateFlow<List<RefinementJobEntity>> =
        refinementJobRepository.observeFailed()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Повтор неудавшегося уточнения: в очередь и заново в WorkManager. */
    fun retryRefinement(job: RefinementJobEntity) {
        viewModelScope.launch {
            refinementJobRepository.requeueForRetry(job.id)
            AnalysisScheduler.retryRefinement(getApplication(), job.id)
        }
    }

    /** Скрыть неудавшееся уточнение из списка (без повтора). */
    fun dismissRefinement(job: RefinementJobEntity) {
        viewModelScope.launch { refinementJobRepository.deleteJob(job.id) }
    }

    /**
     * Неудавшиеся анализы — на главном экране, рядом с «ИИ анализирует»: сюда
     * ведёт уведомление о сбое, и сюда же пользователь смотрит после съёмки.
     * Раньше они жили только на экране «Добавить еду», а «+» → «Фото» открывает
     * камеру в обход него, так что повторить анализ было негде.
     */
    val failedAnalyses: StateFlow<List<AnalysisJobEntity>> = analysisJobRepository.observeFailed()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Повтор анализа; newNote — исправленное описание (те же фото). */
    fun retryAnalysis(job: AnalysisJobEntity, newNote: String? = null) {
        viewModelScope.launch { AnalysisScheduler.retry(getApplication(), job.id, newNote) }
    }

    fun dismissAnalysis(job: AnalysisJobEntity) {
        viewModelScope.launch { AnalysisScheduler.dismiss(getApplication(), job) }
    }

    private val today = MutableStateFlow(LocalDate.now())
    private var followsToday = true
    private var initialDateApplied = false
    private val _selectedDate = MutableStateFlow(today.value)
    val selectedDate: StateFlow<LocalDate> = _selectedDate.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val meals: StateFlow<List<MealWithImages>> = _selectedDate
        .flatMapLatest { date -> mealRepository.observeDayMeals(date.toString()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<SettingsEntity> = settingsRepository.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsEntity())

    private val _waterMl = MutableStateFlow(0)
    val waterMl: StateFlow<Int> = _waterMl.asStateFlow()
    private val _waterNorm = MutableStateFlow(waterNormaMl(null, false))
    val waterNorm = _waterNorm.asStateFlow()

    private val _lastWeight = MutableStateFlow<Double?>(null)
    val lastWeight: StateFlow<Double?> = _lastWeight.asStateFlow()

    /** Последний процент жира из замеров — белок при цели по жиру считается от сухой массы. */
    private val _fatPercent = MutableStateFlow<Double?>(null)
    val fatPercent: StateFlow<Double?> = _fatPercent.asStateFlow()

    /** null = записей о весе пока нет, иначе дни с последнего взвешивания. */
    private val _daysSinceLastWeight = MutableStateFlow<Int?>(null)
    val daysSinceLastWeight: StateFlow<Int?> = _daysSinceLastWeight.asStateFlow()

    private val _workoutDone = MutableStateFlow(false)
    val workoutDone: StateFlow<Boolean> = _workoutDone.asStateFlow()

    /** Серия дней подряд с записями (как в веб-версии). */
    private val _streak = MutableStateFlow(0)
    val streak: StateFlow<Int> = _streak.asStateFlow()

    /** Шаги и «поспал 8 часов» выбранного дня — живой поток из БД (шаги пишет StepsSync). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val dayActivity: StateFlow<DayActivityEntity?> = _selectedDate
        .flatMapLatest { date -> dayActivityRepository.observe(date.toString()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    data class Week(
        val calories: Map<LocalDate, Double> = emptyMap(),
        val scores: Map<LocalDate, WeekDayScore> = emptyMap()
    )

    private val _week = MutableStateFlow(Week())
    val week = _week.asStateFlow()

    private suspend fun loadWeek(monday: LocalDate): Week {
        val sunday = monday.plusDays(6)
        val currentSettings = settingsRepository.get()
        if (currentSettings.targetFatPercent == null) {
            val totals = database.mealDao().dailyNutrition(monday.toString(), sunday.toString())
            return Week(totals.associate { LocalDate.parse(it.date) to it.calories })
        }
        val plan = database.scorePlan(currentSettings)
        val days = database.scoreDays(monday, sunday)
        return Week(
            calories = days.associate { it.date to it.kcal },
            scores = days.associate { d ->
                d.date to WeekDayScore(
                    DayScore.compute(d, plan.calories, plan.protein, plan.stepGoal).total,
                    DayScore.dayLevel(d, plan.calories, plan.protein, plan.stepGoal)
                )
            }
        )
    }

    init {
        viewModelScope.launch {
            combine(_selectedDate, database.observeChanges("water", "workouts", "weights")) { date, _ -> date }
                .collectLatest { date ->
                    _waterMl.value = mealRepository.getWaterMl(date.toString())
                    _workoutDone.value = mealRepository.getWorkoutDone(date.toString())
                    val weight = database.weightDao().latestOnOrBefore(date.toString())?.weight
                    _waterNorm.value = waterNormaMl(weight, _workoutDone.value)
                }
        }
        viewModelScope.launch {
            combine(today, database.observeChanges("weights", "body_measurements")) { _, _ -> Unit }
                .collectLatest {
                    _lastWeight.value = mealRepository.getLatestWeight()
                    _daysSinceLastWeight.value = weightRepository.daysSinceLastWeight()
                    _fatPercent.value = database.latestFatPercent()
                }
        }
        viewModelScope.launch {
            combine(_selectedDate, database.observeChanges("meals")) { date, _ -> date }
                .collectLatest { date -> _streak.value = calcStreak(mealRepository.allMealDates().toSet(), date) }
        }
        viewModelScope.launch {
            val monday = _selectedDate.map { it.minusDays(it.dayOfWeek.value - 1L) }.distinctUntilChanged()
            val changes = database.observeChanges(
                "meals", "day_activity", "workouts", "weights", "body_measurements", "settings"
            )
            combine(monday, changes) { date, _ -> date }.collectLatest { _week.value = loadWeek(it) }
        }
        viewModelScope.launch {
            combine(today, settingsRepository.observe().map { it.targetFatPercent }.distinctUntilChanged()) { date, target ->
                date to target
            }.collectLatest { (date, target) ->
                if (target != null) {
                    FatBurnPlanSync.ensureFresh(getApplication())
                    dayActivityRepository.ensureDay(date.toString())
                }
            }
        }
    }

    fun onDayChanged(date: LocalDate, initialDate: String?) {
        today.value = date
        if (!initialDateApplied) {
            initialDateApplied = true
            selectDay(initialDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: date)
        } else if (followsToday) {
            _selectedDate.value = date
        }
    }

    fun toggleWorkout() {
        viewModelScope.launch { QuickActions.toggleWorkout(getApplication()) }
    }

    /** «Поспал 8 часов?» про прошлую ночь — на сегодняшнюю дату; null — снять ответ. */
    fun setSleptWell(value: Boolean?) {
        viewModelScope.launch { dayActivityRepository.setSleptWell(LocalDate.now().toString(), value) }
    }

    /** Ручные шаги за выбранный день; null — вернуться к автоматическому счёту. */
    fun setManualSteps(steps: Int?) {
        viewModelScope.launch {
            val date = _selectedDate.value
            dayActivityRepository.setManualSteps(date.toString(), steps)
            if (steps == null && date == LocalDate.now()) StepsSync.refresh(getApplication())
        }
    }

    fun selectDay(date: LocalDate) {
        followsToday = date == today.value
        _selectedDate.value = date
    }

    fun goToday() = selectDay(LocalDate.now())

    fun addWater(date: LocalDate) {
        viewModelScope.launch {
            if (date == LocalDate.now()) {
                QuickActions.addWater(getApplication(), 250)
            } else {
                waterRepository.addWater(date.toString(), 250)
                com.nutrilens.app.data.DataEvents.notifyChanged()
                com.nutrilens.app.widget.WidgetUpdater.refresh(getApplication())
            }
        }
    }

    fun updateWeight(weight: Double) {
        viewModelScope.launch {
            QuickActions.setWeight(getApplication(), weight)
            FatBurnPlanSync.ensureFresh(getApplication())
        }
    }

    fun deleteMeal(meal: MealWithImages, snackbar: SnackbarHostState) {
        viewModelScope.launch {
            val items = mealRepository.itemsForMeal(meal.meal.id)
            mealRepository.deleteMeal(meal.meal, meal.images, deferFileDeletion = true)
            var restore = false
            try {
                notifyMealChanged()
                restore = snackbar.showSnackbar(
                    message = "Запись удалена",
                    actionLabel = "Вернуть",
                    duration = androidx.compose.material3.SnackbarDuration.Long
                ) == SnackbarResult.ActionPerformed
            } finally {
                withContext(NonCancellable) {
                    if (restore) {
                        mealRepository.addMeal(meal.meal, meal.images, items)
                        notifyMealChanged()
                    } else {
                        mealRepository.deleteImageFiles(meal.images)
                    }
                }
            }
        }
    }

    private fun notifyMealChanged() {
        com.nutrilens.app.widget.WidgetUpdater.refresh(getApplication())
        com.nutrilens.app.leaderboard.LeaderboardSync.pushAsync(getApplication())
    }

    fun addFavorite(meal: MealEntity) {
        viewModelScope.launch {
            favoriteRepository.add(meal.name, meal.calories, meal.protein, meal.fat, meal.carbs)
        }
    }

    internal fun updateMeal(original: MealPortion, updated: MealPortion, snackbar: SnackbarHostState) {
        if (updated == original) return
        viewModelScope.launch {
            val saved = database.withTransaction {
                val dao = database.mealDao()
                val id = original.meal.id
                if (dao.mealById(id) != original.meal || dao.itemsByMeal(id) != original.items) {
                    return@withTransaction false
                }
                dao.updateMeal(updated.meal)
                if (updated.items != original.items) dao.insertItems(updated.items)
                // Запрос, ожидающий сети, был отправлен для предыдущей версии порции.
                val jobs = database.refinementJobDao()
                jobs.active().filter { it.mealId == id }.forEach {
                    jobs.setStatus(it.id, "FAILED", "Блюдо изменено вручную. Отправьте уточнение ещё раз, если оно актуально.")
                }
                true
            }
            if (saved) notifyMealChanged()
            else snackbar.showSnackbar("Запись уже изменилась. Откройте блюдо заново.")
        }
    }

    /** Уточнение уже добавленного блюда: ИИ пересчитает его с учётом правки. */
    suspend fun correctMeal(meal: MealEntity, correction: String) {
        AnalysisScheduler.scheduleRefinement(getApplication(), meal.id, correction)
    }

    suspend fun itemsForMeal(mealId: String): List<MealItemEntity> =
        mealRepository.itemsForMeal(mealId)
}

@Composable
fun DashboardScreen(
    initialDate: String? = null,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onOpenLeaderboard: () -> Unit = {},
    onOpenCoach: () -> Unit = {},
    onAddMeal: () -> Unit = {},
    onSetupAi: () -> Unit = {},
    onOpenProfile: () -> Unit = {},
    onOpenProgress: () -> Unit = {},
    viewModel: DashboardViewModel = viewModel()
) {
    val scope = rememberCoroutineScope()
    val meals by viewModel.meals.collectAsStateWithLifecycle()
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    val activeJobs by viewModel.activeJobs.collectAsStateWithLifecycle()
    val refiningJobs by viewModel.refiningJobs.collectAsStateWithLifecycle()
    val failedRefinements by viewModel.failedRefinements.collectAsStateWithLifecycle()
    val failedAnalyses by viewModel.failedAnalyses.collectAsStateWithLifecycle()
    val selectedDate by viewModel.selectedDate.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val waterMl by viewModel.waterMl.collectAsStateWithLifecycle()
    val waterNorm by viewModel.waterNorm.collectAsStateWithLifecycle()
    val lastWeight by viewModel.lastWeight.collectAsStateWithLifecycle()
    val fatPercent by viewModel.fatPercent.collectAsStateWithLifecycle()
    val daysSince by viewModel.daysSinceLastWeight.collectAsStateWithLifecycle()
    val workoutDone by viewModel.workoutDone.collectAsStateWithLifecycle()
    val streak by viewModel.streak.collectAsStateWithLifecycle()
    val week by viewModel.week.collectAsStateWithLifecycle()
    val dayActivity by viewModel.dayActivity.collectAsStateWithLifecycle()
    var showStepsEntry by remember { mutableStateOf(false) }
    val view = LocalView.current
    // Недельный чек-ин: своя модель, лист живёт на уровне экрана (не внутри LazyColumn),
    // чтобы не закрываться при прокрутке.
    val checkInViewModel: CheckInViewModel = viewModel()
    var showCheckIn by remember { mutableStateOf(false) }
    // Программа с этапами (3.24): карточка этапа, разовые карточки и итог.
    val programViewModel: FatBurnProgramViewModel = viewModel()
    // Помощник пишет первым (3.25): подсказка программы на сегодня. Пересчитывается, когда
    // меняются еда, активность или настройки; «Понятно» прячет её сразу.
    val appContext = LocalContext.current.applicationContext
    var hiddenNudge by remember { mutableStateOf<String?>(null) }
    val coachNudge by produceState<com.nutrilens.app.insights.Nudges.Nudge?>(null, settings, meals.size, dayActivity, selectedDate) {
        value = if (selectedDate != LocalDate.now() || settings.targetFatPercent == null) null
        else runCatching { com.nutrilens.app.data.CoachNudges.load(appContext) }.getOrNull()
    }

    // Цикл (3.27): «Начались?» в ожидаемый день — только на сегодня и если учёт включён.
    var cycleAnswered by remember { mutableStateOf(false) }
    val cycleAsk by produceState(false, settings, selectedDate, cycleAnswered) {
        value = selectedDate == LocalDate.now() && !cycleAnswered &&
            runCatching { com.nutrilens.app.data.CycleStore.shouldAsk(appContext, settings) }.getOrDefault(false)
    }

    ObserveCurrentDay { viewModel.onDayChanged(it, initialDate) }

    var detailsMealId by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<MealWithImages?>(null) }
    var editTarget by remember { mutableStateOf<MealPortion?>(null) }
    var correctTarget by remember { mutableStateOf<MealWithImages?>(null) }
    var showWeightDialog by remember { mutableStateOf(false) }
    var retryNoteTarget by remember { mutableStateOf<AnalysisJobEntity?>(null) }

    fun isFavorite(meal: MealEntity): Boolean =
        favorites.any { it.name == meal.name && kotlin.math.abs(it.calories - meal.calories) < 0.5 }

    // Диалог деталей держит блюдо ЖИВЫМ из потока: когда фоновое уточнение обновит
    // запись в БД, цифры в открытом диалоге обновятся сами, без переоткрытия.
    val detailsMeal = detailsMealId?.let { id -> meals.firstOrNull { it.meal.id == id } }
    val refiningMealIds = refiningJobs.map { it.mealId }.toSet()
    val detailItems by produceState<List<MealItemEntity>?>(
        null, detailsMeal?.meal, detailsMeal?.meal?.id?.let { it in refiningMealIds }
    ) {
        value = null
        detailsMeal?.let { value = viewModel.itemsForMeal(it.meal.id) }
    }

    // Первое появление экрана — «лесенкой»; при прокрутке назад карточки
    // уже не анимируются заново.
    var introDone by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(900)
        introDone = true
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Box(Modifier.introIn(0, introDone)) {
                TodayHeader(
                    selected = selectedDate,
                    streak = streak,
                    onToday = viewModel::goToday,
                    nickname = settings.leaderboardNickname,
                    onProfile = onOpenProfile,
                    modeBadge = fatBurnBadgeText(settings, fatPercent)
                )
            }
        }
        item { AiKeyBanner(onClick = onSetupAi) }
        item {
            Box(Modifier.introIn(1, introDone)) {
                WeekStrip(
                    selected = selectedDate,
                    weekKcal = week.calories,
                    goal = settings.effectiveDailyGoal,
                    onSelect = viewModel::selectDay,
                    scores = if (settings.targetFatPercent != null) week.scores else emptyMap()
                )
            }
        }
        item {
            Box(Modifier.introIn(2, introDone)) {
                HeroSummary(
                    meals = meals,
                    settings = settings,
                    lastWeight = lastWeight,
                    fatPercent = fatPercent,
                    onLeaderboard = onOpenLeaderboard,
                    // В режиме белок с остатком показывает «Оценка дня» — здесь просто полоса.
                    compactProtein = settings.targetFatPercent != null
                )
            }
        }
        // Режим «Сжигание жира»: оценка дня (калории, белок, движение, сон).
        if (settings.targetFatPercent != null) {
            val scoreDay = DayScore.Day(
                date = selectedDate,
                kcal = meals.sumOf { it.meal.calories },
                protein = meals.sumOf { it.meal.protein },
                workout = workoutDone,
                hasRecord = dayActivity != null,
                steps = dayActivity?.steps,
                sleptWell = dayActivity?.sleptWell
            )
            val scoreIsToday = selectedDate == LocalDate.now()
            if (scoreIsToday || DayScore.hasData(scoreDay)) {
                item(key = "day-score") {
                    Box(Modifier.introIn(2, introDone)) {
                        DayScoreCard(
                            day = scoreDay,
                            planCalories = settings.effectiveDailyGoal,
                            planProtein = effectiveMacroGoals(settings, lastWeight, fatPercent).protein,
                            stepGoal = DayScore.clampStepGoal(settings.stepGoal),
                            stepsEnabled = settings.stepsEnabled,
                            isToday = scoreIsToday,
                            onSleep = viewModel::setSleptWell,
                            onToggleWorkout = viewModel::toggleWorkout
                        )
                    }
                }
            }
        }
        // Программа (3.24): разовая карточка (переход со старой версии, новый этап),
        // итог завершённой программы или карточка текущего этапа — только на сегодня.
        if (settings.targetFatPercent != null && selectedDate == LocalDate.now()) {
            val program = settings.fatBurnProgramState
            val notice = program?.notice
            if (notice != null) {
                item(key = "program-notice") {
                    Box(Modifier.introIn(2, introDone)) {
                        ProgramNoticeCard(notice = notice, onDismiss = programViewModel::dismissNotice)
                    }
                }
            }
            if (program != null && program.awaitingChoice) {
                item(key = "program-done") {
                    Box(Modifier.introIn(2, introDone)) { ProgramCompletedCard(viewModel = programViewModel) }
                }
            } else if (program != null) {
                if (!program.paused) {
                    item(key = "program-phase") {
                        Box(Modifier.introIn(2, introDone)) { ProgramPhaseCard(settings = settings) }
                    }
                }
                item(key = "program-pause") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ProgramPauseBlock(settings, onPause = programViewModel::pause, onResume = programViewModel::resume)
                    }
                }
            }
        }
        // Помощник пишет первым (3.25): не вместе с разовой карточкой программы — по одной за раз.
        val nudge = coachNudge
        if (nudge != null && nudge.key != hiddenNudge && settings.fatBurnProgramState?.notice == null) {
            item(key = "coach-nudge") {
                Box(Modifier.introIn(2, introDone)) {
                    CoachNudgeCard(nudge = nudge, onDismiss = {
                        com.nutrilens.app.data.CoachNudges.dismiss(appContext, nudge.key)
                        hiddenNudge = nudge.key
                    })
                }
            }
        }
        if (cycleAsk) {
            item(key = "cycle-ask") {
                Box(Modifier.introIn(2, introDone)) {
                    CycleAskCard(
                        onYes = {
                            com.nutrilens.app.data.CycleStore.addStart(appContext)
                            cycleAnswered = true
                        },
                        onNotYet = {
                            com.nutrilens.app.data.CycleStore.notYet(appContext)
                            cycleAnswered = true
                        }
                    )
                }
            }
        }
        // Режим «Сжигание жира»: пришёл день чек-ина — заметная карточка над планом.
        if (settings.targetFatPercent != null && selectedDate == LocalDate.now() && settings.isCheckInDue()) {
            item(key = "checkin-due") {
                Box(Modifier.introIn(2, introDone)) {
                    CheckInDueCard(onClick = {
                        checkInViewModel.prepare()
                        showCheckIn = true
                    })
                }
            }
        }
        // «Как идёт прогресс» (3.30): после первого чек-ина — вход на экран с вердиктом.
        if (settings.targetFatPercent != null && selectedDate == LocalDate.now() && settings.lastCheckInDate != null) {
            item(key = "progress-check") {
                Box(Modifier.introIn(2, introDone)) { ProgressCheckEntryCard(onClick = onOpenProgress) }
            }
        }
        // Режим «Сжигание жира»: компактный план на неделю, тап — подробности в Профиле.
        if (settings.targetFatPercent != null && selectedDate == LocalDate.now()) {
            item(key = "fatburn-plan") {
                Box(Modifier.introIn(2, introDone)) {
                    FatBurnPlanCompactCard(settings = settings, onClick = onOpenProfile)
                }
            }
        }
        if (activeJobs.isNotEmpty()) {
            item {
                ProcessingCard(
                    job = activeJobs.first(),
                    extraCount = activeJobs.size - 1
                )
            }
        }
        items(failedAnalyses, key = { "failed-${it.id}" }) { job ->
            FailedAnalysisCard(
                job = job,
                onRetry = {
                    viewModel.retryAnalysis(job)
                    scope.launch { snackbarHostState.showSnackbar("Отправлено на повторный анализ — придёт уведомление") }
                },
                onEdit = { retryNoteTarget = job },
                onDismiss = { viewModel.dismissAnalysis(job) },
                modifier = Modifier.animateItem()
            )
        }
        if (refiningJobs.isNotEmpty()) {
            item { RefinementProcessingCard(job = refiningJobs.first(), extraCount = refiningJobs.size - 1) }
        }
        if (failedRefinements.isNotEmpty()) {
            item {
                FailedRefinementsSection(
                    jobs = failedRefinements,
                    onRetry = viewModel::retryRefinement,
                    onDismiss = viewModel::dismissRefinement
                )
            }
        }
        val isToday = selectedDate == LocalDate.now()
        if (isToday) {
            val focus = nextMealFocus(
                getDayTotals(meals.map { it.meal }),
                effectiveMacroGoals(settings, lastWeight, fatPercent)
            ).substringBefore("\n").trim()
            if (focus.isNotBlank()) {
                item { Box(Modifier.introIn(3, introDone)) { CoachTip(text = focus, onClick = onOpenCoach) } }
            }
        }
        item {
            Box(Modifier.introIn(4, introDone)) {
                VitalsRow(
                    waterMl = waterMl,
                    waterNormMl = waterNorm,
                    lastWeight = lastWeight,
                    daysSinceWeight = daysSince,
                    onAddWater = {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        viewModel.addWater(selectedDate)
                    },
                    onWeigh = { showWeightDialog = true }
                )
            }
        }
        // Шаги — для всех, кто их включил (в обоих режимах). Калорий к бюджету не прибавляют.
        if (settings.stepsEnabled) {
            item(key = "steps") {
                Box(Modifier.introIn(4, introDone)) {
                    StepsCard(
                        steps = dayActivity?.steps,
                        source = dayActivity?.stepsSource,
                        goal = DayScore.clampStepGoal(settings.stepGoal),
                        onClick = { showStepsEntry = true }
                    )
                }
            }
        }

        item {
            MealsHeader(count = meals.size, kcal = meals.sumOf { it.meal.calories })
        }
        if (meals.isEmpty() && !isToday) {
            item { EmptyState(today = false, onAdd = onAddMeal) }
        }
        val grouped = meals.groupBy { slotOf(it.meal.time) }.toSortedMap()
        grouped.forEach { (slot, slotMeals) ->
            item(key = "slot-${slot.name}") {
                SlotHeader(slot = slot, kcal = slotMeals.sumOf { it.meal.calories }, modifier = Modifier.animateItem())
            }
            items(slotMeals, key = { it.meal.id }) { meal ->
                MealCard(
                    meal = meal,
                    refining = meal.meal.id in refiningMealIds,
                    onClick = {
                        detailsMealId = meal.meal.id
                        detailItems = emptyList()
                    },
                    modifier = Modifier.animateItem()
                )
            }
        }
        if (isToday) {
            val suggest = suggestedSlot(java.time.LocalTime.now(), grouped.keys)
            if (meals.isEmpty()) {
                item(key = "empty") { EmptyState(today = true, onAdd = onAddMeal, modifier = Modifier.animateItem()) }
            } else if (suggest != null) {
                item(key = "cta-${suggest.name}") {
                    EmptySlotCta(slot = suggest, onClick = onAddMeal, modifier = Modifier.animateItem())
                }
            }
        }
    }

    detailsMeal?.let { meal ->
        MealDetailsDialog(
            meal = meal,
            items = detailItems.orEmpty(),
            refining = meal.meal.id in refiningMealIds,
            isFavorite = isFavorite(meal.meal),
            onFavorite = { viewModel.addFavorite(meal.meal) },
            onDelete = {
                deleteTarget = meal
                detailsMealId = null
            },
            onClose = { detailsMealId = null },
            onEdit = {
                detailItems?.let { items ->
                    editTarget = MealPortion(meal.meal, items)
                    detailsMealId = null
                }
            },
            onCorrect = {
                correctTarget = meal
                detailsMealId = null
            }
        )
    }

    correctTarget?.let { target ->
        MealCorrectionDialog(
            meal = target.meal,
            onSubmit = { correction ->
                correctTarget = null
                scope.launch {
                    try {
                        viewModel.correctMeal(target.meal, correction)
                        snackbarHostState.showSnackbar("Уточнение отправлено — придёт уведомление")
                    } catch (e: Exception) {
                        snackbarHostState.showSnackbar(
                            e.message ?: "Не удалось отправить уточнение"
                        )
                    }
                }
            },
            onDismiss = { correctTarget = null }
        )
    }

    editTarget?.let { original ->
        MealEditDialog(
            original = original,
            onSave = { updated ->
                viewModel.updateMeal(original, updated, snackbarHostState)
                editTarget = null
            },
            onDismiss = { editTarget = null }
        )
    }

    deleteTarget?.let { meal ->
        NutriDialog(
            onDismiss = { deleteTarget = null },
            title = "Удалить запись?",
            subtitle = "«${meal.meal.name}» будет удалён вместе с фотографиями.",
            confirmText = "Удалить",
            destructive = true,
            onConfirm = {
                deleteTarget = null
                viewModel.deleteMeal(meal, snackbarHostState)
            }
        )
    }

    retryNoteTarget?.let { job ->
        var note by remember(job.id) { mutableStateOf(job.note) }
        NutriDialog(
            onDismiss = { retryNoteTarget = null },
            title = "Повторить анализ",
            subtitle = "Те же фото уйдут заново. Подскажите ИИ, что это и сколько — так расчёт будет точнее.",
            confirmText = "Повторить",
            onConfirm = {
                viewModel.retryAnalysis(job, note)
                retryNoteTarget = null
                scope.launch { snackbarHostState.showSnackbar("Отправлено на повторный анализ — придёт уведомление") }
            }
        ) {
            NutriTextField(
                value = note,
                onValueChange = { note = it },
                placeholder = "Например: борщ со сметаной, тарелка ~350 г",
                minLines = 3,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (showWeightDialog) {
        WeightEntryDialog(
            onConfirm = { weight ->
                viewModel.updateWeight(weight)
                showWeightDialog = false
            },
            onDismiss = { showWeightDialog = false }
        )
    }

    if (showCheckIn) {
        CheckInSheet(onDismiss = { showCheckIn = false }, viewModel = checkInViewModel)
    }

    if (showStepsEntry) {
        StepsEntryDialog(
            current = dayActivity?.steps,
            canReset = dayActivity?.stepsSource == StepsSource.MANUAL,
            onSave = { steps ->
                viewModel.setManualSteps(steps)
                showStepsEntry = false
            },
            onReset = {
                viewModel.setManualSteps(null)
                showStepsEntry = false
            },
            onDismiss = { showStepsEntry = false }
        )
    }
}

// ---------- Шапка: выбор дня ----------

private val MONTHS_RU = arrayOf(
    "января", "февраля", "марта", "апреля", "мая", "июня",
    "июля", "августа", "сентября", "октября", "ноября", "декабря"
)

private fun dateLabelRu(date: LocalDate): String {
    val today = LocalDate.now()
    return when (date) {
        today -> "сегодня"
        today.minusDays(1) -> "вчера"
        else -> "${date.dayOfMonth} ${MONTHS_RU[date.monthValue - 1]}"
    }
}

private fun daysWord(n: Int): String {
    val mod100 = n % 100
    val mod10 = n % 10
    return when {
        mod100 in 11..14 -> "дней"
        mod10 == 1 -> "день"
        mod10 in 2..4 -> "дня"
        else -> "дней"
    }
}

/** Компактный чип шапки: иконка + текст, 36dp высотой, нажимаемый по желанию. */
@Composable
private fun HeaderChip(
    icon: ImageVector,
    iconTint: Color,
    text: String,
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.surface,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    contentDescription: String? = null,
    onClick: (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(999.dp)
    val content: @Composable () -> Unit = {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .height(36.dp)
                .padding(start = 10.dp, end = 14.dp)
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = textColor,
                maxLines = 1
            )
        }
    }
    val semanticsModifier = if (contentDescription != null) {
        Modifier.semantics(mergeDescendants = true) { this.contentDescription = contentDescription }
    } else Modifier
    if (onClick != null) {
        val interaction = remember { MutableInteractionSource() }
        Surface(
            onClick = onClick,
            interactionSource = interaction,
            shape = shape,
            color = container,
            border = BorderStroke(1.dp, NutriTheme.colors.hairline),
            modifier = modifier
                .then(semanticsModifier)
                .pressScale(interaction, 0.94f)
                .softShadow(shape, 4),
            content = content
        )
    } else {
        Surface(
            shape = shape,
            color = container,
            border = BorderStroke(1.dp, NutriTheme.colors.hairline),
            modifier = modifier
                .then(semanticsModifier)
                .softShadow(shape, 4),
            content = content
        )
    }
}

// ---------- Герой-карточка: калорийное кольцо ----------

// ---------- Блюдо в обработке ----------

/**
 * Карточка на главной: ИИ сейчас анализирует фото в фоне (фото из очереди,
 * «сканирующая» лента и пульсирующая точка). Исчезает сама, когда воркер
 * записал результат в дневник.
 */
@Composable
private fun ProcessingCard(job: AnalysisJobEntity, extraCount: Int) {
    val thumbPath = firstPhotoThumb(job.photoPaths)
    val pulse = rememberInfiniteTransition(label = "processing")
    val dotScale by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(tween(900, easing = Motion.Standard), RepeatMode.Reverse),
        label = "dotScale"
    )
    val sweepY by pulse.animateFloat(
        initialValue = -18f,
        targetValue = 58f,
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Reverse),
        label = "sweepY"
    )
    val title = job.note.ifBlank { "Анализ фотографии" }
    val status = if (job.status == "RUNNING") "в обработке" else "в очереди"
    FreshCard {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(Radius.Tile))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                if (thumbPath != null) {
                    AsyncImage(
                        model = File(thumbPath),
                        contentDescription = "Фото блюда",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        Icons.Rounded.RestaurantMenu,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center).size(24.dp)
                    )
                }
                // «Лента сканирования» — бегущая полоса поверх фото.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(18.dp)
                        .graphicsLayer { translationY = sweepY }
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, NutriTheme.colors.brandFrom.copy(alpha = 0.5f), Color.Transparent)
                            )
                        )
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "ИИ считает калории и БЖУ — придёт уведомление",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Box(
                    Modifier
                        .size(9.dp)
                        .graphicsLayer {
                            scaleX = dotScale
                            scaleY = dotScale
                        }
                        .shadow(4.dp, CircleShape)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (extraCount > 0) "$status · ещё $extraCount" else status,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

/**
 * Живая индикация уточнения («Поправить»): пока задача в очереди/в работе,
 * на дашборде видно, что правка обрабатывается, — раньше не было никакого статуса.
 */
@Composable
private fun RefinementProcessingCard(job: RefinementJobEntity, extraCount: Int) {
    val pulse = rememberInfiniteTransition(label = "refining")
    val dotScale by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(tween(900, easing = Motion.Standard), RepeatMode.Reverse),
        label = "dotScale"
    )
    val status = if (job.status == "RUNNING") "в обработке" else "в очереди"
    FreshCard {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(Radius.Tile))
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.AutoFixHigh,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Уточняем блюдо",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    job.correction,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Box(
                    Modifier
                        .size(9.dp)
                        .graphicsLayer {
                            scaleX = dotScale
                            scaleY = dotScale
                        }
                        .shadow(4.dp, CircleShape)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (extraCount > 0) "$status · ещё $extraCount" else status,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

/**
 * Неудавшийся анализ: фото, что это было, причина и три действия — повторить как
 * есть, повторить с исправленным описанием, скрыть (фото удаляются).
 */
@Composable
private fun FailedAnalysisCard(
    job: AnalysisJobEntity,
    onRetry: () -> Unit,
    onEdit: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val thumbPath = firstPhotoThumb(job.photoPaths)
    val error = MaterialTheme.colorScheme.error
    FreshCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 14.dp, top = 14.dp, end = 8.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(Radius.Tile))
                        .background(error.copy(alpha = tintAlpha()))
                ) {
                    if (thumbPath != null) {
                        AsyncImage(
                            model = File(thumbPath),
                            contentDescription = "Фото блюда",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = error, modifier = Modifier.size(24.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Анализ не удался",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = error
                    )
                    Text(
                        job.note.ifBlank { "Фото без описания" },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    job.error?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                TextAction("Скрыть", onClick = onDismiss, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                TextAction("Изменить описание", onClick = onEdit)
                NutriChip("Повторить", onClick = onRetry, primary = true, icon = Icons.Rounded.Refresh)
            }
        }
    }
}

/** Неудавшиеся уточнения: причина, повтор и скрытие (как у сбоев анализа на экране добавления). */
@Composable
private fun FailedRefinementsSection(
    jobs: List<RefinementJobEntity>,
    onRetry: (RefinementJobEntity) -> Unit,
    onDismiss: (RefinementJobEntity) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        jobs.forEach { job ->
            FreshCard {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconBadge(
                        icon = Icons.Rounded.ErrorOutline,
                        tint = MaterialTheme.colorScheme.error,
                        size = 36
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Уточнение не удалось",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            job.error ?: "Попробуйте ещё раз",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextAction("Повторить", onClick = { onRetry(job) })
                    TextAction("Скрыть", onClick = { onDismiss(job) }, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Миниатюра первой фотографии из photoPaths (JSON-массив строк "full|thumb"). */
private fun firstPhotoThumb(photoPathsJson: String): String? {
    return try {
        val array = JSONArray(photoPathsJson)
        val element = array.opt(0) ?: return null
        when (element) {
            is JSONObject -> {
                val thumb = element.optString("thumb")
                val full = element.optString("full")
                thumb.ifBlank { full.ifBlank { null } }
            }
            else -> {
                val parts = element.toString().split("|", limit = 2)
                parts.getOrNull(1)?.let { if (it.isNotBlank()) it else parts[0] }
            }
        }
    } catch (_: Exception) {
        null
    }
}

// ---------- Макросы ----------

// ---------- Вода ----------

// ---------- Панель инсайтов (порт веб-«Ассистента») ----------

// ---------- Список приёмов пищи ----------

@Composable
private fun MealCard(
    meal: MealWithImages,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    refining: Boolean = false
) {
    val palette = macroPalette()
    FreshCard(modifier = modifier.fillMaxWidth(), onClick = onClick) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MealThumbnail(meal)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = meal.meal.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = meal.meal.time,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(8.dp))
                    HealthBadge(score = healthScoreOf(meal.meal))
                }
                Spacer(Modifier.height(6.dp))
                if (refining) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.5.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Уточняем правку…",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MacroDot("Б", meal.meal.protein, palette.protein)
                        Spacer(Modifier.width(10.dp))
                        MacroDot("Ж", meal.meal.fat, palette.fat)
                        Spacer(Modifier.width(10.dp))
                        MacroDot("У", meal.meal.carbs, palette.carbs)
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${meal.meal.calories.roundToInt()}",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "ккал",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** Макрос в строке блюда: цветная точка + «Б 24». Цвет — не единственный носитель смысла. */
@Composable
private fun MacroDot(letter: String, grams: Double, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(7.dp)
                .background(color, CircleShape)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "$letter ${grams.roundToInt()}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun MealThumbnail(meal: MealWithImages) {
    val photo = meal.images.firstOrNull { it.kind == "THUMB" }
        ?: meal.images.firstOrNull { it.kind == "FULL" }
    val shape = RoundedCornerShape(18.dp)
    if (photo != null) {
        AsyncImage(
            model = File(photo.path),
            contentDescription = meal.meal.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(62.dp)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        )
    } else {
        Box(
            modifier = Modifier
                .size(62.dp)
                .clip(shape)
                .background(
                    Brush.linearGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.secondaryContainer
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.RestaurantMenu,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(26.dp)
            )
        }
    }
}

/**
 * Оценка полезности блюда для пользователя (0–100). Если ИИ вернул
 * health_score — его и показываем; старые записи без неё получают
 * справедливый детерминированный прогноз по БЖУ (не хуже случайного нуля).
 */
private fun healthScoreOf(meal: MealEntity): Int {
    meal.healthScore?.let { return it.coerceIn(0, 100) }
    val total = meal.calories.takeIf { it > 0 } ?: return 50
    val proteinShare = (meal.protein * 4) / total
    val fatShare = (meal.fat * 9) / total
    val carbShare = (meal.carbs * 4) / total
    var score = 55.0
    when {
        proteinShare in 0.18..0.42 -> score += 15
        proteinShare in 0.10..0.18 -> score += 5
        proteinShare < 0.10 || proteinShare > 0.50 -> score -= 10
    }
    when {
        fatShare > 0.45 -> score -= 20
        fatShare > 0.35 -> score -= 8
        fatShare < 0.25 -> score += 5
    }
    if (carbShare > 0.70) score -= 8
    return score.roundToInt().coerceIn(5, 95)
}

@Composable
private fun healthBandColor(score: Int): Color = when {
    score >= 75 -> NutriTheme.colors.success
    score >= 50 -> NutriTheme.colors.waterDeep
    score >= 25 -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.error
}

private fun healthBandLabel(score: Int): String = when {
    score >= 75 -> "Сбалансированный состав"
    score >= 50 -> "Нейтральный состав"
    score >= 25 -> "Плотное блюдо"
    else -> "Тяжёлое блюдо"
}

/** Компактная оценка состава: тонированная пилюля «● 82». */
@Composable
private fun HealthBadge(score: Int) {
    val color = healthBandColor(score)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = if (NutriTheme.colors.isDark) 0.2f else 0.12f))
            .padding(horizontal = 7.dp, vertical = 2.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "Оценка состава $score из 100"
            }
    ) {
        Box(Modifier.size(6.dp).background(color, CircleShape))
        Spacer(Modifier.width(4.dp))
        Text(
            text = "$score",
            color = color,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

// ---------- Детали блюда (нижний лист) ----------

/** Оценка состава: счёт 0–100 с цветом зоны, подписью и нейтральной заметкой ИИ. */
@Composable
private fun MealHealthSection(score: Int, note: String?) {
    val color = healthBandColor(score)
    TonalSection(color = color) {
        run {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "$score",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = color
                )
                Text(
                    text = "/100",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = healthBandLabel(score),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            if (!note.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * Детали блюда — нижний лист вместо диалога: крупное фото, КБЖУ плашками,
 * продукты, мысли ИИ и действия внизу. Лист тянется жестом и закрывается свайпом.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MealDetailsDialog(
    meal: MealWithImages,
    items: List<MealItemEntity>,
    refining: Boolean,
    isFavorite: Boolean,
    onFavorite: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
    onEdit: () -> Unit,
    onCorrect: () -> Unit
) {
    val m = meal.meal
    val palette = macroPalette()
    // Уточнение доступно только для сегодняшних и вчерашних приёмов пищи:
    // позже правки перестают быть точными (а фото могут быть уже не актуальны).
    val canCorrect = (m.date == LocalDate.now().toString() ||
        m.date == LocalDate.now().minusDays(1).toString()) && !refining
    val photos = remember(meal.images) {
        meal.images.groupBy { it.sortIndex }.toSortedMap().values.flatMap { variants ->
            variants.filter { it.kind == "FULL" }.ifEmpty { variants.filter { it.kind == "THUMB" } }
        }
    }
    var favoriteAdded by remember(m.id) { mutableStateOf(isFavorite) }

    NutriSheet(onDismiss = onClose) {
        run {
            if (photos.isNotEmpty()) {
                val pager = rememberPagerState(pageCount = { photos.size })
                HorizontalPager(
                    state = pager,
                    modifier = Modifier.fillMaxWidth().height(220.dp)
                        .clip(RoundedCornerShape(Radius.Card))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                ) { index ->
                    AsyncImage(
                        model = File(photos[index].path),
                        contentDescription = "${m.name}, фото ${index + 1} из ${photos.size}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                if (photos.size > 1) {
                    Text(
                        "Фото ${pager.currentPage + 1} из ${photos.size} · листайте в сторону",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
            Text(
                text = m.name,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = m.time,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                NutriChip(
                    text = if (favoriteAdded) "В избранном" else "В избранное",
                    icon = if (favoriteAdded) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                    selected = false,
                    primary = favoriteAdded,
                    enabled = !favoriteAdded,
                    onClick = {
                        onFavorite()
                        favoriteAdded = true
                    }
                )
            }
            Spacer(Modifier.height(16.dp))
            fun macroValue(value: Double) = if (value == 0.0 && MISSING_MACROS in m.aiThoughts) "—" else value.roundToInt().toString()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                TonalTile("${m.calories.roundToInt()}", "ккал", MaterialTheme.colorScheme.primary, Modifier.weight(1.2f))
                TonalTile(macroValue(m.protein), "белки", palette.protein, Modifier.weight(1f))
                TonalTile(macroValue(m.fat), "жиры", palette.fat, Modifier.weight(1f))
                TonalTile(macroValue(m.carbs), "углев.", palette.carbs, Modifier.weight(1f))
            }
            val manual = MANUAL_NUTRITION in m.aiThoughts
            val warning = m.aiThoughts.takeIf { it.startsWith(CHECK_ESTIMATE) }?.substringBefore("\n\n")
            val caption = when {
                warning != null -> warning
                m.energyConflict -> "Проверьте оценку. Калории заметно расходятся с БЖУ."
                manual -> MANUAL_NUTRITION
                MISSING_MACROS in m.aiThoughts -> MISSING_MACROS
                m.confidenceScore in 1.0..5.0 -> "Оценка приблизительная. Уточните вес порции или состав блюда."
                else -> null
            }
            if (caption != null) {
                Spacer(Modifier.height(8.dp))
                Text(caption, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(12.dp))
            SoftButton("Порция и КБЖУ", onEdit, Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            MealHealthSection(score = healthScoreOf(m), note = m.healthNote)
            if (items.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                val portion = MealPortion(m, items)
                val title = if (portion.fromRecipe) "Готовая порция" else "Продукты"
                SectionTitle(portion.grams?.let { "$title · ${portionNumber(it)} г" } ?: "Продукты")
                if (manual) Text("КБЖУ указаны для всего блюда.", style = MaterialTheme.typography.bodySmall)
                items.forEachIndexed { i, item ->
                    if (i > 0) Hairline(Modifier.padding(vertical = 10.dp))
                    Row(verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (!manual && item.breakdown.isNotBlank()) {
                                Text(
                                    text = item.breakdown,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(horizontalAlignment = Alignment.End) {
                            if (!manual && item.knowsEnergy) Text(
                                text = "${item.calories.roundToInt()} ккал",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (item.weightG > 0) Text(
                                text = "${portionNumber(item.weightG)} г",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            val notes = m.aiThoughts.removePrefix(warning.orEmpty()).trim()
            if (notes.isNotBlank() && !manual && notes != caption && EDITED_PORTION !in notes) {
                Spacer(Modifier.height(20.dp))
                SectionTitle("О расчёте")
                Text(
                    text = notes,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                when {
                    canCorrect -> GlowButton(
                        text = "Поправить",
                        onClick = onCorrect,
                        icon = Icons.Rounded.AutoFixHigh,
                        height = 52,
                        modifier = Modifier.weight(1f)
                    )
                    refining -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Уточняем…",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    else -> Unit
                }
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextAction("Удалить запись", onClick = onDelete, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

// ---------- Диалог уточнения блюда («Поправить») ----------

/**
 * Пользователь пишет правку («вес не 170 г, а 125 г») — ИИ пересматривает
 * фото/описание блюда и вносит правки в уже сохранённую запись.
 */
@Composable
private fun MealCorrectionDialog(
    meal: MealEntity,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember { mutableStateOf("") }
    NutriDialog(
        onDismiss = onDismiss,
        title = "Поправить блюдо",
        subtitle = "«${meal.name}» — напишите, что исправить. ИИ пересмотрит фото и пересчитает КБЖУ.",
        confirmText = "Отправить",
        confirmEnabled = text.isNotBlank(),
        onConfirm = { onSubmit(text.trim()) }
    ) {
        NutriTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = "Например: вес не 170 г, а 125 г",
            minLines = 3,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

// ---------- Диалог правки приёма пищи ----------

private enum class PortionMode { PERCENT, WEIGHT, MANUAL }

@Composable
private fun MealEditDialog(
    original: MealPortion,
    onSave: (MealPortion) -> Unit,
    onDismiss: () -> Unit
) {
    val meal = original.meal
    val grams = original.grams
    var mode by remember { mutableStateOf(PortionMode.PERCENT) }
    var name by remember { mutableStateOf(meal.name) }
    var percent by remember { mutableStateOf("100") }
    var weight by remember { mutableStateOf(grams?.let(::portionNumber).orEmpty()) }
    var calories by remember { mutableStateOf(portionNumber(meal.calories)) }
    var protein by remember { mutableStateOf(portionNumber(meal.protein)) }
    var fat by remember { mutableStateOf(portionNumber(meal.fat)) }
    var carbs by remember { mutableStateOf(portionNumber(meal.carbs)) }
    // Сохраняем точные исходные числа, если пользователь не трогал поле.
    fun value(text: String, before: Double) =
        if (text == portionNumber(before)) before else parsePortionNumber(text)
    val preview = when (mode) {
        PortionMode.PERCENT -> parsePortionNumber(percent)?.let { original.scaled(it / 100) }
        PortionMode.WEIGHT -> grams?.let { value(weight, it) }?.let(original::byWeight)
        PortionMode.MANUAL -> {
            val kcal = value(calories, meal.calories)
            val p = value(protein, meal.protein)
            val f = value(fat, meal.fat)
            val c = value(carbs, meal.carbs)
            if (kcal != null && p != null && f != null && c != null) original.manual(kcal, p, f, c) else null
        }
    }

    NutriDialog(
        onDismiss = onDismiss,
        title = "Порция и КБЖУ",
        confirmText = "Сохранить",
        confirmEnabled = name.isNotBlank() && preview != null,
        onConfirm = {
            if (preview != null) onSave(preview.copy(meal = preview.meal.copy(name = name.trim())))
        }
    ) {
        val decimal = KeyboardOptions(keyboardType = KeyboardType.Decimal)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            NutriTextField(name, { name = it }, Modifier.fillMaxWidth(), label = "Название", singleLine = true)
            SegmentedSwitcher(
                options = buildList {
                    add(PortionMode.PERCENT to "Доля")
                    if (grams != null) add(PortionMode.WEIGHT to "Вес")
                    add(PortionMode.MANUAL to "Вручную")
                },
                selected = mode, onSelect = { mode = it }, modifier = Modifier.fillMaxWidth()
            )
            if (mode == PortionMode.MANUAL) {
                NutriTextField(calories, { calories = it }, Modifier.fillMaxWidth(), label = "Калории",
                    suffix = "ккал", singleLine = true, keyboardOptions = decimal)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NutriTextField(protein, { protein = it }, Modifier.weight(1f), label = "Белки", suffix = "г", singleLine = true, keyboardOptions = decimal)
                    NutriTextField(fat, { fat = it }, Modifier.weight(1f), label = "Жиры", suffix = "г", singleLine = true, keyboardOptions = decimal)
                    NutriTextField(carbs, { carbs = it }, Modifier.weight(1f), label = "Углев.", suffix = "г", singleLine = true, keyboardOptions = decimal)
                }
                if (original.items.isNotEmpty()) {
                    Text("При изменении КБЖУ останутся общие значения для блюда, названия и вес продуктов.",
                        style = MaterialTheme.typography.bodySmall)
                }
            } else {
                if (mode == PortionMode.PERCENT) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(50, 75, 100).forEach { preset ->
                            NutriChip("$preset %", { percent = preset.toString() }, Modifier.weight(1f),
                                selected = parsePortionNumber(percent) == preset.toDouble())
                        }
                    }
                    NutriTextField(percent, { percent = it }, Modifier.fillMaxWidth(),
                        label = "Доля от текущей порции", suffix = "%", singleLine = true, keyboardOptions = decimal)
                } else if (grams != null) {
                    NutriTextField(weight, { weight = it }, Modifier.fillMaxWidth(),
                        label = "Съедено", suffix = "г", singleLine = true, keyboardOptions = decimal,
                        supportingText = if (original.fromRecipe) "Вес готовой порции ${portionNumber(grams)} г" else "Сейчас по сумме продуктов ${portionNumber(grams)} г")
                }
                Text("Все продукты и КБЖУ изменятся пропорционально.", style = MaterialTheme.typography.bodySmall)
            }
            if (preview != null) {
                val m = preview.meal
                val shownWeight = preview.grams?.let { " · ${portionNumber(it)} г" }.orEmpty()
                Text("${portionNumber(m.calories)} ккал$shownWeight", style = MaterialTheme.typography.titleLarge)
                if (MISSING_MACROS in m.aiThoughts) {
                    Text(MISSING_MACROS, style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text("Б ${portionNumber(m.protein)} г   Ж ${portionNumber(m.fat)} г   У ${portionNumber(m.carbs)} г",
                        style = MaterialTheme.typography.bodyMedium)
                }
                if (m.energyConflict) {
                    Text("Проверьте КБЖУ. По белкам, жирам и углеводам получается около " +
                        "${(4 * m.protein + 9 * m.fat + 4 * m.carbs).roundToInt()} ккал.",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            } else {
                Text(if (mode == PortionMode.MANUAL) "Проверьте значения КБЖУ" else "Введите число больше нуля",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Ступенчатое появление только во время первого показа экрана. */
@Composable
private fun Modifier.introIn(index: Int, introDone: Boolean): Modifier =
    if (introDone) this else this.staggeredIn(index)

// ---------- «Сегодня»: шапка, неделя, сводка ----------

/** Шапка: день недели + крупная дата, серия и возврат к «сегодня». */
@Composable
private fun TodayHeader(
    selected: LocalDate,
    streak: Int,
    onToday: () -> Unit,
    nickname: String = "",
    onProfile: () -> Unit = {},
    modeBadge: String? = null
) {
    val isToday = selected == LocalDate.now()
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            // Бейдж режима — сразу видно, что приложение в режиме сжигания жира.
            if (modeBadge != null) {
                Surface(
                    shape = RoundedCornerShape(Radius.Pill),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.padding(bottom = 6.dp)
                ) {
                    Text(
                        modeBadge,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            TinyLabel(
                selected.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", java.util.Locale("ru", "RU")))
            )
            Spacer(Modifier.height(2.dp))
            AnimatedContent(
                targetState = selected,
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    (slideInHorizontally(tween(Motion.Medium, easing = Motion.Emphasized)) { dir * it / 3 } +
                        fadeIn(tween(Motion.Medium))) togetherWith
                        (slideOutHorizontally(tween(Motion.Short, easing = Motion.Exit)) { -dir * it / 3 } +
                            fadeOut(tween(Motion.Short)))
                },
                label = "dayTitle"
            ) { date ->
                Text(
                    text = dateLabelRu(date).replaceFirstChar { it.uppercase() },
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
        }
        if (streak > 0) {
            HeaderChip(
                icon = Icons.Rounded.LocalFireDepartment,
                iconTint = NutriTheme.colors.warnTo,
                text = "$streak",
                container = MaterialTheme.colorScheme.tertiaryContainer,
                textColor = MaterialTheme.colorScheme.onTertiaryContainer,
                contentDescription = "Серия: $streak ${daysWord(streak)} подряд"
            )
            Spacer(Modifier.width(8.dp))
        }
        AnimatedVisibility(
            visible = !isToday,
            enter = fadeIn(tween(Motion.Medium)) + scaleIn(Motion.press(), initialScale = 0.8f),
            exit = fadeOut(tween(Motion.Short)) + scaleOut(tween(Motion.Short), targetScale = 0.8f)
        ) {
            HeaderChip(
                icon = Icons.Rounded.Today,
                iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                text = "Сегодня",
                container = MaterialTheme.colorScheme.primaryContainer,
                textColor = MaterialTheme.colorScheme.onPrimaryContainer,
                onClick = onToday
            )
        }
        Spacer(Modifier.width(8.dp))
        // Профиль — кружком-аватаром: его вкладку в доке заняли «Рецепты».
        UserAvatar(nickname = nickname, size = 44.dp, modifier = Modifier.clickableNoRipple(onProfile))
    }
}

private val WEEK_LABELS = arrayOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")

/**
 * Полоса недели: у каждого дня мини-кольцо выполнения плана (изумруд — в цели,
 * янтарь — перебор). Тап — открыть день; смахивание влево/вправо — соседняя неделя.
 */
@Composable
private fun WeekStrip(
    selected: LocalDate,
    weekKcal: Map<LocalDate, Double>,
    goal: Double,
    onSelect: (LocalDate) -> Unit,
    /** Режим «Сжигание жира»: оценки дней — кольцо по оценке и цвет по уровню. Пусто — кольцо калорий. */
    scores: Map<LocalDate, WeekDayScore> = emptyMap()
) {
    val monday = selected.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
    val today = LocalDate.now()
    val c = NutriTheme.colors
    val haptics = LocalHapticFeedback.current
    var dragTotal by remember { mutableStateOf(0f) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(selected) {
                detectHorizontalDragGestures(
                    onDragStart = { dragTotal = 0f },
                    onDragEnd = {
                        val threshold = 60.dp.toPx()
                        if (dragTotal > threshold) onSelect(selected.minusDays(7))
                        else if (dragTotal < -threshold && selected.plusDays(7) <= today) onSelect(selected.plusDays(7))
                    },
                    onHorizontalDrag = { _, delta -> dragTotal += delta }
                )
            }
    ) {
        for (i in 0 until 7) {
            val date = monday.plusDays(i.toLong())
            val isSel = date == selected
            val future = date > today
            val kcal = weekKcal[date] ?: 0.0
            val dayScore = scores[date]
            val scored = scores.isNotEmpty()
            val fraction by animateFloatAsState(
                when {
                    scored && (dayScore == null || dayScore.level == DayScore.Level.NONE) -> 0f
                    scored && dayScore != null -> (dayScore.score / 100f).coerceIn(0.04f, 1f)
                    goal > 0 -> (kcal / goal).toFloat().coerceIn(0f, 1f)
                    else -> 0f
                },
                tween(Motion.ExtraLong, easing = Motion.Emphasized),
                label = "dayRing"
            )
            val over = goal > 0 && kcal > goal
            val bg by animateColorAsState(
                if (isSel) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                tween(Motion.Medium),
                label = "dayBg"
            )
            val track = MaterialTheme.colorScheme.surfaceContainerHigh
            val ring = when {
                scored -> scoreLevelColor(dayScore?.level ?: DayScore.Level.NONE, unfinished = date == today)
                over -> c.warnTo
                else -> c.brandFrom
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(bg)
                    .then(
                        if (future) Modifier else Modifier.clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(date)
                        }
                    )
                    .padding(vertical = 8.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "${WEEK_LABELS[i]} ${date.dayOfMonth}: ${kcal.roundToInt()} ккал" +
                            (dayScore?.takeIf { it.level != DayScore.Level.NONE }?.let { ", оценка ${it.score}" } ?: "")
                    }
            ) {
                Text(
                    WEEK_LABELS[i],
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSel) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(36.dp)) {
                    Canvas(Modifier.fillMaxSize()) {
                        val stroke = 3.5.dp.toPx()
                        val inset = stroke / 2f
                        val arc = Size(size.width - stroke, size.height - stroke)
                        drawArc(track, 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(stroke))
                        if (fraction > 0f) {
                            drawArc(
                                ring, -90f, 360f * fraction, false, Offset(inset, inset), arc,
                                style = Stroke(stroke, cap = StrokeCap.Round)
                            )
                        }
                    }
                    Text(
                        "${date.dayOfMonth}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = when {
                            future -> MaterialTheme.colorScheme.outline
                            date == today -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                    )
                }
            }
        }
    }
}

/**
 * Сводка дня: компактное кольцо калорий + «осталось» и полосы БЖУ рядом.
 * Тап по кольцу переключает «съедено ↔ осталось», кубок — лидерборд.
 */
@Composable
private fun HeroSummary(
    meals: List<MealWithImages>,
    settings: SettingsEntity,
    lastWeight: Double?,
    fatPercent: Double?,
    onLeaderboard: () -> Unit,
    compactProtein: Boolean = false
) {
    val eaten = meals.sumOf { it.meal.calories }
    val goal = settings.effectiveDailyGoal
    val isOver = goal > 0 && eaten > goal
    val c = NutriTheme.colors
    val palette = macroPalette()
    val goals = effectiveMacroGoals(settings, lastWeight, fatPercent)
    // Цель по жиру: белок выносим крупной строкой под кольцо — вторая главная цифра дня.
    // В режиме «Сжигание жира» остаток белка показывает «Оценка дня» ([compactProtein]).
    val proteinFocus = !compactProtein && fatGoalProtein(settings, lastWeight, fatPercent) != null
    val fraction by animateFloatAsState(
        if (goal > 0) (eaten / goal).toFloat().coerceIn(0f, 1f) else 0f,
        tween(Motion.ExtraLong + 300, easing = Motion.Emphasized),
        label = "ring"
    )
    val eatenShown by animateFloatAsState(
        eaten.toFloat(), tween(Motion.ExtraLong, easing = Motion.Emphasized), label = "eatenCount"
    )
    val arcFrom = if (isOver) c.warnFrom else c.brandFrom
    val arcTo = if (isOver) c.warnTo else c.brandTo
    val track = MaterialTheme.colorScheme.surfaceContainerHigh

    FreshCard(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth()) {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(18.dp)
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(132.dp)) {
                        Canvas(Modifier.fillMaxSize()) {
                            val stroke = 12.dp.toPx()
                            val radius = (size.minDimension - stroke) / 2f
                            val topLeft = Offset(center.x - radius, center.y - radius)
                            val arcSize = Size(radius * 2, radius * 2)
                            drawArc(track, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
                            if (fraction > 0f) {
                                rotate(-90f) {
                                    drawArc(
                                        brush = Brush.sweepGradient(
                                            0f to arcFrom,
                                            fraction.coerceIn(0.01f, 0.99f) to arcTo,
                                            1f to arcTo,
                                            center = center
                                        ),
                                        startAngle = 0f,
                                        sweepAngle = 360f * fraction,
                                        useCenter = false,
                                        topLeft = topLeft,
                                        size = arcSize,
                                        style = Stroke(stroke, cap = StrokeCap.Round)
                                    )
                                    drawCircle(arcFrom, radius = stroke / 2f, center = Offset(center.x + radius, center.y))
                                }
                            }
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            DisplayNumber("${eatenShown.roundToInt()}", size = 30, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                "из ${goal.roundToInt()} ккал",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.width(18.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column {
                            TinyLabel(if (isOver) "Перебор" else "Осталось")
                            Text(
                                "${kotlin.math.abs(goal - eaten).roundToInt()} ккал",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (isOver) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
                            )
                        }
                        if (!proteinFocus) MacroBar("Белки", meals.sumOf { it.meal.protein }, goals.protein, palette.protein)
                        MacroBar("Жиры", meals.sumOf { it.meal.fat }, goals.fat, palette.fat)
                        MacroBar("Углеводы", meals.sumOf { it.meal.carbs }, goals.carbs, palette.carbs)
                    }
                }
                if (settings.targetFatPercent == null && goals.protein * 4 + goals.fat * 9 + goals.carbs * 4 > goal + 2) {
                    Text(
                        "Цели по БЖУ превышают дневную норму калорий. Проверьте их в профиле.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 16.dp)
                    )
                }
                if (proteinFocus) {
                    ProteinFocus(
                        eaten = meals.sumOf { it.meal.protein },
                        goal = goals.protein,
                        modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 18.dp)
                    )
                }
            }
            Surface(
                onClick = onLeaderboard,
                shape = CircleShape,
                color = Color.Transparent,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.EmojiEvents,
                        contentDescription = "Лидерборд",
                        tint = c.warnTo,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

/** Полоса макроса: подпись, «съедено / цель», заполнение с пружинкой. */
@Composable
private fun MacroBar(label: String, value: Double, goal: Double, color: Color) {
    Column(
        Modifier.semantics(mergeDescendants = true) {
            contentDescription = "$label: ${value.roundToInt()} из ${goal.roundToInt()} грамм"
        }
    ) {
        Row(Modifier.fillMaxWidth()) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Text(
                "${value.roundToInt()} / ${goal.roundToInt()} г",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(4.dp))
        ProgressTrack(
            fraction = if (goal > 0) (value / goal).toFloat() else 0f,
            brush = SolidColor(color),
            track = color.copy(alpha = tintAlpha() + 0.06f),
            height = 6.dp
        )
    }
}

/** Одна строка совета помощника — ведёт в «Помощник», где подробности и инструменты. */
@Composable
private fun CoachTip(text: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(Radius.Tile)
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = shape,
        color = MaterialTheme.colorScheme.primary.copy(alpha = tintAlpha()),
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction, 0.98f)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Icon(
                Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Вода и вес — две компактные плитки в ряд. */
@Composable
private fun VitalsRow(
    waterMl: Int,
    waterNormMl: Int,
    lastWeight: Double?,
    daysSinceWeight: Int?,
    onAddWater: () -> Unit,
    onWeigh: () -> Unit
) {
    val c = NutriTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        FreshCard(Modifier.weight(1f), onClick = onAddWater) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Rounded.WaterDrop, c.water, size = 34)
                    Spacer(Modifier.weight(1f))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(c.waterGradient)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Добавить 250 мл воды", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "$waterMl мл",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    "из $waterNormMl мл",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                ProgressTrack(
                    fraction = if (waterNormMl > 0) waterMl.toFloat() / waterNormMl else 0f,
                    brush = c.waterGradient,
                    track = c.water.copy(alpha = tintAlpha() + 0.06f),
                    height = 6.dp
                )
            }
        }
        val overdue = daysSinceWeight == null || daysSinceWeight >= 7
        FreshCard(Modifier.weight(1f), onClick = onWeigh) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Rounded.MonitorWeight, if (overdue) c.warnTo else MaterialTheme.colorScheme.secondary, size = 34)
                    Spacer(Modifier.weight(1f))
                    if (overdue) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(c.warnTo))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    lastWeight?.let { "%.1f кг".format(it) } ?: "— кг",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    when {
                        daysSinceWeight == null -> "Записать вес"
                        daysSinceWeight == 0 -> "сегодня"
                        overdue -> "пора взвеситься"
                        else -> "$daysSinceWeight ${daysWord(daysSinceWeight)} назад"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (overdue) c.warnTo else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

// ---------- Приёмы пищи по слотам ----------

/** Слот дня по времени записи; порядок enum — порядок на экране. */
private enum class MealSlot(val title: String, val cta: String) {
    BREAKFAST("Завтрак", "Сфотографировать завтрак"),
    LUNCH("Обед", "Сфотографировать обед"),
    SNACK("Перекус", "Добавить перекус"),
    DINNER("Ужин", "Сфотографировать ужин")
}

private fun slotOf(time: String): MealSlot {
    val hour = time.substringBefore(":").toIntOrNull() ?: 12
    return when {
        hour < 11 -> MealSlot.BREAKFAST
        hour < 16 -> MealSlot.LUNCH
        hour < 18 -> MealSlot.SNACK
        else -> MealSlot.DINNER
    }
}

/** Какой основной приём пора добавить сейчас (null — всё уже записано). */
private fun suggestedSlot(now: java.time.LocalTime, filled: Set<MealSlot>): MealSlot? {
    val current = slotOf("%02d:00".format(now.hour))
    val main = when (current) {
        MealSlot.SNACK -> MealSlot.SNACK
        else -> current
    }
    return main.takeIf { it !in filled }
}

@Composable
private fun MealsHeader(count: Int, kcal: Double) {
    Row(
        verticalAlignment = Alignment.Bottom,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
    ) {
        Text(
            "Приёмы пищи",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f)
        )
        if (count > 0) {
            Text(
                "$count · ${kcal.roundToInt()} ккал",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SlotHeader(slot: MealSlot, kcal: Double, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 4.dp)
    ) {
        TinyLabel(slot.title, Modifier.weight(1f))
        TinyLabel("${kcal.roundToInt()} ккал")
    }
}

/** Пустой слот текущего приёма: пунктирная плашка с камерой. */
@Composable
private fun EmptySlotCta(slot: MealSlot, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(Radius.Card)
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = shape,
        color = Color.Transparent,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .pressScale(interaction, 0.98f)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(10.dp)) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(Radius.Tile))
                    .background(MaterialTheme.colorScheme.primaryContainer)
            ) {
                Icon(
                    Icons.Rounded.PhotoCamera,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(Modifier.width(14.dp))
            Column {
                TinyLabel(slot.title)
                Text(
                    slot.cta,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** Пустой день: сегодня — призыв сфотографировать, прошлый день — «записей нет». */
@Composable
private fun EmptyState(today: Boolean, onAdd: () -> Unit, modifier: Modifier = Modifier) {
    FreshCard(modifier.fillMaxWidth(), onClick = if (today) onAdd else null) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 28.dp, horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(Radius.Card))
                    .background(if (today) NutriTheme.colors.brandGradient else SolidColor(MaterialTheme.colorScheme.surfaceContainerHigh)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (today) Icons.Rounded.PhotoCamera else Icons.Rounded.RestaurantMenu,
                    contentDescription = null,
                    modifier = Modifier.size(30.dp),
                    tint = if (today) NutriTheme.colors.onBrand else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                if (today) "Сфотографируй первый приём пищи" else "В этот день записей нет",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            if (today) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "ИИ посчитает калории и БЖУ в фоне",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
