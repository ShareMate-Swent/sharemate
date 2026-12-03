// Co-authored-by: OpenAI Codex <noreply@openai.com>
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
  private var signedIn: String? = debtor
  private var failure: Exception? = null
  private var upload: suspend () -> Unit = {}

  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val factory =
      object : WorkerFactory() {
        override fun createWorker(context: Context, name: String, params: WorkerParameters) =
            ManualDebtWorker(context, params, { signedIn }) {
              received += it
              upload()
              failure?.let { throw it }
            }
      }

  private fun debtInput(amount: Long = 5000, creditor: String = "inge") =
      workDataOf(
          FinanceFields.ID to "manual-debt-123",
          FinanceFields.HOUSEHOLD_ID to "home",
          FinanceFields.PAID_BY to creditor,
          FinanceFields.PAYER_ID to debtor,
          FinanceFields.TOTAL_AMOUNT_CENTS to amount)

  private fun worker(input: Data = debtInput(), attempt: Int = 0): ManualDebtWorker =
      TestListenableWorkerBuilder<ManualDebtWorker>(context)
          .setInputData(input)
          .setRunAttemptCount(attempt)
          .setWorkerFactory(factory)
          .build()

  @Test
  fun persistsWhileOfflineAndUploadsWhenTheNetworkConstraintIsMet() = runTest {
    val configuration = Configuration.Builder().setWorkerFactory(factory).build()
    WorkManagerTestInitHelper.initializeTestWorkManager(context, configuration)
    val queue = WorkManagerManualDebtQueue(context)
    val expense = SharedExpense("manual-debt-offline", "home", "inge", 5000, mapOf(debtor to 5000L))

    withContext(Dispatchers.Default) {
      withTimeout(10_000) {
        val selfDebt = SharedExpense(expense.id, "home", debtor, 5000, expense.shares)
        val splitDebt =
            SharedExpense(expense.id, "home", "inge", 5000, mapOf(debtor to 2500L, "inge" to 2500L))
        for (invalid in listOf(selfDebt, splitDebt)) {
          assertTrue(
              runCatching { queue.enqueue(invalid) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertEquals(ManualDebtStatus.IDLE, queue.observe("home", debtor).first())

        queue.enqueue(expense)
        assertEquals(ManualDebtStatus.PENDING, queue.observe("home", debtor).first())
        val secondDebt = SharedExpense("second-debt", "home", "inge", 5000, expense.shares)
        val duplicate = runCatching { queue.enqueue(secondDebt) }
        assertTrue(duplicate.exceptionOrNull() is IllegalStateException)
        assertTrue(received.isEmpty())
        val workerTag = ManualDebtWorker::class.java.name
        val work =
            WorkManager.getInstance(context).getWorkInfosByTagFlow(workerTag).first().single()
        assertEquals(WorkInfo.State.ENQUEUED, work.state)
        checkNotNull(WorkManagerTestInitHelper.getTestDriver(context)).setAllConstraintsMet(work.id)
        queue.observe("home", debtor).first { it == ManualDebtStatus.RECORDED }
        assertEquals(listOf(expense), received)
        queue.enqueue(secondDebt)
        assertEquals(ManualDebtStatus.PENDING, queue.observe("home", debtor).first())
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
}
