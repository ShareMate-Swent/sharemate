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
  private val changes = mutableListOf<ManualDebtChange>()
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

          override suspend fun enqueue(expense: SharedExpense, creditorName: String) {
            if (failSave) error("Local storage unavailable")
            queued += expense
            stored.value = ManualDebtStatus.PENDING
          }

          override suspend fun enqueueChange(change: ManualDebtChange, creditorName: String) {
            changes += change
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
  fun queuesCorrectionsAndDeletionOnlyForAnOwnedDebtInThisHousehold() =
      runTest(dispatcher) {
        runCurrent()
        val debt = SharedExpense("manual-debt-entry", "home", "inge", 5000, mapOf("alice" to 5000L))
        val other = SharedExpense(debt.id, "other", "inge", 5000, debt.shares)
        val receipt = SharedExpense("receipt", "home", "inge", 5000, debt.shares)
        val foreignDebt = SharedExpense(debt.id, "home", "inge", 5000, mapOf("sara" to 5000L))
        val splitDebt =
            SharedExpense(debt.id, "home", "inge", 5000, mapOf("alice" to 2500L, "sara" to 2500L))
        val selfDebt = SharedExpense(debt.id, "home", "alice", 5000, debt.shares)
        assertFalse(model.delete(other, "Inge"))
        assertFalse(model.delete(receipt, "Inge"))
        assertFalse(model.delete(foreignDebt, "Inge"))
        assertFalse(model.delete(splitDebt, "Inge"))
        assertFalse(model.delete(selfDebt, "Alice"))
        assertFalse(model.correct(debt, "sara", 0, "Sara"))
        assertFalse(model.correct(debt, "inge", 5000, "Inge"))
        assertTrue(model.correct(debt, "sara", 1250, "Sara"))
        assertFalse(model.delete(debt, "Inge"))
        runCurrent()
        assertEquals(
            ManualDebtChange(
                "stable",
                debt,
                SharedExpense(debt.id, "home", "sara", 1250, mapOf("alice" to 1250L))),
            changes.single())
        stored.value = ManualDebtStatus.RECORDED
        runCurrent()
        assertTrue(model.delete(debt, "Inge"))
        runCurrent()
        assertEquals(ManualDebtChange("stable", debt, null), changes.last())
      }

  @Test
  fun queuesOnlyTheDebtorsShareAndRejectsDuplicateTapsUntilSynced() =
      runTest(dispatcher) {
        runCurrent()
        assertTrue(model.submit("inge", 5000, "Inge"))
        assertFalse(model.submit("inge", 5000, "Inge"))
        runCurrent()
        assertEquals(
            listOf(
                SharedExpense("manual-debt-stable", "home", "inge", 5000, mapOf("alice" to 5000L))),
            queued)
        assertEquals(ManualDebtStatus.PENDING, model.state.value)
        assertFalse(model.submit("inge", 5000, "Inge"))
        stored.value = ManualDebtStatus.RECORDED
        runCurrent()
        assertEquals(ManualDebtStatus.RECORDED, model.state.value)
        assertTrue(model.submit("inge", MAX_EXPENSE_CENTS, "Inge"))
      }

  @Test
  fun rejectsInvalidAmountsAndAllowsRetryWhenLocalQueueFails() =
      runTest(dispatcher) {
        runCurrent()
        assertFalse(model.submit("alice", 1, "Inge"))
        assertFalse(model.submit("", 1, "Inge"))
        assertFalse(model.submit("inge", 0, "Inge"))
        assertFalse(model.submit("inge", MAX_EXPENSE_CENTS + 1, "Inge"))
        assertTrue(queued.isEmpty())
        failSave = true
        assertTrue(model.submit("inge", 1, "Inge"))
        runCurrent()
        assertEquals(ManualDebtStatus.FAILED, model.state.value)
        failSave = false
        assertTrue(model.submit("inge", 1, "Inge"))
        runCurrent()
        assertEquals(1L, queued.single().totalAmountCents)
        assertEquals(ManualDebtStatus.PENDING, model.state.value)
      }
}
