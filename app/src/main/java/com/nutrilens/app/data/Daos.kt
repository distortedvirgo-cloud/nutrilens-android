package com.nutrilens.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class DailyNutrition(
    val date: String,
    val calories: Double,
    val protein: Double,
    val fat: Double,
    val carbs: Double,
    val goal: Double?
)

data class DatedMealName(val date: String, val name: String)

@Dao
abstract class MealDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertMeal(meal: MealEntity)

    @Update
    abstract suspend fun updateMeal(meal: MealEntity)

    @Transaction
    open suspend fun addWithRelated(meal: MealEntity, images: List<MealImageEntity>, items: List<MealItemEntity>) {
        insertMeal(meal)
        if (images.isNotEmpty()) insertImages(images)
        if (items.isNotEmpty()) insertItems(items)
    }

    @Transaction
    @Query("SELECT * FROM meals WHERE date = :date ORDER BY time")
    abstract fun mealsWithImages(date: String): Flow<List<MealWithImages>>

    @Query("SELECT * FROM meals WHERE date = :date ORDER BY time")
    abstract fun mealsByDate(date: String): Flow<List<MealEntity>>

    @Query("SELECT * FROM meals WHERE date BETWEEN :start AND :end ORDER BY date, time")
    abstract suspend fun mealsBetween(start: String, end: String): List<MealEntity>

    @Query("""
        SELECT m.date, SUM(m.calories) AS calories, SUM(m.protein) AS protein,
               SUM(m.fat) AS fat, SUM(m.carbs) AS carbs,
               (SELECT firstMeal.dailyGoalSnapshot FROM meals AS firstMeal
                WHERE firstMeal.date = m.date AND firstMeal.dailyGoalSnapshot > 0
                ORDER BY firstMeal.time, firstMeal.createdAt, firstMeal.id LIMIT 1) AS goal
        FROM meals AS m WHERE m.date BETWEEN :start AND :end GROUP BY m.date ORDER BY m.date
    """)
    abstract suspend fun dailyNutrition(start: String, end: String): List<DailyNutrition>

    @Query("SELECT date, name FROM meals WHERE date IN (:dates) ORDER BY date, time")
    abstract suspend fun namesForDays(dates: List<String>): List<DatedMealName>

    @Query("SELECT * FROM meals ORDER BY date DESC, time DESC LIMIT :limit")
    abstract suspend fun recentMeals(limit: Int): List<MealEntity>

    @Query("SELECT DISTINCT date FROM meals")
    abstract suspend fun allDates(): List<String>

    @Query("SELECT * FROM meals WHERE id = :id")
    abstract suspend fun mealById(id: String): MealEntity?

    @Query("DELETE FROM meals WHERE id = :id")
    abstract suspend fun deleteMealById(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertImages(images: List<MealImageEntity>)

    @Query("SELECT * FROM meal_images WHERE mealId = :mealId ORDER BY sortIndex")
    abstract suspend fun imagesByMealList(mealId: String): List<MealImageEntity>

    @Query("SELECT mealId FROM meal_images WHERE path = :path LIMIT 1")
    abstract suspend fun mealIdByImagePath(path: String): String?

    @Query("DELETE FROM meal_images WHERE mealId = :mealId")
    abstract suspend fun deleteImagesByMeal(mealId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertItems(items: List<MealItemEntity>)

    @Query("SELECT * FROM meal_items WHERE mealId = :mealId")
    abstract suspend fun itemsByMeal(mealId: String): List<MealItemEntity>

    @Query("DELETE FROM meal_items WHERE mealId = :mealId")
    abstract suspend fun deleteItemsByMeal(mealId: String)

    @Query("SELECT * FROM meal_images WHERE mealId IN (SELECT id FROM meals)")
    abstract suspend fun allImages(): List<MealImageEntity>

    @Query("SELECT * FROM meal_items WHERE mealId IN (SELECT id FROM meals)")
    abstract suspend fun allItems(): List<MealItemEntity>

    @Query("SELECT * FROM meals")
    abstract suspend fun allMeals(): List<MealEntity>

    /** Сколько приёмов пищи записано после момента [since] (epoch millis). */
    @Query("SELECT COUNT(*) FROM meals WHERE createdAt >= :since")
    abstract suspend fun countSince(since: Long): Int

    @Query("DELETE FROM meals")
    abstract suspend fun deleteAll()

    @Query("DELETE FROM meal_images")
    abstract suspend fun deleteAllImages()

    @Query("DELETE FROM meal_items")
    abstract suspend fun deleteAllItems()

    @Transaction
    open suspend fun deleteMealWithRelated(mealId: String) {
        deleteItemsByMeal(mealId)
        deleteImagesByMeal(mealId)
        deleteMealById(mealId)
    }
}

@Dao
interface WeightDao {
    @Query("SELECT * FROM weights WHERE date <= :date ORDER BY date DESC LIMIT 1")
    suspend fun latestOnOrBefore(date: String): WeightEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(weight: WeightEntity)

    @Query("SELECT * FROM weights ORDER BY date DESC LIMIT 1")
    suspend fun latest(): WeightEntity?

    @Query("SELECT * FROM weights WHERE date >= :since ORDER BY date")
    suspend fun since(since: String): List<WeightEntity>

    @Query("SELECT * FROM weights ORDER BY date")
    suspend fun all(): List<WeightEntity>

    @Query("DELETE FROM weights")
    suspend fun deleteAll()
}

@Dao
interface WaterDao {
    @Transaction
    suspend fun add(date: String, deltaMl: Int) {
        val current = byDate(date)?.ml ?: 0
        upsert(WaterEntity(date, maxOf(0, current + deltaMl)))
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(water: WaterEntity)

    @Query("SELECT * FROM water WHERE date = :date")
    suspend fun byDate(date: String): WaterEntity?

    @Query("SELECT * FROM water WHERE date BETWEEN :start AND :end")
    suspend fun between(start: String, end: String): List<WaterEntity>

    @Query("SELECT * FROM water")
    suspend fun all(): List<WaterEntity>

    @Query("DELETE FROM water")
    suspend fun deleteAll()
}

@Dao
interface WorkoutDao {
    @Query("DELETE FROM workouts WHERE fromTrainingImport = 1")
    suspend fun deleteImported()

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(workout: WorkoutEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(workout: WorkoutEntity)

    @Query("SELECT * FROM workouts WHERE date = :date")
    suspend fun byDate(date: String): WorkoutEntity?

    @Query("SELECT * FROM workouts")
    suspend fun all(): List<WorkoutEntity>

    @Query("SELECT * FROM workouts WHERE date BETWEEN :start AND :end")
    suspend fun between(start: String, end: String): List<WorkoutEntity>

    @Query("DELETE FROM workouts")
    suspend fun deleteAll()
}

@Dao
interface HabitLogDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(habitLog: HabitLogEntity)

    @Query("DELETE FROM habits_log WHERE date = :date AND habitId = :habitId")
    suspend fun deleteByDateAndHabit(date: String, habitId: String)

    @Query("SELECT * FROM habits_log WHERE date = :date")
    fun byDate(date: String): Flow<List<HabitLogEntity>>

    @Query("SELECT * FROM habits_log")
    suspend fun all(): List<HabitLogEntity>

    @Query("DELETE FROM habits_log")
    suspend fun deleteAll()
}

@Dao
interface FavoriteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(favorite: FavoriteEntity)

    @Query("SELECT * FROM favorites ORDER BY name")
    fun all(): Flow<List<FavoriteEntity>>

    @Query("DELETE FROM favorites WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT * FROM favorites ORDER BY rowid DESC")
    suspend fun allList(): List<FavoriteEntity>

    @Query("DELETE FROM favorites")
    suspend fun deleteAll()
}

@Dao
interface SettingsDao {
    @Transaction
    suspend fun modify(transform: (SettingsEntity) -> SettingsEntity) {
        val current = get()
        val updated = transform(current ?: SettingsEntity())
        if (updated != current) upsert(updated)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(settings: SettingsEntity)

    @Query("SELECT * FROM settings WHERE id = 1")
    suspend fun get(): SettingsEntity?

    @Query("SELECT * FROM settings WHERE id = 1")
    fun observe(): Flow<SettingsEntity?>

    @Query("DELETE FROM settings")
    suspend fun deleteAll()
}

@Dao
interface AnalysisJobDao {
    @Query("SELECT photoPaths FROM analysis_jobs WHERE status = 'FAILED'")
    suspend fun failedPhotoPaths(): List<String>

    @Query("DELETE FROM analysis_jobs")
    suspend fun clearForRestore()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(job: AnalysisJobEntity)

    @Query("SELECT * FROM analysis_jobs WHERE status = 'QUEUED' OR status = 'RUNNING' ORDER BY createdAt ASC")
    suspend fun active(): List<AnalysisJobEntity>

    @Query("SELECT * FROM analysis_jobs WHERE status = 'QUEUED' OR status = 'RUNNING' ORDER BY createdAt ASC")
    fun observeActive(): Flow<List<AnalysisJobEntity>>

    @Query("SELECT * FROM analysis_jobs WHERE status = 'FAILED' ORDER BY createdAt DESC")
    fun observeFailed(): Flow<List<AnalysisJobEntity>>

    @Query("SELECT * FROM analysis_jobs WHERE id = :id")
    suspend fun byId(id: String): AnalysisJobEntity?

    @Query("DELETE FROM analysis_jobs WHERE id = :id")
    suspend fun deleteById(id: String)

    /** Синхронно на потоке OkHttp перед первой отправкой. */
    @Query("UPDATE analysis_jobs SET status = 'RUNNING' WHERE id = :id AND status = 'QUEUED'")
    fun claimFirstPost(id: String): Int

    @Query("UPDATE analysis_jobs SET status = :status, mealId = :mealId, error = :error WHERE id = :id AND status = :expected")
    suspend fun setStatus(id: String, status: String, mealId: String?, error: String?, expected: String): Int
}

@Dao
interface RefinementJobDao {
    @Query("DELETE FROM refinement_jobs")
    suspend fun clearForRestore()

    @Query("SELECT * FROM refinement_jobs WHERE status IN ('QUEUED','RUNNING') ORDER BY createdAt")
    suspend fun active(): List<RefinementJobEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(job: RefinementJobEntity)

    @Query("SELECT * FROM refinement_jobs WHERE id = :id")
    suspend fun byId(id: String): RefinementJobEntity?

    @Query("SELECT * FROM refinement_jobs WHERE status IN ('QUEUED','RUNNING') ORDER BY createdAt")
    fun observeActive(): Flow<List<RefinementJobEntity>>

    @Query("SELECT * FROM refinement_jobs WHERE status = 'FAILED' ORDER BY createdAt DESC")
    fun observeFailed(): Flow<List<RefinementJobEntity>>

    @Query("UPDATE refinement_jobs SET status = 'RUNNING' WHERE id = :id AND status = 'QUEUED'")
    fun claimFirstPost(id: String): Int

    // При ручном изменении блюда прерываем любое активное уточнение. Воркер проверяет точный статус.
    @Query("""UPDATE refinement_jobs SET status = :status, error = :error WHERE id = :id
        AND (status = :expected OR (:expected IS NULL AND status IN ('QUEUED','RUNNING')))""")
    suspend fun setStatus(id: String, status: String, error: String?, expected: String? = null): Int

    /** Убираем завершённые задачи этого блюда — новая правка стартует с чистой очередью. */
    @Query("DELETE FROM refinement_jobs WHERE mealId = :mealId AND status IN ('DONE','FAILED')")
    suspend fun deleteFinishedByMeal(mealId: String)

    @Query("DELETE FROM refinement_jobs WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ToolJobDao {
    @Query("DELETE FROM tool_jobs")
    suspend fun clearForRestore()

    @Query("SELECT * FROM tool_jobs WHERE status IN ('QUEUED','RUNNING') ORDER BY createdAt")
    suspend fun active(): List<ToolJobEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(job: ToolJobEntity)

    @Query("SELECT * FROM tool_jobs WHERE id = :id")
    suspend fun byId(id: String): ToolJobEntity?

    @Query("SELECT * FROM tool_jobs WHERE kind = :kind AND status IN ('QUEUED','RUNNING') ORDER BY createdAt")
    fun observeActive(kind: String): Flow<List<ToolJobEntity>>

    @Query("SELECT * FROM tool_jobs WHERE kind = :kind AND status = 'FAILED' ORDER BY createdAt DESC")
    fun observeFailed(kind: String): Flow<List<ToolJobEntity>>

    /** Последний готовый результат этого инструмента — им живёт экран. */
    @Query("SELECT * FROM tool_jobs WHERE kind = :kind AND status = 'DONE' ORDER BY createdAt DESC LIMIT 1")
    fun observeLastDone(kind: String): Flow<ToolJobEntity?>

    @Query("UPDATE tool_jobs SET status = 'RUNNING' WHERE id = :id AND status = 'QUEUED'")
    fun claimFirstPost(id: String): Int

    // result в схеме NOT NULL: null-аргумент означает «не трогать колонку» (COALESCE),
    // иначе UPDATE роняет воркер SQLiteConstraintException-ом.
    @Query("UPDATE tool_jobs SET status = :status, result = COALESCE(:result, result), error = :error WHERE id = :id AND status = :expected")
    suspend fun setStatus(id: String, status: String, result: String?, error: String?, expected: String): Int

    /** Готовые/неудавшиеся задачи этого инструмента больше не нужны — новая задача стартует с чистым экраном. */
    @Query("DELETE FROM tool_jobs WHERE kind = :kind AND status IN ('DONE','FAILED')")
    suspend fun deleteFinishedByKind(kind: String)

    @Query("DELETE FROM tool_jobs WHERE id = :id")
    suspend fun deleteById(id: String)
}
