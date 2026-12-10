// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.android.sharemate.model.receipt.ReceiptReader
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.model.text.TextLimits
import com.android.sharemate.model.text.limitedTo
import com.android.sharemate.ui.staging.getStagedRows
import com.android.sharemate.ui.staging.setStagedRows
import java.time.LocalDate

/** Holds OCR results across Activity recreation; the photo ViewModel owns and cancels the read. */
class ReceiptScanViewModel(private val reader: ReceiptReader, private val saved: SavedStateHandle) :
    ViewModel() {
  /** Returns the current products synchronously when creating the staging ViewModel. */
  fun currentItems(): List<StagedItem> = saved.getStagedRows(ITEMS).orEmpty()

  /** True until the active composition has opened the newly scanned products. */
  val needsReview = saved.getStateFlow(PENDING, false)
  /** True after confirmation; allows reopening the retained, edited staging list. */
  val reviewed = saved.getStateFlow(REVIEWED, false)

  /**
   * Reads [uri] in the caller's lifecycle coroutine; failure/cancellation leaves prior items
   * intact. [beforePublish] durably retains the parsed rows and the optional purchase day before
   * they replace saved state. Returns the recognized purchase day.
   */
  suspend fun read(
      uri: String,
      beforePublish: suspend (List<StagedItem>, LocalDate?) -> Unit = { _, _ -> },
  ): LocalDate? {
    val (products, purchasedOn) = reader.readReceipt(uri)
    require(products.isNotEmpty()) { "No priced products found" }
    val items =
        products.mapIndexed { index, item ->
          StagedItem(
              index.toString(),
              // A scanned line can be longer than an item name may be saved.
              item.name.trim().limitedTo(TextLimits.ITEM_NAME).trimEnd(),
              quantity = item.quantity,
              priceCents = item.priceCents)
        }
    beforePublish(items, purchasedOn)
    saved.setStagedRows(ITEMS, items)
    saved[REVIEWED] = false
    saved[PENDING] = true
    return purchasedOn
  }

  /** Acknowledges navigation only after the current screen has opened the review destination. */
  fun reviewOpened() {
    saved[PENDING] = false
  }

  /** Stores edited [items] for reopening the review; no repository writes occur here. */
  fun confirm(items: List<StagedItem>) {
    saved.setStagedRows(ITEMS, items)
    saved[REVIEWED] = true
  }

  private companion object {
    const val ITEMS = "receiptItems"
    const val PENDING = "receiptReviewPending"
    const val REVIEWED = "receiptReviewed"
  }
}
