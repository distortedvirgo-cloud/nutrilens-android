package com.nutrilens.app.data

import kotlinx.serialization.json.*
import java.util.UUID

/** Преобразование обоих веб-форматов в структуру Android до любых изменений базы. */
internal object WebBackupImport {
    private fun JsonObject.withAliases(vararg aliases: Pair<String, String>): JsonObject {
        val fields = toMutableMap()
        for ((key, alias) in aliases) if (key !in fields) this[alias]?.let { fields[key] = it }
        return JsonObject(fields)
    }

    private fun convertCheckIn(item: JsonElement): JsonObject {
        val checkIn = item.jsonObject.withAliases(
            "weeklyRatePercent" to "ratePerWeek", "muscleSignal" to "signal",
            "signalNote" to "signalText", "nextAction" to "action", "phaseChange" to "phaseTitle"
        )
        return buildJsonObject {
            for ((key, value) in checkIn) put(key, value)
            for (suffix in listOf("Before", "After")) {
                val plan = checkIn["plan$suffix"] as? JsonObject ?: continue
                for (field in listOf("calories", "protein", "fat", "carbs")) {
                    plan[field]?.let { put(field + suffix, it) }
                }
            }
        }
    }

    private fun convertSettings(settings: JsonObject): JsonObject {
        val fields = settings.withAliases("checkInWeekday" to "checkinWeekday").toMutableMap()
        if (fields["sex"] == JsonNull) fields.remove("sex")
        if ("analysisMode" !in settings) {
            val mode = settings["apiMode"] ?: settings["provider"]
            if (mode != null) fields["analysisMode"] = mode
        }
        val program = settings["program"] as? JsonObject
        if (program != null && "fatBurnProgram" !in fields) {
            val android = program.withAliases("current" to "currentPhase", "stayOnMaintenance" to "stayMaintenance")
            val completed = program["completedDate"]?.jsonPrimitive?.contentOrNull != null
            val current = program["currentPhase"]?.jsonPrimitive?.intOrNull ?: 0
            val phase = program["phases"]?.jsonArray?.getOrNull(current)?.jsonObject
            val pausedDays = phase?.get("pausedDays")?.jsonPrimitive?.intOrNull ?: 0
            fields["fatBurnProgram"] = JsonPrimitive(JsonObject(android + mapOf(
                "completed" to JsonPrimitive(completed), "pausedDays" to JsonPrimitive(pausedDays)
            )).toString())
            program["startDate"]?.let { fields["fatBurnStartDate"] = it }
        }
        return JsonObject(fields)
    }

    fun normalize(input: JsonObject, inlinePhoto: (String) -> String): JsonObject {
        val legacy = (input["meals"] as? JsonPrimitive)?.isString == true
        val root = if (legacy) unpack(input, inlinePhoto) else input
        val web = legacy || root["source"] == JsonPrimitive("nutrilens-web") ||
            "checkins" in root || "daily_activity" in root
        if (!web) return root
        val fields = root.withAliases("day_activity" to "daily_activity").toMutableMap()
        val checks = (root["check_ins"] ?: root["checkins"])?.jsonArray
        if (checks != null) fields["check_ins"] = JsonArray(checks.map(::convertCheckIn))
        val settings = root["settings"] as? JsonObject
        if (settings != null) {
            val converted = convertSettings(settings).toMutableMap()
            checks?.maxOfOrNull { it.jsonObject.getValue("date").jsonPrimitive.content }?.let {
                converted.putIfAbsent("lastCheckInDate", JsonPrimitive(it))
            }
            fields["settings"] = JsonObject(converted)
        }
        root["meal_items"]?.let { items ->
            fields["meal_items"] = JsonArray(items.jsonArray.map { element ->
                val item = element.jsonObject
                if ("id" in item) item else JsonObject(item + ("id" to JsonPrimitive(UUID.randomUUID().toString())))
            })
        }
        return JsonObject(fields)
    }

    /** Старый веб-экспорт сохранял JSON-строки из localStorage и вложенные продукты. */
    private fun unpack(input: JsonObject, inlinePhoto: (String) -> String): JsonObject {
        fun field(name: String): JsonElement? {
            val raw = input[name] ?: return null
            return if (raw is JsonPrimitive && raw.isString) Json.parseToJsonElement(raw.content) else raw
        }
        fun JsonObject.withId() = if ("id" in this) this else JsonObject(this + ("id" to JsonPrimitive(UUID.randomUUID().toString())))
        val items = mutableListOf<JsonElement>()
        val photos = mutableListOf<MealImageEntity>()
        val meals = field("meals")!!.jsonArray.map { raw ->
            val meal = raw.jsonObject.withId().withAliases(
                "aiThoughts" to "ai_thoughts", "confidenceScore" to "confidence_score",
                "healthScore" to "health_score", "healthNote" to "health_note"
            )
            val id = meal.getValue("id").jsonPrimitive.content
            for (entry in meal["items"]?.jsonArray.orEmpty()) {
                val item = entry.jsonObject.withId().withAliases(
                    "weightG" to "estimated_weight_g", "portionBasis" to "portion_basis",
                    "calorieDensity" to "calorie_density"
                )
                items += JsonObject(item + ("mealId" to JsonPrimitive(id)))
            }
            val images = meal["images"]?.jsonArray.orEmpty().ifEmpty { listOfNotNull(meal["image"]) }
            images.forEachIndexed { index, image ->
                val encoded = image.jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() } ?: return@forEachIndexed
                photos += MealImageEntity(UUID.randomUUID().toString(), id, inlinePhoto(encoded), "FULL", index)
            }
            meal
        }
        require("settings" in input || "weights" in input || "favorites" in input)
        return buildJsonObject {
            put("source", "nutrilens-web")
            put("settings", field("settings") ?: JsonNull)
            put("meals", JsonArray(meals))
            put("meal_items", JsonArray(items))
            put("meal_images", BackupCodec.json.encodeToJsonElement(photos))
            put("favorites", JsonArray(field("favorites")?.jsonArray.orEmpty().map { it.jsonObject.withId() }))
            put("weights", field("weights") ?: JsonArray(emptyList()))
            for ((key, name) in listOf("water" to "ml", "workouts" to "done")) {
                put(key, JsonArray(field(key)?.jsonObject.orEmpty().map { (date, value) ->
                    buildJsonObject { put("date", date); put(name, value) }
                }))
            }
            put("habits", JsonArray(field("habits_log")?.jsonObject.orEmpty().flatMap { (date, ids) ->
                ids.jsonArray.map { id -> buildJsonObject { put("date", date); put("habitId", id) } }
            }))
            for (key in listOf("recipes", "chat_history", "grocery")) field(key)?.let { put(key, it) }
        }
    }
}
