// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.finance

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.*
import androidx.work.ListenableWorker.Result
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ManualDebtWorkerTest {
  private val debtor = "alice"
  private val received = mutableListOf<SharedExpense>()
  private val submitters = mutableListOf<String>()
  private val changes = mutableListOf<ManualDebtChange>()
  private var signedIn: String? = debtor
  private var failure: Exception? = null
  private var upload: suspend () -> Unit = {}
  private var feedback: ManualDebtFeedback? = null

  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val factory =
      object : WorkerFactory() {
        override fun createWorker(context: Context, name: String, params: WorkerParameters) =
            ManualDebtWorker(context, params, { signedIn }, { changes.add(it) }, feedback) {
                expense,
                submitter ->
              received += expense
              submitters += submitter
              upload()
              failure?.let { throw it }
            }
      }

  @Test
  fun routesStoredCorrectionAndDeletionWithTheirOriginalOperationIds() = runTest {
    val original = SharedExpense("manual-debt-123", "home", "inge", 5000, mapOf(debtor to 5000L))
    val replacement = SharedExpense(original.id, "home", "sara", 6000, mapOf(debtor to 6000L))
    val edit =
        Data.Builder()
            .putAll(debtInput())
            .putString(FinanceFields.OPERATION_ID, "edit")
            .putString(FinanceFields.RECIPIENT_ID, replacement.paidBy)
            .putLong(FinanceFields.AMOUNT_CENTS, replacement.totalAmountCents)
            .build()
    val deletion =
        Data.Builder().putAll(debtInput()).putString(FinanceFields.OPERATION_ID, "delete").build()
    assertTrue(worker(edit).doWork() is Result.Success)
    assertTrue(worker(deletion).doWork() is Result.Success)
    assertEquals(
        listOf(
            ManualDebtChange("edit", original, replacement),
            ManualDebtChange("delete", original, null)),
        changes)
    assertTrue(received.isEmpty())
  }

  private fun debtInput(
      amount: Long = 5000,
      creditor: String = "inge",
      submitter: String? = debtor
  ) =
      workDataOf(
          FinanceFields.ID to "manual-debt-123",
          FinanceFields.HOUSEHOLD_ID to "home",
          FinanceFields.PAID_BY to creditor,
          FinanceFields.PAYER_ID to debtor,
          FinanceFields.TOTAL_AMOUNT_CENTS to amount,
          MANUAL_DEBT_SUBMITTER_KEY to submitter)

  private fun worker(input: Data = debtInput(), attempt: Int = 0): ManualDebtWorker =
      TestListenableWorkerBuilder<ManualDebtWorker>(context)
          .setInputData(input)
          .setRunAttemptCount(attempt)
          .setWorkerFactory(factory)
          .build()

  @Test
  fun persistsWhileOfflineAndUploadsWhenTheNetworkConstraintIsMet() = runTest {
    val inbox = ManualDebtFeedback(context).also { feedback = it }
    val configuration = Configuration.Builder().setWorkerFactory(factory).build()
    WorkManagerTestInitHelper.initializeTestWorkManager(context, configuration)
    val queue = WorkManagerManualDebtQueue(context)
    val expense = SharedExpense("manual-debt-offline", "home", "inge", 5000, mapOf(debtor to 5000L))

    withContext(Dispatchers.Default) {
      withTimeout(10_000) {
        val selfDebt = SharedExpense(expense.id, "home", debtor, 5000, expense.shares)
        val splitDebt =
            SharedExpense(expense.id, "home", "inge", 5000, mapOf(debtor to 2500L, "inge" to 2500L))
        for ((invalid, submitter) in
            listOf(selfDebt to debtor, splitDebt to debtor, expense to "outsider")) {
          assertTrue(
              runCatching { queue.enqueue(invalid, submitter, "Inge") }.exceptionOrNull()
                  is IllegalArgumentException)
        }
        assertTrue(queue.observePending("home", debtor).first().debtIds.isEmpty())

        queue.enqueue(expense, debtor, "Inge")
        assertEquals(setOf(expense.id), queue.observePending("home", debtor).first().debtIds)
        // Another debt is queued next to the first, which is still waiting for the network.
        val secondDebt = SharedExpense("second-debt", "home", "inge", 5000, expense.shares)
        queue.enqueue(secondDebt, debtor, "Inge")
        assertEquals(
            setOf(expense.id, secondDebt.id), queue.observePending("home", debtor).first().debtIds)
        // The same debt is never queued twice while its first request is pending.
        val repeated = runCatching { queue.enqueue(expense, debtor, "Inge") }
        assertTrue(repeated.exceptionOrNull() is IllegalStateException)
        assertTrue(received.isEmpty())
        val workerTag = ManualDebtWorker::class.java.name
        val work = WorkManager.getInstance(context).getWorkInfosByTagFlow(workerTag).first()
        assertEquals(2, work.size)
        assertTrue(work.all { it.state == WorkInfo.State.ENQUEUED })
        val driver = checkNotNull(WorkManagerTestInitHelper.getTestDriver(context))
        driver.setAllConstraintsMet(work.single { debtTag(expense.id) in it.tags }.id)
        queue.observePending("home", debtor).first { it.debtIds == setOf(secondDebt.id) }
        assertEquals(listOf(expense), received)
        // The second debt is refused: only it fails, and nothing is left pending.
        failure = ExpenseRejectedException(ExpenseRejectionReason.PermissionDenied, Exception())
        driver.setAllConstraintsMet(work.single { debtTag(secondDebt.id) in it.tags }.id)
        queue.observePending("home", debtor).first { it.count == 0 }
        assertTrue(inbox.observe("other-account").first().isEmpty())
        val recreated = ManualDebtFeedback(context)
        val outcomes = recreated.observe(debtor).first { it.size == 2 }
        assertEquals(1, outcomes.count { it.succeeded })
        val rejected = outcomes.single { !it.succeeded }
        assertEquals("Inge", rejected.creditorName)
        assertEquals(5000L, rejected.amountCents)
        assertTrue(recreated.claim(rejected))
        assertFalse(inbox.claim(rejected))
        assertEquals(outcomes.single { it.succeeded }, inbox.observe(debtor).first().single())
      }
    }
  }

  @Test
  fun retriesTheSameDebtAfterALostResponse() = runTest {
    failure = IllegalStateException("Response lost")
    assertEquals(Result.retry(), worker().doWork())
    assertEquals(Result.retry(), worker(attempt = 3).doWork())
    assertEquals(Result.failure(), worker(attempt = 4).doWork())
    failure = null
    val committed = worker().doWork()
    assertTrue(committed is Result.Success)
    assertEquals(4, received.size)
    assertEquals(1, received.distinct().size)
    assertEquals(mapOf(debtor to 5000L), received.last().shares)
  }

  @Test
  fun missingCallableFailsOnTheFirstAttempt() = runTest {
    val missing = mock(FirebaseFunctionsException::class.java)
    `when`(missing.code).thenReturn(FirebaseFunctionsException.Code.NOT_FOUND)
    failure = missing
    assertEquals(Result.failure(), worker().doWork())
    assertEquals(1, received.size)
  }

  @Test
  fun waitsForTheOriginalAccountBeforeSending() = runTest {
    signedIn = "another-account"
    assertEquals(Result.retry(), worker().doWork())
    signedIn = null
    assertEquals(Result.retry(), worker().doWork())
    assertEquals(Result.failure(), worker(attempt = 4).doWork())
    assertTrue(received.isEmpty())
  }

  @Test
  fun reportsRejectedDebtAndRetriesExpiredAuthentication() = runTest {
    failure = ExpenseRejectedException(ExpenseRejectionReason.PermissionDenied, Exception())
    assertTrue(worker().doWork() is Result.Failure)
    failure = ExpenseRejectedException(ExpenseRejectionReason.Unauthenticated, Exception())
    assertEquals(Result.retry(), worker().doWork())
    assertEquals(2, received.size)
  }

  @Test
  fun rejectsIncompleteOrInvalidStoredDebtWithoutUploading() = runTest {
    val requiredFields =
        listOf(
            FinanceFields.ID,
            FinanceFields.HOUSEHOLD_ID,
            FinanceFields.PAID_BY,
            FinanceFields.PAYER_ID)
    for (field in requiredFields) {
      val incomplete = Data.Builder().putAll(debtInput().keyValueMap - field).build()
      assertEquals("Missing $field", Result.failure(), worker(incomplete).doWork())
    }
    assertEquals(Result.failure(), worker(debtInput(amount = 0)).doWork())
    assertEquals(Result.failure(), worker(debtInput(creditor = debtor)).doWork())
    assertTrue(received.isEmpty())
  }

  @Test
  fun retriesTimedOutUploadButPropagatesWorkerCancellation() = runTest {
    upload = { awaitCancellation() }
    assertEquals(Result.retry(), worker().doWork())

    val cancelled = CancellationException("Work was stopped")
    upload = { throw cancelled }
    val propagated = runCatching { worker().doWork() }.exceptionOrNull()
    assertTrue(propagated is CancellationException)
    assertEquals(cancelled.message, propagated?.message)
  }

  @Test
  fun retriesPermissionRejectionIfTheAccountChangedDuringUpload() = runTest {
    upload = { signedIn = "another-account" }
    failure = ExpenseRejectedException(ExpenseRejectionReason.PermissionDenied, Exception())
    assertEquals(Result.retry(), worker().doWork())
    assertEquals(mapOf(debtor to 5000L), received.single().shares)
  }

  @Test
  fun unfinishedWorkOfAnOlderAppStaysPendingUntilItFinishes() = runTest {
    WorkManagerTestInitHelper.initializeTestWorkManager(
        context, Configuration.Builder().setWorkerFactory(factory).build())
    val queue = WorkManagerManualDebtQueue(context)
    // The previous app queued one untagged work in a single slot per account and household.
    val older =
        OneTimeWorkRequestBuilder<ManualDebtWorker>()
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(debtInput())
            .build()

    withContext(Dispatchers.Default) {
      withTimeout(10_000) {
        WorkManager.getInstance(context)
            .enqueueUniqueWork(legacyQueueName("home", debtor), ExistingWorkPolicy.KEEP, older)
            .await()
        val pending = queue.observePending("home", debtor).first()
        assertEquals(PendingManualDebts(legacyCount = 1), pending)
        assertEquals(1, pending.count)
        // It names no debt, so it may touch any of them.
        assertTrue(pending.blocksChangeOf("manual-debt-any"))
        // Other accounts and households are not affected.
        assertEquals(PendingManualDebts(), queue.observePending("home", "inge").first())
        assertEquals(PendingManualDebts(), queue.observePending("other", debtor).first())
        checkNotNull(WorkManagerTestInitHelper.getTestDriver(context))
            .setAllConstraintsMet(older.id)
        val finished = queue.observePending("home", debtor).first { it.count == 0 }
        assertFalse(finished.blocksChangeOf("manual-debt-any"))
      }
    }
  }

  @Test
  fun creditorQueueUploadsTheDebtOwedToThem() = runTest {
    val configuration = Configuration.Builder().setWorkerFactory(factory).build()
    WorkManagerTestInitHelper.initializeTestWorkManager(context, configuration)
    val queue = WorkManagerManualDebtQueue(context)
    val creditor = "inge"
    signedIn = creditor
    val expense =
        SharedExpense(
            "manual-debt-owed", "home", creditor, 5000, mapOf(debtor to 2500L, "bob" to 2500L))

    withContext(Dispatchers.Default) {
      withTimeout(10_000) {
        val zeroShare =
            SharedExpense(expense.id, "home", creditor, 1, mapOf(debtor to 1L, "bob" to 0L))
        for ((invalid, submitter) in listOf(expense to debtor, zeroShare to creditor)) {
          assertTrue(
              runCatching { queue.enqueue(invalid, submitter, "Inge") }.exceptionOrNull()
                  is IllegalArgumentException)
        }
        queue.enqueue(expense, creditor, "Alice, Bob")
        assertEquals(setOf(expense.id), queue.observePending("home", creditor).first().debtIds)
        assertTrue(queue.observePending("home", debtor).first().debtIds.isEmpty())
        val work =
            WorkManager.getInstance(context)
                .getWorkInfosByTagFlow(ManualDebtWorker::class.java.name)
                .first()
                .single()
        checkNotNull(WorkManagerTestInitHelper.getTestDriver(context)).setAllConstraintsMet(work.id)
        queue.observePending("home", creditor).first { it.count == 0 }
        assertEquals(listOf(expense), received)
      }
    }
  }

  @Test
  fun waitsForTheSubmittingAccountAndTreatsOlderWorkAsQueuedByTheDebtor() = runTest {
    signedIn = debtor
    assertEquals(Result.retry(), worker(debtInput(submitter = "inge")).doWork())
    signedIn = "inge"
    assertTrue(worker(debtInput(submitter = "inge")).doWork() is Result.Success)
    assertEquals(Result.retry(), worker(debtInput(submitter = null)).doWork())
    signedIn = debtor
    assertTrue(worker(debtInput(submitter = null)).doWork() is Result.Success)
    assertEquals(Result.failure(), worker(debtInput(submitter = "outsider")).doWork())
    assertEquals(2, received.size)
    // The callable gets the queuing account so it can refuse a token from a switched account.
    assertEquals(listOf("inge", debtor), submitters)
  }

  @Test
  fun rejectsMismatchedOrDuplicateStoredDebtors() = runTest {
    signedIn = "inge"
    fun groupInput(debtors: Array<String>, cents: LongArray) =
        Data.Builder()
            .putAll(debtInput(submitter = "inge").keyValueMap - FinanceFields.PAYER_ID)
            .putStringArray(MANUAL_DEBT_DEBTORS_KEY, debtors)
            .putLongArray(MANUAL_DEBT_DEBTOR_CENTS_KEY, cents)
            .build()
    assertEquals(
        Result.failure(), worker(groupInput(arrayOf(debtor, "bob"), longArrayOf(5000))).doWork())
    assertEquals(
        Result.failure(),
        worker(groupInput(arrayOf(debtor, debtor), longArrayOf(2500, 2500))).doWork())
    assertTrue(received.isEmpty())
    assertTrue(
        worker(groupInput(arrayOf(debtor, "bob"), longArrayOf(2500, 2500))).doWork()
            is Result.Success)
    assertEquals(mapOf(debtor to 2500L, "bob" to 2500L), received.single().shares)
  }

  @Test
  fun creditorChangesTheDebtOwedToThemButNeverSwitchesSides() = runTest {
    signedIn = "inge"
    val split =
        SharedExpense(
            "manual-debt-123", "home", "inge", 5000, mapOf(debtor to 2500L, "bob" to 2500L))
    val corrected =
        SharedExpense(split.id, "home", "inge", 6001, mapOf(debtor to 3001L, "bob" to 3000L))
    fun change(operation: String, replacement: Data.Builder.() -> Unit = {}) =
        Data.Builder()
            .putAll(debtInput(submitter = "inge").keyValueMap - FinanceFields.PAYER_ID)
            .putStringArray(MANUAL_DEBT_DEBTORS_KEY, arrayOf(debtor, "bob"))
            .putLongArray(MANUAL_DEBT_DEBTOR_CENTS_KEY, longArrayOf(2500, 2500))
            .putString(FinanceFields.OPERATION_ID, operation)
            .apply(replacement)
            .build()
    fun Data.Builder.replacement(creditor: String, debtors: Array<String>?, cents: LongArray?) {
      putString(REPLACEMENT_CREDITOR_ID, creditor)
      putLong(REPLACEMENT_AMOUNT_CENTS, 6001)
      debtors?.let { putStringArray(REPLACEMENT_DEBTORS_KEY, it) }
      cents?.let { putLongArray(REPLACEMENT_DEBTOR_CENTS_KEY, it) }
    }

    assertTrue(worker(change("delete")).doWork() is Result.Success)
    assertTrue(
        worker(
                change("edit") {
                  replacement("inge", arrayOf(debtor, "bob"), longArrayOf(3001, 3000))
                })
            .doWork() is Result.Success)
    // Work without replacement debtors makes the submitter the debtor: that would switch sides.
    assertEquals(
        Result.failure(), worker(change("flip") { replacement("sara", null, null) }).doWork())
    assertEquals(
        Result.failure(),
        worker(change("mismatch") { replacement("inge", arrayOf(debtor), longArrayOf(3000, 3001)) })
            .doWork())
    assertEquals(
        Result.failure(),
        worker(change("short") { replacement("inge", arrayOf(debtor, "bob"), longArrayOf(1, 1)) })
            .doWork())
    assertEquals(
        listOf(ManualDebtChange("delete", split, null), ManualDebtChange("edit", split, corrected)),
        changes)
    assertTrue(received.isEmpty())
  }

  @Test
  fun queueStoresACreditorCorrectionAndRejectsChangesFromTheOtherSide() = runTest {
    WorkManagerTestInitHelper.initializeTestWorkManager(
        context, Configuration.Builder().setWorkerFactory(factory).build())
    val queue = WorkManagerManualDebtQueue(context)
    signedIn = "inge"
    val split =
        SharedExpense(
            "manual-debt-split", "home", "inge", 5000, mapOf(debtor to 2500L, "bob" to 2500L))
    val own = SharedExpense("manual-debt-own", "home", "inge", 5000, mapOf(debtor to 5000L))
    val movedDebtor = SharedExpense(own.id, "home", "inge", 5000, mapOf("bob" to 5000L))
    val flipped = SharedExpense(split.id, "home", debtor, 5000, mapOf("inge" to 5000L))
    val corrected = SharedExpense(split.id, "home", "inge", 3, mapOf(debtor to 2L, "bob" to 1L))

    withContext(Dispatchers.Default) {
      withTimeout(10_000) {
        for ((change, submitter) in
            listOf(
                ManualDebtChange("split", split, null) to debtor,
                ManualDebtChange("moved", own, movedDebtor) to debtor,
                ManualDebtChange("flipped", split, flipped) to "inge")) {
          assertTrue(
              runCatching { queue.enqueueChange(change, submitter, "Inge") }.exceptionOrNull()
                  is IllegalArgumentException)
        }
        queue.enqueueChange(ManualDebtChange("edit", split, corrected), "inge", "Alice, Bob")
        val work =
            WorkManager.getInstance(context)
                .getWorkInfosByTagFlow(ManualDebtWorker::class.java.name)
                .first()
                .single()
        checkNotNull(WorkManagerTestInitHelper.getTestDriver(context)).setAllConstraintsMet(work.id)
        queue.observePending("home", "inge").first { it.count == 0 }
        assertEquals(listOf(ManualDebtChange("edit", split, corrected)), changes)
      }
    }
  }
}
