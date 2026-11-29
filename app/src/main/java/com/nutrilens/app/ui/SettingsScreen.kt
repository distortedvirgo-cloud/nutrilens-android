package com.nutrilens.app.ui

import com.nutrilens.app.insights.effectiveDailyGoal
import com.nutrilens.app.insights.hasFatBurnPlan
import com.nutrilens.app.insights.isFatBurnMode
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.TrackChanges
import androidx.compose.ui.graphics.vector.ImageVector
import com.nutrilens.app.ui.theme.NutriTheme
import com.nutrilens.app.ui.theme.macroPalette

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import com.nutrilens.app.ai.NanoSpend
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nutrilens.app.BuildConfig
import com.nutrilens.app.ai.GeminiApi
import com.nutrilens.app.ai.NANO_MODEL_SENIOR
import com.nutrilens.app.ai.NanoGptApi
import com.nutrilens.app.bg.ReminderSync
import com.nutrilens.app.data.Backup
import com.nutrilens.app.data.aiProvider
import com.nutrilens.app.data.hasAnyAiKey
import com.nutrilens.app.data.NutriLensDatabase
import com.nutrilens.app.data.SettingsEntity
import com.nutrilens.app.data.SettingsRepository
import com.nutrilens.app.notifications.NotificationHelper
import com.nutrilens.app.update.ReleaseInfo
import com.nutrilens.app.update.UpdateChecker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

