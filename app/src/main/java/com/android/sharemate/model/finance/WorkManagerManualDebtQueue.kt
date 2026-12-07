// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import android.content.Context
import androidx.work.*
import com.android.sharemate.model.finance.FinanceFields.AMOUNT_CENTS
import com.android.sharemate.model.finance.FinanceFields.CREDITOR_NAME
import com.android.sharemate.model.finance.FinanceFields.HOUSEHOLD_ID
import com.android.sharemate.model.finance.FinanceFields.ID
import com.android.sharemate.model.finance.FinanceFields.OPERATION_ID
import com.android.sharemate.model.finance.FinanceFields.PAID_BY
import com.android.sharemate.model.finance.FinanceFields.PAYER_ID
import com.android.sharemate.model.finance.FinanceFields.TOTAL_AMOUNT_CENTS
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeout

private const val MAX_UPLOAD_ATTEMPTS = 5
private const val UPLOAD_TIMEOUT_MS = 60_000L
private const val MAX_CREDITOR_LABEL_LENGTH = 200
internal const val REPLACEMENT_CREDITOR_ID = "replacementCreditorId"
internal const val REPLACEMENT_AMOUNT_CENTS = "replacementAmountCents"

private fun queueName(householdId: String, debtorId: String) =
    "manual-debt:${householdId.length}:$householdId:$debtorId"

/** Stores the immutable payload in WorkManager before attempting the authenticated upload. */
class WorkManagerManualDebtQueue(context: Context) : ManualDebtQueue {
  private val workManager = WorkManager.getInstance(context.applicationContext)

  override fun observe(householdId: String, debtorId: String): Flow<ManualDebtStatus> =
      workManager
          .getWorkInfosForUniqueWorkFlow(queueName(householdId, debtorId))
          .map { work ->
            // KEEP retains unfinished work and replaces it only after that work finishes.
            when (work.singleOrNull()?.state) {
              WorkInfo.State.SUCCEEDED -> ManualDebtStatus.RECORDED
              WorkInfo.State.FAILED -> ManualDebtStatus.FAILED
              WorkInfo.State.BLOCKED,
              WorkInfo.State.ENQUEUED,
              WorkInfo.State.RUNNING -> ManualDebtStatus.PENDING
              else -> ManualDebtStatus.IDLE
            }
          }
          .distinctUntilChanged()

  override suspend fun enqueue(expense: SharedExpense, creditorName: String) =
      enqueueWork(expense, creditorName, null)

  override suspend fun enqueueChange(change: ManualDebtChange, creditorName: String) =
      enqueueWork(change.original, creditorName, change)

  private suspend fun enqueueWork(
      expense: SharedExpense,
      creditorName: String,
      change: ManualDebtChange?,
  ) {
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
                    TOTAL_AMOUNT_CENTS to amount,
                    CREDITOR_NAME to creditorName.take(MAX_CREDITOR_LABEL_LENGTH),
                    OPERATION_ID to change?.operationId,
                    REPLACEMENT_CREDITOR_ID to change?.replacement?.paidBy,
                    REPLACEMENT_AMOUNT_CENTS to change?.replacement?.totalAmountCents))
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
    private val change: suspend (ManualDebtChange) -> Unit = {},
    private val feedback: ManualDebtFeedback? = null,
    private val record: suspend (SharedExpense) -> Unit,
) : CoroutineWorker(context, params) {
  private enum class SyncResult {
    CONFIRMED,
    FAILED,
    CONFLICT,
    RETRY,
  }

  /** WorkManager entry point wired to the authenticated financial callable. */
  constructor(
      context: Context,
      params: WorkerParameters
  ) : this(
      context,
      params,
      { FirebaseAuth.getInstance().currentUser?.uid },
      { change -> expenseSubmitter().changeManualDebt(change) },
      ManualDebtFeedback(context),
      { expense -> expenseSubmitter().recordManualDebt(expense) })

  override suspend fun doWork(): Result {
    val id = inputData.getString(ID) ?: return Result.failure()
    val household = inputData.getString(HOUSEHOLD_ID) ?: return Result.failure()
    val creditor = inputData.getString(PAID_BY) ?: return Result.failure()
    val debtor = inputData.getString(PAYER_ID) ?: return Result.failure()
    val amount = inputData.getLong(TOTAL_AMOUNT_CENTS, 0)
    if (amount <= 0 || debtor == creditor) return Result.failure()
    val expense = SharedExpense(id, household, creditor, amount, mapOf(debtor to amount))
    val operationId = inputData.getString(OPERATION_ID)
    val replacement =
        (inputData.getString(REPLACEMENT_CREDITOR_ID)
                ?: inputData.getString(FinanceFields.RECIPIENT_ID))
            ?.let {
              val cents =
                  inputData.getLong(REPLACEMENT_AMOUNT_CENTS, inputData.getLong(AMOUNT_CENTS, 0))
              if (cents <= 0 || it.isBlank() || it == debtor) return Result.failure()
              SharedExpense(id, household, it, cents, mapOf(debtor to cents))
            }
    val result =
        sync(debtor) {
          if (operationId == null) record(expense)
          else change(ManualDebtChange(operationId, expense, replacement))
        }
    if (result != SyncResult.RETRY) {
      feedback?.publish(
          this.id,
          debtor,
          inputData.getString(CREDITOR_NAME)?.takeUnless { it == (replacement ?: expense).paidBy },
          replacement?.totalAmountCents ?: amount,
          succeeded = result == SyncResult.CONFIRMED,
          conflict = operationId != null && result == SyncResult.CONFLICT)
    }
    return when (result) {
      SyncResult.CONFIRMED -> Result.success()
      SyncResult.FAILED,
      SyncResult.CONFLICT -> Result.failure()
      SyncResult.RETRY -> Result.retry()
    }
  }

  private suspend fun sync(debtor: String, upload: suspend () -> Unit): SyncResult {
    if (currentUserId() != debtor) return retryOrFail()
    return try {
      withTimeout(UPLOAD_TIMEOUT_MS) { upload() }
      SyncResult.CONFIRMED
    } catch (_: TimeoutCancellationException) {
      retryOrFail()
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (rejected: ExpenseRejectedException) {
      if (rejected.reason == ExpenseRejectionReason.Unauthenticated || currentUserId() != debtor)
          retryOrFail()
      else if (rejected.reason == ExpenseRejectionReason.FailedPrecondition) SyncResult.CONFLICT
      else SyncResult.FAILED
    } catch (unavailable: FirebaseFunctionsException) {
      if (unavailable.code == FirebaseFunctionsException.Code.NOT_FOUND) SyncResult.FAILED
      else retryOrFail()
    } catch (_: Exception) {
      retryOrFail()
    }
  }

  private fun retryOrFail(): SyncResult =
      if (runAttemptCount < MAX_UPLOAD_ATTEMPTS - 1) SyncResult.RETRY else SyncResult.FAILED
}

private fun expenseSubmitter() =
    FirebaseExpenseSubmissionRepository(FirebaseFunctions.getInstance(FinanceCallablePolicy.REGION))
