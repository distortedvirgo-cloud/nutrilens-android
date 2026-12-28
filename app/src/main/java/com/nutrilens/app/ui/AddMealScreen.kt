package com.nutrilens.app.ui

import com.nutrilens.app.insights.effectiveDailyGoal
import android.app.Application
import androidx.compose.ui.focus.focusRequester
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.nutrilens.app.ui.theme.Motion
import androidx.compose.ui.graphics.graphicsLayer
import com.nutrilens.app.ui.theme.NutriTheme
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Star
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.nutrilens.app.ai.GeminiApi
import com.nutrilens.app.ai.ImagePrep
import com.nutrilens.app.ai.MealAnalysisResult
import com.nutrilens.app.bg.AnalysisScheduler
import com.nutrilens.app.data.AnalysisJobEntity
import com.nutrilens.app.data.AnalysisJobRepository
import com.nutrilens.app.data.FavoriteEntity
import com.nutrilens.app.data.FavoriteRepository
import com.nutrilens.app.data.MealEntity
import com.nutrilens.app.data.MealImageEntity
import com.nutrilens.app.data.MealItemEntity
import com.nutrilens.app.data.MealRepository
import com.nutrilens.app.data.NutriLensDatabase
import com.nutrilens.app.data.SettingsRepository
import org.json.JSONArray
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import com.nutrilens.app.NutriLensApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.roundToInt

// ---------- Состояние экрана "Добавить еду" ----------

sealed interface AddMealPhase {
    data object Idle : AddMealPhase
    data object Sent : AddMealPhase
}

class AddMealViewModel(application: Application) : AndroidViewModel(application) {

    private val database = NutriLensDatabase.getInstance(application)
    private val mealRepository = MealRepository(
        database.mealDao(),
        database.waterDao(),
        database.weightDao(),
        database.workoutDao()
    )
    private val settingsRepository = SettingsRepository(database.settingsDao())
    private val favoriteRepository = FavoriteRepository(database.favoriteDao())
    private val analysisJobRepository = AnalysisJobRepository(database.analysisJobDao())

    val favorites: StateFlow<List<FavoriteEntity>> = favoriteRepository.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Неудавшиеся анализы — экран предлагает «Повторить». */
    val failedJobs: StateFlow<List<AnalysisJobEntity>> = analysisJobRepository.observeFailed()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _note = MutableStateFlow("")
    val note: StateFlow<String> = _note.asStateFlow()

    private val app = getApplication<NutriLensApplication>()
    private val _photos = MutableStateFlow<List<ImagePrep.ProcessedImages>>(emptyList())
    val photos = _photos.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private var submitting = false
    private var cleared = false

    private val _phase = MutableStateFlow<AddMealPhase>(AddMealPhase.Idle)
    val phase: StateFlow<AddMealPhase> = _phase.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _messages = MutableSharedFlow<String>()
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    // Редактируемые поля результата анализа перед сохранением.
    private val _resultName = MutableStateFlow("")
    val resultName: StateFlow<String> = _resultName.asStateFlow()
    private val _resultCalories = MutableStateFlow("")
    val resultCalories: StateFlow<String> = _resultCalories.asStateFlow()
    private val _resultProtein = MutableStateFlow("")
    val resultProtein: StateFlow<String> = _resultProtein.asStateFlow()
    private val _resultFat = MutableStateFlow("")
    val resultFat: StateFlow<String> = _resultFat.asStateFlow()
    private val _resultCarbs = MutableStateFlow("")
    val resultCarbs: StateFlow<String> = _resultCarbs.asStateFlow()


    fun setNote(value: String) {
        _note.value = value
    }

    fun addPhotos(uris: List<Uri>, cameraFile: File? = null) {
        if (_busy.value || uris.isEmpty() || _phase.value != AddMealPhase.Idle) return
        val available = 10 - _photos.value.size
        if (uris.size > available) {
            _error.value = "За один приём можно добавить до 10 фото. Осталось мест — $available."
            return
        }
        _busy.value = true
        _error.value = null
        val directory = File(app.filesDir, "photos/" + UUID.randomUUID())
        viewModelScope.launch {
            try {
                // Каждый пакет получаем целиком. В случае ошибки форма сохраняет прежний набор.
                val batch = withContext(Dispatchers.IO) {
                    uris.map { uri ->
                        ensureActive()
                        ImagePrep.process(app, uri, directory)
                    }
                }
                _photos.value = _photos.value + batch
            } catch (e: Exception) {
                app.appScope.launch(Dispatchers.IO) { directory.deleteRecursively() }
                if (e is CancellationException) throw e
                _error.value = "Не удалось подготовить фотографии. Выберите их ещё раз."
            } finally {
                cameraFile?.let { app.appScope.launch(Dispatchers.IO) { it.delete() } }
                _busy.value = false
            }
        }
    }

