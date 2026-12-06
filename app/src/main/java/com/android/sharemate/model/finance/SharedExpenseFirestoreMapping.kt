// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import com.android.sharemate.model.finance.FinanceFields.HOUSEHOLD_ID
import com.android.sharemate.model.finance.FinanceFields.ID
import com.android.sharemate.model.finance.FinanceFields.PAID_BY
import com.android.sharemate.model.finance.FinanceFields.SHARES
import com.android.sharemate.model.finance.FinanceFields.TOTAL_AMOUNT_CENTS
import com.google.firebase.firestore.DocumentSnapshot

/**
 * Reads `households/{householdId}/expenses/{expenseId}`. The document contains exactly `id`
 * (matching its path), `householdId` (matching its path), `paidBy`, `totalAmountCents` as integer
 * CHF cents, and `shares` mapping user IDs to integer cents. [FinanceAmounts] defines the currency
 * policy; this legacy shape contains explicit shares, with no rounding or inferred equal split.
 * Corrupted financial data must fail the whole observation, never disappear.
 */
internal fun DocumentSnapshot.toSharedExpense(householdId: String): SharedExpense {
  val fields = requireNotNull(data) { "Missing expense document data" }
  require(fields.keys == setOf(ID, HOUSEHOLD_ID, PAID_BY, TOTAL_AMOUNT_CENTS, SHARES)) {
    "Unexpected expense fields"
  }
  require(fields[ID] == id && fields[HOUSEHOLD_ID] == householdId) { "Expense path mismatch" }
  val paidBy = requireNotNull(fields[PAID_BY] as? String) { "Invalid expense payer" }
  val total = requireNotNull(fields[TOTAL_AMOUNT_CENTS] as? Long) { "Invalid expense amount" }
  val rawShares = requireNotNull(fields[SHARES] as? Map<*, *>) { "Invalid expense shares" }
  val shares =
      rawShares.entries.associate { (userId, amount) ->
        require(userId is String && amount is Long) { "Invalid expense share entry" }
        userId to amount
      }
  return SharedExpense(id, householdId, paidBy, total, shares)
}
