// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import android.util.Log
import com.android.sharemate.model.finance.ManualDebtStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What is known about the creditor debts written straight to Firestore: which ones wait for the
 * server ([pendingIds]), and the outcome of the finished ones.
 *
 * [outcome] is [ManualDebtStatus.FAILED] once the server refused any debt since the last
 * [DirectDebtTracker.clearOutcome], [ManualDebtStatus.RECORDED] when every finished debt was
 * confirmed, and null while none has finished.
 */
internal data class DirectDebtProgress(
    val pendingIds: Set<String> = emptySet(),
    val outcome: ManualDebtStatus? = null,
) {
  /** How many debts wait for the server. */
  val pending: Int
    get() = pendingIds.size

  /** True when the server refused at least one debt. */
  val refused: Boolean
    get() = outcome == ManualDebtStatus.FAILED

  /** True when the server confirmed a debt and refused none. */
  val confirmed: Boolean
    get() = outcome == ManualDebtStatus.RECORDED
}

/**
 * Follows every creditor debt written directly to Firestore until the server confirms or refuses
 * it, so several debts can wait at once, offline. Each debt is tracked on its own: a refusal is
 * reported without hiding the others, and nothing is retried here, because the Firestore SDK
 * already replays queued writes. Coroutines run in [scope], which the owner cancels.
 */
internal class DirectDebtTracker(private val scope: CoroutineScope) {
  private val mutableProgress = MutableStateFlow(DirectDebtProgress())

  /** The number of debts waiting for the server and the outcome of the finished ones. */
  val progress: StateFlow<DirectDebtProgress> = mutableProgress.asStateFlow()

  /**
   * Starts following the debt [id], whose server result arrives through [confirmation]. A failed or
   * erroring confirmation counts as a refusal and is logged, never dropped.
   */
  fun track(id: String, confirmation: Deferred<Result<Unit>>) {
    mutableProgress.update { it.copy(pendingIds = it.pendingIds + id) }
    scope.launch {
      val confirmed =
          try {
            confirmation.await().onFailure { Log.w(TAG, "Debt was refused", it) }.isSuccess
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (error: Exception) {
            Log.w(TAG, "Debt confirmation failed", error)
            false
          }
      mutableProgress.update { finish(it, id, confirmed) }
    }
  }

  /** Forgets the outcome of the finished debts; the debts still waiting are kept. */
  fun clearOutcome() {
    mutableProgress.update { it.copy(outcome = null) }
  }

  private fun finish(current: DirectDebtProgress, id: String, confirmed: Boolean) =
      DirectDebtProgress(
          pendingIds = current.pendingIds - id,
          // A refusal is not hidden by a later success.
          outcome =
              if (confirmed && !current.refused) ManualDebtStatus.RECORDED
              else ManualDebtStatus.FAILED)

  private companion object {
    const val TAG = "DirectDebtTracker"
  }
}
