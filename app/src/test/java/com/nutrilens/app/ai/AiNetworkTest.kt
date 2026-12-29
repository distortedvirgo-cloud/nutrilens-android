package com.nutrilens.app.ai

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.concurrent.thread

class AiNetworkTest {
    private val targets = nanoEndpoints("", "chat/completions")
    private val post = Request.Builder().url(targets.primary)
        .header("Authorization", "Bearer stub").post("photo".toRequestBody()).build()

    @Test fun routesAreOfficialOrPinned() {
        assertEquals("https://api.nano-gpt.com/api/v1/chat/completions", targets.primary.toString())
        assertEquals("https://nano-gpt.com/api/v1/chat/completions", targets.alternate.toString())
        for (tail in listOf("", "/api", "/api/v1/", "/api/v1/chat/completions")) {
            val pinned = nanoEndpoints("https://test.invalid$tail", "models")
            assertEquals("https://test.invalid/api/v1/models", pinned.primary.toString())
            assertNull(pinned.alternate)
        }
        for (bad in listOf("http://test.invalid", "https://user@test.invalid", "https://test.invalid/?token=test")) {
            assertThrows(NanoEndpointException::class.java) { nanoEndpoints(bad, "models") }
        }
    }

    private fun response(chain: Interceptor.Chain, code: Int) = Response.Builder()
        .request(chain.request()).protocol(Protocol.HTTP_1_1)
        .code(code).message("test").body("result".toResponseBody()).build()

    private fun runCall(client: OkHttpClient) = runBlocking {
        withTimeout(5_000) { aiRequest(post, targets.alternate) { client } }
    }

    @Test fun onlyASafeConnectFailureSwitchesHost() {
        val calls = CopyOnWriteArrayList<Request>()
        val client = OkHttpClient.Builder().addInterceptor {
            val req = it.request()
            calls.add(req)
            if (req.url == targets.primary) throw UnknownHostException()
            response(it, 200)
        }.build()
        try {
            assertEquals(200 to "result", runCall(client))
            assertEquals(listOf(targets.primary, targets.alternate), calls.map { it.url })
            assertTrue(calls.all { it.header("Authorization") == "Bearer stub" && it.body!!.isOneShot() })
        } finally { client.dispatcher.executorService.shutdown() }
    }

    @Test fun noRouteChangeAfterStatusOrSecurityFailure() {
        var code = 0
        val calls = CopyOnWriteArrayList<String>()
        val client = OkHttpClient.Builder().addInterceptor {
            calls.add(it.request().url.host)
            if (code == 0) throw SSLPeerUnverifiedException("certificate")
            response(it, code)
        }.build()
        try {
            val failure = assertThrows(AiConnectionException::class.java) { runCall(client) }
            assertFalse(failure.retryable)
            assertEquals(1, calls.size)
            for (status in listOf(401, 402, 403, 429, 503)) {
                code = status
                calls.clear()
                assertEquals(status, runCall(client).first)
                assertEquals(listOf(targets.primary.host), calls)
            }
        } finally { client.dispatcher.executorService.shutdown() }
    }

    @Test fun bothHostsUnreachableBeforeAnyUploadIsRetryable() {
        val client = OkHttpClient.Builder().addInterceptor { throw UnknownHostException() }.build()
        try {
            val failure = assertThrows(AiConnectionException::class.java) { runCall(client) }
            assertTrue(failure.retryable)
            assertThrows(AiConnectionException::class.java) { failure.checkNanoFallback() }
        } finally { client.dispatcher.executorService.shutdown() }
    }

    @Test fun failedClaimCannotSendBytesOrSwitchHosts() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5_000
            val calls = CopyOnWriteArrayList<String>()
            val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).addInterceptor {
                calls.add(it.request().url.host)
                if (it.request().url.host != "127.0.0.1") throw UnknownHostException()
                it.proceed(it.request())
            }.build()
            val local = post.newBuilder().url("http://127.0.0.1:${server.localPort}/").build()
            try {
                val failure = assertThrows(AiConnectionException::class.java) {
                    runBlocking {
                        withTimeout(5_000) {
                            withAiAttempt(beforeFirstPost = { false }) {
                                aiRequest(local, targets.alternate) { client }
                            }
                        }
                    }
                }
                assertFalse(failure.retryable)
                assertEquals(listOf("127.0.0.1"), calls)
                server.accept().use {
                    it.soTimeout = 2_000
                    assertEquals(-1, it.getInputStream().read())
                }
            } finally { client.dispatcher.executorService.shutdown() }
        }
    }

    @Test fun lostResponseAndSecondStageFailureNeverReplayAnUpload() {
        for (respond in listOf(false, true)) {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 5_000
                val calls = CopyOnWriteArrayList<String>()
                val received = CopyOnWriteArrayList<String>()
                val claims = CopyOnWriteArrayList<String>()
                val listener = thread(isDaemon = true) {
                    server.accept().use { socket ->
                        socket.soTimeout = 5_000
                        val reader = socket.getInputStream().bufferedReader()
                        while (!reader.readLine().isNullOrEmpty()) { /* headers */ }
                        received.add(buildString { repeat(5) { append(reader.read().toChar()) } })
                        if (respond) socket.getOutputStream().write(
                            "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nOK".toByteArray()
                        )
                    }
                }
                val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).addInterceptor {
                    val host = it.request().url.host
                    calls.add(host)
                    if (host != "127.0.0.1") throw UnknownHostException()
                    it.proceed(it.request())
                }.build()
                val local = post.newBuilder().url("http://127.0.0.1:${server.localPort}/").build()
                try {
                    val failure = assertThrows(AiConnectionException::class.java) {
                        runBlocking {
                            withTimeout(6_000) {
                                withAiAttempt(beforeFirstPost = { claims.add("sent") }) {
                                    aiRequest(local, "https://alternate.invalid".toHttpUrl()) { client }
                                    aiRequest(post) { client }
                                }
                            }
                        }
                    }
                    listener.join(5_000)
                    assertEquals(listOf("photo"), received)
                    assertEquals(listOf("sent"), claims)
                    assertEquals(if (respond) listOf("127.0.0.1", targets.primary.host) else listOf("127.0.0.1"), calls)
                    assertFalse(failure.retryable)
                } finally { client.dispatcher.executorService.shutdown() }
            }
        }
    }
}