    private fun discard(photos: List<ImagePrep.ProcessedImages>) {
        app.appScope.launch(Dispatchers.IO) {
            photos.forEach {
                it.full.delete()
                it.thumb.delete()
                it.full.parentFile?.delete() // Только пустая папка этого пакета.
            }
        }
    }

    fun removePhoto(photo: ImagePrep.ProcessedImages) {
        if (_busy.value || photo !in _photos.value) return
        _photos.value = _photos.value - photo
        discard(listOf(photo))
    }

    override fun onCleared() {
        cleared = true
        if (!submitting) discard(_photos.value)
        super.onCleared()
    }

    fun clearError() {
        _error.value = null
    }

    /** Фоновый анализ через AnalysisScheduler. Экран показывает состояние «отправлено». */
    fun enqueueBackground() {
        if (_busy.value || _phase.value != AddMealPhase.Idle) return
        val photos = _photos.value
        val note = _note.value
        if (photos.isEmpty() && note.isBlank()) {
            _error.value = "Опишите блюдо текстом или добавьте фото"
            return
        }
        submitting = true
        _busy.value = true
        _error.value = null
        // Нажатие уже принято: уход с экрана не отменяет передачу файлов фоновой задаче.
        app.appScope.launch {
            try {
                AnalysisScheduler.enqueueBackground(app, note, photos)
                _photos.value = emptyList()
                _phase.value = AddMealPhase.Sent
            } catch (e: Exception) {
                if (cleared) discard(photos)
                _error.value = e.message ?: "Не удалось запустить фоновый анализ"
            } finally {
                submitting = false
                _busy.value = false
            }
        }
    }

    /**
     * Возврат к чистой форме после отправки: навигация сохраняет нашу ViewModel
     * (saveState/restoreState), поэтому сбрасываем и фазу, и фото, и заметку —
     * следующий вход на экран всегда начинается с чистого листа.
     */
    fun resetAfterSent() {
        if (_phase.value is AddMealPhase.Sent) {
            _phase.value = AddMealPhase.Idle
        }
        _photos.value = emptyList()
        _note.value = ""
    }



    /** Повторный анализ неудавшегося блюда (например, после сбоя API). */
    fun retryFailedJob(job: AnalysisJobEntity) {
        viewModelScope.launch {
            try {
                AnalysisScheduler.retry(getApplication(), job.id)
                _messages.emit("🔄 Отправлено на повторный анализ — придёт уведомление")
            } catch (e: Exception) {
                _error.value = e.message ?: "Не удалось повторить анализ"
            }
        }
    }

    /** Убрать неудавшийся анализ из списка: чистим сохранённые фото и запись очереди. */
    fun dismissFailedJob(job: AnalysisJobEntity) {
        viewModelScope.launch {
            try {
                AnalysisScheduler.dismiss(getApplication(), job)
                _messages.emit("Убрано из списка")
            } catch (e: Exception) {
                _error.value = e.message ?: "Не удалось убрать"
            }
        }
    }

    /** Быстрое добавление блюда из избранного — без фото и анализа. */
    fun addFromFavorite(favorite: FavoriteEntity, onDone: () -> Unit) {
        viewModelScope.launch {
            _error.value = null
            try {
                val now = LocalDateTime.now()
                val settings = settingsRepository.get()
                val meal = MealEntity(
                    id = UUID.randomUUID().toString(),
                    date = now.toLocalDate().toString(),
                    time = now.toLocalTime().format(HH_MM),
                    name = favorite.name,
                    calories = favorite.calories,
                    protein = favorite.protein,
                    fat = favorite.fat,
                    carbs = favorite.carbs,
                    aiThoughts = "Добавлено из избранного",
                    reasoning = "",
                    confidenceScore = 10.0,
                    dailyGoalSnapshot = settings.effectiveDailyGoal,
                    createdAt = System.currentTimeMillis()
                )
                mealRepository.addMeal(meal, emptyList(), emptyList())
                com.nutrilens.app.widget.WidgetUpdater.refresh(getApplication())
                com.nutrilens.app.leaderboard.LeaderboardSync.pushAsync(getApplication())
                _messages.emit("Сохранено")
                onDone()
            } catch (e: Exception) {
                _error.value = e.message ?: "Не удалось сохранить"
            }
        }
    }
    /** Удаление блюда из избранного. */
    fun removeFavorite(favorite: FavoriteEntity) {
        viewModelScope.launch {
            try {
                favoriteRepository.remove(favorite.id)
                _messages.emit("Удалено из избранного")
            } catch (e: Exception) {
                _error.value = e.message ?: "Не удалось удалить"
            }
        }
    }


