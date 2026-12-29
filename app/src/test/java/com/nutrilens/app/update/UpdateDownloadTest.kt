package com.nutrilens.app.update

import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.net.ssl.SSLHandshakeException

class UpdateDownloadTest {
    @get:Rule val directory = TemporaryFolder()
    private val url = "https://example.test/release.apk"

    private fun response(request: Request, code: Int, payload: String, size: Long) = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(code).message("Test")
        .body(Buffer().writeUtf8(payload).asResponseBody(null, size))
        .header("ETag", "\"v1\"")

    @Test fun `после обрыва скачивается только недостающая часть той же версии`() = runBlocking {
        var calls = 0
        val progress = mutableListOf<Int>()
        val file = UpdateChecker.downloadApkTo(directory.root, url, { progress.add(it) }) { request ->
            if (++calls == 1) response(request, 200, "abc", 6).build()
            else {
                assertEquals("bytes=3-", request.header("Range"))
                assertEquals("\"v1\"", request.header("If-Range"))
                response(request, 206, "def", 3).header("Content-Range", "bytes 3-5/6").build()
            }
        }
        assertEquals(2, calls)
        assertEquals("abcdef", file.readText())
        assertEquals(100, progress.last())
        assertEquals(listOf(file), directory.root.listFiles()!!.toList())
    }

    @Test fun `чужой фрагмент не заменяет готовый файл`() {
        val old = File(directory.root, "nutrilens-update.apk").apply { writeText("old") }
        var calls = 0
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                UpdateChecker.downloadApkTo(directory.root, url, {}) { request ->
                    if (++calls == 1) response(request, 200, "abc", 6).build()
                    else response(request, 206, "def", 3)
                        .header("Content-Range", "bytes 3-5/6").header("ETag", "\"v2\"").build()
                }
            }
        }
        assertEquals(2, calls)
        assertEquals("old", old.readText())
        assertEquals(listOf(old), directory.root.listFiles()!!.toList())
    }

    @Test fun `лимит сервера и ошибка сертификата не вызывают повторов`() {
        var calls = 0
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                UpdateChecker.downloadApkTo(directory.root, url, {}) { request ->
                    calls++
                    response(request, 429, "", 0).build()
                }
            }
        }
        assertEquals(1, calls)
        assertThrows(SSLHandshakeException::class.java) {
            runBlocking {
                UpdateChecker.downloadApkTo(directory.root, url, {}) {
                    calls++
                    throw SSLHandshakeException("Test")
                }
            }
        }
        assertEquals(2, calls)
        assertEquals(0, directory.root.listFiles()!!.size)
    }
}
