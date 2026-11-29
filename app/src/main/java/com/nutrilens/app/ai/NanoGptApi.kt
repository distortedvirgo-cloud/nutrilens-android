package com.nutrilens.app.ai

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Клиент NanoGPT (OpenAI-совместимый эндпоинт chat/completions). Порт веб-версии
 * (src/utils/fallback.ts): Bearer-ключ, модели со слагом "google/…", фото как
 * image_url data-URI, JSON-режим через инструкцию в последнем сообщении.
 */
object NanoGptApi {

    /** role: "user" | "assistant" | "system". */
    data class Msg(
        val role: String,
        val text: String,
        val imagesBase64: List<String> = emptyList(),
        /** Видео: https-URL (YouTube — через прямой Gemini-маршрут) или data:video/…;base64. */
        val videoUrls: List<String> = emptyList()
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        // Reasoning-модели и тяжёлые промпты с фото могут думать дольше минуты —
        // читаем ответ до 5 минут, иначе клиент обрывает соединение, пока запрос
        // уже дошёл до провайдера и «висит» там.
        .readTimeout(300, TimeUnit.SECONDS)
        .build()

    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    /** Базовый вызов chat/completions; возвращает текст ассистента. */
    suspend fun complete(
        apiKey: String,
        endpoint: String,
        model: String,
        system: String?,
        messages: List<Msg>,
        jsonMode: Boolean,
        reasoningEffort: String? = null,
        /** Очередь NanoGPT; null — обычная. У flex нет маршрутов для видео: 503 all_fallbacks_failed. */
        serviceTier: String? = defaultNanoServiceTier(model)
    ): String {
        val base = endpoint.ifBlank { "https://nano-gpt.com" }.trimEnd('/')
        val body = buildJsonObject {
            put("model", model)
            // Сервисный тир NanoGPT: flex — дешевле за счёт более неторопливой
            // очереди. Если маршрут не поддерживает flex, повторяем без тира.
            serviceTier?.let { put("service_tier", it) }
            // Ускорение reasoning-моделей: "low" отключает фазу размышлений
            // (замер: 27 с против 40–70 с на полном промпте с фото).
            reasoningEffort?.let { put("reasoning_effort", it) }
            putJsonArray("messages") {
                if (!system.isNullOrBlank()) {
                    addJsonObject {
                        put("role", "system")
                        put("content", system)
                    }
                }
                messages.forEachIndexed { index, msg ->
                    addJsonObject {
                        put("role", msg.role)
                        val text = if (jsonMode && index == messages.lastIndex) {
                            msg.text + "\n\nIMPORTANT: Return ONLY valid JSON without any " +
                                "markdown formatting wrappers like ```json."
                        } else {
                            msg.text
                        }
                        if (msg.imagesBase64.isEmpty() && msg.videoUrls.isEmpty()) {
                            put("content", text)
                        } else {
                            putJsonArray("content") {
                                addJsonObject {
                                    put("type", "text")
                                    put("text", text)
                                }
                                msg.imagesBase64.forEach { b64 ->
                                    addJsonObject {
                                        put("type", "image_url")
                                        putJsonObject("image_url") {
                                            put("url", "data:image/jpeg;base64,$b64")
                                        }
                                    }
                                }
                                msg.videoUrls.forEach { url ->
                                    addJsonObject {
                                        put("type", "video_url")
                                        putJsonObject("video_url") {
                                            put("url", url)
                                            // Видео шлют только рецепты: низкое разрешение кадров ~в 3 раза дешевле.
                                            put("detail", "low")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val t0 = System.currentTimeMillis()
        val responseBody = try {
            withNanoGptTierFallback(
                body,
                fallbackModel = NANO_MODEL_SENIOR_BACKUP.takeIf {
                    model == NANO_MODEL_SENIOR && messages.none { it.videoUrls.isNotEmpty() }
                }
            ) { payload ->
                val request = Request.Builder()
                    .url("$base/api/v1/chat/completions")
                    .addHeader("Authorization", "Bearer $apiKey")
                    .addHeader("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                execute(request)
            }
        } catch (e: Exception) {
            Log.e("NutriChat", "complete $model failed after ${System.currentTimeMillis() - t0}ms", e)
            throw e
        }
        Log.d("NutriChat", "complete $model ok ${System.currentTimeMillis() - t0}ms")
        val root = json.parseToJsonElement(responseBody).jsonObject
        val text = root["choices"]?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("message")?.jsonObject?.get("content")
            ?.jsonPrimitive?.contentOrNull
            // Пустая строка — тоже пустой ответ: reasoning-модели могут унести
            // весь текст в reasoning_content, оставив content пустым.
            ?.takeIf { it.isNotBlank() }
            ?: throw RuntimeException("Пустой ответ NanoGPT")
        return if (jsonMode) stripJsonFence(text) else text
    }

    /** Анализ фото еды через NanoGPT с тем же промптом, что и веб-версия. */
    suspend fun analyzeMeal(
        apiKey: String,
        endpoint: String,
        model: String,
        imagesJpeg: List<ByteArray>,
        userContext: String,
        userNote: String,
        recentMealsContext: String,
        currentResultContext: String = ""
    ): MealAnalysisResult {
        val basePrompt = buildMealAnalysisPrompt(
            userContext,
            userNote,
            recentMealsContext = recentMealsContext,
            photoCount = imagesJpeg.size,
            currentResultContext = currentResultContext
        )

        suspend fun attempt(prompt: String, reasoningEffort: String?): MealAnalysisResult {
            val text = complete(
                apiKey = apiKey,
                endpoint = endpoint,
                model = model,
                system = null,
                messages = listOf(
                    Msg(
                        role = "user",
                        text = prompt,
                        imagesBase64 = imagesJpeg.map { Base64.encodeToString(it, Base64.NO_WRAP) }
                    )
                ),
                jsonMode = true,
                reasoningEffort = reasoningEffort
            )
            return try {
                mealJson.decodeFromString<MealAnalysisResult>(text)
            } catch (e: Exception) {
                throw RuntimeException("Ошибка парсинга NanoGPT: ${e.message}. Ответ: ${text.take(300)}", e)
            }
        }

        val first = attempt(basePrompt, reasoningEffort = "low")
        if (first.items.isNotEmpty() || first.calories > 0.0 || isNoFood(first)) {
            return finalizeMeal(first)
        }

        // Модель отдала разбор только текстом (без items и итогов). Сначала пробуем
        // БЫСТРОЕ структурирование без фото — лёгкий вызов с effort=low укладывается
        // в секунды, тогда как повторный вызов с фото занимает ещё ~30–60 с. Материал
        // для структурирования — рассуждения и сводка первого ответа.
        val salvageMaterial = listOf(first.reasoning, first.aiThoughts)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
        if (salvageMaterial.isNotBlank()) {
            val structPrompt =
                "Готовый расчёт анализатора еды не был структурирован в JSON. Преобразуй его " +
                    "в JSON (фото недоступно, ничего не перевычисляй — используй числа из расчёта): " +
                    "name, calories/protein/fat/carbs (итоги = сумма по блюдам), aiThoughts (кратко), " +
                    "items (по каждому блюду: name, estimated_weight_g, portion_basis, calorie_density, " +
                    "calories, protein, fat, carbs, breakdown), confidence_score (1–10), " +
                    "health_score (0–100), health_note.\n\nРАСЧЁТ:\n$salvageMaterial\n\n" +
                    "ЗАПРОС ПОЛЬЗОВАТЕЛЯ: ${userNote.ifBlank { "только фото" }}"
            val structText = complete(
                apiKey, endpoint, model, null,
                listOf(Msg("user", structPrompt)), jsonMode = true, reasoningEffort = "low"
            )
            val salvage = try {
                mealJson.decodeFromString<MealAnalysisResult>(structText)
            } catch (e: Exception) {
                null
            }
            if (salvage != null && (salvage.items.isNotEmpty() || salvage.calories > 0.0)) {
                return finalizeMeal(salvage)
            }
        }

        // Фолбэк: полный повторный вызов с фото и явной поправкой в промпте.
        val corrective = basePrompt +
            "\n\nВАЖНО (исправление): в прошлом ответе НЕ БЫЛО массива items и итоговых " +
            "calories/protein/fat/carbs. Верни ПОЛНЫЙ JSON: обязательный массив items " +
            "(по каждому блюду: name, estimated_weight_g, portion_basis, calorie_density, " +
            "calories, protein, fat, carbs, breakdown) И итоговые calories/protein/fat/carbs " +
            "на верхнем уровне."
        val second = attempt(corrective, reasoningEffort = null)
        if (second.items.isEmpty() && second.calories <= 0.0) {
            throw RuntimeException(
                "Модель не вернула разбивку по продуктам и итоговые КБЖУ — повторите анализ"
            )
        }
        return finalizeMeal(second)
    }

    private suspend fun execute(request: Request): String = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (request.method == "POST") NanoSpend.record(null)
                if (cont.isActive) cont.resumeWithException(readableNetworkError(e))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val body = try {
                        resp.body?.string().orEmpty()
                    } catch (e: IOException) {
                        if (request.method == "POST") NanoSpend.record(null)
                        if (cont.isActive) cont.resumeWithException(readableNetworkError(e))
                        return
                    }
                    if (request.method == "POST") NanoSpend.record(body)
                    if (resp.isSuccessful) {
                        cont.resume(body)
                    } else {
                        cont.resumeWithException(
                            NanoGptHttpException(resp.code, body)
                        )
                    }
                }
            }
        })
    }

    /** Читаемые сообщения для сетевых сбоев — они попадают в карточку сбоя и уведомление. */
    private fun readableNetworkError(e: IOException): RuntimeException = when (e) {
        is java.net.SocketTimeoutException -> RuntimeException(
            "Ответ не пришёл вовремя (таймаут сети) — проверьте интернет или VPN и повторите"
        )
        else -> when {
            e.message?.contains("ECONNREFUSED", ignoreCase = true) == true ->
                RuntimeException("Соединение отклонено — проверьте интернет")
            e.message?.contains("Unable to resolve", ignoreCase = true) == true ->
                RuntimeException("Нет доступа к сети (DNS не решается) — проверьте интернет или VPN")
            else -> RuntimeException("Сбой сети: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * Диагностика соединения с NanoGPT для кнопки в настройках: проверяет доступ к
     * списку моделей и делает крошечный реальный вызов модели, возвращает отчёт.
     * Ошибки не выбрасываются — превращаются в человекочитаемые строки отчёта.
     */
    suspend fun diagnose(apiKey: String, endpoint: String, simpleModel: String): String {
        if (apiKey.isBlank()) return "Ключ NanoGPT не задан"
        val base = endpoint.ifBlank { "https://nano-gpt.com" }.trimEnd('/')
        val report = StringBuilder()

        // 1) Доступность API: GET /api/v1/models.
        val t0 = System.currentTimeMillis()
        report.append("1) Список моделей: ")
        try {
            val modelsReq = Request.Builder()
                .url("$base/api/v1/models")
                .addHeader("Authorization", "Bearer $apiKey")
                .get()
                .build()
            val modelsBody = execute(modelsReq)
            val count = runCatching {
                json.parseToJsonElement(modelsBody).jsonObject["data"]?.jsonArray?.size
            }.getOrNull()
            report.append(
                "OK за ${((System.currentTimeMillis() - t0) / 100) / 10.0} с" +
                    (count?.let { ", доступно моделей: $it" } ?: "")
            )
        } catch (e: Exception) {
            report.append("СБОЙ — ${e.message?.take(160)}")
            return report.toString()
        }

        // 2) Реальный крошечный вызов модели: отвечает ли она вообще.
        report.append("\n2) Тестовый вызов $simpleModel: ")
        val t1 = System.currentTimeMillis()
        try {
            complete(
                apiKey, endpoint, simpleModel, null,
                listOf(Msg("user", "Ответь ровно одним словом: работает")), jsonMode = false
            )
            report.append("OK за ${((System.currentTimeMillis() - t1) / 100) / 10.0} с — соединение в порядке")
        } catch (e: Exception) {
            report.append("СБОЙ — ${e.message?.take(160)}")
        }
        return report.toString()
    }
}

internal fun defaultNanoServiceTier(model: String): String? =
    if (model == NANO_MODEL_SENIOR) null else "flex"

internal class NanoGptHttpException(val statusCode: Int, val responseBody: String) :
    RuntimeException("NanoGPT HTTP $statusCode: ${responseBody.take(300)}")

/** Retry a rejected flex route, then use the fallback model only for model unavailability. */
internal suspend fun withNanoGptTierFallback(
    body: JsonObject,
    fallbackModel: String? = null,
    send: suspend (JsonObject) -> String
): String {
    val standardBody = JsonObject(body - "service_tier")
    val isFlex = body["service_tier"]?.jsonPrimitive?.contentOrNull == "flex"
    return try {
        try {
            send(body)
        } catch (e: NanoGptHttpException) {
            if (!isFlex || !(e.isFlexRejection() || (fallbackModel != null && e.isModelUnavailable()))) {
                throw e
            }
            send(standardBody)
        }
    } catch (e: NanoGptHttpException) {
        if (fallbackModel == null || !e.isModelUnavailable()) throw e
        val fallbackBody = JsonObject(standardBody + ("model" to JsonPrimitive(fallbackModel)))
        try {
            send(fallbackBody)
        } catch (fallbackError: NanoGptHttpException) {
            if (fallbackError.statusCode != 503) throw fallbackError
            throw RuntimeException("Модели NanoGPT временно недоступны. Повторите чуть позже.", fallbackError)
        }
    }
}

private fun NanoGptHttpException.errorField(field: String): String? {
    val root = runCatching { Json.parseToJsonElement(responseBody) }.getOrNull() as? JsonObject
    val error = root?.get("error") as? JsonObject
    return (error?.get(field) as? JsonPrimitive)?.contentOrNull
}

private fun NanoGptHttpException.isModelUnavailable(): Boolean =
    statusCode == 503 && errorField("type") == "service_unavailable" && errorField("param") == "model"

private fun NanoGptHttpException.isFlexRejection(): Boolean {
    if (statusCode != 400 || errorField("type") != "invalid_request_error") return false
    val message = errorField("message").orEmpty().lowercase()
    return message.contains("flex") && message.contains("service_tier") &&
        (message.contains("isn't available") || message.contains("not available") ||
            message.contains("not supported"))
}
