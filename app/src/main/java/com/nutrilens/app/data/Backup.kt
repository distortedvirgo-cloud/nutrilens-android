package com.nutrilens.app.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.nutrilens.app.bg.ReminderSync
import com.nutrilens.app.data.BackupArchive.copyLimited
import com.nutrilens.app.widget.WidgetUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.UUID

/** Доступ к локальным снимкам, экспорту и импорту сериализован с фоновым воркером. */
internal object Backup {
    private val lock = Mutex()
    private const val KEEP = 3
    const val BEFORE_RESTORE = "NutriLens-before-restore.zip"
    private fun directory(context: Context) = File(context.noBackupFilesDir, "backups").apply { mkdirs() }

    fun localFiles(context: Context): List<File> = directory(context).listFiles().orEmpty()
        .filter { it.isFile && it.extension == "zip" }.sortedByDescending { it.lastModified() }

    private suspend fun snapshot(context: Context, db: NutriLensDatabase): BackupData {
        val chat = File(context.filesDir, ChatStore.FILE_NAME)
        val grocery = File(context.filesDir, GroceryStore.FILE_NAME)
        val history = if (chat.exists()) BackupCodec.json.decodeFromString<List<ChatMessage>>(chat.readText()) else emptyList()
        val shopping = if (grocery.exists()) BackupCodec.json.decodeFromString<GroceryData>(grocery.readText()) else null
        return db.withTransaction {
            BackupData(
                settings = db.settingsDao().get(),
                meals = db.mealDao().allMeals(),
                items = db.mealDao().allItems(),
                images = db.mealDao().allImages(),
                favorites = db.favoriteDao().allList(),
                // В старых версиях можно было ввести ноль. Он не должен блокировать копию всего дневника.
                weights = db.weightDao().all().filter { it.weight > 0 && it.weight.isFinite() },
                water = db.waterDao().all(),
                workouts = db.workoutDao().all(),
                habits = db.habitLogDao().all(),
                measurements = db.bodyMeasurementDao().all(),
                checkIns = db.checkInDao().all(),
                activity = db.dayActivityDao().all(),
                recipes = db.recipeDao().all().map { recipeJson.decodeFromString<Recipe>(it.json) },
                chat = history,
                grocery = shopping
            )
        }
    }

    /** Публикуем только закрытый архив. Сбой записи не затрагивает ни одну готовую копию. */
    private fun saveLocal(context: Context, data: BackupData, beforeRestore: Boolean = false): File {
        val dir = directory(context)
        val temp = File.createTempFile("writing-", ".part", dir)
        try {
            BackupArchive.write(data.checked(), context.filesDir, temp.outputStream())
            val archive = File(dir, if (beforeRestore) BEFORE_RESTORE else "NutriLens-${System.currentTimeMillis()}.zip")
            check(temp.renameTo(archive)) { "Не удалось сохранить резервную копию" }
            localFiles(context).filter { it.name != BEFORE_RESTORE }.drop(KEEP).forEach { it.delete() }
            return archive
        } finally {
            temp.delete()
        }
    }

    suspend fun createLocal(context: Context): File = withContext(Dispatchers.IO) {
        lock.withLock {
            saveLocal(context, snapshot(context, NutriLensDatabase.getInstance(context)))
        }
    }

    suspend fun export(context: Context, uri: Uri, withPhotos: Boolean) = withContext(Dispatchers.IO) {
        lock.withLock {
            val data = snapshot(context, NutriLensDatabase.getInstance(context)).checked()
            val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("Нет доступа к файлу")
            output.use {
                if (withPhotos) BackupArchive.write(data, context.filesDir, it)
                else {
                    val portable = data.mapFiles { null }.copy(images = null)
                    it.write(BackupCodec.encode(portable).toByteArray())
                }
            }
        }
    }

    class Preview(val data: BackupData, val staging: File) {
        val summary: String get() = buildString {
            append("В копии ${data.meals.size} записей еды, ${data.images.orEmpty().count { it.kind == "FULL" }} фото блюд, ")
            append("${data.weights.size} взвешиваний и ${data.checkIns.orEmpty().size} чек-инов. ")
            append("Дневник и настройки будут заменены, рецепты добавятся к книге. ")
            append("Перед заменой сохраним текущие данные на устройстве.")
        }
    }

