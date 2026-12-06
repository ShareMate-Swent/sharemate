// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

/** Shared wire names for ledger documents and financial callable payloads. */
internal object FinanceFields {
  const val ID = "id"
  const val MANUAL_DEBT_ID_PREFIX = "manual-debt-"
  const val RECEIPT = "receipt"
  const val HOUSEHOLD_ID = "householdId"
  const val PAID_BY = "paidBy"
  const val TOTAL_AMOUNT_CENTS = "totalAmountCents"
  const val SHARES = "shares"
  const val PAYER_ID = "payerId"
  const val RECIPIENT_ID = "recipientId"
  const val AMOUNT_CENTS = "amountCents"
  /** Account that queued a manual debt; the callable requires it to be the caller. */
  const val SUBMITTER_ID = "submitterId"
}

internal object FinanceFunctions {
  const val RECORD_EXPENSE = "recordExpense"
  const val RECORD_MANUAL_DEBT = "recordManualDebt"
  const val RECORD_SETTLEMENT = "recordSettlement"
}
