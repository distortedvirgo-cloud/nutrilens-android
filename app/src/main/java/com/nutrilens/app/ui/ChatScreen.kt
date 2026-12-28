package com.nutrilens.app.ui

import com.nutrilens.app.insights.effectiveDailyGoal
import com.nutrilens.app.insights.effectiveMacroGoals
import com.nutrilens.app.data.BodyComposition
import com.nutrilens.app.data.latestFatPercent
import com.nutrilens.app.data.dayScoreCoachContext
import android.app.Application
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import com.nutrilens.app.ui.theme.Motion
import com.nutrilens.app.ui.theme.NutriTheme
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.nutrilens.app.ai.GeminiTools
import com.nutrilens.app.ai.ImagePrep
import com.nutrilens.app.ai.chatWithCascade
import com.nutrilens.app.data.ChatMessage
import com.nutrilens.app.data.ChatStore
import com.nutrilens.app.data.MealRepository
import com.nutrilens.app.data.NutriLensDatabase
import com.nutrilens.app.data.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import kotlin.math.roundToInt
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val database = NutriLensDatabase.getInstance(application)
    private val mealRepository = MealRepository(
        database.mealDao(),
        database.waterDao(),
        database.weightDao(),
        database.workoutDao()
    )
    private val settingsRepository = SettingsRepository(database.settingsDao())


    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val initialLoad = viewModelScope.launch {
        _messages.value = ChatStore.load(getApplication())
    }

    fun send(text: String, imagePaths: List<String>) {
        if (text.isBlank() && imagePaths.isEmpty()) return
        if (_loading.value) return
        _loading.value = true
        viewModelScope.launch {
            try {
                initialLoad.join()
                val settings = settingsRepository.get()
                if (settings.apiKey.isBlank() && settings.nanoApiKey.isBlank()) {
                    _error.value = com.nutrilens.app.ai.NO_KEY_ERROR
                    return@launch
                }
                val userMessage = ChatMessage(role = "user", text = text, imagePaths = imagePaths)
                _messages.value = _messages.value + userMessage
                ChatStore.append(getApplication(), userMessage)
                _error.value = null
                val today = LocalDate.now().toString()
                val mealsToday = mealRepository.mealsOn(today)
                val weight = mealRepository.getLatestWeight()
                val fatPercent = database.latestFatPercent()
                val goals = effectiveMacroGoals(settings, weight, fatPercent)
                val system = GeminiTools.buildChatSystemInstruction(
                    dailyGoal = settings.effectiveDailyGoal,
                    // Цель по жиру — помощник видит текущий процент, цель и сухую массу.
                    // и итоги последнего недельного чек-ина.
                    userContext = settings.userContext + BodyComposition.coachContext(
                        settings, weight, fatPercent, database.checkInDao().latest()
                    ) + database.dayScoreCoachContext(settings),
                    todayMeals = mealsToday.map { it.name to it.calories.roundToInt() },
                    todayTotal = mealsToday.sumOf { it.calories }.roundToInt(),
                    todayMacros = Triple(
                        mealsToday.sumOf { it.protein }, mealsToday.sumOf { it.fat }, mealsToday.sumOf { it.carbs }
                    ),
                    macroGoals = Triple(goals.protein, goals.fat, goals.carbs),
                    recentDays = recentDaysSummary(today),
                    weightKg = weight
                )
                // В модель уходят только последние реплики, а фото — только у самых
                // свежих: раньше каждое сообщение пересылало всю историю со всеми
                // снимками, ответы дорожали и замедлялись с каждым фото.
                val window = _messages.value.takeLast(CHAT_HISTORY_LIMIT)
                    .dropWhile { it.role != "user" }
                val reply = withContext(Dispatchers.IO) {
                    val history = window.mapIndexed { index, msg ->
                        val withImages = index >= window.size - CHAT_IMAGE_TURNS
                        GeminiTools.ChatTurn(
                            role = msg.role,
                            text = if (!withImages && msg.imagePaths.isNotEmpty() && msg.text.isBlank()) {
                                "[фото еды из прошлых сообщений]"
                            } else msg.text,
                            imagesBase64 = if (!withImages) emptyList() else msg.imagePaths.mapNotNull { path ->
                                runCatching {
                                    Base64.encodeToString(
                                        ImagePrep.readBytes(File(path)),
                                        Base64.NO_WRAP
                                    )
                                }.getOrNull()
                            }
                        )
                    }
                    chatWithCascade(settings, system, history)
                }
                val modelMessage = ChatMessage(role = "model", text = reply)
                _messages.value = _messages.value + modelMessage
                ChatStore.append(getApplication(), modelMessage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("NutriChat", "chat failed", e)
                _error.value = e.message ?: "Не удалось получить ответ"
            } finally {
                _loading.value = false
            }
        }
    }

    /** Три прошлых дня одной строкой на день — память диетолога о рационе. */
    private suspend fun recentDaysSummary(today: String): String {
        val end = LocalDate.parse(today).minusDays(1)
        val start = end.minusDays(2)
        val meals = database.mealDao().mealsBetween(start.toString(), end.toString())
        return meals.groupBy { it.date }.toSortedMap().entries.joinToString("\n") { (date, list) ->
            "$date: ${list.sumOf { it.calories }.roundToInt()} ккал " +
                "(Б ${list.sumOf { it.protein }.roundToInt()} Ж ${list.sumOf { it.fat }.roundToInt()} " +
                "У ${list.sumOf { it.carbs }.roundToInt()}) — ${list.joinToString(", ") { it.name }.take(160)}"
        }
    }

    fun clearChat() {
        if (_loading.value) return
        _loading.value = true
        viewModelScope.launch {
            try {
                initialLoad.join()
                ChatStore.clear(getApplication())
                _messages.value = ChatStore.load(getApplication())
            } finally {
                _loading.value = false
            }
        }
    }
}

