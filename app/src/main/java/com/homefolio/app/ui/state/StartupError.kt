package com.homefolio.app.ui.state

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch

/**
 * Route an upstream failure (Room/SQLCipher/DataStore) to [onError]
 * instead of letting it escape a root `launch`/`stateIn(Eagerly)`
 * collector, where it would crash the process and bypass the startup
 * error screen. The flow then completes; the holder keeps its last
 * value and the UI swaps to the error screen. Cancellation is never
 * swallowed. Pure coroutines so it is unit-testable without Android.
 */
internal fun <T> Flow<T>.catchStartupError(onError: (Throwable) -> Unit): Flow<T> =
    catch { error ->
        if (error is CancellationException) throw error
        onError(error)
    }
