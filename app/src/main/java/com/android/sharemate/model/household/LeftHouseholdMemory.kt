// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.household

import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers, for the life of the process, the households each user left.
 *
 * Nothing is saved on disk: after a restart the memory is empty and the lookup is trusted again
 * (policy §6). Safe to call from several threads.
 */
class LeftHouseholdMemory {
  private data class Left(val userId: String, val householdId: String)

  private val left: MutableSet<Left> = ConcurrentHashMap.newKeySet()

  /** Records that [userId] left [householdId]. */
  fun remember(userId: String, householdId: String) {
    left += Left(userId, householdId)
  }

  /** Forgets that [userId] left [householdId], because the user is a member again. */
  fun forget(userId: String, householdId: String) {
    left -= Left(userId, householdId)
  }

  /** Whether [userId] left [householdId] and has not joined it again. */
  fun hasLeft(userId: String, householdId: String): Boolean = Left(userId, householdId) in left
}