@Composable
fun ChatScreen(
    onBack: () -> Unit,
    initialMessage: String? = null,
    viewModel: ChatViewModel = viewModel()
) {
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()

    var inputText by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var attachments by remember { mutableStateOf<List<String>>(emptyList()) }

    // Вопрос, заданный с экрана «Помощник», отправляется сразу (один раз).
    var initialSent by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(initialMessage) {
        val q = initialMessage?.trim().orEmpty()
        if (!initialSent && q.isNotEmpty()) {
            initialSent = true
            viewModel.send(q, emptyList())
        }
    }

    // Отступ под клавиатуру даёт NavHost (imePadding на корне) — здесь не дублируем.
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)
        ) {
            BackPill(onClick = onBack)
            Spacer(Modifier.width(14.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(NutriTheme.colors.brandGradient)
            ) {
                Icon(
                    Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = NutriTheme.colors.onBrand,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Диетолог",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    if (loading) "печатает…" else "ИИ-консультант, знает ваш дневник",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (loading) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            IconButton(onClick = viewModel::clearChat, enabled = !loading) {
                Icon(
                    Icons.Outlined.DeleteOutline,
                    contentDescription = "Очистить чат",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        LazyColumn(
            reverseLayout = true,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = Space.Screen),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 12.dp)
        ) {
            if (loading) {
                item(key = "typing") { TypingBubble(Modifier.animateItem()) }
            }
            val reversed = messages.asReversed()
            items(reversed.size, key = { messages.size - 1 - it }) { i ->
                ChatBubble(reversed[i], Modifier.animateItem())
            }
            if (messages.isEmpty() && !loading) {
                item(key = "empty") { ChatEmptyHint() }
            }
        }

        error?.let { err ->
            Text(
                err,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
        }

        if (attachments.isNotEmpty()) {
            Row(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                attachments.forEach { path ->
                    Box {
                        AsyncImage(
                            model = File(path),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(60.dp)
                                .clip(RoundedCornerShape(Radius.Small))
                        )
                        IconButton(
                            onClick = {
                                attachments = attachments - path
                                scope.launch(Dispatchers.IO) { File(path).delete() }
                            },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(24.dp)
                                .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Убрать",
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
        }

        ChatInputBar(
            text = inputText,
            onTextChange = { inputText = it },
            loading = loading,
            canSend = inputText.isNotBlank() || attachments.isNotEmpty(),
            onAttach = { paths -> attachments = attachments + paths },
            onSend = {
                viewModel.send(inputText.trim(), attachments)
                inputText = ""
                attachments = emptyList()
            }
        )
    }
}

/** Пустой чат: короткая подсказка, о чём можно спросить. */
@Composable
private fun ChatEmptyHint() {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp, horizontal = 24.dp)
    ) {
        IconBadge(Icons.Rounded.AutoAwesome, MaterialTheme.colorScheme.primary, size = 64)
        Spacer(Modifier.height(16.dp))
        Text(
            "Спросите что угодно о питании",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Например: «чем добрать белок сегодня?» или пришлите фото блюда",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

/** «Печатает…»: три точки по очереди подпрыгивают. */
@Composable
private fun TypingBubble(modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "typing")
    Row(modifier.fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomEnd = 22.dp, bottomStart = 8.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, NutriTheme.colors.hairline)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                repeat(3) { i ->
                    val y by t.animateFloat(
                        initialValue = 0f,
                        targetValue = 0f,
                        animationSpec = infiniteRepeatable(
                            keyframes {
                                durationMillis = 1100
                                0f at (i * 140)
                                -5f at (i * 140 + 220)
                                0f at (i * 140 + 440)
                            }
                        ),
                        label = "dot$i"
                    )
                    Box(
                        Modifier
                            .size(8.dp)
                            .graphicsLayer { translationY = y.dp.toPx() }
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f), CircleShape)
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(msg: ChatMessage, modifier: Modifier = Modifier) {
    val isUser = msg.role == "user"
    val c = NutriTheme.colors
    val shape = RoundedCornerShape(
        topStart = 22.dp,
        topEnd = 22.dp,
        bottomStart = if (isUser) 22.dp else 8.dp,
        bottomEnd = if (isUser) 8.dp else 22.dp
    )
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = shape,
            color = if (isUser) Color.Transparent else MaterialTheme.colorScheme.surface,
            border = if (isUser) null else BorderStroke(1.dp, c.hairline),
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Column(
                Modifier
                    .then(if (isUser) Modifier.background(c.brandGradient) else Modifier)
                    .padding(horizontal = 14.dp, vertical = 11.dp)
            ) {
                if (msg.imagePaths.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        msg.imagePaths.take(3).forEach { path ->
                            AsyncImage(
                                model = File(path),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(76.dp)
                                    .clip(RoundedCornerShape(14.dp))
                            )
                        }
                    }
                    if (msg.text.isNotBlank()) Spacer(Modifier.height(8.dp))
                }
                if (msg.text.isNotBlank()) {
                    if (isUser) {
                        Text(
                            msg.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.onBrand
                        )
                    } else {
                        MarkdownText(msg.text)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatInputBar(
    text: String,
    onTextChange: (String) -> Unit,
    loading: Boolean,
    canSend: Boolean,
    onAttach: (List<String>) -> Unit,
    onSend: () -> Unit
) {
    val context = LocalContext.current
    val c = NutriTheme.colors
    val scope = rememberCoroutineScope()
    var preparing by remember { mutableStateOf(false) }
    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            preparing = true
            scope.launch {
                try {
                    val file = withContext(Dispatchers.IO) { ImagePrep.attachment(context, uri, "chat_images") }
                    onAttach(listOf(file.absolutePath))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.widget.Toast.makeText(context, "Не удалось подготовить фото", android.widget.Toast.LENGTH_SHORT).show()
                } finally {
                    preparing = false
                }
            }
        }
    }
    val barShape = RoundedCornerShape(28.dp)
    Surface(
        shape = barShape,
        color = c.glass,
        border = BorderStroke(1.dp, c.glassBorder),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .softShadow(barShape, 12)
    ) {
        Row(
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier.padding(6.dp)
        ) {
            IconButton(enabled = !preparing, onClick = {
                pickLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }) {
                Icon(
                    Icons.Rounded.AddPhotoAlternate,
                    contentDescription = "Прикрепить фото",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            TextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Спросите о питании…") },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent
                ),
                maxLines = 4
            )
            val enabled = canSend && !loading && !preparing
            val sendInteraction = remember { MutableInteractionSource() }
            val sendAlpha by animateFloatAsState(if (enabled) 1f else 0.4f, tween(Motion.Medium), label = "sendAlpha")
            Surface(
                onClick = onSend,
                enabled = enabled,
                interactionSource = sendInteraction,
                shape = CircleShape,
                color = Color.Transparent,
                modifier = Modifier
                    .size(48.dp)
                    .pressScale(sendInteraction, 0.88f)
                    .graphicsLayer { alpha = sendAlpha }
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(c.brandGradient)
                ) {
                    if (loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.5.dp,
                            color = c.onBrand
                        )
                    } else {
                        Icon(
                            Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Отправить",
                            tint = c.onBrand,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

/** Сколько последних реплик чата уходит в модель. */
// Контекст диетолога — последние 12 сообщений: цифры дня он и так получает в системном промпте.
private const val CHAT_HISTORY_LIMIT = 12

/** У скольких последних реплик пересылаются фото (у остальных — только текст). */
private const val CHAT_IMAGE_TURNS = 4
