// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.barcode

/**
 * Accepts a live barcode once the same value is read on [requiredReads] frames in a row, so one
 * partial or wrong read is never used. It accepts at most one value until [reset].
 *
 * @param requiredReads Consecutive identical reads needed; at least 1.
 */
class BarcodeReadConfirmation(private val requiredReads: Int = DEFAULT_REQUIRED_READS) {
  init {
    require(requiredReads >= 1) { "At least one read is required" }
  }

  private var candidate: String? = null
  private var count = 0
  private var accepted = false

  /**
   * Records the read of one frame.
   *
   * @param value The barcode of the frame, or null when it had none; a frame without a barcode
   *   breaks the series.
   * @return The value the first time it is confirmed, else null.
   */
  fun offer(value: String?): String? {
    if (accepted) return null
    val read = value?.trim()?.ifEmpty { null }
    if (read == null) {
      candidate = null
      count = 0
      return null
    }
    if (read == candidate) count++
    else {
      candidate = read
      count = 1
    }
    if (count < requiredReads) return null
    accepted = true
    return read
  }

  /** Forgets earlier reads and allows one more value to be accepted, e.g. to scan again. */
  fun reset() {
    candidate = null
    count = 0
    accepted = false
  }

  /** Default values. */
  companion object {
    /** Identical reads in a row needed by default. */
    const val DEFAULT_REQUIRED_READS = 3
  }
}
