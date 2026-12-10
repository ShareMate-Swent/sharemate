// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import com.android.sharemate.model.finance.ManualDebtStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DirectDebtTrackerTest {
  private val dispatcher = StandardTestDispatcher()
  private val tracker = DirectDebtTracker(CoroutineScope(dispatcher))

  private fun confirmation() = CompletableDeferred<Result<Unit>>()

  @Test
  fun startsWithNothingPendingAndNoOutcome() {
    assertEquals(DirectDebtProgress(), tracker.progress.value)
    assertFalse(tracker.progress.value.confirmed)
    assertFalse(tracker.progress.value.refused)
  }

  @Test
  fun severalDebtsWaitTogetherAndEachConfirmationCountsOnce() =
      runTest(dispatcher) {
        val first = confirmation()
        val second = confirmation()
        tracker.track(first)
        tracker.track(second)
        runCurrent()
        assertEquals(2, tracker.progress.value.pending)
        first.complete(Result.success(Unit))
        runCurrent()
        assertEquals(1, tracker.progress.value.pending)
        assertFalse(tracker.progress.value.confirmed)
        second.complete(Result.success(Unit))
        runCurrent()
        assertEquals(DirectDebtProgress(0, ManualDebtStatus.RECORDED), tracker.progress.value)
        assertTrue(tracker.progress.value.confirmed)
      }

  @Test
  fun aRefusalIsNotHiddenByALaterConfirmationAndOtherDebtsKeepWaiting() =
      runTest(dispatcher) {
        val refused = confirmation()
        val waiting = confirmation()
        val confirmed = confirmation()
        listOf(refused, waiting, confirmed).forEach(tracker::track)
        refused.complete(Result.failure(IllegalStateException("Rejected")))
        runCurrent()
        assertEquals(DirectDebtProgress(2, ManualDebtStatus.FAILED), tracker.progress.value)
        confirmed.complete(Result.success(Unit))
        runCurrent()
        assertTrue(tracker.progress.value.refused)
        assertEquals(1, tracker.progress.value.pending)
        waiting.complete(Result.success(Unit))
        runCurrent()
        assertEquals(DirectDebtProgress(0, ManualDebtStatus.FAILED), tracker.progress.value)
      }

  @Test
  fun aConfirmationThatThrowsCountsAsARefusal() =
      runTest(dispatcher) {
        val broken = confirmation()
        tracker.track(broken)
        broken.completeExceptionally(IllegalStateException("Broken"))
        runCurrent()
        assertEquals(DirectDebtProgress(0, ManualDebtStatus.FAILED), tracker.progress.value)
      }

  @Test
  fun clearingTheOutcomeKeepsThePendingDebts() =
      runTest(dispatcher) {
        val refused = confirmation()
        val waiting = confirmation()
        tracker.track(refused)
        tracker.track(waiting)
        refused.complete(Result.failure(IllegalStateException("Rejected")))
        runCurrent()
        tracker.clearOutcome()
        assertEquals(DirectDebtProgress(1, null), tracker.progress.value)
        waiting.complete(Result.success(Unit))
        runCurrent()
        assertEquals(DirectDebtProgress(0, ManualDebtStatus.RECORDED), tracker.progress.value)
      }

  @Test
  fun cancellingTheOwnerStopsFollowingWithoutReportingAnOutcome() =
      runTest(dispatcher) {
        val job = Job()
        val stopped = DirectDebtTracker(CoroutineScope(dispatcher + job))
        val pending = confirmation()
        stopped.track(pending)
        runCurrent()
        job.cancel()
        pending.complete(Result.success(Unit))
        runCurrent()
        assertEquals(DirectDebtProgress(1, null), stopped.progress.value)
      }
}
