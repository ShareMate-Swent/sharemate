// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.image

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
                        { (_, row) -> receiptImageQuery(row.name) },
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
private const val PRODUCT_CODE_CHAR = """[\p{L}\p{M}\p{N}]"""
private val receiptPackageSuffix =
    Regex("""\h+$RECEIPT_NUMBER\h*(?:mg|kg|g|ml|cl|dl|l)\h*$""", RegexOption.IGNORE_CASE)
private val receiptNumbers =
    Regex(
        """(?<!$PRODUCT_CODE_CHAR)(?:[x×]\h*)?$RECEIPT_NUMBER(?:$RECEIPT_MULTIPLIER$RECEIPT_NUMBER)*(?:\h*[x×])?(?!$PRODUCT_CODE_CHAR)""",
        RegexOption.IGNORE_CASE)
private val receiptWhitespace = Regex("""[\s\p{Zs}]+""")

// Strip terminal pack sizes before the usual number cleanup leaves the unit on its own.
private fun receiptImageQuery(name: String): String =
    receiptWhitespace
        .replace(receiptNumbers.replace(receiptPackageSuffix.replace(name, ""), " "), " ")
        .trim()
