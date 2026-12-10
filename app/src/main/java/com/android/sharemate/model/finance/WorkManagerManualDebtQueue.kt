// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeout

private const val MAX_UPLOAD_ATTEMPTS = 5
private const val UPLOAD_TIMEOUT_MS = 60_000L
private const val MAX_CREDITOR_LABEL_LENGTH = 200
internal const val REPLACEMENT_CREDITOR_ID = "replacementCreditorId"
internal const val REPLACEMENT_AMOUNT_CENTS = "replacementAmountCents"

/** Work input key naming the account that queued the debt; absent in work queued by older apps. */
internal const val MANUAL_DEBT_SUBMITTER_KEY = "submittedBy"

/** Work input keys of the debtors' ids and their cents, in the same order. */
internal const val MANUAL_DEBT_DEBTORS_KEY = "debtorIds"
internal const val MANUAL_DEBT_DEBTOR_CENTS_KEY = "debtorCents"

/**
 * Work input keys of a replacement's debtors and cents; absent when the submitter is its debtor.
 */
internal const val REPLACEMENT_DEBTORS_KEY = "replacementDebtorIds"
internal const val REPLACEMENT_DEBTOR_CENTS_KEY = "replacementDebtorCents"

/**
 * True when [expense] is a manual debt that [submitterId] may record: positive shares that add up
 * to the total, no share for the creditor, and either the creditor submits it or its only debtor.
 */
internal fun isValidManualDebt(expense: SharedExpense, submitterId: String): Boolean {
  val shares = expense.shares
  return shares.isNotEmpty() &&
      expense.paidBy !in shares &&
      shares.values.all { it > 0 } &&
      shares.values.sum() == expense.totalAmountCents &&
      (submitterId == expense.paidBy || shares.keys == setOf(submitterId))
}

/** WorkManager states of an operation that the server has not finished yet. */
private val UNFINISHED_STATES =
    setOf(WorkInfo.State.BLOCKED, WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING)

/**
 * Unique name of the operation on the debt [debtId]. Each debt has its own slot, so debts never
 * wait for each other, while a second change of the same debt is refused until the first finishes.
 */
private fun queueName(householdId: String, submitterId: String, debtId: String) =
    "manual-debt-op:${householdId.length}:$householdId:${submitterId.length}:$submitterId:$debtId"

/**
 * Unique name of the single slot that apps before per-debt queues used for [submitterId] in
 * [householdId]. Its work carries no tag and names no debt.
 */
internal fun legacyQueueName(householdId: String, submitterId: String) =
    "manual-debt:${householdId.length}:$householdId:$submitterId"

/** Tag shared by every operation of [submitterId] in [householdId], to find the unfinished. */
private fun queueTag(householdId: String, submitterId: String) =
    "manual-debt-queue:${householdId.length}:$householdId:$submitterId"

private const val DEBT_TAG_PREFIX = "manual-debt-id:"

/** Tag naming the debt an operation is about, read back by [pendingDebtIds]. */
internal fun debtTag(debtId: String) = "$DEBT_TAG_PREFIX$debtId"

/** IDs of the debts that the unfinished [work] is about. */
private fun pendingDebtIds(work: List<WorkInfo>): Set<String> =
    work
        .filter { it.state in UNFINISHED_STATES }
        .flatMap { it.tags }
        .filter { it.startsWith(DEBT_TAG_PREFIX) }
        .mapTo(mutableSetOf()) { it.removePrefix(DEBT_TAG_PREFIX) }

/** Stores the immutable payload in WorkManager before attempting the authenticated upload. */
class WorkManagerManualDebtQueue(context: Context) : ManualDebtQueue {
  private val workManager = WorkManager.getInstance(context.applicationContext)

  override fun observePending(householdId: String, submitterId: String): Flow<PendingManualDebts> =
      combine(
              workManager.getWorkInfosByTagFlow(queueTag(householdId, submitterId)),
              workManager.getWorkInfosForUniqueWorkFlow(
                  legacyQueueName(householdId, submitterId))) { tagged, legacy ->
                PendingManualDebts(
                    pendingDebtIds(tagged), legacy.count { it.state in UNFINISHED_STATES })
              }
          .distinctUntilChanged()

  override suspend fun enqueue(
      expense: SharedExpense,
      submitterId: String,
      counterpartyName: String
  ) {
    require(isValidManualDebt(expense, submitterId))
    enqueueWork(expense, submitterId, counterpartyName, null)
  }

  override suspend fun enqueueChange(
      change: ManualDebtChange,
      submitterId: String,
      counterpartyName: String
  ) {
    require(change.isValidFor(submitterId))
    enqueueWork(change.original, submitterId, counterpartyName, change)
  }

