// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.household

/**
 * Stops the app from reopening a household the user just left.
 *
 * Leaving is a transaction, which writes on the server only: the local cache still lists the user
 * as a member. If the device is offline when the lookup runs next, the cache answers and the
 * household would be shown again. This filter remembers the household that was left, in [memory],
 * and treats a cache answer that returns it as "no household".
 *
 * A server answer is never filtered, so an online lookup is unchanged and a household joined again
 * from another device shows up. A successful join or create of the household forgets it.
 *
 * @param delegate Does the actual household operations.
 * @param lookupSource Tells whether a lookup was answered by the server or by the cache.
 * @param memory The households left during this process.
 */
class LeftHouseholdFilter(
    private val delegate: HouseholdRepository,
    private val lookupSource: HouseholdLookupSource,
    private val memory: LeftHouseholdMemory,
) : HouseholdRepository by delegate {

  override suspend fun createHousehold(
      name: String,
      creatorId: String,
      type: FridgeType,
      operationId: String
  ): Household =
      delegate.createHousehold(name, creatorId, type, operationId).also {
        memory.forget(creatorId, it.id)
      }

  override suspend fun joinHousehold(inviteCode: String, userId: String): Household =
      delegate.joinHousehold(inviteCode, userId).also { memory.forget(userId, it.id) }

  /**
   * Leaves like [delegate], then remembers the household [userId] belonged to. Nothing is
   * remembered when the leave fails, so a retry starts from the same state.
   */
  override suspend fun leaveHousehold(userId: String) {
    val household = lookupSource.lookupHouseholdForUser(userId).household
    delegate.leaveHousehold(userId)
    household?.let { memory.remember(userId, it.id) }
  }

  /**
   * Looks up the household of [userId]. A cache answer that returns a household [userId] left is
   * ignored, and the user is reported as having none. A server answer is returned as it is.
   */
  override suspend fun getHouseholdForUser(userId: String): Household? {
    val lookup = lookupSource.lookupHouseholdForUser(userId)
    val household = lookup.household ?: return null
    if (!memory.hasLeft(userId, household.id)) return household
    if (lookup.fromCache) return null
    memory.forget(userId, household.id)
    return household
  }
}
