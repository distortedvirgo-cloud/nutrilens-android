package com.nutrilens.app.ai

import android.util.Base64
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Клиент Gemini REST API для анализа фото еды. Порт веб-версии
 * (src/utils/ai.ts, функция analyzeMealImage).
 *
 * Запрос идёт на gemini-3.1-flash-lite через generateContent, тело собирается
 * через kotlinx.serialization (buildJsonObject), ответ парсится в
 * [MealAnalysisResult].
 */
class GeminiApi(private val apiKey: String) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    /** Диагностика для настроек: GET списка моделей, возвращает отчёт без выброса исключений. */
    suspend fun checkConnection(): String {
        if (apiKey.isBlank()) return "Ключ Gemini не задан"
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models")
            .addHeader("x-goog-api-key", apiKey)
            .get()
            .build()
        val t0 = System.currentTimeMillis()
        return try {
            val body = execute(request)
            val count = runCatching {
                Json.parseToJsonElement(body).jsonObject["models"]?.jsonArray?.size
            }.getOrNull()
            "1) Список моделей: OK за ${((System.currentTimeMillis() - t0) / 100) / 10.0} с" +
                (count?.let { ", доступно моделей: $it" } ?: "")
        } catch (e: Exception) {
            "1) Список моделей: СБОЙ — ${e.message?.take(160)}"
        }
    }

    /**
     * Анализирует фото еды: собирает промпт + inline-изображения, шлёт запрос
     * Gemini и применяет фикс дрейфа КБЖУ (сумма items надёжнее итоговых полей).
     */
    suspend fun analyzeMeal(
        imagesJpeg: List<ByteArray>,
        userContext: String,
        userNote: String,
        recentMealsContext: String = "",
        currentResultContext: String = ""
    ): MealAnalysisResult {
        val prompt = buildMealAnalysisPrompt(
            userContext,
            userNote,
            recentMealsContext = recentMealsContext,
            photoCount = imagesJpeg.size,
            currentResultContext = currentResultContext
        )
        val bodyJson = buildRequestBodyJson(prompt, imagesJpeg)

        // Лимиты бесплатного тира (минутный/суточный) обрабатывает общий транспорт.
        val responseBody = GeminiTransport.generate(apiKey, bodyJson)

        // Текст ответа: склеиваем все parts из content кандидата 0.
        val text = parseResponseBody(responseBody)
        val jsonText = stripJsonFence(text)

        val result = try {
            mealJson.decodeFromString<MealAnalysisResult>(jsonText)
        } catch (e: Exception) {
            throw RuntimeException(
                "Ошибка парсинга: ${e.message}. Ответ: ${text.take(300)}",
                e
            )
        }

        return finalizeMeal(result)
    }

    private suspend fun execute(request: Request): String {
        val (status, body) = client.newCall(request).awaitBody()
        if (status !in 200..299) throw RuntimeException(GeminiTransport.friendlyError(status, body))
        return body
    }

    /** Достаёт текст из candidates[0].content.parts[].text. Пусто — ошибка «Пустой ответ модели». */
    private fun parseResponseBody(body: String): String {
        val response = mealJson.decodeFromString<GeminiResponse>(body)
        val text = response.candidates
            ?.firstOrNull()
            ?.content
            ?.parts
            ?.mapNotNull { it.text }
            ?.joinToString(separator = "")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: throw RuntimeException("Пустой ответ модели")
        return text
    }

    /** Собирает JSON-тело запроса generateContent (промпт + inline_data на каждое фото). */
    private fun buildRequestBodyJson(prompt: String, imagesJpeg: List<ByteArray>): String {
        return buildJsonObject {
            putJsonArray("contents") {
                addJsonObject {
                    putJsonArray("parts") {
                        // Текст промпта первым.
                        addJsonObject {
                            put("text", prompt)
                        }
                        // Каждое фото — inline_data с base64 (NO_WRAP).
                        imagesJpeg.forEach { bytes ->
                            addJsonObject {
                                putJsonObject("inline_data") {
                                    put("mime_type", "image/jpeg")
                                    put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
                                }
                            }
                        }
                    }
                }
            }
            putJsonObject("generationConfig") {
                put("responseMimeType", "application/json")
                putJsonObject("responseSchema") {
                    put("type", "OBJECT")
                    putJsonObject("properties") {
                        put("name", buildJsonObject { put("type", "STRING") })
                        put("calories", buildJsonObject { put("type", "NUMBER") })
                        put("protein", buildJsonObject { put("type", "NUMBER") })
                        put("fat", buildJsonObject { put("type", "NUMBER") })
                        put("carbs", buildJsonObject { put("type", "NUMBER") })
                        put("aiThoughts", buildJsonObject { put("type", "STRING") })
                        put("reasoning", buildJsonObject { put("type", "STRING") })
                        put("confidence_score", buildJsonObject { put("type", "NUMBER") })
                        put("health_score", buildJsonObject { put("type", "NUMBER") })
                        put("health_note", buildJsonObject { put("type", "STRING") })
                        putJsonObject("items") {
                            put("type", "ARRAY")
                            putJsonObject("items") {
                                put("type", "OBJECT")
                                putJsonObject("properties") {
                                    put("name", buildJsonObject { put("type", "STRING") })
                                    put("estimated_weight_g", buildJsonObject { put("type", "NUMBER") })
                                    put("portion_basis", buildJsonObject { put("type", "STRING") })
                                    put("calorie_density", buildJsonObject { put("type", "NUMBER") })
                                    put("calories", buildJsonObject { put("type", "NUMBER") })
                                    put("protein", buildJsonObject { put("type", "NUMBER") })
                                    put("fat", buildJsonObject { put("type", "NUMBER") })
                                    put("carbs", buildJsonObject { put("type", "NUMBER") })
                                    put("breakdown", buildJsonObject { put("type", "STRING") })
                                }
                                // Порядок генерации: сначала чем оценён вес и расчёт, потом числа.
                                put(
                                    "propertyOrdering",
                                    buildJsonArray {
                                        add("name"); add("portion_basis"); add("estimated_weight_g")
                                        add("calorie_density"); add("breakdown")
                                        add("calories"); add("protein"); add("fat"); add("carbs")
                                    }
                                )
                                put(
                                    "required",
                                    buildJsonArray {
                                        add("name")
                                        add("estimated_weight_g")
                                        add("portion_basis")
                                        add("calorie_density")
                                        add("calories")
                                        add("protein")
                                        add("fat")
                                        add("carbs")
                                        add("breakdown")
                                    }
                                )
                            }
                        }
                    }
                    // Без propertyOrdering Gemini пишет поля по алфавиту: итоговые калории
                    // раньше продуктов, а reasoning — в самом конце, когда числа уже названы.
                    // Рассуждение и продукты первыми — модель считает, а не подгоняет.
                    put(
                        "propertyOrdering",
                        buildJsonArray {
                            add("reasoning"); add("items"); add("name")
                            add("calories"); add("protein"); add("fat"); add("carbs")
                            add("aiThoughts"); add("confidence_score"); add("health_score"); add("health_note")
                        }
                    )
                    put(
                        "required",
                        buildJsonArray {
                            add("name")
                            add("calories")
                            add("protein")
                            add("fat")
                            add("carbs")
                            add("aiThoughts")
                            add("reasoning")
                            add("confidence_score")
                            add("items")
                        }
                    )
                }
            }
            putJsonArray("safetySettings") {
                addJsonObject {
                    put("category", "HARM_CATEGORY_HATE_SPEECH")
                    put("threshold", "BLOCK_NONE")
                }
                addJsonObject {
                    put("category", "HARM_CATEGORY_SEXUALLY_EXPLICIT")
                    put("threshold", "BLOCK_NONE")
                }
                addJsonObject {
                    put("category", "HARM_CATEGORY_DANGEROUS_CONTENT")
                    put("threshold", "BLOCK_NONE")
                }
                addJsonObject {
                    put("category", "HARM_CATEGORY_HARASSMENT")
                    put("threshold", "BLOCK_NONE")
                }
            }
        }.toString()
    }

}