    companion object {
        private val HH_MM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }
}

/**
 * Контракт TakePicture, который также выдаёт camera-приложению права на запись
 * в FileProvider-Uri (грант флагами). Базовая реализация androidx.activity
 * флагов не добавляет (проверено по байткоду activity 1.9.3).
 */
private class GrantingTakePicture : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent =
        super.createIntent(context, input).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
}

@Composable
fun AddMealScreen(
    mode: String? = null,
    onDone: () -> Unit,
    onGoSettings: () -> Unit,
    onBack: () -> Unit,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    viewModel: AddMealViewModel = viewModel()
) {
    val context = LocalContext.current
    val phase by viewModel.phase.collectAsStateWithLifecycle()
    val photos by viewModel.photos.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val note by viewModel.note.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    val failedJobs by viewModel.failedJobs.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.messages.collect { message -> snackbarHostState.showSnackbar(message) }
    }

    // Камера.
    var pendingCapturePath by rememberSaveable { mutableStateOf<String?>(null) }
    val cameraLauncher = rememberLauncherForActivityResult(GrantingTakePicture()) { success ->
        val capture = pendingCapturePath?.let { File(it) }
        pendingCapturePath = null
        if (capture != null) {
            if (success) viewModel.addPhotos(listOf(Uri.fromFile(capture)), capture) else capture.delete()
        }
    }
    fun launchCamera() {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File.createTempFile("capture_", ".jpg", dir)
        val uri = FileProvider.getUriForFile(context, FILE_PROVIDER_AUTHORITY, file)
        pendingCapturePath = file.absolutePath
        cameraLauncher.launch(uri)
    }

    // Общий лимит проверяет ViewModel с учётом уже выбранных фото.
    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = 10)
    ) { uris ->
        viewModel.addPhotos(uris)
    }

    // Пришли из панели «+» с конкретным действием — сразу открываем камеру,
    // галерею или поле описания (один раз, не при каждом возврате на экран).
    var autoLaunched by rememberSaveable { mutableStateOf(false) }
    val noteFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(mode) {
        if (autoLaunched) return@LaunchedEffect
        autoLaunched = true
        when (mode) {
            "camera" -> runCatching { launchCamera() }
            "gallery" -> runCatching {
                galleryLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }
            "text" -> {
                kotlinx.coroutines.delay(350)
                runCatching { noteFocus.requestFocus() }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
        ScreenHeader(
            title = "Добавить еду",
            subtitle = "Фото или текст — ИИ посчитает калории и КБЖУ",
            onBack = onBack
        )

when (phase) {
            AddMealPhase.Sent -> Unit
            AddMealPhase.Idle -> {
                error?.let { ErrorBlock(message = it, onGoSettings = onGoSettings) }
                if (failedJobs.isNotEmpty()) {
                    FailedJobsSection(
                        jobs = failedJobs,
                        onRetry = { viewModel.retryFailedJob(it) },
                        onDismiss = { viewModel.dismissFailedJob(it) }
                    )
                }
                if (!busy && photos.isEmpty() && favorites.isNotEmpty()) {
                    FavoritesRow(
                        favorites = favorites,
                        onPick = { favorite ->
                            viewModel.addFromFavorite(favorite, onDone)
                        },
                        onRemove = { favorite -> viewModel.removeFavorite(favorite) }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PhotoSourceTile(
                        enabled = !busy && photos.size < 10,
                        icon = Icons.Rounded.PhotoCamera,
                        label = "Камера",
                        hint = "Сфотографировать",
                        primary = true,
                        modifier = Modifier.weight(1f).staggeredIn(1),
                        onClick = ::launchCamera
                    )
                    PhotoSourceTile(
                        enabled = !busy && photos.size < 10,
                        icon = Icons.Rounded.PhotoLibrary,
                        label = "Галерея",
                        hint = "До 10 фото",
                        primary = false,
                        modifier = Modifier.weight(1f).staggeredIn(2),
                        onClick = {
                            galleryLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    )
                }
                if (photos.isNotEmpty()) {
                    PhotoPreviewRow(photos = photos, onRemove = viewModel::removePhoto)
                }
                NutriTextField(
                    value = note,
                    onValueChange = viewModel::setNote,
                    placeholder = "Что ели? Например: борщ со сметаной",
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(noteFocus)
                        .staggeredIn(3),
                    minLines = 2
                )
                GlowButton(
                    text = when {
                        busy -> "Подготовка…"
                        photos.size > 1 -> "Проанализировать вместе (" + photos.size + " фото)"
                        else -> "Проанализировать"
                    },
                    icon = Icons.Rounded.AutoAwesome,
                    onClick = viewModel::enqueueBackground,
                    enabled = !busy && (note.isNotBlank() || photos.isNotEmpty()),
                    modifier = Modifier.fillMaxWidth().staggeredIn(4)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.NotificationsActive,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Работает в фоне: приложение можно закрыть — результат придёт уведомлением",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    // Полноэкранный оверлей «Анализ запущен»: плавно растворяется и уводит
    // на главный экран (NavHost добавляет подъём+fade нового экрана).
    if (phase is AddMealPhase.Sent) {
        SentOverlay(onDone = {
            viewModel.resetAfterSent()
            onDone()
        })
    }
}
}

// ---------- Блоки фаз ----------

/**
 * Избранное: тап по чипу сразу записывает блюдо в дневник, крестик удаляет
 * из избранного. Чипы переносятся на новые строки — прокрутки нет.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FavoritesRow(
    favorites: List<FavoriteEntity>,
    onPick: (FavoriteEntity) -> Unit,
    onRemove: (FavoriteEntity) -> Unit
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Rounded.Star,
                contentDescription = null,
                tint = NutriTheme.colors.warnTo,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Избранное",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            favorites.forEach { favorite ->
                val chipInteraction = remember { MutableInteractionSource() }
                Surface(
                    onClick = { onPick(favorite) },
                    interactionSource = chipInteraction,
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, NutriTheme.colors.hairline),
                    modifier = Modifier
                        .pressScale(chipInteraction)
                        .softShadow(RoundedCornerShape(18.dp), 4)
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text(
                                text = favorite.name,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${favorite.calories.roundToInt()} ккал",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { onRemove(favorite) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Удалить из избранного",
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Неудавшиеся анализы: что это было за блюдо, что написала ошибка и кнопка
 * «Повторить» — фото и описание уже сохранены, ничего вводить заново не нужно.
 */
@Composable
private fun FailedJobsSection(
    jobs: List<AnalysisJobEntity>,
    onRetry: (AnalysisJobEntity) -> Unit,
    onDismiss: (AnalysisJobEntity) -> Unit
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Не удалось проанализировать",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.error
            )
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            jobs.forEach { job ->
                Surface(
                    shape = RoundedCornerShape(Radius.Tile),
                    color = MaterialTheme.colorScheme.error.copy(alpha = tintAlpha())
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = failedJobLabel(job),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            job.error?.takeIf { it.isNotBlank() }?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        NutriChip("Повторить", onClick = { onRetry(job) }, primary = true)
                        Spacer(Modifier.width(4.dp))
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable { onDismiss(job) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Убрать из списка",
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun failedJobLabel(job: AnalysisJobEntity): String =
    if (job.note.isNotBlank()) {
        job.note
    } else {
        val photoCount = try { JSONArray(job.photoPaths).length() } catch (e: Exception) { 0 }
        "Фото (${photoCount} шт.)"
    }

@Composable
private fun ErrorBlock(message: String, onGoSettings: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
        if (message == "Укажите ключ Gemini в настройках") {
            TextAction("Перейти в настройки", onClick = onGoSettings)
        }
    }
}

/**
 * Плашка источника фото. Камера — главное действие (градиент бренда),
 * галерея — вторичное (поверхность с пунктиром). Нажатие — упругое сжатие.
 */
@Composable
private fun PhotoSourceTile(
    icon: ImageVector,
    label: String,
    hint: String,
    primary: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val c = NutriTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(Radius.Card)
    val content = if (primary) c.onBrand else MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        shape = shape,
        color = if (primary) Color.Transparent else MaterialTheme.colorScheme.surface,
        modifier = modifier
            .aspectRatio(1f)
            .pressScale(interaction)
            .then(
                if (primary) Modifier.shadow(
                    16.dp, shape,
                    ambientColor = c.brandFrom.copy(alpha = 0.45f),
                    spotColor = c.brandFrom.copy(alpha = 0.45f)
                ) else Modifier
                    .softShadow(shape, 6)
                    .dashedBorder(1.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), 28.dp)
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (primary) Modifier.background(c.brandGradient) else Modifier)
                .padding(18.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(Radius.Tile))
                    .background(
                        if (primary) Color.White.copy(alpha = 0.2f)
                        else MaterialTheme.colorScheme.primaryContainer
                    )
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (primary) c.onBrand else MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(26.dp)
                )
            }
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium,
                    color = content
                )
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = content.copy(alpha = 0.8f)
                )
            }
        }
    }
}

