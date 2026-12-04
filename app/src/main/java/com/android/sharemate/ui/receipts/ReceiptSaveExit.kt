// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

/** What the receipt review does after the user pressed Save on it. */
internal enum class ReceiptSaveExit {
  /** The save is not queued yet, or it failed: the user keeps the review and its retry. */
  STAY,
  /** The save is queued and journaled: go back to the list at once; the background job resumes. */
  LEAVE_NOW,
  /** The server confirmed the save: show the success message briefly, then go back. */
  LEAVE_AFTER_MESSAGE
}

/**
 * Decides the exit of the review after Save. [submittedHere] tells that this review pressed Save,
 * [phase] is the save phase. A queued save never keeps the user waiting, whatever the connection:
 * the journal and the background job finish it, and the list shows its sync badge.
 */
internal fun receiptSaveExit(submittedHere: Boolean, phase: InventorySavePhase?): ReceiptSaveExit =
    when {
      !submittedHere -> ReceiptSaveExit.STAY
      phase == InventorySavePhase.CONFIRMED -> ReceiptSaveExit.LEAVE_AFTER_MESSAGE
      phase == InventorySavePhase.PENDING -> ReceiptSaveExit.LEAVE_NOW
      else -> ReceiptSaveExit.STAY
    }
