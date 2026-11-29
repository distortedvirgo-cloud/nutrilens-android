package com.nutrilens.app.ai

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Local aggregates only. Each POST attempt goes into exactly one bucket. */
internal object NanoSpend {
    private lateinit var prefs: SharedPreferences
    private val zone = ZoneId.of("Europe/Moscow")
    private val currencyCode = Regex("[A-Z]{3,8}")
    private const val START = "start"

    fun initialize(context: Context) {
        prefs = context.getSharedPreferences("nano_daily_spend", Context.MODE_PRIVATE)
        if (!prefs.contains(START)) prefs.edit().putString(START, LocalDate.now(zone).toString()).apply()
    }

    internal fun charge(body: String?): Pair<String, BigDecimal>? {
        if (body.isNullOrBlank()) return null
        val root = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
        val price = root["x_nanogpt_pricing"] as? JsonObject ?: return null
        fun value(key: String) = (price[key] as? JsonPrimitive)?.content
        fun amount(key: String) = value(key)?.toBigDecimalOrNull()?.takeIf { it.signum() >= 0 }
        amount("costUsd")?.let { return "USD" to it }
        val currency = value("currency")?.uppercase()?.takeIf(currencyCode::matches) ?: return null
        return (amount("amount") ?: amount("cost"))?.let { currency to it }
    }

    @Synchronized
    fun record(body: String?) {
        runCatching {
            val day = LocalDate.now(zone)
            val price = charge(body)
            val edit = prefs.edit()
            val count = "$day/count"
            edit.putLong(count, prefs.getLong(count, 0L) + 1)
            if (price == null) {
                val missing = "$day/unknown"
                edit.putLong(missing, prefs.getLong(missing, 0L) + 1)
            } else {
                val (currency, amount) = price
                val key = "$day/$currency"
                val total = prefs.getString(key, "0")!!.toBigDecimal() + amount
                edit.putString(key, total.toPlainString())
            }
            if (!edit.commit()) Log.w("NanoSpend", "Could not persist daily spend")
        }.onFailure { Log.w("NanoSpend", "Could not record daily spend", it) }
    }

    fun report(): String {
        return summarize(prefs.all, LocalDate.now(zone))
    }

    internal fun summarize(snapshot: Map<String, *>, today: LocalDate): String {
        val start = LocalDate.parse(snapshot[START] as String)
        val first = maxOf(start, today.minusDays(30))
        val days = ChronoUnit.DAYS.between(first, today)
        val totals = sortedMapOf<String, BigDecimal>()
        val lines = mutableListOf<String>()
        var unknown = 0L
        val byDay = snapshot.entries.filter { it.value is String && it.key.contains('/') }
            .groupBy { it.key.substringBefore('/') }
        val monthly = sortedMapOf<String, BigDecimal>()
        val month = YearMonth.from(today)
        val dates = snapshot.keys.filter { it.endsWith("/count") }.map { it.substringBefore('/') }.sortedDescending()
        for (date in dates) {
            val day = LocalDate.parse(date)
            val inWindow = day >= first && day < today
            val count = snapshot["$date/count"]
            val missing = snapshot["$date/unknown"] as? Long ?: 0L
            if (inWindow) unknown += missing
            val amounts = byDay[date].orEmpty()
                .sortedBy { it.key }.map { entry ->
                    val currency = entry.key.substringAfter('/')
                    val amount = (entry.value as String).toBigDecimal()
                    if (YearMonth.from(day) == month) monthly[currency] = monthly.getOrDefault(currency, BigDecimal.ZERO) + amount
                    if (inWindow) totals[currency] = totals.getOrDefault(currency, BigDecimal.ZERO) + amount
                    "${amount.stripTrailingZeros().toPlainString()} $currency"
                }
            lines += "$date · ${amounts.joinToString().ifEmpty { "—" }} · вызовов $count · без цены $missing"
        }
        return buildString {
            appendLine("На этом устройстве с $start (МСК).")
            appendLine("За $month по известным списаниям: " + monthly.entries.joinToString { (c, v) ->
                "${v.stripTrailingZeros().toPlainString()} $c"
            }.ifEmpty { "нет сумм" })
            appendLine("Прогноз на 30 дней по $days прошедшим дням, включая дни без запросов:")
            if (days == 0L) appendLine("Будет доступен завтра.")
            else if (totals.isEmpty()) appendLine(if (unknown > 0) "Нет подтверждённых сумм." else "0")
            else for ((currency, total) in totals) {
                val forecast = (total * BigDecimal(30)).divide(BigDecimal(days), 8, RoundingMode.HALF_UP)
                appendLine("${forecast.stripTrailingZeros().toPlainString()} $currency")
            }
            if (unknown > 0) appendLine("Частичный прогноз: $unknown вызовов без цены.")
            appendLine()
            append(lines.joinToString("\n").ifEmpty { "Вызовов пока нет." })
        }
    }
}
