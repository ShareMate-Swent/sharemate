// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.household

import java.util.UUID

/**
 * A private fridge cannot be left, only deleted with its content through
 * [PrivateHouseholdDeletionRepository].
 */
class PrivateHouseholdLeaveException : IllegalStateException("Private fridges cannot be left")

/**
 * Provides household creation, joining, leaving, and lookup operations.
 *
 * Membership is stored twice: in [Household.memberIds] and as `householdId` on the user's profile.
 * [Household.memberIds] is the source of truth: lookups and security rules read it. The profile
 * field is a copy that implementations must write in the same atomic operation, never alone.
 */
interface HouseholdRepository {

  /**
   * Creates a household with [creatorId] as its first member.
   *
   * [type] selects a private or shared fridge; existing callers create a shared fridge by default.
   * Private fridges have an empty [Household.inviteCode] and no invite-code lookup record.
   *
   * Retain [operationId] with the original name, creator and type across retries, including
   * cancellation and process recreation. Reusing it returns the original household without
   * relinking the profile. A new ID explicitly starts a different creation operation; the default
   * is appropriate only when no earlier attempt needs reconciliation.
   *
   * @throws IllegalArgumentException if [name] or [creatorId] is blank.
   * @throws Exception if the data source cannot create the household.
   */
  suspend fun createHousehold(
      name: String,
      creatorId: String,
      type: FridgeType = FridgeType.SHARED,
      operationId: String = UUID.randomUUID().toString()
  ): Household

  /**
   * Adds [userId] to the household identified by [inviteCode].
   *
   * @throws IllegalArgumentException if [inviteCode] or [userId] is blank, or the invite code is
   *   invalid. An unknown invite code also throws [IllegalArgumentException]. If [userId] is
   *   already a member, the operation has no effect and the household is returned.
   * @throws Exception if the data source cannot join the household.
   */
  suspend fun joinHousehold(inviteCode: String, userId: String): Household

  /**
   * Removes [userId] from their shared households and unlinks their profile.
   *
   * The household and any shared invite code are kept, even when its last member leaves, so shared
   * households can be joined again with the same code. When no household lists the user, only a
   * stale household reference left on their profile is cleared; without one, nothing is written.
   *
   * It needs the server: implementations must fail when the device is offline instead of queueing a
   * write that would run later, and leaving twice must be harmless.
   *
   * @throws IllegalArgumentException if [userId] is blank.
   * @throws PrivateHouseholdLeaveException if the user belongs to a private fridge. Nothing is
   *   changed, including any shared memberships or the profile link.
   * @throws Exception if the data source cannot leave the household.
   */
  suspend fun leaveHousehold(userId: String)

  /**
   * Looks up a household by its identifier.
   *
   * @return The matching household, or null when no household exists with [householdId].
   * @throws Exception if the data source cannot perform the lookup.
   */
  suspend fun getHousehold(householdId: String): Household?

  /**
   * Looks up the household containing [userId].
   *
   * @return The user's household, or null when the user belongs to no household.
   * @throws Exception if the data source cannot perform the lookup.
   */
  suspend fun getHouseholdForUser(userId: String): Household?
}