    suspend fun prepare(context: Context, uri: Uri): Preview = withContext(Dispatchers.IO) {
        val temp = File.createTempFile("incoming-", ".tmp", context.cacheDir)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: error("Нет доступа к файлу")
            input.use { stream ->
                temp.outputStream().use { stream.copyLimited(it, context.cacheDir.usableSpace - 16L * 1024 * 1024) }
            }
            prepare(context, temp)
        } finally {
            temp.delete()
        }
    }

    suspend fun prepare(context: Context, file: File): Preview = withContext(Dispatchers.IO) {
        lock.withLock {
            val staging = File(context.filesDir, "photos/restore-${UUID.randomUUID()}")
            check(staging.mkdirs()) { "Нет места для восстановления" }
            try {
                Preview(BackupArchive.read(file, staging), staging)
            } catch (e: Exception) {
                staging.deleteRecursively()
                throw IllegalArgumentException("Некорректная или неполная копия NutriLens. Проверьте файл и свободное место.", e)
            }
        }
    }

    /** Сначала готовим файлы рядом с конечными. При ошибке транзакции возвращаем старые версии. */
    private class Replacement(private val target: File, private val folder: File) {
        private val old = File(folder, "${target.name}.old")
        private val fresh = File(folder, "${target.name}.new")
        private var installed = false

        fun stage(content: String?) {
            if (content != null) fresh.writeText(content)
        }

        fun install() {
            if (target.exists()) check(target.renameTo(old))
            if (fresh.exists()) check(fresh.renameTo(target))
            installed = true
        }

        fun rollback() {
            if (installed) target.delete()
            if (old.exists()) check(old.renameTo(target))
        }

        fun finish() { old.delete() }
    }

    private suspend fun requireIdle(db: NutriLensDatabase) {
        check(db.analysisJobDao().active().isEmpty() && db.refinementJobDao().active().isEmpty() &&
            db.toolJobDao().active().isEmpty()) { "Дождитесь завершения анализа и повторите импорт" }
    }

    suspend fun restore(context: Context, preview: Preview) = withContext(Dispatchers.IO + NonCancellable) {
        lock.withLock {
            val db = NutriLensDatabase.getInstance(context)
            val data = preview.data
            val files = mutableListOf<Replacement>()
            val obsolete = mutableListOf<String>()
            try {
                requireIdle(db)
                val previous = snapshot(context, db)
                data.chat?.let {
                    val chat = Replacement(File(context.filesDir, ChatStore.FILE_NAME), preview.staging)
                    chat.stage(BackupCodec.json.encodeToString(it))
                    files += chat
                    obsolete += previous.chat.orEmpty().flatMap { message -> message.imagePaths }
                }
                if (data.grocery != null || data.source == "nutrilens-android") {
                    val grocery = Replacement(File(context.filesDir, GroceryStore.FILE_NAME), preview.staging)
                    grocery.stage(data.grocery?.let { BackupCodec.json.encodeToString(it) })
                    files += grocery
                }
                saveLocal(context, previous, beforeRestore = true)
                db.withTransaction {
                    requireIdle(db)
                    // Пока писался большой архив, виджет или фоновая задача могли внести правку.
                    // При несовпадении снимков старые данные остаются на месте.
                    check(snapshot(context, db) == previous) { "Данные изменились во время копирования. Повторите импорт." }
                    for (paths in db.analysisJobDao().failedPhotoPaths()) {
                        val entries = runCatching { BackupCodec.json.decodeFromString<List<String>>(paths) }.getOrNull()
                        entries.orEmpty().forEach { obsolete += it.split('|') }
                    }
                    val mealIds = data.meals.map { it.id }.toSet()
                    val images = data.images ?: previous.images.orEmpty().filter { it.mealId in mealIds }
                    val items = data.items ?: previous.items.orEmpty().filter { it.mealId in mealIds }
                    obsolete += previous.images.orEmpty().map { it.path } - images.map { it.path }.toSet()
                    db.analysisJobDao().clearForRestore()
                    db.refinementJobDao().clearForRestore()
                    db.toolJobDao().clearForRestore()
                    val current = db.settingsDao().get() ?: SettingsEntity()
                    db.settingsDao().upsert((data.settings ?: SettingsEntity()).copy(
                        apiKey = current.apiKey, nanoApiKey = current.nanoApiKey,
                        nanoApiEndpoint = current.nanoApiEndpoint, updateRepo = current.updateRepo
                    ))
                    db.mealDao().deleteAllImages()
                    db.mealDao().deleteAllItems()
                    db.mealDao().deleteAll()
                    data.meals.forEach { db.mealDao().insertMeal(it) }
                    db.mealDao().insertItems(items)
                    db.mealDao().insertImages(images)
                    db.favoriteDao().deleteAll()
                    data.favorites.forEach { db.favoriteDao().upsert(it) }
                    db.weightDao().deleteAll()
                    data.weights.forEach { db.weightDao().upsert(it) }
                    db.waterDao().deleteAll()
                    data.water.forEach { db.waterDao().upsert(it) }
                    db.workoutDao().deleteAll()
                    data.workouts.forEach { db.workoutDao().upsert(it) }
                    db.habitLogDao().deleteAll()
                    data.habits.forEach { db.habitLogDao().insert(it) }
                    data.measurements?.let { rows ->
                        db.bodyMeasurementDao().deleteAll()
                        rows.forEach { db.bodyMeasurementDao().upsert(it) }
                    }
                    data.checkIns?.let { rows ->
                        db.checkInDao().deleteAll()
                        rows.forEach { db.checkInDao().upsert(it) }
                    }
                    data.activity?.let { rows ->
                        db.dayActivityDao().deleteAll()
                        rows.forEach { db.dayActivityDao().upsert(it) }
                    }
                    data.recipes.forEach { recipe ->
                        db.recipeDao().upsert(RecipeEntity(recipe.id, recipeJson.encodeToString(recipe), recipe.createdAt, recipe.favorite))
                    }
                    files.forEach { it.install() }
                }
            } catch (e: Exception) {
                files.asReversed().forEach { it.rollback() }
                preview.staging.deleteRecursively()
                throw e
            }
            files.forEach { it.finish() }
            preview.staging.delete() // Удаляет только пустую папку.
            val mediaDirs = listOf("photos", "chat_images").map { File(context.filesDir, it).canonicalFile }
            obsolete.forEach { path ->
                runCatching {
                    val file = File(path).canonicalFile
                    if (file.isFile && mediaDirs.any { file.toPath().startsWith(it.toPath()) }) file.delete()
                }
            }
            DataEvents.notifyChanged()
            // База уже восстановлена. Временный сбой системного сервиса не отменяет импорт.
            runCatching { WidgetUpdater.refresh(context) }
            runCatching { ReminderSync.sync(context) }
        }
    }
}
