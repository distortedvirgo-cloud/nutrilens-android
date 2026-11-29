package com.nutrilens.app.ai

import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class NanoSpendTest {
    @Test fun readsReceiptsWithoutRoundingOrGuessing() {
        fun parse(fields: String) = NanoSpend.charge("""{"x_nanogpt_pricing":{$fields}}""")
        assertEquals("USD" to BigDecimal("0.00000001"), parse(""""cost":0.00000001,"currency":"USD""""))
        assertEquals("XNO" to BigDecimal.ZERO, parse(""""amount":0,"currency":"XNO""""))
        assertNull(parse(""""amount":1"""))
        assertNull(NanoSpend.charge("""{"error":"retry"}"""))
    }

    @Test fun forecastIncludesIdleDaysAndExcludesToday() {
        val data = mapOf("start" to "2026-11-01", "2026-11-01/count" to 2L,
            "2026-11-01/USD" to "0.1", "2026-11-01/unknown" to 1L,
            "2026-11-03/count" to 1L, "2026-11-03/USD" to "10")
        val report = NanoSpend.summarize(data, LocalDate.parse("2026-11-03"))
        assertTrue(report.contains("10.1 USD"))
        assertTrue(report.contains("1.5 USD"))
        assertTrue(report.contains("1 вызовов без цены"))
    }
}
