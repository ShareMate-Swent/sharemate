// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.finance

/** The one equal split shared by purchase preview, manual debts, and ledger records. */
object EqualSplit {
  /**
   * Splits [totalCents] in stable user-ID order. The manual-debt flow accepts an empty selection
   * and repeated IDs before its own validation; preserve that behavior for existing callers.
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

  /**
   * Allocates a validated ledger total. Unlike [shares], rejects malformed persisted inputs.
   * Membership and authorization still belong to the writer and Firestore rules.
   */
  fun allocate(totalCents: Long, participantIds: Collection<String>): Map<String, Long> {
    require(totalCents > 0) { "Expense amount must be positive" }
    require(participantIds.isNotEmpty()) { "Participants must not be empty" }
    require(participantIds.all { it.isNotBlank() }) { "Participant IDs must not be blank" }
    require(participantIds.size == participantIds.toSet().size) { "Duplicate participant ID" }
    return shares(totalCents, participantIds)
  }
}
