// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import java.time.Instant
import java.util.Collections

/**
 * A shared expense in [FinanceAmounts.CURRENCY_CODE] cents. Older records carry explicit shares;
 * new records carry participants and derive their shares through [EqualSplit].
 *
 * Shares include every participant's agreed amount; zero shares are allowed. The payer need not
 * consume a share. IDs are opaque and must not be blank. Validation does not establish household
 * membership or authorization; the trusted backend must enforce those independently.
 */
class SharedExpense
private constructor(
    val id: String,
    val householdId: String,
    val paidBy: String,
    val totalAmountCents: Long,
    shares: Map<String, Long>,
    participantIds: List<String>?,
    val createdAt: Instant?,
    val voidedAt: Instant?,
) {
  val shares: Map<String, Long> = Collections.unmodifiableMap(LinkedHashMap(shares))
  /** Null for a legacy record with explicit shares. */
  val participants: List<String>? =
      participantIds?.let { Collections.unmodifiableList(ArrayList(it)) }

  /** Builds an expense with the legacy, explicit-shares representation. */
  constructor(
      id: String,
      householdId: String,
      paidBy: String,
      totalAmountCents: Long,
      shares: Map<String, Long>,
  ) : this(id, householdId, paidBy, totalAmountCents, shares, null, null, null)

  init {
    require(id.isNotBlank()) { "Expense ID must not be blank" }
    require(householdId.isNotBlank()) { "Household ID must not be blank" }
    require(paidBy.isNotBlank()) { "Payer ID must not be blank" }
    require(totalAmountCents > 0) { "Expense amount must be positive" }
    require(this.shares.isNotEmpty()) { "Expense shares must not be empty" }
    var remaining = totalAmountCents
    this.shares.forEach { (userId, amount) ->
      require(userId.isNotBlank()) { "Participant ID must not be blank" }
      require(amount >= 0 && amount <= remaining) { "Invalid expense share" }
      remaining -= amount
    }
    require(remaining == 0L) { "Expense shares must sum to the total" }
    if (participants != null) {
      require(shares == EqualSplit.allocate(totalAmountCents, participants)) {
        "Expense shares do not match participants"
      }
    }
  }

  companion object {
    /**
     * Builds the new participant-based shape. A missing [createdAt] represents a write that the
     * server has not acknowledged yet; the repository writes the server timestamp.
     */
    fun fromParticipants(
        id: String,
        householdId: String,
        paidBy: String,
        totalAmountCents: Long,
        participants: Collection<String>,
        createdAt: Instant? = null,
        voidedAt: Instant? = null,
    ): SharedExpense {
      require(totalAmountCents <= FinanceAmounts.MAX_EXPENSE_CENTS) {
        "Expense amount exceeds the purchase limit"
      }
      val ordered = participants.sorted()
      return SharedExpense(
          id,
          householdId,
          paidBy,
          totalAmountCents,
          EqualSplit.allocate(totalAmountCents, ordered),
          ordered,
          createdAt,
          voidedAt,
      )
    }

    /** Rehydrates an older explicit-shares record, optionally voided by a trusted writer. */
    internal fun fromLegacy(
        id: String,
        householdId: String,
        paidBy: String,
        totalAmountCents: Long,
        shares: Map<String, Long>,
        voidedAt: Instant?,
    ): SharedExpense =
        SharedExpense(id, householdId, paidBy, totalAmountCents, shares, null, null, voidedAt)
  }

  override fun equals(other: Any?): Boolean =
      other is SharedExpense &&
          id == other.id &&
          householdId == other.householdId &&
          paidBy == other.paidBy &&
          totalAmountCents == other.totalAmountCents &&
          shares == other.shares &&
          participants == other.participants &&
          createdAt == other.createdAt &&
          voidedAt == other.voidedAt

  override fun hashCode(): Int {
    var result = id.hashCode()
    result = 31 * result + householdId.hashCode()
    result = 31 * result + paidBy.hashCode()
    result = 31 * result + totalAmountCents.hashCode()
    result = 31 * result + shares.hashCode()
    result = 31 * result + (participants?.hashCode() ?: 0)
    result = 31 * result + (createdAt?.hashCode() ?: 0)
    return 31 * result + (voidedAt?.hashCode() ?: 0)
  }

  override fun toString(): String =
      "SharedExpense(id=$id, householdId=$householdId, paidBy=$paidBy, " +
          "totalAmountCents=$totalAmountCents, shares=$shares, participants=$participants, " +
          "createdAt=$createdAt, voidedAt=$voidedAt)"
}
