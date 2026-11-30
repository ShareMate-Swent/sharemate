// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.barcode

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class BarcodeReadConfirmationTest {
  private val confirmation = BarcodeReadConfirmation(requiredReads = 3)

  private fun offerAll(vararg values: String?) = values.map(confirmation::offer)

  @Test
  fun acceptsAValueOnlyAtTheRequiredNumberOfIdenticalReadsInARow() {
    assertEquals(listOf(null, null, "123"), offerAll("123", "123", "123"))
  }

  @Test
  fun aDifferentValueOrAnEmptyFrameRestartsTheSeries() {
    assertEquals(listOf(null, null, null, null), offerAll("123", "123", "999", "999"))
    assertEquals("999", confirmation.offer("999"))
    confirmation.reset()
    assertEquals(listOf(null, null, null, null, null), offerAll("123", "123", null, "123", "123"))
    assertEquals("123", confirmation.offer("123"))
    confirmation.reset()
    assertEquals(listOf(null, null, null, null), offerAll("123", "123", " ", "123"))
  }

  @Test
  fun readsAreTrimmedBeforeBeingCompared() {
    assertEquals(listOf(null, null, "123"), offerAll(" 123", "123 ", "123"))
  }

  @Test
  fun acceptsOnlyOneValueUntilReset() {
    offerAll("123", "123", "123")
    assertEquals(listOf(null, null, null, null), offerAll("123", "456", "456", "456"))
    confirmation.reset()
    // Earlier reads do not count after a reset.
    assertEquals(listOf(null, null, "456"), offerAll("456", "456", "456"))
  }

  @Test
  fun oneRequiredReadAcceptsTheFirstValueAndZeroIsRejected() {
    assertEquals("123", BarcodeReadConfirmation(requiredReads = 1).offer("123"))
    assertNull(BarcodeReadConfirmation(requiredReads = 1).offer(null))
    assertThrows(IllegalArgumentException::class.java) { BarcodeReadConfirmation(0) }
  }

  @Test
  fun defaultNeedsThreeReads() {
    val default = BarcodeReadConfirmation()
    assertNull(default.offer("123"))
    assertNull(default.offer("123"))
    assertEquals("123", default.offer("123"))
  }
}
