// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: OpenAI ChatGPT <noreply@openai.com>
package com.android.sharemate.model.image

import com.android.sharemate.model.catalog.FoodCatalog
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.item.ItemWrite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Starts best-effort image enrichment after acknowledgement of a receipt inventory batch. */
internal class ReceiptItemImages(
    private val scope: CoroutineScope,
    private val catalog: FoodCatalog,
    private val sessionGuard: (ownerId: String) -> () -> Boolean,
) {
  private val lookups = Semaphore(MAX_CONCURRENT_LOOKUPS)

  /** Leaves the existing receipt write and its confirmation handle independent of image lookup. */
  fun wrap(items: ItemRepository, selector: FoodImageSelector): ItemRepository {
    val automaticImages = AutomaticItemImages(items, selector)
    return object : ItemRepository by items {
      override fun addItems(submission: InventorySubmission): ItemWrite {
        val write = items.addItems(submission)
        if (write is ItemWrite.Queued) {
          val isCurrent = sessionGuard(submission.ownerId)
          scope.launch {
            if (write.confirmation.await().isFailure || !isCurrent()) return@launch
            val targetsByQuery =
                submission.items
                    .withIndex()
                    .groupBy(
                        { (_, row) -> catalog.receiptImageQuery(row.name) },
                        { (index, row) -> submission.itemId(index) to row.name })
            for ((query, targets) in targetsByQuery) {
              if (query.isEmpty()) continue
              launch { lookups.withPermit { automaticImages.attach(query, targets, isCurrent) } }
            }
          }
        }
        return write
      }
    }
  }

  private companion object {
    const val MAX_CONCURRENT_LOOKUPS = 3
  }
}

private const val RECEIPT_NUMBER = """\p{Nd}+(?:[.,]\p{Nd}+)*"""
private const val RECEIPT_MULTIPLIER = """\h*[x×]\h*"""
private const val RECEIPT_CURRENCY = """(?:CHF|EUR|€)"""
private const val RECEIPT_PRICE =
    """(?:$RECEIPT_CURRENCY\h*$RECEIPT_NUMBER|$RECEIPT_NUMBER\h*$RECEIPT_CURRENCY)"""
private val receiptPricePrefix = Regex("""^$RECEIPT_PRICE(?:\h+|$)""", RegexOption.IGNORE_CASE)
private val receiptPriceSuffix = Regex("""(?:^|\h+)$RECEIPT_PRICE$""", RegexOption.IGNORE_CASE)
private val receiptQuantityPrefix =
    Regex("""^$RECEIPT_NUMBER\h*[x×](?:\h+|$)""", RegexOption.IGNORE_CASE)
private val receiptQuantitySuffix =
    Regex("""(?:^|\h+)[x×]\h*$RECEIPT_NUMBER$""", RegexOption.IGNORE_CASE)
private val receiptBareCountPrefix = Regex("^[1-9][0-9]? ")
private val receiptPackageSuffix =
    Regex(
        """(?:^|\h+)(?:$RECEIPT_NUMBER$RECEIPT_MULTIPLIER)?$RECEIPT_NUMBER\h*(?:mg|kg|g|ml|cl|dl|l)\h*$""",
        RegexOption.IGNORE_CASE)
private val receiptWhitespace = Regex("""[\s\p{Zs}]+""")

private fun FoodCatalog.receiptImageQuery(name: String): String {
  val title = receiptWhitespace.replace(name, " ").trim()
  val withoutPrice = receiptPriceSuffix.replace(receiptPricePrefix.replace(title, ""), "")
  val withoutQuantity =
      receiptQuantitySuffix.replace(receiptQuantityPrefix.replace(withoutPrice, ""), "")
  val query = receiptPackageSuffix.replace(withoutQuantity, "").trim()
  val count = receiptBareCountPrefix.find(query) ?: return query
  val withoutCount = query.substring(count.range.last + 1)
  // A bare number can be part of a product name, so preserve known full aliases.
  return if (!containsAlias(query) && lookup(withoutCount) != null) withoutCount else query
}
