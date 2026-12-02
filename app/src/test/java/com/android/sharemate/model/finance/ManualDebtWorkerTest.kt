// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.*
import androidx.work.ListenableWorker.Result
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ManualDebtWorkerTest {
  private val debtor = "alice"
  private val received = mutableListOf<SharedExpense>()
  private var signedIn: String? = debtor
  private var failure: Exception? = null

  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val factory =
      object : WorkerFactory() {
        override fun createWorker(context: Context, name: String, params: WorkerParameters) =
            ManualDebtWorker(context, params, { signedIn }) {
              received += it
              failure?.let { throw it }
            }
      }

  private fun worker(amount: Long = 5000): ManualDebtWorker =
      TestListenableWorkerBuilder<ManualDebtWorker>(context)
          .setInputData(
              workDataOf(
                  FinanceFields.ID to "manual-debt-123",
                  FinanceFields.HOUSEHOLD_ID to "home",
                  FinanceFields.PAID_BY to "inge",
                  FinanceFields.PAYER_ID to debtor,
                  FinanceFields.TOTAL_AMOUNT_CENTS to amount))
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
        queue.enqueue(expense)
        assertEquals(ManualDebtStatus.PENDING, queue.observe("home", debtor).first())
        assertTrue(received.isEmpty())
        val workerTag = ManualDebtWorker::class.java.name
        val work =
            WorkManager.getInstance(context).getWorkInfosByTagFlow(workerTag).first().single()
        assertEquals(WorkInfo.State.ENQUEUED, work.state)
        checkNotNull(WorkManagerTestInitHelper.getTestDriver(context)).setAllConstraintsMet(work.id)
        queue.observe("home", debtor).first { it == ManualDebtStatus.RECORDED }
        assertEquals(listOf(expense), received)
      }
    }
  }

  @Test
  fun retriesTheSameDebtAfterALostResponse() = runTest {
    failure = IllegalStateException("Response lost")
    assertEquals(Result.retry(), worker().doWork())
    failure = null
    val committed = worker().doWork()
    assertTrue(committed is Result.Success)
    assertEquals(2, received.size)
    assertEquals(received[0], received[1])
    assertEquals(mapOf(debtor to 5000L), received[1].shares)
  }

  @Test
  fun waitsForTheOriginalAccountBeforeSending() = runTest {
    signedIn = "another-account"
    assertEquals(Result.retry(), worker().doWork())
    signedIn = null
    assertEquals(Result.retry(), worker().doWork())
    assertTrue(received.isEmpty())
  }

  @Test
  fun reportsRejectedDebtAndRetriesExpiredAuthentication() = runTest {
    failure = ExpenseRejectedException(ExpenseRejectionReason.PermissionDenied, Exception())
    assertTrue(worker().doWork() is Result.Failure)
    failure = ExpenseRejectedException(ExpenseRejectionReason.Unauthenticated, Exception())
    assertEquals(Result.retry(), worker().doWork())
    assertTrue(worker(amount = 0).doWork() is Result.Failure)
    assertEquals(2, received.size)
  }
}
