package com.nutrilens.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import java.time.LocalDate
import java.time.LocalTime

/** Снимок пользовательских данных. Секреты и адреса серверов всегда остаются локальными. */
@Serializable
internal data class BackupData(
    val source: String = "nutrilens-android",
    val version: Int = 1,
    val settings: SettingsEntity?,
    val meals: List<MealEntity>,
    val favorites: List<FavoriteEntity>,
    val weights: List<WeightEntity>,
    val water: List<WaterEntity>,
    val workouts: List<WorkoutEntity>,
    val habits: List<HabitLogEntity>,
    @SerialName("meal_items") val items: List<MealItemEntity>? = null,
    @SerialName("meal_images") val images: List<MealImageEntity>? = null,
    @SerialName("body_measurements") val measurements: List<BodyMeasurementEntity>? = null,
    @SerialName("check_ins") val checkIns: List<CheckInEntity>? = null,
    @SerialName("day_activity") val activity: List<DayActivityEntity>? = null,
    @SerialName("chat_history") val chat: List<ChatMessage>? = null,
    val grocery: GroceryData? = null,
    val recipes: List<Recipe> = emptyList()
) {
    fun checked(): BackupData {
        require(version == 1 && source in setOf("nutrilens-android", "nutrilens-web"))
        settings?.let { s ->
            require(s.id == 1 && s.dailyGoal > 0 && s.checkInWeekday in 1..7)
            listOf(s.breakfastTime, s.lunchTime, s.dinnerTime).forEach { LocalTime.parse(it) }
            listOfNotNull(s.planDate, s.lastCheckInDate, s.fatBurnStartDate).forEach { LocalDate.parse(it) }
        }
        fun checkDates(dates: List<String>) {
            require(dates.distinct().size == dates.size)
            dates.forEach { LocalDate.parse(it) }
        }
        checkDates(weights.map { it.date })
        checkDates(water.map { it.date })
        checkDates(workouts.map { it.date })
        checkDates(measurements.orEmpty().map { it.date })
        checkDates(checkIns.orEmpty().map { it.date })
        checkDates(activity.orEmpty().map { it.date })
        habits.forEach { LocalDate.parse(it.date) }
        require(meals.all { it.calories >= 0 && it.protein >= 0 && it.fat >= 0 && it.carbs >= 0 })
        require(weights.all { it.weight > 0 } && water.all { it.ml >= 0 })
        val mealIds = meals.map { it.id }.toSet()
        require(mealIds.size == meals.size && mealIds.none { it.isBlank() })
        meals.forEach {
            LocalDate.parse(it.date)
            LocalTime.parse(it.time)
        }
        require(items.orEmpty().all { it.mealId in mealIds })
        require(images.orEmpty().all { it.mealId in mealIds && it.kind in setOf("FULL", "THUMB") })
        require(items.orEmpty().distinctBy { it.id }.size == items.orEmpty().size)
        require(images.orEmpty().distinctBy { it.id }.size == images.orEmpty().size)
        require(favorites.distinctBy { it.id }.size == favorites.size)
        require(recipes.all { it.id.isNotBlank() && it.title.isNotBlank() && it.servings > 0 })
        return this
    }

    /** Заменяем все ссылки на локальные файлы за один проход. */
    fun mapFiles(transform: (String) -> String?): BackupData = copy(
        images = images?.mapNotNull { image -> transform(image.path)?.let { image.copy(path = it) } },
        chat = chat?.map { it.copy(imagePaths = it.imagePaths.mapNotNull(transform)) },
        recipes = recipes.map { recipe ->
            val cover = recipe.cover
            when {
                cover == null -> recipe
                cover.startsWith("file:") -> recipe.copy(cover = transform(cover.removePrefix("file:"))?.let { "file:$it" })
                cover.startsWith("https://") || cover.startsWith("http://") -> recipe
                else -> recipe.copy(cover = null)
            }
        }
    )
}

internal object BackupCodec {
    val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val optionalArrays = setOf("chat_history", "meal_items", "meal_images", "check_ins", "day_activity", "body_measurements")
    private val privateSettings = setOf("apiKey", "nanoApiKey", "nanoApiEndpoint", "updateRepo")

    fun encode(snapshot: BackupData): String {
        val fields = json.encodeToJsonElement(snapshot).jsonObject.toMutableMap()
        for (name in optionalArrays) if (fields[name] == JsonNull) fields.remove(name)
        val root = JsonObject(fields)
        val settings = root["settings"] as? JsonObject ?: return root.toString()
        return JsonObject(root + ("settings" to JsonObject(settings - privateSettings))).toString()
    }

    fun decode(text: String, inlinePhoto: (String) -> String = { error("Для фото нужен архив") }): BackupData {
        val root = json.parseToJsonElement(text).jsonObject
        require(root["version"] == null || root["version"] == JsonPrimitive(1)) {
            "Версия резервной копии не поддерживается"
        }
        val normalized = WebBackupImport.normalize(root, inlinePhoto).toMutableMap()
        val settings = normalized["settings"] as? JsonObject
        if (settings != null) normalized["settings"] = JsonObject(settings - privateSettings)
        for (name in optionalArrays) {
            require(name !in normalized || normalized[name] is JsonArray)
        }
        return json.decodeFromJsonElement<BackupData>(JsonObject(normalized)).checked()
    }
}
