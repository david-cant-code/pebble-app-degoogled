package com.anopticlabs.gravel.concurrent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration

sealed interface Deadlined<out T> {
    data class Done<T>(val value: T) : Deadlined<T>
    data object TimedOut : Deadlined<Nothing>
}

/**
 * [block]'s result, or [Deadlined.TimedOut] after [timeout]. [block] runs in [scope]; once the time is up it is
 * canceled and no longer waited for, since a provider call blocked in it does not stop for cancellation (see
 * `ArtUriReader`). A non-null result it still returns goes to [onLate].
 */
suspend fun <T : Any> awaitWithin(
    scope: CoroutineScope,
    timeout: Duration,
    onLate: (T) -> Unit,
    block: suspend () -> T?,
): Deadlined<T?> {
    // null until decided: true when the caller takes the result, false once the caller has given up.
    val taken = MutableStateFlow<Boolean?>(null)
    // A failure comes back as a value for the caller to rethrow; it does not fail [scope].
    val work = scope.async {
        val result = try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        result.getOrNull()?.let { if (!taken.compareAndSet(null, true)) onLate(it) }
        result
    }
    withTimeoutOrNull(timeout) { Deadlined.Done(work.await().getOrThrow()) }?.let { return it }
    if (taken.compareAndSet(null, false)) {
        work.cancel()
        return Deadlined.TimedOut
    }
    return Deadlined.Done(work.await().getOrThrow())
}
