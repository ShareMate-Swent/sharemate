// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import com.android.sharemate.model.item.InventorySubmission
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async

/**
 * Runs expense recording attempts in [scope] instead of a screen's ViewModel, so leaving the
 * receipt screen never cancels a call that is already on its way to the server (issue #627). An
 * attempt that is still running for a receipt is joined instead of being started a second time. The
 * app builds one from its process scope and supplies a guard bound to the current sign-in (see
 * `ShareMateApplication`).
 */
class ExpenseRecordings(
    private val scope: CoroutineScope,
    private val captureSession: (String) -> (() -> Boolean) = { { true } },
) {
  private val running = mutableMapOf<String, Deferred<InventorySubmission>>()

  internal fun sessionGuard(userId: String): () -> Boolean = captureSession(userId)

  /**
   * Starts [record] for the receipt [id], or returns the attempt already running for it. The
   * attempt outlives the caller: cancelling the returned value's awaiter does not cancel it.
   */
  fun start(id: String, record: suspend () -> InventorySubmission): Deferred<InventorySubmission> =
      synchronized(running) {
        running[id]?.takeIf { it.isActive }
            ?: scope
                .async { record() }
                .also { attempt ->
                  running[id] = attempt
                  attempt.invokeOnCompletion {
                    synchronized(running) { if (running[id] === attempt) running.remove(id) }
                  }
                }
      }

  /** The attempt still running for the receipt [id], if any, so a caller can wait for it. */
  fun running(id: String): Job? = synchronized(running) { running[id]?.takeIf { it.isActive } }
}
