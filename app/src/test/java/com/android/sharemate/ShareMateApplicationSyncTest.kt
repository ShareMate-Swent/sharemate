// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate

import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The sync status objects belong to the process, so no activity can end up with its own copy. */
@RunWith(RobolectricTestRunner::class)
class ShareMateApplicationSyncTest {
  @Test
  fun everyReaderGetsTheSameTrackerAndMonitor() {
    val application = RuntimeEnvironment.getApplication() as ShareMateApplication
    assertSame(application.pendingWriteTracker, application.pendingWriteTracker)
    assertSame(application.syncStatusMonitor, application.syncStatusMonitor)
  }
}
