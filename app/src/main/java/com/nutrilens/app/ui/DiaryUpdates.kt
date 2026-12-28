package com.nutrilens.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.room.InvalidationTracker
import com.nutrilens.app.data.NutriLensDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime

/** Возврат на экран и наступление местной полуночи, включая переходы на летнее время. */
@Composable
internal fun ObserveCurrentDay(onDay: (LocalDate) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentCallback by rememberUpdatedState(onDay)
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val now = ZonedDateTime.now()
                currentCallback(now.toLocalDate())
                val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
                delay(Duration.between(now, midnight).toMillis().coerceAtLeast(1))
            }
        }
    }
}

/** Начальный снимок и изменения таблиц, в том числе из виджетов и фоновых задач. */
internal fun NutriLensDatabase.observeChanges(first: String, vararg others: String): Flow<Unit> =
    callbackFlow {
        val observer = object : InvalidationTracker.Observer(first, *others) {
            override fun onInvalidated(tables: Set<String>) {
                trySend(Unit)
            }
        }
        invalidationTracker.addObserver(observer)
        trySend(Unit)
        awaitClose { invalidationTracker.removeObserver(observer) }
    }.conflate().flowOn(Dispatchers.IO)