  private suspend fun enqueueWork(
      expense: SharedExpense,
      submitterId: String,
      counterpartyName: String,
      change: ManualDebtChange?,
  ) {
    val debtors = expense.shares.keys.toList()
    val replacementShares = change?.replacement?.shares?.entries?.toList()
    val work =
        OneTimeWorkRequestBuilder<ManualDebtWorker>()
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag(queueTag(expense.householdId, submitterId))
            .addTag(debtTag(expense.id))
            .setInputData(
                workDataOf(
                    ID to expense.id,
                    HOUSEHOLD_ID to expense.householdId,
                    PAID_BY to expense.paidBy,
                    TOTAL_AMOUNT_CENTS to expense.totalAmountCents,
                    MANUAL_DEBT_DEBTORS_KEY to debtors.toTypedArray(),
                    MANUAL_DEBT_DEBTOR_CENTS_KEY to
                        debtors.map(expense.shares::getValue).toLongArray(),
                    MANUAL_DEBT_SUBMITTER_KEY to submitterId,
                    CREDITOR_NAME to counterpartyName.take(MAX_CREDITOR_LABEL_LENGTH),
                    OPERATION_ID to change?.operationId,
                    REPLACEMENT_CREDITOR_ID to change?.replacement?.paidBy,
                    REPLACEMENT_AMOUNT_CENTS to change?.replacement?.totalAmountCents,
                    REPLACEMENT_DEBTORS_KEY to replacementShares?.map { it.key }?.toTypedArray(),
                    REPLACEMENT_DEBTOR_CENTS_KEY to
                        replacementShares?.map { it.value }?.toLongArray()))
            .build()
    workManager
        .enqueueUniqueWork(
            queueName(expense.householdId, submitterId, expense.id), ExistingWorkPolicy.KEEP, work)
        .await()
    check(workManager.getWorkInfoByIdFlow(work.id).first() != null) {
      "A change of this debt is already pending"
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
    private val record: suspend (SharedExpense, String) -> Unit,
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
      { expense, submitter -> expenseSubmitter().recordManualDebt(expense, submitter) })

  override suspend fun doWork(): Result {
    val id = inputData.getString(ID) ?: return Result.failure()
    val household = inputData.getString(HOUSEHOLD_ID) ?: return Result.failure()
    val creditor = inputData.getString(PAID_BY) ?: return Result.failure()
    val amount = inputData.getLong(TOTAL_AMOUNT_CENTS, 0)
    val shares =
        storedShares(MANUAL_DEBT_DEBTORS_KEY, MANUAL_DEBT_DEBTOR_CENTS_KEY) {
          inputData.getString(PAYER_ID)?.let { mapOf(it to amount) }
        } ?: return Result.failure()
    // Work queued before either side could record a debt was always queued by its only debtor.
    val submitter =
        inputData.getString(MANUAL_DEBT_SUBMITTER_KEY)
            ?: shares.keys.singleOrNull()
            ?: return Result.failure()
    // SharedExpense rejects a corrupt payload (such as a non-positive total) by throwing.
    val expense = runCatching { SharedExpense(id, household, creditor, amount, shares) }.getOrNull()
    if (expense == null || !isValidManualDebt(expense, submitter)) return Result.failure()
    val operationId = inputData.getString(OPERATION_ID)
    val replacement =
        (inputData.getString(REPLACEMENT_CREDITOR_ID)
                ?: inputData.getString(FinanceFields.RECIPIENT_ID))
            ?.let { replacementCreditor ->
              val cents =
                  inputData.getLong(REPLACEMENT_AMOUNT_CENTS, inputData.getLong(AMOUNT_CENTS, 0))
              // Without stored debtors, the submitter is the replacement's only debtor.
              val debtors =
                  storedShares(REPLACEMENT_DEBTORS_KEY, REPLACEMENT_DEBTOR_CENTS_KEY) {
                    mapOf(submitter to cents)
                  } ?: return Result.failure()
              runCatching { SharedExpense(id, household, replacementCreditor, cents, debtors) }
                  .getOrNull() ?: return Result.failure()
            }
    val pending = operationId?.let { ManualDebtChange(it, expense, replacement) }
    // The submitter changes only a debt they can change, and stays on the same side of it.
    if (pending != null && !pending.isValidFor(submitter)) return Result.failure()
    val result =
        sync(submitter) { if (pending == null) record(expense, submitter) else change(pending) }
    if (result != SyncResult.RETRY) {
      feedback?.publish(
          this.id,
          submitter,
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

  /**
   * Debtor shares from the arrays stored under [debtorsKey] and [centsKey], or [legacy] when work
   * queued by an older app stored neither.
   */
  private fun storedShares(
      debtorsKey: String,
      centsKey: String,
      legacy: () -> Map<String, Long>?
  ): Map<String, Long>? {
    val debtors = inputData.getStringArray(debtorsKey)
    val cents = inputData.getLongArray(centsKey)
    if (debtors == null && cents == null) return legacy()
    if (debtors == null || cents == null || debtors.size != cents.size) return null
    if (debtors.toSet().size != debtors.size) return null
    return debtors.zip(cents.toList()).toMap()
  }

  private suspend fun sync(submitter: String, upload: suspend () -> Unit): SyncResult {
    // The token is fetched after this check, so the callable also requires the caller to match.
    if (currentUserId() != submitter) return retryOrFail()
    return try {
      withTimeout(UPLOAD_TIMEOUT_MS) { upload() }
      SyncResult.CONFIRMED
    } catch (_: TimeoutCancellationException) {
      retryOrFail()
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (rejected: ExpenseRejectedException) {
      if (rejected.reason == ExpenseRejectionReason.Unauthenticated || currentUserId() != submitter)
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
