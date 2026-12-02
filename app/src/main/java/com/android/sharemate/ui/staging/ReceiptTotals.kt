// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.staging

import com.android.sharemate.model.staging.StagedItem

/** A total is unavailable if a contributing row has no price or the sum overflows. */
internal data class ReceiptTotals(val full: Long?, val shared: Long?, val personal: Long?) {
  companion object {
    fun from(items: List<StagedItem>, shared: Long?): ReceiptTotals {
      val personal = items.totalPersonalCost()
      val full =
          if (shared != null && personal != null && Long.MAX_VALUE - shared >= personal)
              shared + personal
          else null
      return ReceiptTotals(full, shared, personal)
    }

    private fun List<StagedItem>.totalPersonalCost(): Long? {
      var total = 0L
      for (item in this) {
        if (item.includedInExpense) continue
        val price = item.priceCents ?: return null
        if (Long.MAX_VALUE - total < price) return null
        total += price
      }
      return total
    }
  }
}
