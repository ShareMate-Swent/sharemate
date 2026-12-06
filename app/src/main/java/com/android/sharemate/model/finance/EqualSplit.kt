// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

/** Allocates integer cents equally in stable user-ID order on every device. */
object EqualSplit {
  /**
   * Gives each participant an equal share and the first IDs one remainder cent each.
   *
   * @throws IllegalArgumentException if the total is non-positive or participant IDs are empty,
   *   blank, or repeated. Allocation does not establish household membership or authorization;
   *   writers and security rules must enforce them.
   */
  fun allocate(totalCents: Long, participantIds: Collection<String>): Map<String, Long> {
    require(totalCents > 0) { "Expense amount must be positive" }
    require(participantIds.isNotEmpty()) { "Participants must not be empty" }
    require(participantIds.all { it.isNotBlank() }) { "Participant IDs must not be blank" }
    require(participantIds.size == participantIds.toSet().size) { "Duplicate participant ID" }
    val ordered = participantIds.sorted()
    val base = totalCents / ordered.size
    val remainder = totalCents % ordered.size
    return ordered
        .mapIndexed { index, uid -> uid to base + if (index.toLong() < remainder) 1L else 0L }
        .toMap()
  }
}
