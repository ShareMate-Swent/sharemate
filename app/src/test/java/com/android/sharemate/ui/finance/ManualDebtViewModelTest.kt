// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.finance

import androidx.lifecycle.ViewModelStore
import com.android.sharemate.model.finance.*
import com.android.sharemate.model.finance.FinanceAmounts.MAX_EXPENSE_CENTS
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ManualDebtViewModelTest {
  private val dispatcher = StandardTestDispatcher()
  private val store = ViewModelStore()
  private val stored = MutableStateFlow(ManualDebtStatus.IDLE)
  private val queued = mutableListOf<SharedExpense>()
  private var failSave = false
  private lateinit var model: ManualDebtViewModel

  @Before
  fun setup() {
    Dispatchers.setMain(dispatcher)
    val queue =
        object : ManualDebtQueue {
          override fun observe(householdId: String, debtorId: String) =
              stored.also {
                assertEquals("home", householdId)
                assertEquals("alice", debtorId)
              }

          override suspend fun enqueue(expense: SharedExpense) {
            if (failSave) error("Local storage unavailable")
            queued += expense
            stored.value = ManualDebtStatus.PENDING
          }
        }
    model = ManualDebtViewModel(queue, "home", "alice") { "stable" }
    store.put("manual", model)
  }

  @After
  fun tearDown() {
    store.clear()
    Dispatchers.resetMain()
  }

  @Test
  fun queuesOnlyTheDebtorsShareAndRejectsDuplicateTapsUntilSynced() =
      runTest(dispatcher) {
        runCurrent()
        assertTrue(model.submit("inge", 5000))
        assertFalse(model.submit("inge", 5000))
        runCurrent()
        assertEquals(
            listOf(
                SharedExpense("manual-debt-stable", "home", "inge", 5000, mapOf("alice" to 5000L))),
            queued)
        assertEquals(ManualDebtStatus.PENDING, model.state.value)
        assertFalse(model.submit("inge", 5000))
        stored.value = ManualDebtStatus.RECORDED
        runCurrent()
        assertEquals(ManualDebtStatus.RECORDED, model.state.value)
        assertTrue(model.submit("inge", MAX_EXPENSE_CENTS))
      }

  @Test
  fun rejectsInvalidAmountsAndAllowsRetryWhenLocalQueueFails() =
      runTest(dispatcher) {
        runCurrent()
        assertFalse(model.submit("alice", 1))
        assertFalse(model.submit("", 1))
        assertFalse(model.submit("inge", 0))
        assertFalse(model.submit("inge", MAX_EXPENSE_CENTS + 1))
        assertTrue(queued.isEmpty())
        failSave = true
        assertTrue(model.submit("inge", 1))
        runCurrent()
        assertEquals(ManualDebtStatus.FAILED, model.state.value)
        failSave = false
        assertTrue(model.submit("inge", 1))
        runCurrent()
        assertEquals(1L, queued.single().totalAmountCents)
        assertEquals(ManualDebtStatus.PENDING, model.state.value)
      }
}
