// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.finance

import com.android.sharemate.model.finance.FinanceFields.HOUSEHOLD_ID
import com.android.sharemate.model.finance.FinanceFields.ID
import com.android.sharemate.model.finance.FinanceFields.PAID_BY
import com.android.sharemate.model.finance.FinanceFields.RECEIPT
import com.android.sharemate.model.finance.FinanceFields.SHARES
import com.android.sharemate.model.finance.FinanceFields.SUBMITTER_ID
import com.android.sharemate.model.finance.FinanceFields.TOTAL_AMOUNT_CENTS
import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.item.InventorySubmissionFields as RowFields
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.tasks.await

/** Inject a Functions instance configured for [REGION], with the current authenticated session. */
class FirebaseExpenseSubmissionRepository(private val functions: FirebaseFunctions) :
    ExpenseSubmissionRepository {
  override suspend fun deleteReceipt(householdId: String, id: String) {
    val result =
        functions
            .getHttpsCallable("deleteReceipt")
            .call(mapOf("householdId" to householdId, "id" to id))
            .await()
            .data
    check(result == mapOf("id" to id)) { "Unexpected deletion response" }
  }

  override suspend fun correctReceipt(
      correction: com.android.sharemate.model.staging.ReceiptCorrection
  ) {
    fun expense(value: SharedExpense) =
        mapOf(
            ID to value.id,
            HOUSEHOLD_ID to value.householdId,
            PAID_BY to value.paidBy,
            TOTAL_AMOUNT_CENTS to value.totalAmountCents.toString(),
            SHARES to value.shares.mapValues { it.value.toString() })
    fun rows(value: InventorySubmission) =
        value.items.map {
          mapOf(
                  RowFields.ID to it.id,
                  RowFields.NAME to it.name,
                  RowFields.QUANTITY to it.quantity,
                  RowFields.PRICE to it.priceCents?.toString())
              .let { fields ->
                // Keep the original payload for retries of corrections created by older clients.
                if (it.includedInExpense) fields
                else fields + (RowFields.INCLUDED_IN_EXPENSE to false)
              }
              .let { fields ->
                // Unset details are left out for the same reason.
                fields +
                    listOfNotNull(
                        it.category?.let { category -> RowFields.CATEGORY to category.name },
                        it.expirationDate?.let { date ->
                          RowFields.EXPIRATION_DATE to ExpirationDates.formatInput(date)
                        })
              }
        }
    val payload =
        mapOf(
                FinanceFields.OPERATION_ID to correction.operationId,
                "ownerId" to correction.original.ownerId,
                "originalRows" to rows(correction.original),
                "originalTitle" to correction.originalTitle,
                "originalRevision" to correction.originalRevision,
                "rows" to rows(correction.replacement),
                "originalExpense" to correction.original.expense?.let(::expense),
                "expense" to correction.replacement.expense?.let(::expense),
                "title" to correction.title)
            .let { fields ->
              if (correction.replacement.expense != null) fields
              else
                  fields +
                      (RECEIPT to
                          mapOf(
                              ID to correction.original.id,
                              HOUSEHOLD_ID to correction.original.householdId))
            }
    val callable = functions.getHttpsCallable(FinanceFunctions.CORRECT_RECEIPT)
    val response = callable.call(payload).await().data
    check(response == mapOf(FinanceFields.OPERATION_ID to correction.operationId)) {
      "Unexpected correction response"
    }
  }

  /**
   * Recovers a pre-upgrade receipt for the account that queued it. An unavailable recovery endpoint
   * or unconfigured rollout leaves the journal pending for a later sync.
   */
  override suspend fun recordExpense(expense: SharedExpense, submitterId: String): SharedExpense {
    val payload = expensePayload(expense) + (SUBMITTER_ID to submitterId)
    val response = callFinance(FinanceFunctions.RECOVER_LEGACY_RECEIPT_EXPENSE, payload)
    check(response == payload) { "Unexpected receipt recovery response" }
    return expense
  }

  /**
   * Sends a manual debt queued by [submitterId]. The server rejects it unless the authenticated
   * caller is still [submitterId], since the auth token is read after the worker's account check.
   */
  internal suspend fun recordManualDebt(
      expense: SharedExpense,
      submitterId: String
  ): SharedExpense = submitExpense(expense, submitterId, FinanceFunctions.RECORD_MANUAL_DEBT)

  /** Confirms a queued change using the same original snapshot and operation ID on every retry. */
  internal suspend fun changeManualDebt(change: ManualDebtChange) {
    val result =
        callFinance(
            FinanceFunctions.CHANGE_MANUAL_DEBT,
            mapOf(
                FinanceFields.OPERATION_ID to change.operationId,
                FinanceFields.ORIGINAL to expensePayload(change.original),
                FinanceFields.REPLACEMENT to change.replacement?.let(::expensePayload)))
    check(result == mapOf(FinanceFields.OPERATION_ID to change.operationId)) {
      "Unexpected debt change response"
    }
  }

  private suspend fun submitExpense(
      expense: SharedExpense,
      submitterId: String,
      function: String,
  ): SharedExpense {
    val payload = expensePayload(expense) + (SUBMITTER_ID to submitterId)
    check(callFinance(function, payload) == payload) { "Unexpected expense response" }
    return expense
  }

  private fun expensePayload(expense: SharedExpense) =
      mapOf(
          ID to expense.id,
          HOUSEHOLD_ID to expense.householdId,
          PAID_BY to expense.paidBy,
          TOTAL_AMOUNT_CENTS to expense.totalAmountCents.toString(),
          SHARES to expense.shares.mapValues { it.value.toString() },
      )

  private suspend fun callFinance(function: String, payload: Map<String, Any?>): Any? =
      try {
        functions.getHttpsCallable(function).call(payload).await().data
      } catch (error: FirebaseFunctionsException) {
        val reason = FinanceCallablePolicy.rejectionReason(error.code)
        if (reason != null) throw ExpenseRejectedException(reason, error)
        throw error
      }

  companion object {
    /** Uses direct receipt writes and the receipt service for legacy recovery. */
    internal fun forReceipts(
        firestore: com.google.firebase.firestore.FirebaseFirestore,
        auth: com.google.firebase.auth.FirebaseAuth,
        functions: FirebaseFunctions,
    ): ExpenseSubmissionRepository =
        FirestoreReceiptExpenseRepository(
            firestore, { auth.currentUser?.uid }, FirebaseExpenseSubmissionRepository(functions))

    /** Region hosting the financial callables. */
    const val REGION = FinanceCallablePolicy.REGION
  }
}
