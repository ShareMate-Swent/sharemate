// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.fridge

import android.os.SystemClock
import com.android.sharemate.ui.SYNC_INDICATOR_DELAY_MS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Tracks pending item writes and delays each card independently. Must be used from the main thread.
 */
class PendingItemIndicators(
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long = SystemClock::elapsedRealtime,
) {
  private var pendingIds = emptySet<String>()
  private val pendingSince = mutableMapOf<String, Long>()
  private val observedIds = mutableSetOf<String>()
  private val timers = mutableMapOf<String, Job>()
  private val mutableVisibleIds = MutableStateFlow<Set<String>>(emptySet())

  /** IDs whose pending indicator has passed the delay. */
  val visibleIds = mutableVisibleIds.asStateFlow()

  /** Reconciles flags from the latest Firestore snapshot. */
  fun update(ids: Set<String>) {
    val removed = pendingIds - ids
    (ids - pendingIds).forEach { pendingSince[it] = nowMillis() }
    pendingIds = ids
    removed.forEach {
      pendingSince.remove(it)
      clear(it)
    }
    (ids intersect observedIds).forEach(::schedule)
  }

  /** Starts the timer when a card enters composition. */
  fun observe(id: String) {
    observedIds += id
    schedule(id)
  }

  /** Cancels the timer when a card leaves composition. */
  fun unobserve(id: String) {
    observedIds -= id
    clear(id)
  }

  private fun schedule(id: String) {
    if (id !in pendingIds || id in timers || id in mutableVisibleIds.value) return
    val remaining = SYNC_INDICATOR_DELAY_MS - (nowMillis() - (pendingSince[id] ?: nowMillis()))
    if (remaining <= 0) {
      mutableVisibleIds.update { it + id }
      return
    }
    timers[id] =
        scope.launch {
          delay(remaining)
          mutableVisibleIds.update { it + id }
          timers.remove(id)
        }
  }

  private fun clear(id: String) {
    timers.remove(id)?.cancel()
    mutableVisibleIds.update { it - id }
  }
}
