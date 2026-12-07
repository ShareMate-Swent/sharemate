// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.finance

/** The one equal split shared by the purchase preview and manual debts. */
object EqualSplit {
  /**
   * Splits [totalCents] equally between [participants]. They are ordered by user id, and the first
   * `totalCents % size` of them get one extra cent, so every device computes the same shares.
   *
   * @return An empty map when [participants] is empty.
   */
  fun shares(totalCents: Long, participants: Collection<String>): Map<String, Long> {
    if (participants.isEmpty()) return emptyMap()
    val ordered = participants.distinct().sorted()
    val base = totalCents / ordered.size
    val remainder = totalCents % ordered.size
    return ordered
        .mapIndexed { index, uid -> uid to base + if (index.toLong() < remainder) 1L else 0L }
        .toMap()
  }
}
