// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.*
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ManualDebtWorkerTest {
  private val debtor = "alice"
  private val received = mutableListOf<SharedExpense>()
  private var signedIn: String? = debtor
  private var failure: Exception? = null

  private fun worker(amount: Long = 5000): ManualDebtWorker {
    val parameters = mock(WorkerParameters::class.java)
    `when`(parameters.inputData)
        .thenReturn(
            workDataOf(
                FinanceFields.ID to "manual-debt-123",
                FinanceFields.HOUSEHOLD_ID to "home",
                FinanceFields.PAID_BY to "inge",
                FinanceFields.PAYER_ID to debtor,
                FinanceFields.TOTAL_AMOUNT_CENTS to amount))
    return ManualDebtWorker(
        ApplicationProvider.getApplicationContext<Context>(), parameters, { signedIn }) {
          received += it
          failure?.let { throw it }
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
