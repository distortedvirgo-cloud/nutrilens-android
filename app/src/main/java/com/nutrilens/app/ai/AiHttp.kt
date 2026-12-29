package com.nutrilens.app.ai

import com.nutrilens.app.net.AppNetwork
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink

/** OkHttp не вызывает onFailure, если чтение прервалось уже внутри onResponse. */
internal suspend fun Call.awaitBody(): Pair<Int, String> = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            continuation.resumeWith(runCatching {
                response.use { it.code to it.body?.string().orEmpty() }
            })
        }
    })
}

/** Whether a background job can restart, even if there are multiple AI calls per job. */
internal class AiConnectionException(
    message: String,
    val retryable: Boolean,
    cause: IOException
) : RuntimeException(message, cause)

private class ClaimFailed(cause: Exception? = null) : IOException(
    "Задача прервана до отправки. Проверьте её состояние в дневнике.", cause
)

private class AiAttempt(private val beforeFirstPost: () -> Boolean) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AiAttempt>
    @Volatile var sent = false
        private set

    // Executed on the OkHttp worker thread after TLS and before any HTTP bytes.
    // Persist the claim once, so WorkManager cannot replay an interrupted job.
    @Synchronized fun claim() {
        if (sent) return
        val claimed = try {
            beforeFirstPost()
        } catch (e: Exception) {
            throw ClaimFailed(e)
        }
        if (!claimed) throw ClaimFailed()
        sent = true
    }
}

internal suspend fun <T> withAiAttempt(
    beforeFirstPost: () -> Boolean = { true },
    block: suspend () -> T
): T = withContext(AiAttempt(beforeFirstPost)) { block() }

/** Never replay a potentially billable POST inside OkHttp (lost response, redirect, 408). */
private class SingleSend(private val body: RequestBody) : RequestBody() {
    override fun contentType() = body.contentType()
    override fun contentLength() = body.contentLength()
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
}

private fun IOException.securityFailure(): Boolean =
    generateSequence<Throwable>(this) { it.cause }.any {
        it is SSLPeerUnverifiedException || it is SSLHandshakeException || it is CertificateException
    }

/**
 * Try the second official NanoGPT host only before an HTTP exchange begins.
 * The network interceptor runs after DNS, TCP and TLS and before request headers.
 * A response status (including 401, 403 and 429) is never a route failure.
 */
internal suspend fun aiRequest(
    request: Request,
    alternate: HttpUrl? = null,
    readSeconds: Long = 120,
    client: () -> OkHttpClient = { AppNetwork.client }
): Pair<Int, String> {
    val attempt = coroutineContext[AiAttempt]
    val body = request.body
    val original = if (body == null) request else request.newBuilder()
        .method(request.method, SingleSend(body)).build()
    var next = original
    while (true) {
        coroutineContext.ensureActive()
        val connected = AtomicBoolean(false)
        val transport = client().newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(readSeconds, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .addNetworkInterceptor { chain ->
                connected.set(true)
                if (body != null) attempt?.claim()
                chain.proceed(chain.request())
            }
            .build()
        try {
            return transport.newCall(next).awaitBody()
        } catch (failure: IOException) {
            coroutineContext.ensureActive()
            if (failure is ClaimFailed) throw AiConnectionException(failure.message.orEmpty(), false, failure)
            val security = failure.securityFailure()
            val uncertain = body != null && connected.get()
            if (alternate != null && next === original && !security && !uncertain) {
                next = original.newBuilder().url(alternate).build()
                continue
            }
            val message = when {
                security -> "Не удалось проверить защищённое соединение. Проверьте сеть и дату на устройстве."
                uncertain -> "Связь прервалась после подключения. Запрос мог дойти до сервиса. Повторите вручную, если нужно."
                failure is UnknownHostException -> "Не удалось найти адрес сервиса (DNS). Проверьте подключение к интернету."
                failure is SocketTimeoutException -> "Сервис не ответил вовремя. Проверьте подключение к интернету."
                else -> "Не удалось соединиться с сервисом. Проверьте подключение к интернету."
            }
            throw AiConnectionException(message, !security && !uncertain && attempt?.sent != true, failure)
        }
    }
}
