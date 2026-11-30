// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.barcode

/**
 * Decides when a barcode read live by the camera can be used.
 *
 * A value is accepted once it is read the same way on [requiredReads] frames. A hand-held camera
 * often misses frames, so up to [maxMissedFrames] empty or unreadable frames in a row may come
 * between two reads of the series; a different value, or more misses, restarts it. Once a value is
 * accepted, no other one is until [reset].
 *
 * @param requiredReads Identical reads needed; at least 1.
 * @param maxMissedFrames Empty or failed frames tolerated in a row inside a series; at least 0.
 * @param maxFailures Failed frames in a row after which reading is reported unavailable; at
 *   least 1.
 */
class BarcodeReadConfirmation(
    private val requiredReads: Int = DEFAULT_REQUIRED_READS,
    private val maxMissedFrames: Int = DEFAULT_MAX_MISSED_FRAMES,
    private val maxFailures: Int = DEFAULT_MAX_FAILURES,
) {
  init {
    require(requiredReads >= 1) { "At least one read is required" }
    require(maxMissedFrames >= 0) { "Missed frames cannot be negative" }
    require(maxFailures >= 1) { "At least one failure is required" }
  }

  /** What the reads so far allow. */
  sealed interface Outcome {
    /** [value] is confirmed: use it. Reported once until [reset]. */
    data class Accepted(val value: String) : Outcome

    /** Keep reading. */
    data object Pending : Outcome

    /**
     * Frames kept failing: the camera cannot read barcodes right now, e.g. the ML Kit model is
     * unavailable. Reported once per run of failures, so the caller can show an error.
     */
    data object Unavailable : Outcome
  }

  private var candidate: String? = null
  private var count = 0
  private var missed = 0
  private var failures = 0
  private var accepted = false

  /** Records the read of one frame and tells what it allows. */
  fun offer(read: LiveBarcodeRead): Outcome {
    if (read is LiveBarcodeRead.Failed) failures++ else failures = 0
    if (accepted) return Outcome.Pending
    val value = (read as? LiveBarcodeRead.Found)?.value?.trim()?.ifEmpty { null }
    if (value == null) {
      if (++missed > maxMissedFrames) clearSeries()
      return if (failures == maxFailures) Outcome.Unavailable else Outcome.Pending
    }
    missed = 0
    if (value == candidate) count++
    else {
      candidate = value
      count = 1
    }
    if (count < requiredReads) return Outcome.Pending
    accepted = true
    return Outcome.Accepted(value)
  }

  /**
   * Forgets earlier reads and allows one more value to be accepted.
   *
   * The caller decides when to retry; this class never does it on its own. After a failed lookup
   * the same barcode is usually still in front of the camera, so resetting right away would look it
   * up again every few frames. The scanner therefore resets only on an explicit user action ("Scan
   * again"), so the retry only redoes what failed.
   */
  fun reset() {
    clearSeries()
    failures = 0
    accepted = false
  }

  private fun clearSeries() {
    candidate = null
    count = 0
    missed = 0
  }

  /** Default values. */
  companion object {
    /** Identical reads needed by default. */
    const val DEFAULT_REQUIRED_READS = 3
    /** Empty or failed frames tolerated in a row inside a series by default. */
    const val DEFAULT_MAX_MISSED_FRAMES = 5
    /** Failed frames in a row before reading is reported unavailable by default. */
    const val DEFAULT_MAX_FAILURES = 20
  }
}
