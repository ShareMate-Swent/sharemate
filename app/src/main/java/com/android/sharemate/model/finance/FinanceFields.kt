// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.finance

/** Shared wire names for ledger documents and financial callable payloads. */
internal object FinanceFields {
  const val ID = "id"
  const val MANUAL_DEBT_ID_PREFIX = "manual-debt-"
  const val EXPENSE_SUBMISSIONS = "expenseSubmissions"
  const val INVENTORY_ONLY = "inventoryOnly"
  const val RECEIPT = "receipt"
  const val HOUSEHOLD_ID = "householdId"
  const val PAID_BY = "paidBy"
  const val AUTHOR_ID = "authorId"
  const val TOTAL_AMOUNT_CENTS = "totalAmountCents"
  const val SHARES = "shares"
  const val PARTICIPANTS = "participants"
  const val CREATED_AT = "createdAt"
  const val VOIDED_AT = "voidedAt"
  const val PAYER_ID = "payerId"
  const val RECIPIENT_ID = "recipientId"
  const val AMOUNT_CENTS = "amountCents"
  const val OPERATION_ID = "operationId"
  const val PENDING_EXPENSE = "pendingExpense"
  const val ORIGINAL = "original"
  const val REPLACEMENT = "replacement"
  const val CREDITOR_NAME = "creditorName"
  /** Account that queued a manual debt; the callable requires it to be the caller. */
  const val SUBMITTER_ID = "submitterId"
}

internal object FinanceFunctions {
  const val CORRECT_RECEIPT = "correctReceipt"
  const val RECORD_MANUAL_DEBT = "recordManualDebt"
  const val CHANGE_MANUAL_DEBT = "changeManualDebt"
  const val RECORD_SETTLEMENT = "recordSettlement"
}
