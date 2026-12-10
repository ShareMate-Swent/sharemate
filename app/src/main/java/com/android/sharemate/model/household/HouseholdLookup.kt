// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.household

/**
 * Answer of a household lookup, with where it came from.
 *
 * @property household The household found, or null when the user belongs to none.
 * @property fromCache True when the server could not be reached and the local cache answered. A
 *   cache answer can be out of date, for example right after a leave (a transaction does not update
 *   the cache), whereas a server answer is current.
 */
data class HouseholdLookup(val household: Household?, val fromCache: Boolean)

/** A source that tells whether a household lookup was answered by the server or by the cache. */
interface HouseholdLookupSource {

  /**
   * Looks up the household containing [userId] and says where the answer came from.
   *
   * @throws Exception if the data source cannot perform the lookup.
   */
  suspend fun lookupHouseholdForUser(userId: String): HouseholdLookup
}
