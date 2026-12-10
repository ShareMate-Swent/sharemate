// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.receipt

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class ReceiptLeadingCountTest(
    private val case: String,
    private val text: String,
    private val gap: Int,
    private val expected: ReceiptItem,
) {
  @Test
  fun preservesThePrintedRowUnlessTheLayoutAndPricesSupportACount() {
    val words = mutableListOf<ReceiptWord>()
    var left = 10
    if (gap >= 0) {
      text.split(' ').forEachIndexed { index, token ->
        val right = left + token.length * 5
        words += ReceiptWord(token, left, 20, right, 30)
        left = right + if (index == 0) gap else 5
      }
    }

    assertEquals(
        case, expected, ReceiptParser.parse(listOf(ReceiptLine(text, 10, 20, 30, words))).single())
  }

  companion object {
    @JvmStatic
    @Parameterized.Parameters(name = "{0}")
    fun rows(): List<Array<Any>> =
        listOf(
            arrayOf("gap below height", "2 APPLE @ 1.80 3.60", 9, ReceiptItem("2 APPLE", 360)),
            arrayOf("gap equal to height", "2 APPLE @ 1.80 3.60", 10, ReceiptItem("APPLE", 360, 2)),
            arrayOf("gap above height", "2 APPLE @ 1.80 3.60", 11, ReceiptItem("APPLE", 360, 2)),
            arrayOf(
                "two unmarked amounts", "2 APPLE 1.80 3.60", 30, ReceiptItem("2 APPLE 1.80", null)),
            arrayOf("unit price only", "2 APPLE @ 1.80", 30, ReceiptItem("2 APPLE", null)),
            arrayOf(
                "unreadable total", "2 APPLE @ 1.80 12345678.90", 30, ReceiptItem("2 APPLE", null)),
            arrayOf("zero count", "0 APPLE @ 0.01 0.00", 30, ReceiptItem("0 APPLE", 0)),
            arrayOf("maximum count", "99 APPLE @ 0.01 0.99", 30, ReceiptItem("APPLE", 99, 99)),
            arrayOf("above maximum", "100 APPLE @ 0.01 1.00", 30, ReceiptItem("100 APPLE", 100)),
            arrayOf("weight", "2 kg APPLE @ 1.80 3.60", 30, ReceiptItem("2 kg APPLE", 360)),
            arrayOf(
                "pack size",
                "2 x 100g CHOCOLATE @ 1.80 3.60",
                30,
                ReceiptItem("2 x 100g CHOCOLATE", 360)),
            arrayOf("explicit count", "2 APPLE 3x 1.20 3.60", 30, ReceiptItem("2 APPLE", 360, 3)),
            arrayOf("no word boxes", "2 APPLE @ 1.80 3.60", -1, ReceiptItem("2 APPLE", 360)),
            arrayOf(
                "only a line total",
                "12 FRUITS & LEGUMES 4.50",
                30,
                ReceiptItem("12 FRUITS & LEGUMES", 450)),
            arrayOf("prices disagree", "12 APPLE @ 1.80 3.60", 30, ReceiptItem("12 APPLE", 360)),
            arrayOf("zero prices", "12 APPLE @ 0.00 0.00", 30, ReceiptItem("12 APPLE", 0)),
            arrayOf("leading zero", "02 APPLE @ 1.80 3.60", 30, ReceiptItem("02 APPLE", 360)),
            arrayOf(
                "numeric label", "2 1664 BLANC @ 1.80 3.60", 30, ReceiptItem("2 1664 BLANC", 360)),
        )
  }
}
