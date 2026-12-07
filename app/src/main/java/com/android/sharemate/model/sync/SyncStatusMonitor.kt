// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest

/**
 * The one class that decides whether the app is [SyncStatus.Offline] or [SyncStatus.Syncing]
 * (policy 4.1). It combines the Android network state with the snapshot metadata reported to the
 * [PendingWriteTracker], and with a [PendingWritesWaiter] asked at launch and at each reconnection.
 * Screens and ViewModels only read [state]; they never decide on their own.
 * - Offline wins over syncing. It shows after the network has been down for [offlineDelayMs] in a
 *   row, so a brief drop never flickers.
 * - Syncing shows after a write has been pending for [syncingDelayMs], so a fast online write never
 *   flashes it. It shows at once when the app comes back from offline with writes still pending.
 * - Both clear at once.
 * - When the network state cannot be read, the metadata alone decides: sources that all stay served
 *   from the cache count as offline.
 *
 * The network is only observed while [state] has a collector.
 *
 * @param network Source of the device network state.
 * @param tracker Metadata reported by the active listeners.
 * @param waiter Covers writes that no listener observes.
 * @param scope Scope in which [state] is shared. It must outlive every activity (a process-wide
 *   scope, see [SyncStatusHost]), otherwise a rotation would restart the status from
 *   [SyncStatus.Online].
 * @param offlineDelayMs Debounce of the offline state, see [OFFLINE_BANNER_DEBOUNCE_MS].
 * @param syncingDelayMs Delay of the syncing state, see the shared sync indicator delay.
 * @param logError Receives every error that is handled here.
 */
class SyncStatusMonitor(
    private val network: NetworkStatusSource,
    private val tracker: PendingWriteTracker,
    private val waiter: PendingWritesWaiter,
    scope: CoroutineScope,
    private val offlineDelayMs: Long,
    private val syncingDelayMs: Long,
    private val logError: SyncErrorLogger,
) {
  /** What the user should see now. It is [SyncStatus.Online] until the network state is known. */
  val state: StateFlow<SyncStatus> =
      combine(networkInput(), tracker.summary, ::candidate)
          .distinctUntilChanged()
          .toStatus()
          .distinctUntilChanged()
          .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), SyncStatus.Online)

  /** The network state, and whether the wait for queued writes is running because of it. */
  private data class NetworkInput(val online: Boolean?, val waiting: Boolean)

  private enum class Candidate {
    NONE,
    SYNCING,
    OFFLINE
  }

  /** Asks the waiter each time the network becomes usable; a drop cancels the wait it started. */
  private fun networkInput(): Flow<NetworkInput> =
      network.validated().distinctUntilChanged().transformLatest { online ->
        if (online != true) {
          emit(NetworkInput(online, waiting = false))
          return@transformLatest
        }
        emit(NetworkInput(online = true, waiting = true))
        awaitQueuedWrites()
        emit(NetworkInput(online = true, waiting = false))
      }

  /**
   * Waits for the queued writes. An error is logged and ends the wait, so the syncing state cannot
   * stay on. When the signed-in user changes the SDK ends the wait with a CANCELLED error; a wait
   * that comes back as a cancellation while this coroutine is still active is handled the same way.
   * Only the cancellation of this coroutine itself is propagated.
   */
  private suspend fun awaitQueuedWrites() {
    try {
      waiter.awaitPendingWrites()
    } catch (error: Exception) {
      if (error is CancellationException) currentCoroutineContext().ensureActive()
      logError(SyncStatusLog.PENDING_WAIT_FAILED, error)
    }
  }

  private fun candidate(input: NetworkInput, summary: PendingWriteTracker.Summary): Candidate =
      when {
        isOffline(input.online, summary) -> Candidate.OFFLINE
        summary.hasPendingWrites || input.waiting -> Candidate.SYNCING
        else -> Candidate.NONE
      }

  /** Unreadable network (null): only the metadata can say. */
  private fun isOffline(online: Boolean?, summary: PendingWriteTracker.Summary): Boolean =
      online?.not() ?: summary.allFromCache

  /** Applies the delays; a candidate that changes before its delay ends is never shown. */
  private fun Flow<Candidate>.toStatus(): Flow<SyncStatus> = flow {
    var shown: SyncStatus = SyncStatus.Online
    emitAll(
        transformLatest { candidate ->
              when (candidate) {
                Candidate.NONE -> emit(SyncStatus.Online)
                Candidate.OFFLINE -> {
                  delay(offlineDelayMs)
                  emit(SyncStatus.Offline)
                }
                Candidate.SYNCING -> {
                  // Coming back from offline must not keep saying offline for another delay.
                  if (shown != SyncStatus.Offline) delay(syncingDelayMs)
                  emit(SyncStatus.Syncing)
                }
              }
            }
            .onEach { shown = it })
  }

  private companion object {
    /**
     * How long the network callback is kept after the last collector leaves, so a rotation (the
     * activity is recreated within this time) neither restarts it nor asks the waiter again.
     */
    const val STOP_TIMEOUT_MS = 5_000L
  }
}
