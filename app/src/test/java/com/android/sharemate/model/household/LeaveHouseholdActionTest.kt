// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.household

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Tests of [LeaveHouseholdAction]: the wait is bounded and every outcome is a normal result. */
@OptIn(ExperimentalCoroutinesApi::class)
class LeaveHouseholdActionTest {
  private val repository = FakeRepository()
  private val action = LeaveHouseholdAction(repository, TIMEOUT)

  @Test
  fun leavingCallsTheRepositoryOnceForTheUser() = runTest {
    action("user-1")

    assertEquals(listOf("user-1"), repository.calls)
  }

  @Test
  fun withoutAnExplicitBoundItUsesTheDefaultOne() = runTest {
    val defaultAction = LeaveHouseholdAction(repository)
    repository.duration = LeaveHouseholdAction.LEAVE_TIMEOUT_MS + 1

    try {
      defaultAction("user-1")
      fail("expected a timeout")
    } catch (_: LeaveHouseholdTimeoutException) {}
    assertEquals(LeaveHouseholdAction.LEAVE_TIMEOUT_MS, currentTime)
  }

  @Test fun theBoundIsTenSeconds() = assertEquals(10_000L, LeaveHouseholdAction.LEAVE_TIMEOUT_MS)

  @Test
  fun aLeaveThatNeverCompletesEndsWithATimeoutFailureAtTheBound() = runTest {
    repository.gate = CompletableDeferred()
    val outcome = async { runCatching { action("user-1") } }

    advanceTimeBy(TIMEOUT - 1)
    runCurrent()
    assertFalse(outcome.isCompleted)
    advanceTimeBy(1)
    runCurrent()

    assertTrue(outcome.await().exceptionOrNull() is LeaveHouseholdTimeoutException)
    assertEquals(TIMEOUT, currentTime)
  }

  @Test
  fun aLeaveThatFinishesJustBeforeTheBoundSucceeds() = runTest {
    repository.duration = TIMEOUT - 1

    action("user-1")

    assertEquals(TIMEOUT - 1, currentTime)
  }

  @Test
  fun aLeaveThatFinishesAfterTheBoundFails() = runTest {
    repository.duration = TIMEOUT + 1

    assertTimeout()
  }

  @Test
  fun aLeaveThatFinishesExactlyAtTheBoundFails() = runTest {
    repository.duration = TIMEOUT

    assertTimeout()
  }

  @Test
  fun theTimeoutIsAnOrdinaryFailureNotACancellation() = runTest {
    repository.gate = CompletableDeferred()

    try {
      action("user-1")
      fail("expected a timeout")
    } catch (failure: LeaveHouseholdTimeoutException) {
      val thrown: Throwable = failure
      assertFalse(thrown is CancellationException)
      assertTrue(failure.message.orEmpty().contains(TIMEOUT.toString()))
    }
  }

  @Test
  fun aPrivateHouseholdRefusalKeepsItsType() = runTest {
    repository.failure = PrivateHouseholdLeaveException()

    try {
      action("user-1")
      fail("expected a refusal")
    } catch (_: PrivateHouseholdLeaveException) {}
  }

  @Test
  fun aRepositoryFailureIsPassedOn() = runTest {
    repository.failure = IllegalStateException("server refused")

    try {
      action("user-1")
      fail("expected a failure")
    } catch (failure: IllegalStateException) {
      assertEquals("server refused", failure.message)
    }
  }

  @Test
  fun aNewAttemptAfterATimeoutCallsTheRepositoryAgainOnce() = runTest {
    repository.duration = TIMEOUT + 1
    assertTimeout()
    repository.duration = 0

    action("user-1")

    assertEquals(listOf("user-1", "user-1"), repository.calls)
  }

  private suspend fun assertTimeout() {
    try {
      action("user-1")
      fail("expected a timeout")
    } catch (_: LeaveHouseholdTimeoutException) {}
  }

  private class FakeRepository : HouseholdRepository by InMemoryHouseholdRepository() {
    val calls = mutableListOf<String>()
    var gate: CompletableDeferred<Unit>? = null
    var duration = 0L
    var failure: Exception? = null

    override suspend fun leaveHousehold(userId: String) {
      calls += userId
      gate?.await()
      delay(duration)
      failure?.let { throw it }
    }
  }

  private companion object {
    const val TIMEOUT = 10_000L
  }
}
