// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.staging

import com.android.sharemate.model.finance.ExpenseRejectedException
import com.android.sharemate.model.finance.ExpenseSubmissionRepository
import com.android.sharemate.model.finance.SharedExpense
import com.android.sharemate.model.item.*
import kotlinx.coroutines.flow.first

/** Resumes journaled work using stable inventory identities without changing receipt ownership. */
internal class ReceiptSynchronization(
    private val store: InventorySubmissionStore,
    private val items: ItemRepository,
    private val expenses: ExpenseSubmissionRepository,
    private val isSessionCurrent: () -> Boolean = { true },
    private val upload: suspend (InventorySubmission) -> Unit,
) {
  /** False means the inventory has not yet been acknowledged and the job should retry. */
  suspend fun synchronize(
      owner: String,
      home: String,
      id: String,
      actor: String,
      delete: Boolean
  ): Boolean {
    if (delete) {
      expenses.deleteReceipt(home, id)
      store.acknowledgeDeletion(owner, home, id)
      return true
    }
    val receipt = store.loadById(owner, home, id) ?: return true
    store.pendingCorrection(owner, home, id)?.let { correction ->
      replayCorrection(correction, actor == owner)
      return true
    }
    if (actor != owner) return true
    if (receipt.draft) {
      upload(receipt)
      return true
    }
    val status = items.observeSubmission(receipt).first { it != InventorySubmissionStatus.PENDING }
    if (status == InventorySubmissionStatus.MISSING) {
      if (receipt.inventoryConfirmed || receipt.expenseProgress == ExpenseProgress.CONFIRMED)
          return true
      val write = store.recoverInventory(owner, home, id, items::addItems) ?: return true
      when (write) {
        is ItemWrite.Rejected -> throw write.cause
        is ItemWrite.Queued -> write.confirmation.await().getOrThrow()
      }
    }
    val expense = receipt.expense
    if (expense == null) {
      upload(receipt)
      return true
    }
    if (receipt.expenseProgress == ExpenseProgress.REJECTED) return true
    if (receipt.expenseProgress != ExpenseProgress.CONFIRMED && !recordExpense(receipt, expense))
        return true
    store.loadById(owner, home, id)?.let { upload(it) }
    return true
  }

  /**
   * Replays a journaled correction. A refusal is final: it is retained as rejected, so the job
   * stops and the list shows "Save refused" instead of retrying forever.
   */
  private suspend fun replayCorrection(correction: ReceiptCorrection, isOwner: Boolean) {
    if (correction.rejected) return
    try {
      expenses.correctReceipt(correction)
    } catch (_: ExpenseRejectedException) {
      store.rejectCorrection(correction)
      return
    }
    store.acknowledgeCorrection(correction)
    val original = correction.original
    if (isOwner)
        store.loadById(original.ownerId, original.householdId, original.id)?.let { upload(it) }
  }

  /** False when recording stops after a refusal or a session change. */
  private suspend fun recordExpense(receipt: InventorySubmission, expense: SharedExpense): Boolean {
    if (!isSessionCurrent()) return false
    try {
      expenses.recordExpense(expense, receipt.ownerId)
    } catch (_: ExpenseRejectedException) {
      if (isSessionCurrent())
          store.recordExpenseRejection(receipt.ownerId, receipt.householdId, receipt.id, expense)
      return false
    }
    store.acknowledgeExpense(receipt.ownerId, receipt.householdId, receipt.id, expense)
    return true
  }
}
