// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.sync

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SyncStatusMonitorTest {
  private val network = MutableSharedFlow<Boolean?>(replay = 1)
  private val tracker = PendingWriteTracker()
  private val errors = mutableListOf<Pair<String, Throwable>>()
  private var waits = 0
  private var waitBehaviour: suspend () -> Unit = {}

  private var networkSubscriptions = 0
  private var activeNetworkSubscriptions = 0

  private fun TestScope.monitor(collect: Boolean = true): SyncStatusMonitor {
    val monitor =
        SyncStatusMonitor(
            network = {
              network
                  .onStart {
                    networkSubscriptions++
                    activeNetworkSubscriptions++
                  }
                  .onCompletion { activeNetworkSubscriptions-- }
            },
            tracker = tracker,
            waiter = {
              waits++
              waitBehaviour()
            },
            scope = backgroundScope,
            offlineDelayMs = OFFLINE_MS,
            syncingDelayMs = SYNCING_MS,
            logError = { message, error -> errors += message to error })
    if (collect) backgroundScope.launch { monitor.state.collect {} }
    runCurrent()
    return monitor
  }

  private fun TestScope.pass(ms: Long) {
    advanceTimeBy(ms)
    runCurrent()
  }

  @Test
  fun isOnlineUntilTheNetworkStateIsKnown() = runTest {
    val monitor = monitor()
    assertEquals(SyncStatus.Online, monitor.state.value)
  }

  @Test
  fun offlineAppearsOnlyAfterTheDebounceBoundary() = runTest {
    val monitor = monitor()
    network.emit(false)
    runCurrent()
    pass(OFFLINE_MS - 1)
    assertEquals(SyncStatus.Online, monitor.state.value)
    pass(1)
    assertEquals(SyncStatus.Offline, monitor.state.value)
    pass(1)
    assertEquals(SyncStatus.Offline, monitor.state.value)
  }

  @Test
  fun aDropShorterThanTheDebounceNeverShowsOffline() = runTest {
    val monitor = monitor()
    network.emit(true)
    runCurrent()
    network.emit(false)
    pass(OFFLINE_MS - 1)
    network.emit(true)
    pass(OFFLINE_MS * 2)
    assertEquals(SyncStatus.Online, monitor.state.value)
  }

  @Test
  fun aFlappingNetworkRestartsTheDebounceEachTime() = runTest {
    val monitor = monitor()
    repeat(3) {
      network.emit(false)
      pass(OFFLINE_MS - 1)
      network.emit(true)
      pass(1)
    }
    assertEquals(SyncStatus.Online, monitor.state.value)
  }

  @Test
  fun syncingAppearsOnlyAfterTheDelayBoundary() = runTest {
    val monitor = monitor()
    network.emit(true)
    runCurrent()
    val source = tracker.open()
    source.update(fromCache = false, hasPendingWrites = true)
    pass(SYNCING_MS - 1)
    assertEquals(SyncStatus.Online, monitor.state.value)
    pass(1)
    assertEquals(SyncStatus.Syncing, monitor.state.value)
  }

  @Test
  fun aFastOnlineWriteNeverShowsSyncing() = runTest {
    val monitor = monitor()
    network.emit(true)
    runCurrent()
    val source = tracker.open()
    source.update(fromCache = false, hasPendingWrites = true)
    pass(SYNCING_MS - 1)
    source.update(fromCache = false, hasPendingWrites = false)
    pass(SYNCING_MS * 2)
    assertEquals(SyncStatus.Online, monitor.state.value)
  }

  @Test
  fun syncingClearsAtOnceWhenTheWriteIsConfirmedOrRejected() = runTest {
    val monitor = monitor()
    network.emit(true)
    runCurrent()
    val source = tracker.open()
    source.update(fromCache = false, hasPendingWrites = true)
    pass(SYNCING_MS)
    assertEquals(SyncStatus.Syncing, monitor.state.value)
    // A rejected write also leaves the snapshot as not pending.
    source.update(fromCache = false, hasPendingWrites = false)
    runCurrent()
    assertEquals(SyncStatus.Online, monitor.state.value)
  }

  @Test
  fun offlineWithPendingWritesThenReconnectGoesStraightToSyncingThenOnline() = runTest {
    val monitor = monitor()
    val source = tracker.open()
    network.emit(false)
    source.update(fromCache = true, hasPendingWrites = true)
    pass(OFFLINE_MS)
    assertEquals(SyncStatus.Offline, monitor.state.value)

    network.emit(true)
    runCurrent()
    assertEquals(SyncStatus.Syncing, monitor.state.value)
    source.update(fromCache = false, hasPendingWrites = false)
    runCurrent()
    assertEquals(SyncStatus.Online, monitor.state.value)
  }

  @Test
  fun offlineWinsOverPendingWrites() = runTest {
    val monitor = monitor()
    network.emit(true)
    val source = tracker.open()
    source.update(fromCache = false, hasPendingWrites = true)
    pass(SYNCING_MS)
    assertEquals(SyncStatus.Syncing, monitor.state.value)
    network.emit(false)
    runCurrent()
    pass(OFFLINE_MS)
    assertEquals(SyncStatus.Offline, monitor.state.value)
  }

  @Test
  fun aClosedSourceStopsSyncing() = runTest {
    val monitor = monitor()
    network.emit(true)
    val source = tracker.open()
    source.update(fromCache = false, hasPendingWrites = true)
    pass(SYNCING_MS)
    source.close()
    runCurrent()
    assertEquals(SyncStatus.Online, monitor.state.value)
  }

  @Test
  fun theWaiterIsAskedAtLaunchAndAtEachReconnectionAndShowsSyncingWhileItWaits() = runTest {
    val release = CompletableDeferred<Unit>()
    waitBehaviour = { release.await() }
    val monitor = monitor()
    network.emit(true)
    runCurrent()
    assertEquals(1, waits)
    pass(SYNCING_MS - 1)
    assertEquals(SyncStatus.Online, monitor.state.value)
    pass(1)
    assertEquals(SyncStatus.Syncing, monitor.state.value)
    release.complete(Unit)
    runCurrent()
    assertEquals(SyncStatus.Online, monitor.state.value)

    network.emit(false)
    runCurrent()
    network.emit(true)
    runCurrent()
    assertEquals(2, waits)
  }

  @Test
  fun aWaitThatEndsAtOnceNeverShowsSyncing() = runTest {
    val monitor = monitor()
    network.emit(true)
    pass(SYNCING_MS * 2)
    assertEquals(1, waits)
    assertEquals(SyncStatus.Online, monitor.state.value)
  }

  @Test
  fun aFailingWaitIsLoggedNotRetriedInALoopAndDoesNotBlockTheStatus() = runTest {
    waitBehaviour = { throw IOException("cancelled by a user change") }
    val monitor = monitor()
    network.emit(true)
    pass(SYNCING_MS * 2)
    assertEquals(1, waits)
    assertEquals(listOf(SyncStatusLog.PENDING_WAIT_FAILED), errors.map { it.first })
    assertEquals(SyncStatus.Online, monitor.state.value)
  }

  @Test
  fun losingTheNetworkCancelsTheWaitWithoutLoggingIt() = runTest {
    waitBehaviour = { CompletableDeferred<Unit>().await() }
    val monitor = monitor()
    network.emit(true)
    pass(SYNCING_MS)
    assertEquals(SyncStatus.Syncing, monitor.state.value)
    network.emit(false)
    runCurrent()
    pass(OFFLINE_MS)
    assertEquals(SyncStatus.Offline, monitor.state.value)
    assertEquals(emptyList<Pair<String, Throwable>>(), errors)
  }

  @Test
  fun anUnreadableNetworkFallsBackToMetadataThatIsAllFromCache() = runTest {
    val monitor = monitor()
    val source = tracker.open()
    network.emit(null)
    source.update(fromCache = true, hasPendingWrites = false)
    pass(OFFLINE_MS - 1)
    assertEquals(SyncStatus.Online, monitor.state.value)
    pass(1)
    assertEquals(SyncStatus.Offline, monitor.state.value)
    source.update(fromCache = false, hasPendingWrites = false)
    runCurrent()
    assertEquals(SyncStatus.Online, monitor.state.value)
  }

  @Test
  fun anUnreadableNetworkWithoutSourcesOrWithOneServerSourceIsNotOffline() = runTest {
    val monitor = monitor()
    network.emit(null)
    pass(OFFLINE_MS * 2)
    assertEquals(SyncStatus.Online, monitor.state.value)
    tracker.open().update(fromCache = true, hasPendingWrites = false)
    tracker.open().update(fromCache = false, hasPendingWrites = false)
    pass(OFFLINE_MS * 2)
    assertEquals(SyncStatus.Online, monitor.state.value)
  }

  @Test
  fun anUnreadableNetworkStillShowsSyncingFromTheMetadata() = runTest {
    val monitor = monitor()
    network.emit(null)
    tracker.open().update(fromCache = false, hasPendingWrites = true)
    pass(SYNCING_MS)
    assertEquals(SyncStatus.Syncing, monitor.state.value)
    assertEquals(0, waits)
  }

  @Test
  fun aCollectorThatLeavesAndComesBackWithinTheTimeoutKeepsTheStatusAndTheWait() = runTest {
    val monitor = monitor(collect = false)
    val first = backgroundScope.launch { monitor.state.collect {} }
    network.emit(false)
    pass(OFFLINE_MS)
    assertEquals(SyncStatus.Offline, monitor.state.value)

    // A rotation: the activity's collector goes away and a new one starts at once.
    first.cancel()
    pass(STOP_TIMEOUT_MS - 1)
    backgroundScope.launch { monitor.state.collect {} }
    runCurrent()
    pass(STOP_TIMEOUT_MS * 2)
    assertEquals(SyncStatus.Offline, monitor.state.value)
    assertEquals(1, networkSubscriptions)
  }

  @Test
  fun theNetworkIsReleasedWhenNobodyCollectsForLongerThanTheTimeout() = runTest {
    val monitor = monitor(collect = false)
    val collector = backgroundScope.launch { monitor.state.collect {} }
    runCurrent()
    assertEquals(1, activeNetworkSubscriptions)
    collector.cancel()
    pass(STOP_TIMEOUT_MS - 1)
    assertEquals(1, activeNetworkSubscriptions)
    pass(1)
    assertEquals(0, activeNetworkSubscriptions)
  }

  @Test
  fun statusIsOnlineExceptWhenOffline() {
    assertEquals(true, SyncStatus.Online.isOnline)
    assertEquals(true, SyncStatus.Syncing.isOnline)
    assertEquals(false, SyncStatus.Offline.isOnline)
  }

  private companion object {
    const val OFFLINE_MS = 2_000L
    const val SYNCING_MS = 750L
    const val STOP_TIMEOUT_MS = 5_000L
  }
}
