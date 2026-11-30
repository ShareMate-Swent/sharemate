// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.barcode

import com.android.sharemate.model.barcode.BarcodeReadConfirmation.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Checks when [BarcodeReadConfirmation] accepts a live barcode: identical reads, tolerated missed
 * frames, single shot until reset, and the report of a camera that keeps failing.
 */
class BarcodeReadConfirmationTest {
  private val confirmation =
      BarcodeReadConfirmation(requiredReads = 3, maxMissedFrames = 2, maxFailures = 3)
  private val empty = LiveBarcodeRead.Empty
  private val failed = LiveBarcodeRead.Failed(IllegalStateException("Unreadable"))

  private fun found(value: String) = LiveBarcodeRead.Found(value)

  private fun offerAll(vararg reads: LiveBarcodeRead) = reads.map(confirmation::offer)

  private fun pending(count: Int) = List(count) { Outcome.Pending }

  @Test
  fun acceptsAValueOnlyAtTheRequiredNumberOfIdenticalReads() {
    assertEquals(
        pending(2) + Outcome.Accepted("123"), offerAll(found("123"), found("123"), found("123")))
  }

  @Test
  fun aDifferentValueRestartsTheSeries() {
    assertEquals(pending(4), offerAll(found("123"), found("123"), found("999"), found("999")))
    assertEquals(Outcome.Accepted("999"), confirmation.offer(found("999")))
  }

  @Test
  fun missedFramesUpToTheLimitDoNotBreakTheSeries() {
    // Just below and at the limit: the series goes on.
    assertEquals(pending(4), offerAll(found("123"), empty, found("123"), failed))
    assertEquals(pending(1), offerAll(empty))
    assertEquals(Outcome.Accepted("123"), confirmation.offer(found("123")))
  }

  @Test
  fun oneMissedFrameMoreThanTheLimitRestartsTheSeries() {
    assertEquals(pending(5), offerAll(found("123"), found("123"), empty, empty, empty))
    assertEquals(pending(2), offerAll(found("123"), found("123")))
    assertEquals(Outcome.Accepted("123"), confirmation.offer(found("123")))
  }

  @Test
  fun readsAreTrimmedAndBlankReadsCountAsMissedFrames() {
    assertEquals(
        pending(3) + Outcome.Accepted("123"),
        offerAll(found(" 123"), found("  "), found("123 "), found("123")))
  }

  @Test
  fun acceptsOnlyOneValueUntilReset() {
    offerAll(found("123"), found("123"), found("123"))
    assertEquals(pending(4), offerAll(found("123"), found("456"), found("456"), found("456")))
    confirmation.reset()
    // Earlier reads do not count after a reset.
    assertEquals(
        pending(2) + Outcome.Accepted("456"), offerAll(found("456"), found("456"), found("456")))
  }

  @Test
  fun failuresInARowAreReportedUnavailableOncePerRun() {
    assertEquals(pending(2) + Outcome.Unavailable, offerAll(failed, failed, failed))
    assertEquals(pending(1), offerAll(failed))
    // A frame that could be read ends the run of failures.
    assertEquals(pending(3) + Outcome.Unavailable, offerAll(empty, failed, failed, failed))
  }

  @Test
  fun emptyFramesAreNeverReportedUnavailable() {
    assertEquals(pending(10), offerAll(*Array(10) { empty }))
  }

  @Test
  fun resetClearsTheRunOfFailures() {
    offerAll(failed, failed)
    confirmation.reset()
    assertEquals(pending(2) + Outcome.Unavailable, offerAll(failed, failed, failed))
  }

  @Test
  fun limitsAreValidated() {
    assertEquals(
        Outcome.Accepted("123"), BarcodeReadConfirmation(requiredReads = 1).offer(found("123")))
    assertThrows(IllegalArgumentException::class.java) { BarcodeReadConfirmation(0) }
    assertThrows(IllegalArgumentException::class.java) {
      BarcodeReadConfirmation(maxMissedFrames = -1)
    }
    assertThrows(IllegalArgumentException::class.java) { BarcodeReadConfirmation(maxFailures = 0) }
  }

  @Test
  fun defaultsNeedThreeReadsAndTolerateMissedFrames() {
    val default = BarcodeReadConfirmation()
    val reads =
        listOf(found("123")) +
            List(BarcodeReadConfirmation.DEFAULT_MAX_MISSED_FRAMES) { empty } +
            listOf(found("123"), found("123"))
    assertEquals(Outcome.Accepted("123"), reads.map(default::offer).last())
  }
}
