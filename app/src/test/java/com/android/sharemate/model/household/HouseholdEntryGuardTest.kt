// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.household

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests of [HouseholdEntryGuard]: no start offline, a bounded wait, and honest failures. */
@OptIn(ExperimentalCoroutinesApi::class)
class HouseholdEntryGuardTest {
  private val calls = AtomicInteger()

  private fun guard(online: Boolean = true, timeoutMillis: Long = BOUND) =
      HouseholdEntryGuard(isOnline = { online }, timeoutMillis = timeoutMillis)

  @Test
  fun onlineReturnsTheResultOfTheAction() = runTest {
    assertEquals("done", guard().run { calls.incrementAndGet().let { "done" } })
    assertEquals(1, calls.get())
  }

  @Test
  fun offlineFailsBeforeCallingTheAction() = runTest {
    assertThrows(HouseholdOfflineException::class.java) {
      kotlinx.coroutines.runBlocking { guard(online = false).run { calls.incrementAndGet() } }
    }
    assertEquals(0, calls.get())
  }

  @Test
  fun anActionThatReturnsNullIsNotATimeout() = runTest { assertNull(guard().run<String?> { null }) }

  @Test
  fun anActionThatEndsJustBeforeTheBoundSucceeds() = runTest {
    val result = async { guard().run { delay(BOUND - 1).let { "late but in time" } } }
    advanceTimeBy(BOUND)
    runCurrent()
    assertEquals("late but in time", result.await())
  }

  @Test
  fun anActionThatNeverEndsFailsWithATimeoutAtTheBound() = runTest {
    val never = CompletableDeferred<Unit>()
    val outcome = async { runCatching { guard().run { never.await() } } }
    advanceTimeBy(BOUND - 1)
    assertFalse(outcome.isCompleted)
    advanceTimeBy(1)
    runCurrent()
    assertTrue(outcome.await().exceptionOrNull() is HouseholdTimeoutException)
  }

  @Test
  fun anActionThatEndsAfterTheBoundIsAFailureToo() = runTest {
    val outcome = async { runCatching { guard().run { delay(BOUND + 1) } } }
    advanceTimeBy(BOUND + 2)
    runCurrent()
    assertTrue(outcome.await().exceptionOrNull() is HouseholdTimeoutException)
  }

  @Test
  fun aFailureOfTheActionIsPassedOn() = runTest {
    val failure = IllegalArgumentException("Invalid invite code")
    val thrown =
        assertThrows(IllegalArgumentException::class.java) {
          kotlinx.coroutines.runBlocking { guard().run { throw failure } }
        }
    assertEquals("Invalid invite code", thrown.message)
  }

  @Test
  fun aCancellationOfTheCallerIsNotATimeout() = runTest {
    val never = CompletableDeferred<Unit>()
    val outcome = async { guard().run { never.await() } }
    runCurrent()
    outcome.cancel()
    runCurrent()
    assertTrue(outcome.isCancelled)
    assertFalse(runCatching { outcome.await() }.exceptionOrNull() is HouseholdTimeoutException)
    assertTrue(runCatching { outcome.await() }.exceptionOrNull() is CancellationException)
  }

  @Test
  fun theDefaultBoundIsTheSharedServerWriteBoundAndLeavingUsesIt() = runTest {
    assertEquals(10_000L, ServerWriteTimeout.MILLIS)
    assertEquals(ServerWriteTimeout.MILLIS, LeaveHouseholdAction.LEAVE_TIMEOUT_MS)
    val never = CompletableDeferred<Unit>()
    val outcome = async { runCatching { HouseholdEntryGuard({ true }).run { never.await() } } }
    advanceTimeBy(ServerWriteTimeout.MILLIS)
    runCurrent()
    assertTrue(outcome.await().exceptionOrNull() is HouseholdTimeoutException)
  }

  private companion object {
    const val BOUND = 1_000L
  }
}
