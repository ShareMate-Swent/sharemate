// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.sync

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class PendingWriteTrackerTest {
  private val tracker = PendingWriteTracker()

  @Test
  fun noSourceMeansNothingPendingAndNotFromCache() = runTest {
    assertEquals(PendingWriteTracker.Summary(false, false), tracker.summary.first())
  }

  @Test
  fun aSourceThatHasNotReportedYetCountsAsNothingReported() = runTest {
    tracker.open()
    assertEquals(PendingWriteTracker.Summary(false, false), tracker.summary.first())
  }

  @Test
  fun anyPendingSourceMakesTheSummaryPending() = runTest {
    val first = tracker.open()
    val second = tracker.open()
    first.update(fromCache = false, hasPendingWrites = false)
    second.update(fromCache = false, hasPendingWrites = true)
    assertEquals(PendingWriteTracker.Summary(true, false), tracker.summary.first())
  }

  @Test
  fun allFromCacheNeedsEveryReportingSourceFromCache() = runTest {
    val first = tracker.open()
    val second = tracker.open()
    first.update(fromCache = true, hasPendingWrites = false)
    second.update(fromCache = true, hasPendingWrites = false)
    assertEquals(PendingWriteTracker.Summary(false, true), tracker.summary.first())
    second.update(fromCache = false, hasPendingWrites = false)
    assertEquals(PendingWriteTracker.Summary(false, false), tracker.summary.first())
  }

  @Test
  fun closingASourceForgetsItsReportAndNothingElse() = runTest {
    val first = tracker.open()
    val second = tracker.open()
    first.update(fromCache = true, hasPendingWrites = true)
    second.update(fromCache = true, hasPendingWrites = false)
    first.close()
    assertEquals(PendingWriteTracker.Summary(false, true), tracker.summary.first())
    second.close()
    second.close()
    assertEquals(PendingWriteTracker.Summary(false, false), tracker.summary.first())
  }
}
