// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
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
  private val submitters = mutableListOf<String>()
  private var failSave = false
  private lateinit var model: ManualDebtViewModel

  @Before
  fun setup() {
    Dispatchers.setMain(dispatcher)
    val queue =
        object : ManualDebtQueue {
          override fun observe(householdId: String, submitterId: String) =
              stored.also {
                assertEquals("home", householdId)
                assertEquals("alice", submitterId)
              }

          override suspend fun enqueue(expense: SharedExpense, submitterId: String) {
            if (failSave) error("Local storage unavailable")
            queued += expense
            submitters += submitterId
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

  @Test
  fun owedToMeMakesTheUserTheCreditorAndTheMemberTheOnlyDebtor() =
      runTest(dispatcher) {
        runCurrent()
        assertFalse(model.submit("alice", 5000, ManualDebtDirection.OWED_TO_ME))
        assertFalse(model.submit("inge", 0, ManualDebtDirection.OWED_TO_ME))
        assertTrue(model.submit("inge", 5000, ManualDebtDirection.OWED_TO_ME))
        runCurrent()
        assertEquals(
            listOf(
                SharedExpense("manual-debt-stable", "home", "alice", 5000, mapOf("inge" to 5000L))),
            queued)
        assertEquals(listOf("alice"), submitters)
        assertFalse(model.submit("inge", 5000, ManualDebtDirection.I_OWE))
      }

  @Test
  fun owedToMeSplitsTheTotalBetweenSeveralMembers() =
      runTest(dispatcher) {
        runCurrent()
        val group = setOf("inge", "bob")
        assertFalse(model.submit(group, 1001, ManualDebtDirection.I_OWE))
        assertFalse(model.submit(group + "alice", 1001, ManualDebtDirection.OWED_TO_ME))
        assertFalse(model.submit(emptySet(), 1001, ManualDebtDirection.OWED_TO_ME))
        assertFalse(model.submit(group, 1, ManualDebtDirection.OWED_TO_ME))
        assertTrue(model.submit(group, 2, ManualDebtDirection.OWED_TO_ME))
        runCurrent()
        stored.value = ManualDebtStatus.RECORDED
        runCurrent()
        assertTrue(model.submit(group, 1001, ManualDebtDirection.OWED_TO_ME))
        runCurrent()
        assertEquals(mapOf("bob" to 1L, "inge" to 1L), queued.first().shares)
        assertEquals(
            SharedExpense(
                "manual-debt-stable", "home", "alice", 1001, mapOf("bob" to 501L, "inge" to 500L)),
            queued.last())
        assertEquals(listOf("alice", "alice"), submitters)
      }
}
