package com.nutrilens.app.net

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.EOFException
import java.io.IOException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Один повтор GET после обрыва. Клиент берём внутри read, когда сеть уже могла смениться. */
internal suspend fun <T> retryRead(read: suspend () -> T): T {
    currentCoroutineContext().ensureActive()
    return try {
        read()
    } catch (e: IOException) {
        // Не повторяем HTTP-ошибки, ошибки TLS, записи на диск и разбора ответа.
        val truncated = e is EOFException || (e is ProtocolException && e.message == "unexpected end of stream")
        if (!truncated && e !is SocketException && e !is SocketTimeoutException && e !is UnknownHostException) throw e
        delay(1_000)
        read()
    }
}