sealed class UpdateUiState {
    object Idle : UpdateUiState()
    object Checking : UpdateUiState()
    data class Available(val release: ReleaseInfo) : UpdateUiState()
    data class Downloading(val percent: Int) : UpdateUiState()
    data class Done(val message: String) : UpdateUiState()
}

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val database = NutriLensDatabase.getInstance(application)
    private val settingsRepository = SettingsRepository(database.settingsDao())
    private val appContext = getApplication<Application>().applicationContext

    val settings: StateFlow<SettingsEntity> = settingsRepository.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsEntity())

    private val _updateState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()

    private val _dataMessage = MutableStateFlow<String?>(null)
    val dataMessage: StateFlow<String?> = _dataMessage.asStateFlow()

    // ---- Резервные копии ----
    suspend fun buildExport(): String = Backup.exportJson(appContext, database)

    fun reportExportResult(ok: Boolean) {
        _dataMessage.value = if (ok) "Резервная копия сохранена ✅"
        else "Не удалось сохранить файл"
    }

    fun importFrom(json: String) {
        viewModelScope.launch {
            try {
                Backup.importJson(appContext, database, json)
                _dataMessage.value = "Данные импортированы ✅"
            } catch (e: Exception) {
                _dataMessage.value = "Ошибка импорта: ${e.message?.take(120)}"
            }
        }
    }

    // ---- ИИ ----
    fun setApiKey(value: String) = update { it.copy(apiKey = value) }

    // ---- NanoGPT ----
    fun setNanoApiKey(value: String) = update { it.copy(nanoApiKey = value) }
    fun setNanoApiEndpoint(value: String) = update { it.copy(nanoApiEndpoint = value) }
    fun setAnalysisMode(value: String) = update { it.copy(analysisMode = value) }

    // ---- Цели ----
    fun setDailyGoal(value: Double) = update { it.copy(dailyGoal = value) }
    fun setProteinGoal(value: Double?) = update { it.copy(proteinGoal = value) }
    fun setFatGoal(value: Double?) = update { it.copy(fatGoal = value) }
    fun setCarbsGoal(value: Double?) = update { it.copy(carbsGoal = value) }

    // ---- Профиль ----
    fun setUserContext(value: String) = update { it.copy(userContext = value) }

    // ---- Лидерборд ----
    fun setLeaderboardNickname(value: String) = update { it.copy(leaderboardNickname = value) }

    // ---- Напоминания ----
    fun setBreakfastReminderEnabled(value: Boolean) = update { it.copy(breakfastReminderEnabled = value) }
    fun setLunchReminderEnabled(value: Boolean) = update { it.copy(lunchReminderEnabled = value) }
    fun setDinnerReminderEnabled(value: Boolean) = update { it.copy(dinnerReminderEnabled = value) }
    fun setWaterReminderEnabled(value: Boolean) = update { it.copy(waterReminderEnabled = value) }
    fun setWeighInReminderEnabled(value: Boolean) = update { it.copy(weighInReminderEnabled = value) }

    fun setReminderTime(kind: ReminderKind, time: String) {
        update {
            when (kind) {
                ReminderKind.BREAKFAST -> it.copy(breakfastTime = time)
                ReminderKind.LUNCH -> it.copy(lunchTime = time)
                ReminderKind.DINNER -> it.copy(dinnerTime = time)
            }
        }
    }

    fun setWaterIntervalMinutes(value: Int) = update { it.copy(waterIntervalMinutes = value) }

    fun setUpdateRepo(value: String) = update { it.copy(updateRepo = value) }

    fun checkUpdates() {
        viewModelScope.launch {
            _updateState.value = UpdateUiState.Checking
            try {
                val repo = settingsRepository.get().updateRepo
                val release = UpdateChecker.checkLatest(repo)
                _updateState.value = when {
                    release == null || release.apkUrl.isEmpty() ->
                        UpdateUiState.Done("Релизы в этом репозитории пока не опубликованы")
                    UpdateChecker.isNewerVersion(release.version, BuildConfig.VERSION_NAME) ->
                        UpdateUiState.Available(release)
                    else ->
                        UpdateUiState.Done("У вас последняя версия (${BuildConfig.VERSION_NAME})")
                }
            } catch (e: Exception) {
                _updateState.value =
                    UpdateUiState.Done("Ошибка проверки обновлений: ${e.message?.take(80)}")
            }
        }
    }

    fun downloadAndInstall() {
        val release = (_updateState.value as? UpdateUiState.Available)?.release ?: return
        viewModelScope.launch {
            try {
                if (!UpdateChecker.canInstall(appContext)) {
                    UpdateChecker.openInstallUnknownAppsSettings(appContext)
                    _updateState.value = UpdateUiState.Done(
                        "Разрешите установку из этого источника и нажмите кнопку ещё раз"
                    )
                    return@launch
                }
                _updateState.value = UpdateUiState.Downloading(0)
                val file = UpdateChecker.downloadApk(appContext, release.apkUrl) { percent ->
                    _updateState.value = UpdateUiState.Downloading(percent)
                }
                UpdateChecker.installApk(appContext, file)
                _updateState.value = UpdateUiState.Idle
            } catch (e: Exception) {
                _updateState.value =
                    UpdateUiState.Done("Ошибка загрузки: ${e.message?.take(80)}")
            }
        }
    }

    fun testNotification() {
        viewModelScope.launch {
            NotificationHelper.ensureChannels(appContext)
            NotificationHelper.postSample(appContext, "NutriLens", "Так выглядят ваши напоминания")
        }
    }

    /** Результат «Проверить соединение с ИИ» — многострочный отчёт для экрана. */
    private val _diagnostics = MutableStateFlow<String?>(null)
    val diagnostics: StateFlow<String?> = _diagnostics

    fun runDiagnostics() {
        viewModelScope.launch {
            _diagnostics.value = "Проверяю…"
            val settings = settingsRepository.get()
            _diagnostics.value = if (settings.nanoApiKey.isNotBlank()) {
                NanoGptApi.diagnose(
                    settings.nanoApiKey,
                    settings.nanoApiEndpoint,
                    NANO_MODEL_SENIOR
                )
            } else if (settings.apiKey.isNotBlank()) {
                // Ключ только от Gemini: проверяем прямой доступ к её API.
                try {
                    GeminiApi(settings.apiKey).checkConnection()
                } catch (e: Exception) {
                    "СБОЙ — ${e.message?.take(160)}"
                }
            } else {
                "Ключи ИИ не заданы — укажите NanoGPT или Gemini в настройках"
            }
        }
    }

    /** Сохраняет настройки и синхронизирует напоминания после каждого изменения. */
    private fun update(transform: (SettingsEntity) -> SettingsEntity) {
        viewModelScope.launch {
            settingsRepository.update(transform)
            ReminderSync.sync(appContext)
        }
    }
}

