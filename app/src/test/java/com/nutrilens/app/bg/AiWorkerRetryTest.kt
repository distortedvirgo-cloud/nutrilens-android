package com.nutrilens.app.bg

import com.nutrilens.app.ai.AiConnectionException
import com.nutrilens.app.ai.NanoGptHttpException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class AiWorkerRetryTest {
    private val dns = AiConnectionException("DNS", true, UnknownHostException())
    private val queued = AiWorkAttempt("QUEUED") { true }

    @Test
    fun `pre-send failure allows at most two retries`() {
        assertTrue(queued.shouldRetry(dns, 0))
        assertTrue(queued.shouldRetry(dns, 1))
        assertFalse(queued.shouldRetry(dns, 2))
        assertFalse(queued.shouldRetry(dns, 3))
        assertEquals("QUEUED", queued.expectedStatus)
    }

    @Test
    fun `network interruption after first POST prevents a replay even on a fresh worker`() {
        queued.requireQueued()
        assertTrue(queued.beforeFirstPost())
        assertEquals("RUNNING", queued.expectedStatus)
        assertFalse(queued.shouldRetry(dns, 0))
        val restarted = AiWorkAttempt(queued.expectedStatus) { error("Duplicate POST") }
        assertThrows(IllegalStateException::class.java) { restarted.requireQueued() }
        assertFalse(restarted.beforeFirstPost())
        assertFalse(restarted.shouldRetry(dns, 0))
    }

    @Test
    fun `failed job can only be sent after manual requeue`() {
        val failed = AiWorkAttempt("FAILED") { error("Unexpected claim") }
        assertFalse(failed.beforeFirstPost())
        val manual = AiWorkAttempt("QUEUED") { true }
        manual.requireQueued()
        assertTrue(manual.beforeFirstPost())
    }

    @Test
    fun `failed claim does not take ownership of another workers request`() {
        val stale = AiWorkAttempt("QUEUED") { false }
        assertFalse(stale.beforeFirstPost())
        assertEquals("QUEUED", stale.expectedStatus)
        val done = AiWorkAttempt("DONE") { error("Already completed") }
        assertFalse(done.beforeFirstPost())
    }

    @Test
    fun `the transport can veto a retry even for a DNS failure on a later call`() {
        for (cause in listOf(UnknownHostException(), SocketTimeoutException(), SSLHandshakeException("TLS"))) {
            val failure = AiConnectionException("DNS", false, cause)
            assertFalse(queued.shouldRetry(failure, 0))
        }
    }

    @Test
    fun `cancellation and unclassified failures never trigger another paid attempt`() {
        val failures = listOf(
            CancellationException(),
            UnknownHostException(),
            RuntimeException("Сбой сети: DNS"),
            IllegalArgumentException("Некорректный ответ"),
            NanoGptHttpException(401, ""),
            NanoGptHttpException(503, "")
        )
        for (failure in failures) assertFalse(queued.shouldRetry(failure, 0))
    }
}
