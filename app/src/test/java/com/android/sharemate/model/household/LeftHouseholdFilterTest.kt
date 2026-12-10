// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.household

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests of [LeftHouseholdFilter]: a lookup answered by the cache never reopens a household that was
 * left, a lookup answered by the server is never filtered.
 */
class LeftHouseholdFilterTest {
  private val delegate = InMemoryHouseholdRepository()
  private val source = FakeLookupSource(delegate)
  private val memory = LeftHouseholdMemory()
  private val filter = LeftHouseholdFilter(delegate, source, memory)

  @Test
  fun cacheLookupAfterLeaveDoesNotReopenTheHousehold() = runTest {
    source.cachedAnswer = filter.createHousehold(NAME, USER)
    filter.leaveHousehold(USER)
    source.fromCache = true

    assertNull(filter.getHouseholdForUser(USER))
  }

  @Test
  fun serverLookupAfterLeaveFindsNoHousehold() = runTest {
    filter.createHousehold(NAME, USER)
    filter.leaveHousehold(USER)
    source.fromCache = false

    assertNull(filter.getHouseholdForUser(USER))
  }

  @Test
  fun onlineLookupIsUnchanged() = runTest {
    val home = filter.createHousehold(NAME, USER)
    source.fromCache = false

    assertEquals(home, filter.getHouseholdForUser(USER))
  }

  @Test
  fun cacheLookupWithoutLeaveIsUnchanged() = runTest {
    val home = filter.createHousehold(NAME, USER)
    source.fromCache = true

    assertEquals(home, filter.getHouseholdForUser(USER))
  }

  @Test
  fun rejoiningTheSameHouseholdShowsItAgainFromTheCache() = runTest {
    val home = delegate.createHousehold(NAME, OWNER)
    filter.joinHousehold(home.inviteCode, USER)
    filter.leaveHousehold(USER)
    filter.joinHousehold(home.inviteCode, USER)
    source.fromCache = true

    assertEquals(USER, filter.getHouseholdForUser(USER)?.memberIds?.last())
  }

  @Test
  fun creatingAHouseholdForgetsIt() = runTest {
    memory.remember(USER, "$USER:$OPERATION")

    val home = filter.createHousehold(NAME, USER, FridgeType.SHARED, OPERATION)
    source.fromCache = true

    assertEquals(home, filter.getHouseholdForUser(USER))
  }

  @Test
  fun serverAnswerReturningALeftHouseholdIsShownAndForgotten() = runTest {
    val home = delegate.createHousehold(NAME, USER)
    memory.remember(USER, home.id)
    source.fromCache = false

    assertEquals(home, filter.getHouseholdForUser(USER))
    source.fromCache = true
    assertEquals(home, filter.getHouseholdForUser(USER))
  }

  @Test
  fun anotherAccountIsNotAffected() = runTest {
    val home = delegate.createHousehold(NAME, OWNER)
    filter.joinHousehold(home.inviteCode, USER)
    filter.leaveHousehold(USER)
    source.fromCache = true

    assertEquals(OWNER, filter.getHouseholdForUser(OWNER)?.createdBy)
  }

  @Test
  fun anotherHouseholdIsNotHidden() = runTest {
    val first = delegate.createHousehold(NAME, OWNER)
    filter.joinHousehold(first.inviteCode, USER)
    filter.leaveHousehold(USER)
    val second = delegate.createHousehold(NAME, OTHER_OWNER)
    delegate.joinHousehold(second.inviteCode, USER)
    source.fromCache = true

    assertEquals(second.id, filter.getHouseholdForUser(USER)?.id)
  }

  @Test
  fun failedLeaveRemembersNothing() = runTest {
    val home = delegate.createHousehold(NAME, OWNER)
    delegate.joinHousehold(home.inviteCode, USER)
    val failing = LeftHouseholdFilter(FailingLeave(delegate), source, memory)

    assertThrows(IllegalStateException::class.java) { runBlockingLeave(failing) }

    assertFalse(memory.hasLeft(USER, home.id))
    source.fromCache = true
    assertEquals(home.id, failing.getHouseholdForUser(USER)?.id)
  }

  @Test
  fun privateHouseholdRefusalRemembersNothing() = runTest {
    val home = filter.createHousehold(NAME, USER, FridgeType.PRIVATE)

    assertThrows(PrivateHouseholdLeaveException::class.java) { runBlockingLeave(filter) }

    assertFalse(memory.hasLeft(USER, home.id))
  }

  @Test
  fun leavingWithoutHouseholdRemembersNothing() = runTest {
    filter.leaveHousehold(USER)

    assertFalse(memory.hasLeft(USER, NAME))
  }

  @Test
  fun leavingTwiceIsHarmless() = runTest {
    val home = filter.createHousehold(NAME, USER)
    filter.leaveHousehold(USER)
    filter.leaveHousehold(USER)

    assertTrue(memory.hasLeft(USER, home.id))
  }

  @Test
  fun failedLookupBeforeLeaveFailsTheLeaveWithoutRemembering() = runTest {
    filter.createHousehold(NAME, USER)
    source.failure = IllegalStateException(LOOKUP_FAILED)

    assertThrows(IllegalStateException::class.java) { runBlockingLeave(filter) }

    assertTrue(delegate.getHouseholdForUser(USER) != null)
  }

  @Test
  fun failedLookupIsNotHidden() = runTest {
    source.failure = IllegalStateException(LOOKUP_FAILED)

    assertThrows(IllegalStateException::class.java) {
      kotlinx.coroutines.runBlocking { filter.getHouseholdForUser(USER) }
    }
  }

  private fun runBlockingLeave(repository: HouseholdRepository) =
      kotlinx.coroutines.runBlocking { repository.leaveHousehold(USER) }

  /**
   * Lookup over [repository] whose answer source and failure the test controls. A cache answer is
   * [cachedAnswer] (the household the cache kept) or, when it is null, the current data.
   */
  private class FakeLookupSource(private val repository: HouseholdRepository) :
      HouseholdLookupSource {
    var fromCache = false
    var cachedAnswer: Household? = null
    var failure: Exception? = null

    override suspend fun lookupHouseholdForUser(userId: String): HouseholdLookup {
      failure?.let { throw it }
      val live = repository.getHouseholdForUser(userId)
      return HouseholdLookup(if (fromCache) cachedAnswer ?: live else live, fromCache)
    }
  }

  /** Repository whose leave always fails. */
  private class FailingLeave(private val delegate: HouseholdRepository) :
      HouseholdRepository by delegate {
    override suspend fun leaveHousehold(userId: String) = error("Leave failed")
  }

  private companion object {
    const val USER = "alice"
    const val OWNER = "owner"
    const val OTHER_OWNER = "other-owner"
    const val NAME = "Home"
    const val OPERATION = "op-1"
    const val LOOKUP_FAILED = "Lookup failed"
  }
}
