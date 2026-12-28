package com.nutrilens.app.bg

import com.nutrilens.app.data.AnalysisJobEntity
import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import androidx.room.withTransaction
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.Constraints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.nutrilens.app.ai.ImagePrep
import com.nutrilens.app.data.AnalysisJobRepository
import com.nutrilens.app.data.NutriLensDatabase
import com.nutrilens.app.data.RefinementJobEntity
import com.nutrilens.app.data.ToolJobRepository
import java.util.UUID

/**
 * Подготавливает фото и ставит фоновую задачу анализа в WorkManager.
 */
object AnalysisScheduler {

    private const val TRACKED = "nutrilens.analysis.tracked"

    private inline fun <reified W : ListenableWorker> enqueue(context: Context, jobId: String) {
        val request = OneTimeWorkRequestBuilder<W>()
            .setInputData(workDataOf("jobId" to jobId))
            .addTag(TRACKED)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .apply {
                // На Android 8–11 expedited требует ForegroundInfo до вызова doWork.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                }
            }
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("analysis-$jobId", ExistingWorkPolicy.KEEP, request)
    }

    /** Восстанавливаем очередь после остановки между записью в Room и постановкой работы. */
    suspend fun recoverPending(context: Context) = withContext(Dispatchers.IO) {
        val db = NutriLensDatabase.getInstance(context)
        recover<MealAnalysisWorker>(context, db.analysisJobDao().active().map { it.id })
        recover<MealRefinementWorker>(context, db.refinementJobDao().active().map { it.id })
        recover<ToolJobWorker>(context, db.toolJobDao().active().map { it.id })
    }

    private inline fun <reified W : ListenableWorker> recover(context: Context, ids: List<String>) {
        if (ids.isEmpty()) return
        // Старые версии не связывали UUID WorkManager с id в Room. Не дублируем их работу.
        try {
            val existing = WorkManager.getInstance(context).getWorkInfosByTag(W::class.java.name).get()
            if (existing.any { !it.state.isFinished && TRACKED !in it.tags }) return
            ids.forEach { enqueue<W>(context, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AnalysisScheduler", "Не удалось восстановить очередь " + W::class.java.simpleName, e)
        }
    }

    /** Один снимок формы — одна задача, в порядке выбора фото. */
    suspend fun enqueueBackground(
        context: Context,
        note: String,
        photos: List<ImagePrep.ProcessedImages>
    ): String {
        val paths = photos.map { it.full.absolutePath + "|" + it.thumb.absolutePath }
        val repo = AnalysisJobRepository(NutriLensDatabase.getInstance(context).analysisJobDao())
        val job = repo.createJob(note, paths)
        try {
            enqueue<MealAnalysisWorker>(context, job.id)
        } catch (e: Exception) {
            repo.deleteJob(job.id)
            throw e
        }
        return job.id
    }

    /**
     * Повторный запуск неудавшейся задачи анализа (например, после сбоя API):
     * возвращает её в очередь с чистым статусом и ставит в WorkManager заново.
     * Фото уже лежат в filesDir и переживают сбой, поэтому пересаживать их не нужно.
     */
    suspend fun retry(context: Context, jobId: String, newNote: String? = null) {
        val db = NutriLensDatabase.getInstance(context)
        val repo = AnalysisJobRepository(db.analysisJobDao())
        val queued = db.withTransaction {
            val job = repo.byId(jobId)?.takeIf { it.status == "FAILED" } ?: return@withTransaction false
            repo.requeueForRetry(if (newNote != null) job.copy(note = newNote.trim()) else job)
            true
        }
        if (queued) enqueue<MealAnalysisWorker>(context, jobId)
    }

    /** Убрать неудавшийся анализ: удаляем сохранённые фото и запись очереди. */
    suspend fun dismiss(context: Context, job: AnalysisJobEntity) {
        val db = NutriLensDatabase.getInstance(context)
        val deleted = db.withTransaction {
            if (db.analysisJobDao().byId(job.id)?.status != "FAILED") return@withTransaction false
            db.analysisJobDao().deleteById(job.id)
            true
        }
        if (!deleted) return
        withContext(Dispatchers.IO) {
            val paths = runCatching { org.json.JSONArray(job.photoPaths) }.getOrNull() ?: return@withContext
            for (i in 0 until paths.length()) {
                val element = paths.opt(i)
                val files = if (element is org.json.JSONObject) {
                    listOf(element.optString("full"), element.optString("thumb"))
                } else {
                    element.toString().split("|")
                }
                files.filter { it.isNotBlank() }.forEach { java.io.File(it).delete() }
            }
        }
    }

    /**
     * Уточнение уже добавленного блюда («Поправить»): создаёт задачу
     * уточнения и ставит MealRefinementWorker — он пересчитает блюдо с учётом правки.
     */
    suspend fun scheduleRefinement(context: Context, mealId: String, correction: String): String {
        val dao = NutriLensDatabase.getInstance(context).refinementJobDao()
        // Завершённые/неудавшиеся задачи этого блюда больше не нужны — чистим,
        // чтобы индикатор и список неудач не засорялись старыми правками.
        dao.deleteFinishedByMeal(mealId)
        val job = RefinementJobEntity(
            id = UUID.randomUUID().toString(),
            mealId = mealId,
            correction = correction
        )
        dao.upsert(job)

        enqueue<MealRefinementWorker>(context, job.id)
        return job.id
    }

    /** Повтор неудавшегося уточнения по кнопке «Повторить» на карточке сбоя. */
    fun retryRefinement(context: Context, jobId: String) {
        enqueue<MealRefinementWorker>(context, jobId)
    }

    /**
     * Фоновая задача ИИ-инструмента «Ещё» (ideas/fridge/menu/grocery/water/habit).
     * inputJson — параметры, замороженные экраном в момент запуска (фото к этому
     * моменту уже скопированы в filesDir, в JSON кладутся их абсолютные пути).
     */
    suspend fun enqueueTool(context: Context, kind: String, inputJson: String): String {
        val db = NutriLensDatabase.getInstance(context)
        val dao = db.toolJobDao()
        // Готовые/неудавшиеся задачи этого инструмента больше не нужны —
        // новая задача стартует с чистым экраном и свежим результатом.
        dao.deleteFinishedByKind(kind)
        val jobRepo = ToolJobRepository(dao)
        val job = jobRepo.createJob(kind, inputJson)
        enqueue<ToolJobWorker>(context, job.id)
        return job.id
    }

    /** Повтор неудавшейся задачи инструмента (кнопка «Повторить»). */
    suspend fun retryTool(context: Context, jobId: String) {
        val db = NutriLensDatabase.getInstance(context)
        val repo = ToolJobRepository(db.toolJobDao())
        val queued = db.withTransaction {
            if (repo.byId(jobId)?.status != "FAILED") return@withTransaction false
            repo.requeueForRetry(jobId)
            true
        }
        if (queued) enqueue<ToolJobWorker>(context, jobId)
    }
}
