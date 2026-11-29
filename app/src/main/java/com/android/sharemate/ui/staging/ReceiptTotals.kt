// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.staging

import com.android.sharemate.model.staging.StagedItem

/** A total is unavailable if a contributing row has no price or the sum overflows. */
internal data class ReceiptTotals(val full: Long?, val shared: Long?, val personal: Long?) {
  companion object {
    fun from(items: List<StagedItem>): ReceiptTotals {
      val (sharedItems, personalItems) = items.partition { it.includedInExpense }
      val shared = sharedItems.total()
      val personal = personalItems.total()
      val full =
          if (shared != null && personal != null && Long.MAX_VALUE - shared >= personal)
              shared + personal
          else null
      return ReceiptTotals(full, shared, personal)
    }

    private fun List<StagedItem>.total(): Long? {
      var total = 0L
      for (item in this) {
        val price = item.priceCents ?: return null
        if (Long.MAX_VALUE - total < price) return null
        total += price
      }
      return total
    }
  }
}
