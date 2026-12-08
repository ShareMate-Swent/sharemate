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
  private val names = mutableListOf<String>()
  private val changes = mutableListOf<ManualDebtChange>()
  private val changeSubmitters = mutableListOf<String>()
  private val changeNames = mutableListOf<String>()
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

          override suspend fun enqueue(
              expense: SharedExpense,
              submitterId: String,
              counterpartyName: String
          ) {
            if (failSave) error("Local storage unavailable")
            queued += expense
            submitters += submitterId
            names += counterpartyName
            stored.value = ManualDebtStatus.PENDING
          }

          override suspend fun enqueueChange(
              change: ManualDebtChange,
              submitterId: String,
              counterpartyName: String
          ) {
            changes += change
            changeSubmitters += submitterId
            changeNames += counterpartyName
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
        assertFalse(model.correct(debt, setOf("sara"), 0, "Sara"))
        assertFalse(model.correct(debt, setOf("inge"), 5000, "Inge"))
        assertFalse(model.correct(debt, setOf("sara", "inge"), 5000, "Inge, Sara"))
        assertTrue(model.correct(debt, setOf("sara"), 1250, "Sara"))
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

  @Test
  fun owedToMeMakesTheUserTheCreditorAndTheMemberTheOnlyDebtor() =
      runTest(dispatcher) {
        runCurrent()
        assertFalse(model.submit("alice", 5000, "Inge", ManualDebtDirection.OWED_TO_ME))
        assertFalse(model.submit("inge", 0, "Inge", ManualDebtDirection.OWED_TO_ME))
        assertTrue(model.submit("inge", 5000, "Inge", ManualDebtDirection.OWED_TO_ME))
        runCurrent()
        assertEquals(
            listOf(
                SharedExpense("manual-debt-stable", "home", "alice", 5000, mapOf("inge" to 5000L))),
            queued)
        assertEquals(listOf("alice"), submitters)
        assertFalse(model.submit("inge", 5000, "Inge", ManualDebtDirection.I_OWE))
      }

  @Test
  fun owedToMeSplitsTheTotalBetweenSeveralMembers() =
      runTest(dispatcher) {
        runCurrent()
        val group = setOf("inge", "bob")
        assertFalse(model.submit(group, 1001, ManualDebtDirection.I_OWE, "Bob, Inge"))
        assertFalse(
            model.submit(group + "alice", 1001, ManualDebtDirection.OWED_TO_ME, "Bob, Inge"))
        assertFalse(model.submit(emptySet(), 1001, ManualDebtDirection.OWED_TO_ME, "Bob, Inge"))
        assertFalse(model.submit(group, 1, ManualDebtDirection.OWED_TO_ME, "Bob, Inge"))
        assertTrue(model.submit(group, 2, ManualDebtDirection.OWED_TO_ME, "Bob, Inge"))
        runCurrent()
        stored.value = ManualDebtStatus.RECORDED
        runCurrent()
        assertTrue(model.submit(group, 1001, ManualDebtDirection.OWED_TO_ME, "Bob, Inge"))
        runCurrent()
        assertEquals(mapOf("bob" to 1L, "inge" to 1L), queued.first().shares)
        assertEquals(
            SharedExpense(
                "manual-debt-stable", "home", "alice", 1001, mapOf("bob" to 501L, "inge" to 500L)),
            queued.last())
        assertEquals(listOf("alice", "alice"), submitters)
        // The sync result names the debtors, not the user who is the creditor.
        assertEquals(listOf("Bob, Inge", "Bob, Inge"), names)
      }

  @Test
  fun creditorCorrectsAndDeletesTheDebtOwedToThemWithoutSwitchingSides() =
      runTest(dispatcher) {
        runCurrent()
        val owed =
            SharedExpense(
                "manual-debt-owed", "home", "alice", 5000, mapOf("inge" to 2500L, "bob" to 2500L))
        assertEquals(ManualDebtDirection.OWED_TO_ME, model.directionOf(owed))
        assertFalse(model.correct(owed, setOf("inge", "bob"), 5000, "Bob, Inge"))
        assertFalse(model.correct(owed, setOf("inge", "alice"), 5000, "Alice, Inge"))
        assertFalse(model.correct(owed, setOf("inge", "bob"), 1, "Bob, Inge"))
        assertTrue(model.correct(owed, setOf("inge"), 500, "Inge"))
        runCurrent()
        assertEquals(
            ManualDebtChange(
                "stable",
                owed,
                SharedExpense(owed.id, "home", "alice", 500, mapOf("inge" to 500L))),
            changes.single())
        stored.value = ManualDebtStatus.RECORDED
        runCurrent()
        assertTrue(model.delete(owed, "Bob, Inge"))
        runCurrent()
        assertEquals(ManualDebtChange("stable", owed, null), changes.last())
        // The creditor queues both changes, labelled with the debtors' names.
        assertEquals(listOf("alice", "alice"), changeSubmitters)
        assertEquals(listOf("Inge", "Bob, Inge"), changeNames)
      }
}
