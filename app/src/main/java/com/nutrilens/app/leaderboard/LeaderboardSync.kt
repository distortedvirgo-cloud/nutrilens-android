package com.nutrilens.app.leaderboard

import com.nutrilens.app.insights.effectiveDailyGoal
import android.content.Context
import android.util.Log
import com.nutrilens.app.BuildConfig
import com.nutrilens.app.data.Avatar
import com.nutrilens.app.data.NutriLensDatabase
import com.nutrilens.app.data.SettingsRepository
import com.nutrilens.app.data.fatBurnProgramState
import com.nutrilens.app.data.scoreDays
import com.nutrilens.app.data.scorePlan
import com.nutrilens.app.insights.DayScore
import com.nutrilens.app.net.AppNetwork
import com.nutrilens.app.net.retryRead
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Лидерборд через прокси leaderboard-worker (тот же, что у веб-версии). Токена GitHub
 * в приложении больше нет: прокси держит его у себя, а запись в свой файл
 * data/p_<id>.json защищена секретом устройства. Наружу прокси отдаёт не id, а его
 * хеш — свою строку находим, сравнивая с [publicId] своего id.
 */
class LeaderboardSync(context: Context) {

    private val appContext = context.applicationContext
    private val settingsRepository by lazy {
        SettingsRepository(NutriLensDatabase.getInstance(appContext).settingsDao())
    }

    /** Свои последние дни (сегодня — всегда) → PUT. Ник пуст или прокси не задан — false. */
    suspend fun pushOwn(): Boolean = pushLock.withLock { pushSnapshot() }

    private suspend fun pushSnapshot(): Boolean {
        if (API.isBlank()) return false
        return withContext(Dispatchers.IO) {
            try {
                val db = NutriLensDatabase.getInstance(appContext)
                val settings = settingsRepository.get()
                val nickname = settings.leaderboardNickname.trim()
                if (nickname.isEmpty()) return@withContext false
                val today = LocalDate.now()
                val meals = db.mealDao().mealsBetween(today.minusDays(SYNC_DAYS - 1).toString(), today.toString())
                val days = meals.groupBy { it.date }.mapValues { (_, list) ->
                    list.sumOf { it.calories } to (list.firstNotNullOfOrNull { it.dailyGoalSnapshot } ?: settings.effectiveDailyGoal)
                }.toMutableMap()
                days[today.toString()] = (days[today.toString()]?.first ?: 0.0) to settings.effectiveDailyGoal
                // Участник программы соревнуется оценкой дня (калории, белок, движение, сон).
                // Пауза — обычные очки; дни без записи активности (до 3.23) — тоже обычные.
                val programScores: Map<String, Int> = runCatching {
                    val program = settings.fatBurnProgramState
                    if (program == null || program.paused) emptyMap()
                    else {
                        val plan = db.scorePlan(settings)
                        db.scoreDays(today.minusDays(SYNC_DAYS - 1), today)
                            .filter { it.hasRecord && it.date.toString() in days }
                            .associate { it.date.toString() to DayScore.compute(it, plan.calories, plan.protein, plan.stepGoal).total }
                    }
                }.getOrElse {
                    if (it is CancellationException) throw it
                    emptyMap()
                }
                // Сервер объединяет даты. Явный ноль исключает удалённый день из зачёта,
                // в том числе если при удалении сеть была недоступна.
                for (offset in 1L until SYNC_DAYS) {
                    days.putIfAbsent(today.minusDays(offset).toString(), 0.0 to 0.0)
                }
                val body = buildJsonObject {
                    put("secret", PlayerIdentity.secret(appContext))
                    put("nickname", nickname)
                    put("avatar", runCatching { Avatar.smallDataUrl(appContext) }.getOrDefault(""))
                    put("source", "android")
                    putJsonObject("days") {
                        days.forEach { (date, v) ->
                            putJsonObject(date) {
                                put("calories", (v.first * 10).toLong() / 10.0)
                                put("goal", v.second)
                                programScores[date]?.let { put("ps", it) }
                            }
                        }
                    }
                }.toString()
                // За время сбора статистики пользователь мог выйти из рейтинга или сменить ник.
                if (settingsRepository.get().leaderboardNickname.trim() != nickname) return@withContext false
                val req = Request.Builder().url("$API/entries/${PlayerIdentity.id(appContext)}")
                    .put(body.toRequestBody("application/json".toMediaType())).build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) Log.w(TAG, "Пуш лидерборда: HTTP ${resp.code}")
                    resp.isSuccessful
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Пуш лидерборда не удался: ${e.javaClass.simpleName}")
                false
            }
        }
    }

    /** Все участники (id — публичные хеши). Сбой — исключение: экран покажет ошибку. */
    suspend fun fetchAll(): List<LeaderboardEntry> {
        if (API.isBlank()) return emptyList()
        return withContext(Dispatchers.IO) {
            val req = Request.Builder().url("$API/entries").get().build()
            val text = retryRead {
                if (settingsRepository.get().leaderboardNickname.isBlank()) return@retryRead null
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("Лидерборд недоступен (HTTP ${resp.code})")
                    resp.body?.string().orEmpty()
                }
            } ?: return@withContext emptyList()
            decodeEntries(text)
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        internal fun decodeEntries(text: String): List<LeaderboardEntry> {
            val arr = json.parseToJsonElement(text).jsonObject["entries"]?.jsonArray
                ?: error("Нет данных лидерборда")
            val entries = arr.mapNotNull {
                runCatching { json.decodeFromJsonElement(LeaderboardEntry.serializer(), it) }.getOrNull()
                    ?.takeIf { entry -> entry.nickname.isNotBlank() }
            }
            check(arr.isEmpty() || entries.isNotEmpty()) { "Некорректные данные лидерборда" }
            return LeaderboardMath.dedupe(entries)
        }

        private const val TAG = "LeaderboardSync"
        // Интервал хранения результатов на сервере (leaderboard-worker MAX_DAYS).
        private const val SYNC_DAYS = 35L
        private val pushLock = Mutex()
        private val http get() = AppNetwork.client.newBuilder()
            .followRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .build()
        /** Адрес прокси (не секрет): BuildConfig.LEADERBOARD_API. */
        val API: String get() = BuildConfig.LEADERBOARD_API.trimEnd('/')

        /** Публичный id — как его отдаёт прокси: первые 16 hex SHA-256("nutrilens:" + id). */
        fun publicId(id: String): String =
            MessageDigest.getInstance("SHA-256").digest("nutrilens:$id".toByteArray())
                .joinToString("") { "%02x".format(it) }.take(16)

        private val pushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val pushWaiting = AtomicBoolean()

        /** Fire-and-forget пуш своего дня: после изменений еды и при старте. */
        fun pushAsync(context: Context) {
            if (API.isBlank() || !pushWaiting.compareAndSet(false, true)) return
            val appContext = context.applicationContext
            pushScope.launch {
                pushLock.withLock {
                    // Пока идёт PUT, в очереди достаточно одного снимка свежих данных.
                    pushWaiting.set(false)
                    LeaderboardSync(appContext).pushSnapshot()
                }
            }
        }
    }
}
