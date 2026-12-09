// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.household

import kotlinx.coroutines.withTimeoutOrNull

/** The one time bound of the household actions that write to the server only. */
object ServerWriteTimeout {
  /** How long such an action may take before it ends as a failure: 10 seconds. */
  const val MILLIS = 10_000L
}

/**
 * Thrown by [HouseholdEntryGuard] when the device is offline, before anything is called. Nothing
 * was sent, so the caller may treat the attempt as if it never happened.
 */
class HouseholdOfflineException : IllegalStateException("The device is offline")

/**
 * Thrown by [HouseholdEntryGuard] when the action did not finish in time. The outcome is unknown:
 * the server may still have committed it.
 */
class HouseholdTimeoutException(timeoutMillis: Long) :
    IllegalStateException("The household action did not finish within $timeoutMillis ms")

/**
 * Runs a household action that needs the server (creating or joining) and keeps it safe: it never
 * starts while the device is offline, and it never waits longer than [timeoutMillis]. The action
 * itself writes with a transaction, which queues nothing, so giving up leaves no write behind.
 *
 * @property isOnline Whether the device can reach the server. Connectivity that is not known yet
 *   must be reported as online; the failure of the attempt is then the safety net.
 * @property timeoutMillis The longest wait, in milliseconds; [ServerWriteTimeout.MILLIS] unless a
 *   test needs another bound.
 */
class HouseholdEntryGuard(
    private val isOnline: () -> Boolean,
    private val timeoutMillis: Long = ServerWriteTimeout.MILLIS,
) {
  /**
   * Runs [action] and returns its result.
   *
   * @throws HouseholdOfflineException if the device is offline; [action] was not called.
   * @throws HouseholdTimeoutException if [action] did not finish within the bound.
   * @throws Exception whatever [action] throws.
   */
  suspend fun <T> run(action: suspend () -> T): T {
    if (!isOnline()) throw HouseholdOfflineException()
    var finished = false
    val result = withTimeoutOrNull(timeoutMillis) { action().also { finished = true } }
    if (!finished) throw HouseholdTimeoutException(timeoutMillis)
    @Suppress("UNCHECKED_CAST") return result as T
  }
}
