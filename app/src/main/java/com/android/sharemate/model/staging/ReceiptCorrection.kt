// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.staging

import com.android.sharemate.model.item.ExpenseProgress
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.item.ItemSharing

/** Durable, immutable correction; retries use the same identity and expected server version. */
data class ReceiptCorrection(
    val operationId: String,
    val original: InventorySubmission,
    val replacement: InventorySubmission,
    val title: String,
    val originalTitle: String = "",
    val originalRevision: Long = 0,
    /** True once the server refused it: the worker stops and the list shows "Save refused". */
    val rejected: Boolean = false,
) {
  init {
    require(originalRevision >= 0 && originalRevision < Long.MAX_VALUE)
    require(
        original.id == replacement.id &&
            original.ownerId == replacement.ownerId &&
            original.householdId == replacement.householdId)
    require(!original.draft && !replacement.draft)
    require(
        replacement.expense != null ||
            replacement.allRowsExcluded ||
            (original.expense == null &&
                original.sharing == ItemSharing.PERSONAL &&
                replacement.sharing == ItemSharing.PERSONAL))
  }

  /** The replacement after the correction has updated inventory and any shared ledger entry. */
  fun confirmedReplacement(): InventorySubmission =
      if (replacement.expense == null && replacement.sharing == ItemSharing.PERSONAL) replacement
      else
          replacement.withProgress(
              true,
              if (replacement.expense == null) ExpenseProgress.QUEUED
              else ExpenseProgress.CONFIRMED)
}
