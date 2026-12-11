// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.sync

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Collects the snapshot metadata (`isFromCache`, `hasPendingWrites`) that active Firestore
 * listeners report, so [SyncStatusMonitor] can tell whether a local write is waiting without any
 * screen reading Firebase. A listener opens one [Source] while it is collected and closes it when
 * it stops or fails, so a dead listener can never keep the app on "syncing".
 *
 * It only sees documents under an active listener. A write that nobody observes is covered by
 * [PendingWritesWaiter] only if it is already queued when that wait is asked, at launch or at a
 * reconnection; a write made later, while online, is not seen (policy section 4.1). Safe to use
 * from any thread.
 */
class PendingWriteTracker {
  /**
   * What the open sources say together.
   *
   * @property hasPendingWrites At least one source has a write the server has not confirmed.
   * @property allFromCache There is at least one source and every one of them is served from the
   *   cache, which is what an offline listener looks like.
   */
  data class Summary(val hasPendingWrites: Boolean, val allFromCache: Boolean)

  /** One listener's channel to the tracker. */
  inner class Source internal constructor(private val id: Int) {
    /** Replaces what this source last reported. */
    fun update(fromCache: Boolean, hasPendingWrites: Boolean) {
      sources.update { it + (id to Report(fromCache, hasPendingWrites)) }
    }

    /** Forgets this source; call it when its listener stops or fails. */
    fun close() {
      sources.update { it - id }
    }
  }

  private data class Report(val fromCache: Boolean, val hasPendingWrites: Boolean)

  private val nextId = AtomicInteger()
  private val sources = MutableStateFlow<Map<Int, Report>>(emptyMap())

  /** Opens a source that has reported nothing yet. */
  fun open(): Source = Source(nextId.incrementAndGet())

  /** The combined view of all sources reporting now. */
  val summary: Flow<Summary> = sources.map { it.toSummary() }.distinctUntilChanged()

  private fun Map<Int, Report>.toSummary() =
      Summary(
          hasPendingWrites = values.any { it.hasPendingWrites },
          allFromCache = isNotEmpty() && values.all { it.fromCache })
}