/** Срезает обёртку ```json ... ``` если модель её добавила. */
internal fun stripJsonFence(text: String): String {
    val trimmed = text.trim()
    if (trimmed.startsWith("```")) {
        val firstNewline = trimmed.indexOf('\n')
        val lastFence = trimmed.lastIndexOf("```")
        if (firstNewline > 0 && lastFence > firstNewline) {
            return trimmed.substring(firstNewline + 1, lastFence).trim()
        }
    }
    return trimmed
}

/**
 * Фикс дрейфа (как в веб-версии): если сумма КБЖУ по items существенно
 * расходится с итоговыми полями верхнего уровня — верим сумме items.
 */
internal fun fixMealDrift(
    result: MealAnalysisResult,
    items: List<AnalyzedItemResult>
): MealAnalysisResult {
    if (items.isEmpty()) return result.copy(items = items)
    // Сумма частичного состава не должна вытеснять готовый итог модели.
    val sumCalories = items.sumOf { it.calories }
    val complete = result.items.all {
        it.calories >= 0.0 || (it.weightG > 0.0 && it.calorieDensity > 0.0) ||
            (it.protein >= 0.0 && it.fat >= 0.0 && it.carbs >= 0.0)
    }
    val drift = complete && sumCalories > 0.0 &&
        abs(sumCalories - result.calories) > maxOf(30.0, result.calories * 0.10)
    fun macro(total: Double, value: (AnalyzedItemResult) -> Double): Double {
        if (total <= 0.0 || (drift && result.items.all { value(it) >= 0.0 })) return items.sumOf(value)
        return total
    }

    return result.copy(
        items = items,
        calories = if (result.calories <= 0.0 || drift) sumCalories else result.calories,
        protein = macro(result.protein) { it.protein },
        fat = macro(result.fat) { it.fat },
        carbs = macro(result.carbs) { it.carbs }
    )
}