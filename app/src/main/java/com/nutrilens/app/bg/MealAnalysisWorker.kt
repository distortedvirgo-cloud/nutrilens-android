package com.nutrilens.app.bg

import com.nutrilens.app.insights.effectiveDailyGoal
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import com.nutrilens.app.ai.AiConnectionException
import com.nutrilens.app.ai.requireMeal
import com.nutrilens.app.data.AnalysisJobEntity
import kotlinx.coroutines.CancellationException
import androidx.work.WorkerParameters
import com.nutrilens.app.ai.ImagePrep
import com.nutrilens.app.ai.analyzeMealCascade
import com.nutrilens.app.ai.buildRecentMealsContext
import com.nutrilens.app.ai.withAiAttempt
import com.nutrilens.app.data.AnalysisJobRepository
import com.nutrilens.app.data.MealEntity
import com.nutrilens.app.data.MealImageEntity
import com.nutrilens.app.data.MealItemEntity
import com.nutrilens.app.data.MealRepository
import com.nutrilens.app.data.NutriLensDatabase
import com.nutrilens.app.data.SettingsRepository
import com.nutrilens.app.notifications.NotificationHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.roundToInt

/**
 * WorkManager может остановить воркер при потере сети и запустить заново без Result.retry().
 * Пока идёт подключение, запись остаётся в очереди. RUNNING переживает остановку процесса
 * и означает, что первый запрос уже мог уйти, в том числе запрос оценки сложности.
 */
internal class AiWorkAttempt(initialStatus: String, private val claim: () -> Boolean) {
    @Volatile var expectedStatus = initialStatus
        private set

    fun requireQueued() {
        check(expectedStatus == "QUEUED") {
            "Связь прервалась. Запрос мог дойти до сервиса. При необходимости повторите вручную."
        }
    }

    fun beforeFirstPost(): Boolean {
        if (expectedStatus != "QUEUED" || !claim()) return false
        expectedStatus = "RUNNING"
        return true
    }

    /** WorkManager нумерует попытки с нуля. */
    fun shouldRetry(error: Exception, runAttemptCount: Int): Boolean =
        expectedStatus == "QUEUED" && error is AiConnectionException && error.retryable && runAttemptCount in 0..1
}

/**
 * Фоновая обработка анализа еды: читает подготовленные фото, зовёт Gemini,
 * сохраняет приём пищи и шлёт уведомление о результате.
 */
class MealAnalysisWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val jobId = inputData.getString(EXTRA_JOB_ID) ?: return Result.failure()
        val db = NutriLensDatabase.getInstance(applicationContext)
        val jobRepo = AnalysisJobRepository(db.analysisJobDao())
        val settingsRepo = SettingsRepository(db.settingsDao())

        val job = jobRepo.byId(jobId) ?: return Result.failure()
        // Защита от повторов: задача уже обработана.
        if (job.status == "DONE") return Result.success()
        if (job.status == "FAILED") return Result.failure()

        val attempt = AiWorkAttempt(job.status) { jobRepo.claimFirstPost(jobId) }
        // Прогресс-уведомление с тем же id, что и результат: анализ виден в
        // шторке, приложение можно свернуть/закрыть — воркер доведёт до конца
        // и заменит это уведомление итоговым.
        NotificationHelper.post(
            applicationContext,
            NotificationHelper.CHANNEL_ANALYSIS,
            jobId.hashCode(),
            if (job.photoPaths == "[]" || job.photoPaths.isBlank()) "Считаем калории по описанию 🍽️"
            else "Анализируем ваше фото 🍽️",
            "Результат придёт уведомлением — приложение можно свернуть",
            NotificationHelper.mainActivityPendingIntent(applicationContext, jobId.hashCode()),
            ongoing = true
        )

        return try {
            val photos = try {
                parsePhotos(job.photoPaths)
            } catch (e: org.json.JSONException) {
                throw IllegalArgumentException("Некорректные данные фотографий: ${e.message.orEmpty()}", e)
            }
            // До единой транзакции процесс мог завершиться между insertMeal и markDone.
            if (job.localDateTime == null && photos.isNotEmpty()) {
                val previous = db.mealDao().mealIdByImagePath(photos.first().first)
                if (previous != null) {
                    if (!jobRepo.markDone(jobId, previous, job.status)) return Result.success()
                    db.mealDao().mealById(previous)?.let { postSuccessNotification(jobId, it) }
                    return Result.success()
                }
            }
            attempt.requireQueued()
            val settings = settingsRepo.get()
            check(settings.apiKey.isNotBlank() || settings.nanoApiKey.isNotBlank()) { com.nutrilens.app.ai.NO_KEY_ERROR }
            check(photos.isNotEmpty() || job.note.isNotBlank()) { "Нет фото и описания блюда" }
            val fullBytes = photos.map { ImagePrep.readBytes(File(it.first)) }
            // Память между днями: последние приёмы пищи независимо от даты, в хронологическом порядке.
            val recent = buildRecentMealsContext(db.mealDao().recentMeals(RECENT_MEALS_LIMIT).asReversed())
            val result = withAiAttempt(attempt::beforeFirstPost) {
                analyzeMealCascade(settings, fullBytes, job.note, recent)
            }
            result.requireMeal()
            val meal = db.withTransaction {
                if (jobRepo.byId(jobId)?.status != "RUNNING") return@withTransaction null
                val saved = saveMeal(db, job, settings.effectiveDailyGoal, photos, result)
                jobRepo.markDone(jobId, saved.id)
                saved
            } ?: return Result.success()
            // После коммита сбой уведомления не должен приводить к новому запросу ИИ.
            runCatching { com.nutrilens.app.widget.WidgetUpdater.refresh(applicationContext) }
            runCatching { com.nutrilens.app.leaderboard.LeaderboardSync.pushAsync(applicationContext) }
            runCatching { postSuccessNotification(jobId, meal) }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (attempt.shouldRetry(e, runAttemptCount)) return Result.retry()
            val error = e.message ?: e.javaClass.simpleName
            if (!jobRepo.markFailed(jobId, error, attempt.expectedStatus)) return Result.success()
            postFailureNotification(jobId, error)
            Result.failure()
        }
    }

    private suspend fun saveMeal(
        db: NutriLensDatabase,
        job: AnalysisJobEntity,
        dailyGoal: Double,
        photos: List<Pair<String, String>>,
        result: com.nutrilens.app.ai.MealAnalysisResult
    ): MealEntity {
        val mealId = job.id
        val recorded = job.localDateTime?.let { LocalDateTime.parse(it) }
            ?: LocalDateTime.ofInstant(Instant.ofEpochMilli(job.createdAt), ZoneId.systemDefault())
        val date = recorded.toLocalDate().toString()
        val time = recorded.format(DateTimeFormatter.ofPattern("HH:mm"))

        val meal = MealEntity(
            id = mealId,
            date = date,
            time = time,
            name = result.name,
            calories = result.calories,
            protein = result.protein,
            fat = result.fat,
            carbs = result.carbs,
            aiThoughts = result.aiThoughts,
            reasoning = result.reasoning,
            confidenceScore = result.confidenceScore,
            healthScore = result.healthScore?.toInt(),
            healthNote = result.healthNote,
            createdAt = job.createdAt,
            dailyGoalSnapshot = dailyGoal
        )

        val images = photos.flatMapIndexed { index, (full, thumb) ->
            listOf(
                MealImageEntity(
                    id = UUID.randomUUID().toString(),
                    mealId = mealId,
                    path = full,
                    kind = "FULL",
                    sortIndex = index
                ),
                MealImageEntity(
                    id = UUID.randomUUID().toString(),
                    mealId = mealId,
                    path = thumb,
                    kind = "THUMB",
                    sortIndex = index
                )
            )
        }

        val items = result.items.map { item ->
            MealItemEntity(
                id = UUID.randomUUID().toString(),
                mealId = mealId,
                name = item.name,
                weightG = item.weightG,
                portionBasis = item.portionBasis,
                calorieDensity = item.calorieDensity,
                calories = item.calories,
                protein = item.protein,
                fat = item.fat,
                carbs = item.carbs,
                breakdown = item.breakdown
            )
        }

        val mealRepo = MealRepository(db.mealDao(), db.waterDao(), db.weightDao(), db.workoutDao())
        mealRepo.addMeal(meal, images, items)
        return meal
    }

    /**
     * Парсит photoPaths задачи: JSON-массив элементов. Поддерживает объекты
     * {"full":...,"thumb":...} и строки вида "<full>|<thumb>".
     */
    private fun parsePhotos(photoPathsJson: String): List<Pair<String, String>> {
        val array = JSONArray(photoPathsJson)
        val result = mutableListOf<Pair<String, String>>()
        for (i in 0 until array.length()) {
            val element = array.opt(i)
            when (element) {
                is JSONObject -> {
                    val full = element.optString("full")
                    val thumb = element.optString("thumb")
                    result.add(full to thumb)
                }
                else -> {
                    val raw = element?.toString().orEmpty()
                    val parts = raw.split("|", limit = 2)
                    val full = parts.getOrNull(0).orEmpty()
                    val thumb = parts.getOrNull(1).orEmpty()
                    result.add(full to thumb)
                }
            }
        }
        return result
    }

    private fun postSuccessNotification(jobId: String, meal: MealEntity) {
        val title = "Анализ готов ✅"
        val text = "${meal.name} · ${meal.calories.roundToInt()} ккал · " +
            "Б${meal.protein.roundToInt()} Ж${meal.fat.roundToInt()} У${meal.carbs.roundToInt()}"
        val intent = NotificationHelper.mainActivityPendingIntent(
            applicationContext,
            jobId.hashCode(),
            navigate = "dashboard",
            date = meal.date
        )
        NotificationHelper.post(
            applicationContext,
            NotificationHelper.CHANNEL_ANALYSIS,
            jobId.hashCode(),
            title,
            text,
            intent
        )
    }

    private fun postFailureNotification(jobId: String, error: String) {
        val title = "Не удалось проанализировать 😔"
        val text = error.take(200)
        val intent = NotificationHelper.mainActivityPendingIntent(applicationContext, jobId.hashCode())
        // Кнопка «Повторить»: без открытия приложения возвращает блюдо в очередь.
        val retryIntent = Intent(applicationContext, AnalysisRetryReceiver::class.java)
            .putExtra(EXTRA_JOB_ID, jobId)
        val retryPending = PendingIntent.getBroadcast(
            applicationContext,
            jobId.hashCode(),
            retryIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        NotificationHelper.post(
            applicationContext,
            NotificationHelper.CHANNEL_ANALYSIS,
            jobId.hashCode(),
            title,
            text,
            intent,
            actions = listOf(
                NotificationCompat.Action.Builder(
                    0, "Повторить анализ", retryPending
                ).build()
            )
        )
    }

    companion object {
        const val EXTRA_JOB_ID = "jobId"

        /** Сколько недавних приёмов пищи (между днями) отдавать модели как контекст. */
        const val RECENT_MEALS_LIMIT = 10
    }
}