/** Пунктирная рамка как border-dashed в вебе (PathEffect). */
private fun Modifier.dashedBorder(width: Dp, color: Color, radius: Dp): Modifier =
    this.drawWithContent {
        drawContent()
        drawRoundRect(
            color = color,
            style = Stroke(
                width = width.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))
            ),
            cornerRadius = CornerRadius(radius.toPx(), radius.toPx())
        )
    }

/** Полноэкранный оверлей «Анализ запущен». Всегда схлопывается: по таймеру,
 * по тапу в любом месте или системной кнопке «назад», затем уходит на главную. */
@Composable
private fun SentOverlay(onDone: () -> Unit) {
    var visible by remember { mutableStateOf(true) }
    var dismissRequested by remember { mutableStateOf(false) }
    // Галочка «выпрыгивает» с пружиной (раньше targetValue совпадал с
    // начальным и анимации не было).
    val checkScale = remember { Animatable(0.4f) }
    LaunchedEffect(Unit) {
        checkScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 320f))
    }
    val c = NutriTheme.colors
    val overlayInteraction = remember { MutableInteractionSource() }

    // Автозакрытие через 1.25 с; тап/«назад» закрывают мгновенно.
    LaunchedEffect(dismissRequested) {
        if (dismissRequested) {
            visible = false
        } else {
            kotlinx.coroutines.delay(1250)
            dismissRequested = true
        }
    }
    // После завершения exit-анимации — мягкий переход на главный экран.
    LaunchedEffect(visible) {
        if (!visible) {
            kotlinx.coroutines.delay(420)
            runCatching { onDone() }
        }
    }
    BackHandler(enabled = true) { dismissRequested = true }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(Motion.Medium)),
        exit = fadeOut(tween(Motion.Medium)) + scaleOut(targetScale = 0.97f, animationSpec = tween(Motion.Medium))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = overlayInteraction,
                    indication = null,
                    onClick = { dismissRequested = true }
                )
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
                            MaterialTheme.colorScheme.background
                        ),
                        startY = 0f,
                        endY = 1200f
                    )
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                // Круглая галочка с spring-появлением (эластично, как в вебе).
                Box(
                    modifier = Modifier
                        .size(88.dp)
                        .graphicsLayer {
                            scaleX = checkScale.value
                            scaleY = checkScale.value
                        }
                        .shadow(
                            22.dp, CircleShape,
                            ambientColor = c.brandFrom.copy(alpha = 0.5f), spotColor = c.brandFrom.copy(alpha = 0.5f)
                        )
                        .clip(CircleShape)
                        .background(c.brandGradient),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Check,
                        contentDescription = null,
                        tint = c.onBrand,
                        modifier = Modifier.size(46.dp)
                    )
                }
                Spacer(Modifier.height(22.dp))
                Text(
                    text = "Анализ запущен",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "ИИ считает калории на вашем фото",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(26.dp))
                ScanFrame()
                Spacer(Modifier.height(22.dp))
                Text(
                    text = "Можно закрыть приложение — результат придёт уведомлением",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

/** Скелет анализа как в вебе: серые плашки + лента сканирования (2s, вверх-вниз). */
@Composable
private fun ScanFrame() {
    val t = rememberInfiniteTransition(label = "scan")
    val sweep by t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = Motion.Standard), RepeatMode.Reverse),
        label = "sweep"
    )
    val frameShape = RoundedCornerShape(18.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(92.dp)
            .clip(frameShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(0.7f)
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.outlineVariant)
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(18.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(18.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                )
                Box(
                    Modifier
                        .weight(1f)
                        .height(18.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                )
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .offset(y = (sweep * 89).dp)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp))
                .shadow(
                    10.dp, RoundedCornerShape(2.dp),
                    ambientColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                    spotColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                )
        )
    }
}

@Composable
private fun PhotoPreviewRow(photos: List<ImagePrep.ProcessedImages>, onRemove: (ImagePrep.ProcessedImages) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(photos, key = { it.full.absolutePath }) { photo ->
            val thumbShape = RoundedCornerShape(Radius.Tile)
            Box(Modifier.animateItem()) {
                AsyncImage(
                    model = photo.thumb,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(96.dp)
                        .clip(thumbShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                )
                IconButton(
                    onClick = { onRemove(photo) },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Убрать фото",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

private const val FILE_PROVIDER_AUTHORITY = "com.nutrilens.app.fileprovider"