// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.sync

import com.android.sharemate.model.item.FakeItemRepository
import com.android.sharemate.model.item.FridgeSyncSnapshot
import com.android.sharemate.model.item.Item
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MonitoredItemRepositoryTest {
  private val fake = FakeItemRepository()
  private val tracker = PendingWriteTracker()
  private val repository = MonitoredItemRepository(fake, tracker)

  @Test
  fun theFridgeListenerReportsItsPendingWritesAndClosesItsSource() =
      runTest(UnconfinedTestDispatcher()) {
        val job = repository.observeFridgeSync(HOUSEHOLD, USER).launchIn(backgroundScope)
        fake.syncSnapshot.value = FridgeSyncSnapshot(emptyList(), setOf("milk"))
        assertEquals(PendingWriteTracker.Summary(true, false), tracker.summary.first())

        fake.syncSnapshot.value = FridgeSyncSnapshot(emptyList(), emptySet(), isFromCache = true)
        assertEquals(PendingWriteTracker.Summary(false, true), tracker.summary.first())

        job.cancel()
        assertEquals(PendingWriteTracker.Summary(false, false), tracker.summary.first())
      }

  @Test
  fun aFailingListenerClosesItsSourceAndTheErrorStillReachesTheCollector() =
      runTest(UnconfinedTestDispatcher()) {
        val failure = IllegalStateException("listener failed")
        fake.syncFailure = failure
        val caught =
            runCatching { repository.observeFridgeSync(HOUSEHOLD, USER).onEach {}.first() }
                .exceptionOrNull()
        assertSame(failure, caught)
        assertEquals(PendingWriteTracker.Summary(false, false), tracker.summary.first())
      }

  @Test
  fun everyCollectionOpensItsOwnSource() =
      runTest(UnconfinedTestDispatcher()) {
        val first = repository.observeFridgeSync(HOUSEHOLD, USER).launchIn(backgroundScope)
        val second = repository.observeFridgeSync(HOUSEHOLD, USER).launchIn(backgroundScope)
        fake.syncSnapshot.value = FridgeSyncSnapshot(emptyList(), setOf("milk"))
        first.cancel()
        assertTrue(tracker.summary.first().hasPendingWrites)
        second.cancel()
        assertEquals(PendingWriteTracker.Summary(false, false), tracker.summary.first())
      }

  @Test
  fun everythingElseIsDelegated() {
    val item = Item(id = "milk", name = "Milk", householdId = HOUSEHOLD, ownerId = USER)
    repository.addItem(item)
    assertEquals(listOf(item), fake.addedItems)
  }

  private companion object {
    const val HOUSEHOLD = "home"
    const val USER = "user"
  }
}
