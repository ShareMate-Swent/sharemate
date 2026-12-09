// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.household

import kotlinx.coroutines.withTimeoutOrNull

/**
 * Thrown by [LeaveHouseholdAction] when leaving did not finish in time. It is an ordinary failure,
 * not a cancellation, so callers handle it like any other failed attempt.
 */
class LeaveHouseholdTimeoutException(timeoutMillis: Long) :
    IllegalStateException("Leaving the household did not finish within $timeoutMillis ms")

/**
 * Leaves the household through [repository] and never waits longer than [timeoutMillis].
 *
 * The wait is bounded here, and the repository writes with a transaction, which needs the server
 * and queues nothing: giving up after the bound therefore leaves no write behind that could run
 * later without the user knowing. A new attempt is always safe because leaving is idempotent.
 *
 * @property repository Where the household is left.
 * @property timeoutMillis The longest wait, in milliseconds; [LEAVE_TIMEOUT_MS] unless a test needs
 *   another bound.
 */
class LeaveHouseholdAction(
    private val repository: HouseholdRepository,
    private val timeoutMillis: Long = LEAVE_TIMEOUT_MS,
) {
  /**
   * Removes [userId] from their household.
   *
   * @throws LeaveHouseholdTimeoutException if it did not finish within the bound.
   * @throws PrivateHouseholdLeaveException if the user belongs to a private fridge.
   * @throws Exception if the repository fails.
   */
  suspend operator fun invoke(userId: String) {
    withTimeoutOrNull(timeoutMillis) { repository.leaveHousehold(userId) }
        ?: throw LeaveHouseholdTimeoutException(timeoutMillis)
  }

  companion object {
    /** How long leaving may take before it ends as a failure: 10 seconds. */
    const val LEAVE_TIMEOUT_MS = ServerWriteTimeout.MILLIS
  }
}
