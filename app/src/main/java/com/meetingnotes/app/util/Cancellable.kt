package com.meetingnotes.app.util

import kotlinx.coroutines.CancellationException

/**
 * Like [runCatching], but never swallows coroutine cancellation: a
 * [CancellationException] is always rethrown so structured concurrency and
 * WorkManager cancellation contracts keep working.
 */
suspend fun <T> runCatchingCancellable(block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Result.failure(t)
    }
