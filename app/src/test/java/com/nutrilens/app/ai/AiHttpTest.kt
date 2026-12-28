package com.nutrilens.app.ai

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class AiHttpTest {
    @Test
    fun `read failure after headers resumes the caller`() {
        val brokenBody = object : ResponseBody() {
            override fun contentType(): MediaType? = null
            override fun contentLength() = 50L
            override fun source() = object : ForwardingSource(Buffer()) {
                override fun read(sink: Buffer, byteCount: Long): Long = throw IOException("Interrupted body")
            }.buffer()
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(brokenBody)
                .build()
        }.build()
        val request = Request.Builder().url("https://example.invalid/").build()
        try {
            assertThrows(IOException::class.java) {
                runBlocking { withTimeout(3_000) { client.newCall(request).awaitBody() } }
            }
        } finally {
            client.dispatcher.executorService.shutdown()
        }
    }
}