enum class ReminderKind { BREAKFAST, LUNCH, DINNER }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: (() -> Unit)? = null,
    section: String? = null,
    viewModel: SettingsViewModel = viewModel()
) {
    // Профиль открывает настройки по разделам; без раздела — всё сразу.
    fun show(key: String) = section == null || section == key
    val title = when (section) {
        "ai" -> "Нейросеть"
        "goals" -> "Цели и макросы"
        "profile" -> "Профиль и ник"
        "reminders" -> "Напоминания"
        "updates" -> "Обновления"
        "data" -> "Данные"
        "background" -> "Фон и диагностика"
        else -> "Настройки"
    }
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val dataMessage by viewModel.dataMessage.collectAsStateWithLifecycle()
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var spendReport by remember { mutableStateOf<String?>(null) }
    spendReport?.let { report ->
        AlertDialog(
            onDismissRequest = { spendReport = null },
            title = { Text("Расходы NanoGPT") },
            text = { Text(report, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { spendReport = null }) { Text("Закрыть") } }
        )
    }
    var timePickerFor by remember { mutableStateOf<ReminderKind?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = runCatching {
                    val json = viewModel.buildExport()
                    context.contentResolver.openOutputStream(uri)?.use { stream ->
                        stream.write(json.toByteArray(Charsets.UTF_8))
                    } ?: error("нет доступа к файлу")
                }.isSuccess
                viewModel.reportExportResult(ok)
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val json = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        stream.readBytes().decodeToString()
                    }
                }.getOrNull()
                if (json == null) {
                    viewModel.reportExportResult(false)
                } else {
                    viewModel.importFrom(json)
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Space.Screen)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(Space.Gap)
    ) {
        ScreenHeader(title = title, onBack = onBack)

        if (show("ai")) {
        // ---- ИИ ----
        FreshCard(modifier = Modifier.fillMaxWidth().staggeredIn(0)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(Space.Card),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsSectionTitle(Icons.Rounded.AutoAwesome, "Нейросеть", MaterialTheme.colorScheme.primary)
                val provider = settings.aiProvider
                if (!settings.hasAnyAiKey) {
                    Text(
                        text = "Ключ ещё не добавлен — без него ИИ не посчитает калории. Выберите сервис, получите ключ по ссылке и вставьте его ниже.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                AiProviderCards(selected = provider, onSelect = viewModel::setAnalysisMode)
                Spacer(Modifier.height(4.dp))
                if (provider == "nanogpt") {
                    SettingsTextField(
                        initial = settings.nanoApiKey,
                        label = "Ключ NanoGPT",
                        onCommit = viewModel::setNanoApiKey,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardType = KeyboardType.Password
                    )
                    GetKeyLink("nanogpt")
                    SettingsTextField(
                        initial = settings.nanoApiEndpoint,
                        label = "Адрес NanoGPT (необязательно)",
                        onCommit = viewModel::setNanoApiEndpoint
                    )
                    SettingsTextField(
                        initial = settings.apiKey,
                        label = "Ключ Gemini — запасной (необязательно)",
                        onCommit = viewModel::setApiKey,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardType = KeyboardType.Password
                    )
                } else {
                    SettingsTextField(
                        initial = settings.apiKey,
                        label = "Ключ Gemini",
                        onCommit = viewModel::setApiKey,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardType = KeyboardType.Password
                    )
                    GetKeyLink("gemini")
                    SettingsTextField(
                        initial = settings.nanoApiKey,
                        label = "Ключ NanoGPT — запасной (необязательно)",
                        onCommit = viewModel::setNanoApiKey,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardType = KeyboardType.Password
                    )
                }
                Text(
                    text = "Ключи хранятся только на этом устройстве. Запасной ключ подхватывается, если основной сервис не ответил.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        }

        if (show("goals")) {
        // ---- Цели ----
        FreshCard(modifier = Modifier.fillMaxWidth().staggeredIn(1)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(Space.Card),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsSectionTitle(Icons.Rounded.TrackChanges, "Цели", MaterialTheme.colorScheme.secondary)
                // В режиме «Сжигание жира» цели считает план — ручные поля только показываем
                // (их значения сохраняются нетронутыми и вернутся, когда режим выключат).
                val fatBurn = settings.isFatBurnMode
                if (fatBurn) {
                    TonalSection(color = MaterialTheme.colorScheme.primary) {
                        Text(
                            "В режиме сжигания жира считается автоматически",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            if (settings.hasFatBurnPlan) {
                                "Сейчас: ${settings.effectiveDailyGoal.roundToInt()} ккал · " +
                                    "Б ${(settings.planProtein ?: 0.0).roundToInt()} / Ж ${(settings.planFat ?: 0.0).roundToInt()} / " +
                                    "У ${(settings.planCarbs ?: 0.0).roundToInt()} г. Твои цели ниже сохранены — вернутся, если выключить режим."
                            } else {
                                "План появится после первого взвешивания. Твои цели ниже сохранены — вернутся, если выключить режим."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                SettingsNumberField(
                    initial = formatNumber(settings.dailyGoal),
                    label = "Дневная норма калорий, ккал",
                    onValid = viewModel::setDailyGoal,
                    onEmpty = null,
                    enabled = !fatBurn
                )
                SettingsNumberField(
                    initial = settings.proteinGoal?.let(::formatNumber).orEmpty(),
                    label = "Белки, г (пусто — автоматически)",
                    onValid = viewModel::setProteinGoal,
                    onEmpty = { viewModel.setProteinGoal(null) },
                    enabled = !fatBurn
                )
                SettingsNumberField(
                    initial = settings.fatGoal?.let(::formatNumber).orEmpty(),
                    label = "Жиры, г (пусто — автоматически)",
                    onValid = viewModel::setFatGoal,
                    onEmpty = { viewModel.setFatGoal(null) },
                    enabled = !fatBurn
                )
                SettingsNumberField(
                    initial = settings.carbsGoal?.let(::formatNumber).orEmpty(),
                    label = "Углеводы, г (пусто — автоматически)",
                    onValid = viewModel::setCarbsGoal,
                    onEmpty = { viewModel.setCarbsGoal(null) },
                    enabled = !fatBurn
                )
            }
        }
        }

        if (show("profile")) {
        // ---- Профиль ----
        FreshCard(modifier = Modifier.fillMaxWidth().staggeredIn(2)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(Space.Card),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsSectionTitle(Icons.Rounded.Person, "Профиль", macroPalette().protein)
                SettingsTextField(
                    initial = settings.userContext,
                    label = "О вас (контекст для ИИ)",
                    onCommit = viewModel::setUserContext,
                    minLines = 3
                )
                SettingsTextField(
                    initial = settings.leaderboardNickname,
                    label = "Ник в лидерборде",
                    onCommit = viewModel::setLeaderboardNickname
                )
                Text(
                    text = "Виден другим участникам в лидерборде",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        }

        if (show("reminders")) {
        // ---- Напоминания ----
        FreshCard(modifier = Modifier.fillMaxWidth().staggeredIn(3)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(Space.Card),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SettingsSectionTitle(Icons.Rounded.NotificationsActive, "Напоминания", NutriTheme.colors.warnTo)

                ReminderTimeRow(
                    label = "Завтрак",
                    enabled = settings.breakfastReminderEnabled,
                    time = settings.breakfastTime,
                    onEnabledChange = viewModel::setBreakfastReminderEnabled,
                    onTimeClick = { timePickerFor = ReminderKind.BREAKFAST }
                )
                ReminderTimeRow(
                    label = "Обед",
                    enabled = settings.lunchReminderEnabled,
                    time = settings.lunchTime,
                    onEnabledChange = viewModel::setLunchReminderEnabled,
                    onTimeClick = { timePickerFor = ReminderKind.LUNCH }
                )
                ReminderTimeRow(
                    label = "Ужин",
                    enabled = settings.dinnerReminderEnabled,
                    time = settings.dinnerTime,
                    onEnabledChange = viewModel::setDinnerReminderEnabled,
                    onTimeClick = { timePickerFor = ReminderKind.DINNER }
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Вода, мин",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    SettingsNumberField(
                        initial = settings.waterIntervalMinutes.toString(),
                        label = null,
                        onValid = { viewModel.setWaterIntervalMinutes(it.toInt()) },
                        onEmpty = null,
                        compact = true
                    )
                    Spacer(Modifier.width(12.dp))
                    NutriSwitch(
                        checked = settings.waterReminderEnabled,
                        onCheckedChange = viewModel::setWaterReminderEnabled
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Взвешивание",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Напоминание раз в 7 дней",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    NutriSwitch(
                        checked = settings.weighInReminderEnabled,
                        onCheckedChange = viewModel::setWeighInReminderEnabled
                    )
                }
            }
        }
        }

        if (show("updates")) {
        FreshCard(modifier = Modifier.fillMaxWidth().staggeredIn(4)) {
            Column(Modifier.padding(Space.Card)) {
                SettingsSectionTitle(Icons.Rounded.SystemUpdate, "Обновления", MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Приложение само скачивает новые версии с GitHub",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                SettingsTextField(
                    initial = settings.updateRepo,
                    label = "Репозиторий (владелец/имя)",
                    onCommit = viewModel::setUpdateRepo
                )
                Spacer(Modifier.height(12.dp))
                SoftButton(
                    text = if (updateState is UpdateUiState.Checking) "Проверяем…" else "Проверить обновления",
                    onClick = viewModel::checkUpdates,
                    enabled = updateState !is UpdateUiState.Checking &&
                        updateState !is UpdateUiState.Downloading,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                when (val u = updateState) {
                    is UpdateUiState.Available -> {
                        Text(
                            "Доступна версия ${u.release.version}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (u.release.notes.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                u.release.notes.take(300),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        GlowButton(
                            text = "Скачать и установить",
                            onClick = viewModel::downloadAndInstall,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    is UpdateUiState.Downloading -> {
                        ProgressTrack(fraction = u.percent.coerceAtLeast(0) / 100f)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (u.percent >= 0) "Загрузка: ${u.percent}%" else "Загрузка…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is UpdateUiState.Done -> {
                        Text(
                            u.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    else -> {}
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Текущая версия: ${BuildConfig.VERSION_NAME}",
                    modifier = Modifier.pointerInput(Unit) {
                        detectTapGestures(onLongPress = { spendReport = NanoSpend.report() })
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        }

        if (show("data")) {
        // ---- Данные ----
        FreshCard(modifier = Modifier.fillMaxWidth().staggeredIn(5)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(Space.Card),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsSectionTitle(Icons.Rounded.Storage, "Данные", macroPalette().carbs)
                Text(
                    "Резервная копия в JSON: дневник, вес, вода, настройки, избранное",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoftButton(
                        text = "Экспорт",
                        icon = Icons.Rounded.Upload,
                        onClick = {
                            exportLauncher.launch("nutrilens_backup_${LocalDate.now()}.json")
                        },
                        modifier = Modifier.weight(1f)
                    )
                    SoftButton(
                        text = "Импорт",
                        icon = Icons.Rounded.Download,
                        onClick = { importLauncher.launch(arrayOf("application/json")) },
                        modifier = Modifier.weight(1f)
                    )
                }
                dataMessage?.let { message ->
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
        }

        if (show("background")) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SoftButton(
                text = "Тест уведомления",
                onClick = viewModel::testNotification,
                modifier = Modifier.weight(1f)
            )
            SoftButton(
                text = "Проверить ИИ",
                onClick = viewModel::runDiagnostics,
                modifier = Modifier.weight(1f)
            )
        }
        diagnostics?.let { message ->
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = if (message.startsWith("Проверяю") || message.contains("OK")) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                }
            )
        }

        // Фоновая работа: без освобождения от оптимизации батареи часть телефонов
        // (Xiaomi и др.) обрезает DNS/сеть фоновому процессу — анализ еды «не доходит».
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        var batteryExempt by remember {
            mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName))
        }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            batteryExempt = powerManager.isIgnoringBatteryOptimizations(context.packageName)
        }
        FreshCard(modifier = Modifier.fillMaxWidth().staggeredIn(5)) {
            Column(Modifier.padding(Space.Card)) {
                SettingsSectionTitle(Icons.Rounded.BatteryChargingFull, "Фоновая работа", NutriTheme.colors.success)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (batteryExempt) {
                        "Освобождено от оптимизации батареи — фоновый анализ работает без ограничений"
                    } else {
                        "Телефон может ограничивать сеть и CPU в фоне — анализ еды тогда не доходит " +
                            "(«DNS не решается»). Разрешите работу без ограничений:"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (batteryExempt) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!batteryExempt) {
                    Spacer(Modifier.height(12.dp))
                    GlowButton(
                        text = "Разрешить работу в фоне",
                        onClick = {
                            val ok = runCatching {
                                context.startActivity(
                                    Intent(
                                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                )
                            }.isSuccess
                            if (!ok) {
                                runCatching {
                                    context.startActivity(
                                        Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Не помогло — в настройках телефона отключите для NutriLens экономию трафика " +
                        "и оптимизацию батареи (на Xiaomi: Приложения → NutriLens → Батарея → «Нет ограничений»).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        }

        Spacer(Modifier.height(24.dp))
    }

    // Диалог выбора времени.
    timePickerFor?.let { kind ->
        val current = when (kind) {
            ReminderKind.BREAKFAST -> settings.breakfastTime
            ReminderKind.LUNCH -> settings.lunchTime
            ReminderKind.DINNER -> settings.dinnerTime
        }
        val state = rememberTimePickerState(
            initialHour = current.substringBefore(":").toIntOrNull() ?: 0,
            initialMinute = current.substringAfter(":", "").toIntOrNull() ?: 0,
            is24Hour = true
        )
        NutriDialog(
            onDismiss = { timePickerFor = null },
            title = "Время напоминания",
            confirmText = "Готово",
            onConfirm = {
                val time = "%02d:%02d".format(state.hour, state.minute)
                viewModel.setReminderTime(kind, time)
                timePickerFor = null
            }
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TimePicker(
                    state = state,
                    colors = TimePickerDefaults.colors(
                        clockDialColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        timeSelectorSelectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        timeSelectorUnselectedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                )
            }
        }
    }
}

// ---------- Готовые поля ----------

@Composable
private fun ReminderTimeRow(
    label: String,
    enabled: Boolean,
    time: String,
    onEnabledChange: (Boolean) -> Unit,
    onTimeClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        NutriChip(text = time, onClick = onTimeClick, enabled = enabled, icon = Icons.Rounded.Schedule)
        Spacer(Modifier.width(12.dp))
        NutriSwitch(checked = enabled, onCheckedChange = onEnabledChange)
    }
}

@Composable
private fun SettingsTextField(
    initial: String,
    label: String,
    onCommit: (String) -> Unit,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardType: KeyboardType = KeyboardType.Text,
    minLines: Int = 1
) {
    var text by remember { mutableStateOf(initial) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(initial) {
        if (!focused) text = initial
    }
    NutriTextField(
        value = text,
        onValueChange = { new ->
            text = new
            onCommit(new)
        },
        modifier = Modifier
            .fillMaxWidth()
            .onFocusEvent { focused = it.isFocused },
        label = label,
        visualTransformation = visualTransformation,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        minLines = minLines
    )
}

/**
 * Числовое поле настроек. Сохраняет значение при валидном вводе; при пустоте
 * вызывает [onEmpty] (для целей макросов — авто-расчёт, null), невалидный ввод
 * не сохраняется и остаётся в поле для исправления.
 */
@Composable
private fun SettingsNumberField(
    initial: String,
    label: String?,
    onValid: (Double) -> Unit,
    onEmpty: (() -> Unit)?,
    compact: Boolean = false,
    enabled: Boolean = true
) {
    var text by remember { mutableStateOf(initial) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(initial) {
        if (!focused) text = initial
    }
    val modifier = if (compact) {
        Modifier.width(88.dp).onFocusEvent { focused = it.isFocused }
    } else {
        Modifier.fillMaxWidth().onFocusEvent { focused = it.isFocused }
    }
    NutriTextField(
        value = text,
        onValueChange = { new ->
            text = new
            val normalized = new.trim().replace(",", ".")
            when {
                normalized.isEmpty() -> onEmpty?.invoke()
                normalized.toDoubleOrNull() != null -> onValid(normalized.toDouble())
                else -> Unit // невалидный ввод — просто держим в поле, не сохраняем
            }
        },
        modifier = modifier,
        label = label,
        enabled = enabled,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    )
}

private fun formatNumber(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
/** Заголовок секции настроек: тонированная иконка + название. */
@Composable
private fun SettingsSectionTitle(icon: ImageVector, title: String, tint: Color) {
    CardHeader(title = title, icon = icon, tint = tint, modifier = Modifier.padding(bottom = 4.dp))
}
