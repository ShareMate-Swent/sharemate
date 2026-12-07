// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import com.android.sharemate.model.finance.FinanceFields.AMOUNT_CENTS
import com.android.sharemate.model.finance.FinanceFields.AUTHOR_ID
import com.android.sharemate.model.finance.FinanceFields.CREATED_AT
import com.android.sharemate.model.finance.FinanceFields.HOUSEHOLD_ID
import com.android.sharemate.model.finance.FinanceFields.ID
import com.android.sharemate.model.finance.FinanceFields.PAID_BY
import com.android.sharemate.model.finance.FinanceFields.PARTICIPANTS
import com.android.sharemate.model.finance.FinanceFields.PAYER_ID
import com.android.sharemate.model.finance.FinanceFields.RECIPIENT_ID
import com.android.sharemate.model.finance.FinanceFields.SHARES
import com.android.sharemate.model.finance.FinanceFields.TOTAL_AMOUNT_CENTS
import com.android.sharemate.model.finance.FinanceFields.VOIDED_AT
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import java.time.Instant

/** Parses both ledger shapes; each malformed document is handled by the observing repository. */
internal fun DocumentSnapshot.toLedgerExpense(householdId: String): SharedExpense {
  val fields = requireNotNull(data) { "Missing expense data" }
  require(fields[ID] == id && fields[HOUSEHOLD_ID] == householdId) { "Expense path mismatch" }
  val paidBy = requireNotNull(fields[PAID_BY] as? String) { "Invalid expense payer" }
  val total = requireNotNull(fields[TOTAL_AMOUNT_CENTS] as? Long) { "Invalid expense amount" }
  val voidedAt = optionalInstant(fields, VOIDED_AT)
  val common = setOf(ID, HOUSEHOLD_ID, PAID_BY, TOTAL_AMOUNT_CENTS)
  return if (SHARES in fields) {
    require(fields.keys == common + SHARES || fields.keys == common + SHARES + VOIDED_AT) {
      "Unexpected legacy expense fields"
    }
    val rawShares = requireNotNull(fields[SHARES] as? Map<*, *>) { "Invalid expense shares" }
    val shares =
        rawShares.entries.associate { (userId, amount) ->
          require(userId is String && amount is Long) { "Invalid expense share entry" }
          userId to amount
        }
    SharedExpense.fromLegacy(id, householdId, paidBy, total, shares, voidedAt)
  } else {
    val required = common + AUTHOR_ID + PARTICIPANTS + CREATED_AT
    val allowed = required + VOIDED_AT
    require(fields.keys.containsAll(required) && allowed.containsAll(fields.keys)) {
      "Unexpected expense fields"
    }
    val rawParticipants =
        requireNotNull(fields[PARTICIPANTS] as? List<*>) { "Invalid participants" }
    val participants =
        rawParticipants.map { requireNotNull(it as? String) { "Invalid participant ID" } }
    SharedExpense.fromParticipants(
        id,
        householdId,
        paidBy,
        total,
        participants,
        authorId = requireNotNull(fields[AUTHOR_ID] as? String) { "Invalid expense author" },
        createdAt = pendingCreatedAt(fields),
        voidedAt = voidedAt,
    )
  }
}

/** Parses a legacy settlement or the new server-timestamped, optionally voided shape. */
internal fun DocumentSnapshot.toLedgerSettlement(householdId: String): Settlement {
  val fields = requireNotNull(data) { "Missing settlement data" }
  val common = setOf(ID, HOUSEHOLD_ID, PAYER_ID, RECIPIENT_ID, AMOUNT_CENTS)
  require(
      fields.keys == common ||
          fields.keys == common + VOIDED_AT ||
          fields.keys == common + CREATED_AT ||
          fields.keys == common + CREATED_AT + VOIDED_AT) {
        "Unexpected settlement fields"
      }
  require(fields[ID] == id && fields[HOUSEHOLD_ID] == householdId) { "Settlement path mismatch" }
  val amount = requireNotNull(fields[AMOUNT_CENTS] as? Long) { "Invalid settlement amount" }
  if (CREATED_AT in fields) {
    require(amount <= FinanceAmounts.MAX_EXPENSE_CENTS) { "Settlement amount exceeds the limit" }
  }
  return Settlement(
      id,
      householdId,
      requireNotNull(fields[PAYER_ID] as? String) { "Invalid settlement payer" },
      requireNotNull(fields[RECIPIENT_ID] as? String) { "Invalid settlement recipient" },
      amount,
      createdAt = if (CREATED_AT in fields) pendingCreatedAt(fields) else null,
      voidedAt = optionalInstant(fields, VOIDED_AT),
  )
}

private fun DocumentSnapshot.pendingCreatedAt(fields: Map<String, Any>): Instant? {
  val value = fields[CREATED_AT]
  if (value is Timestamp) return value.asInstant()
  require(value == null && metadata.hasPendingWrites()) { "Invalid $CREATED_AT" }
  return getTimestamp(CREATED_AT, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.asInstant()
}

private fun DocumentSnapshot.optionalInstant(fields: Map<String, Any>, field: String): Instant? {
  if (field !in fields) return null
  val value = fields[field]
  if (value is Timestamp) return value.asInstant()
  require(value == null) { "Invalid $field" }
  return if (metadata.hasPendingWrites()) {
    getTimestamp(field, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.asInstant()
  } else {
    null
  }
}

private fun Timestamp.asInstant(): Instant = Instant.ofEpochSecond(seconds, nanoseconds.toLong())
