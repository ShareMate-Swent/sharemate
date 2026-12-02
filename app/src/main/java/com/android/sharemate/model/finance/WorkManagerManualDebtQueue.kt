// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import android.content.Context
import androidx.work.*
import com.android.sharemate.model.finance.FinanceFields.HOUSEHOLD_ID
import com.android.sharemate.model.finance.FinanceFields.ID
import com.android.sharemate.model.finance.FinanceFields.PAID_BY
import com.android.sharemate.model.finance.FinanceFields.PAYER_ID
import com.android.sharemate.model.finance.FinanceFields.TOTAL_AMOUNT_CENTS
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeout

private const val RESULT_ORDER = "resultOrder"
private const val UPLOAD_TIMEOUT_MS = 60_000L

private fun queueName(householdId: String, debtorId: String) =
    "manual-debt:${householdId.length}:$householdId:$debtorId"

/** Stores the immutable payload in WorkManager before attempting the authenticated upload. */
class WorkManagerManualDebtQueue(context: Context) : ManualDebtQueue {
  private val workManager = WorkManager.getInstance(context.applicationContext)

  override fun observe(householdId: String, debtorId: String): Flow<ManualDebtStatus> =
      workManager
          .getWorkInfosForUniqueWorkFlow(queueName(householdId, debtorId))
          .map { work ->
            if (work.any { !it.state.isFinished }) {
              ManualDebtStatus.PENDING
            } else {
              when (work.maxByOrNull { it.outputData.getLong(RESULT_ORDER, 0) }?.state) {
                WorkInfo.State.SUCCEEDED -> ManualDebtStatus.RECORDED
                WorkInfo.State.FAILED -> ManualDebtStatus.FAILED
                else -> ManualDebtStatus.IDLE
              }
            }
          }
          .distinctUntilChanged()

  override suspend fun enqueue(expense: SharedExpense) {
    val (debtor, amount) = expense.shares.entries.single()
    require(debtor != expense.paidBy && amount == expense.totalAmountCents)
    val work =
        OneTimeWorkRequestBuilder<ManualDebtWorker>()
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(
                workDataOf(
                    ID to expense.id,
                    HOUSEHOLD_ID to expense.householdId,
                    PAID_BY to expense.paidBy,
                    PAYER_ID to debtor,
                    TOTAL_AMOUNT_CENTS to amount))
            .build()
    workManager
        .enqueueUniqueWork(queueName(expense.householdId, debtor), ExistingWorkPolicy.KEEP, work)
        .await()
    check(workManager.getWorkInfoByIdFlow(work.id).first() != null) {
      "Another manual debt is already pending"
    }
  }
}

/** Retries an uncertain upload with the exact stored payload and operation ID. */
class ManualDebtWorker
internal constructor(
    context: Context,
    params: WorkerParameters,
    private val currentUserId: () -> String?,
    private val record: suspend (SharedExpense) -> Unit,
) : CoroutineWorker(context, params) {
  /** WorkManager entry point wired to the authenticated financial callable. */
  constructor(
      context: Context,
      params: WorkerParameters
  ) : this(
      context,
      params,
      { FirebaseAuth.getInstance().currentUser?.uid },
      { expense ->
        FirebaseExpenseSubmissionRepository(
                FirebaseFunctions.getInstance(FinanceCallablePolicy.REGION))
            .recordManualDebt(expense)
      })

  override suspend fun doWork(): Result {
    val id = inputData.getString(ID) ?: return Result.failure()
    val household = inputData.getString(HOUSEHOLD_ID) ?: return Result.failure()
    val creditor = inputData.getString(PAID_BY) ?: return Result.failure()
    val debtor = inputData.getString(PAYER_ID) ?: return Result.failure()
    val amount = inputData.getLong(TOTAL_AMOUNT_CENTS, 0)
    if (amount <= 0 || debtor == creditor) return Result.failure()
    if (currentUserId() != debtor) return Result.retry()
    val expense = SharedExpense(id, household, creditor, amount, mapOf(debtor to amount))
    return try {
      withTimeout(UPLOAD_TIMEOUT_MS) { record(expense) }
      Result.success(workDataOf(RESULT_ORDER to System.currentTimeMillis()))
    } catch (_: TimeoutCancellationException) {
      Result.retry()
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (rejected: ExpenseRejectedException) {
      if (rejected.reason == ExpenseRejectionReason.Unauthenticated || currentUserId() != debtor)
          Result.retry()
      else Result.failure(workDataOf(RESULT_ORDER to System.currentTimeMillis()))
    } catch (_: Exception) {
      Result.retry()
    }
  }
}
