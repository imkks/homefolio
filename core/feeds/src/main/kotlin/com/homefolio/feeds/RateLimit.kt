package com.homefolio.feeds

import java.time.Duration
import java.time.Instant
import kotlin.math.min
import kotlin.math.pow

/**
 * Polite-client policy model: minimum spacing between requests to the same
 * source plus exponential backoff with a cap. Pure functions of (attempt,
 * timestamps) so the app layer owns sleeping/scheduling and tests need no
 * clock. No source here needs aggressive polling: NAVs/closes are daily.
 */
data class RateLimitPolicy(
    val minIntervalPerSource: Duration = Duration.ofSeconds(2),
    val maxAttempts: Int = 3,
    val backoffBase: Duration = Duration.ofSeconds(2),
    val backoffCap: Duration = Duration.ofMinutes(5),
) {
    init {
        require(maxAttempts >= 1)
        require(!backoffBase.isNegative && backoffCap >= backoffBase)
    }

    /** Earliest instant the next request to a source may go out. */
    fun earliestNext(lastRequestAt: Instant?): Instant =
        lastRequestAt?.plus(minIntervalPerSource) ?: Instant.MIN

    fun mayRequestNow(lastRequestAt: Instant?, now: Instant): Boolean =
        !now.isBefore(earliestNext(lastRequestAt))

    fun retryable(httpStatus: Int?): Boolean =
        httpStatus == null || httpStatus == 429 || httpStatus >= 500

    /**
     * Delay before retry [attempt] (1 = first retry). Honours a server
     * Retry-After when it is longer than our own backoff. Deterministic:
     * jitter, if wanted, is added by the caller.
     */
    fun backoffFor(attempt: Int, retryAfter: Duration? = null): Duration {
        require(attempt >= 1)
        val exp = backoffBase.toMillis() * 2.0.pow(min(attempt - 1, 20))
        val ours = Duration.ofMillis(min(exp, backoffCap.toMillis().toDouble()).toLong())
        return if (retryAfter != null && retryAfter > ours) retryAfter else ours
    }

    fun shouldRetry(attemptsSoFar: Int, httpStatus: Int?): Boolean =
        attemptsSoFar < maxAttempts && retryable(httpStatus)
}
