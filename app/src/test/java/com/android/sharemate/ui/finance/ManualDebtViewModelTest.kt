// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import androidx.lifecycle.ViewModelStore
import com.android.sharemate.model.finance.*
import com.android.sharemate.model.finance.FinanceAmounts.MAX_EXPENSE_CENTS
import com.android.sharemate.model.finance.PendingManualDebts
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ManualDebtViewModelTest {
  private val dispatcher = StandardTestDispatcher()
  private val store = ViewModelStore()
  private val pending = MutableStateFlow(PendingManualDebts())
  private var operation = "stable"

  private operator fun PendingManualDebts.plus(debtId: String) = copy(debtIds = debtIds + debtId)

  private val queued = mutableListOf<SharedExpense>()
  private val credits = mutableListOf<SharedExpense>()
  private val confirmations = mutableListOf<CompletableDeferred<Result<Unit>>>()
  private val submitters = mutableListOf<String>()
  private val names = mutableListOf<String>()
  private val changes = mutableListOf<ManualDebtChange>()
  private val changeSubmitters = mutableListOf<String>()
  private val changeNames = mutableListOf<String>()
  private var failSave = false
  private lateinit var queue: ManualDebtQueue
  private lateinit var model: ManualDebtViewModel

  @Before
  fun setup() {
    Dispatchers.setMain(dispatcher)
    queue =
        object : ManualDebtQueue {
          override fun observePending(householdId: String, submitterId: String) =
              pending.also {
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
            pending.value += expense.id
          }

          override suspend fun enqueueChange(
              change: ManualDebtChange,
              submitterId: String,
              counterpartyName: String
          ) {
            check(!pending.value.blocksChangeOf(change.original.id)) {
              "A change of this debt is already pending"
            }
            changes += change
            changeSubmitters += submitterId
            changeNames += counterpartyName
            pending.value += change.original.id
          }
        }
    val direct =
        object : DirectExpenseRepository {
          override fun queueNewExpense(expense: SharedExpense): ExpenseCreation.Queued {
            val confirmation = CompletableDeferred<Result<Unit>>()
            credits += expense
            confirmations += confirmation
            return ExpenseCreation.Queued(confirmation)
          }

          override suspend fun recoverExpense(expense: SharedExpense): ExpenseCreation =
              error("A fresh credit must be queued directly")
        }
    model = ManualDebtViewModel(queue, direct, "home", "alice") { operation }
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
        pending.value = PendingManualDebts()
        runCurrent()
        assertTrue(model.delete(debt, "Inge"))
        runCurrent()
        assertEquals(ManualDebtChange("stable", debt, null), changes.last())
      }

  @Test
  fun queuesOnlyTheDebtorsShareAndLetsASecondDebtJoinTheFirstOneWaiting() =
      runTest(dispatcher) {
        runCurrent()
        assertTrue(model.submit("inge", 5000, "Inge"))
        // A repeated tap is refused while the first request is still being saved here.
        assertFalse(model.submit("inge", 5000, "Inge"))
        runCurrent()
        assertEquals(
            listOf(
                SharedExpense("manual-debt-stable", "home", "inge", 5000, mapOf("alice" to 5000L))),
            queued)
        assertEquals(ManualDebtStatus.PENDING, model.state.value)
        assertEquals(1, model.pendingCount.value)
        operation = "second"
        assertTrue(model.submit("inge", 700, "Inge"))
        runCurrent()
        assertEquals(listOf("manual-debt-stable", "manual-debt-second"), queued.map { it.id })
        assertEquals(2, model.pendingCount.value)
        assertEquals(setOf("manual-debt-stable", "manual-debt-second"), pending.value.debtIds)
        pending.value = PendingManualDebts()
        runCurrent()
        assertEquals(ManualDebtStatus.IDLE, model.state.value)
        assertEquals(0, model.pendingCount.value)
        operation = "third"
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
  fun routeWithoutDirectWriterStillAcceptsLegacyCreditorDebt() =
      runTest(dispatcher) {
        val legacy = ManualDebtViewModel(queue, null, "home", "alice") { operation }
        store.put("legacy", legacy)
        runCurrent()
        assertTrue(legacy.submit("inge", 5000, "Inge", ManualDebtDirection.OWED_TO_ME))
        runCurrent()
        assertEquals(
            listOf(
                SharedExpense("manual-debt-stable", "home", "alice", 5000, mapOf("inge" to 5000L))),
            queued)
        assertTrue(credits.isEmpty())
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
            listOf(SharedExpense.fromParticipants("stable", "home", "alice", 5000, listOf("inge"))),
            credits)
        assertTrue(queued.isEmpty())
        assertEquals(ManualDebtStatus.PENDING, model.state.value)
        assertEquals(1, model.pendingCount.value)
        assertEquals(setOf("stable"), model.pendingDirectDebtIds.first())
        operation = "second"
        assertTrue(model.submit("inge", 300, "Inge", ManualDebtDirection.OWED_TO_ME))
        runCurrent()
        assertEquals(2, credits.size)
        assertEquals(2, model.pendingCount.value)
        assertEquals(setOf("stable", "second"), model.pendingDirectDebtIds.first())
        // The first debt is refused: the second keeps waiting and the refusal stays visible.
        confirmations[0].complete(Result.failure(IllegalStateException("Rejected")))
        runCurrent()
        assertEquals(ManualDebtStatus.FAILED, model.state.value)
        assertEquals(1, model.pendingCount.value)
        confirmations[1].complete(Result.success(Unit))
        runCurrent()
        assertEquals(ManualDebtStatus.FAILED, model.state.value)
        assertEquals(0, model.pendingCount.value)
        assertTrue(model.pendingDirectDebtIds.first().isEmpty())
        assertFalse(model.creditorDebtConfirmed.first())
        operation = "third"
        assertTrue(model.submit("inge", 5000, "Inge", ManualDebtDirection.I_OWE))
        runCurrent()
        assertEquals(ManualDebtStatus.PENDING, model.state.value)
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
        confirmations.single().complete(Result.success(Unit))
        runCurrent()
        assertEquals(ManualDebtStatus.RECORDED, model.state.value)
        assertTrue(model.submit(group, 1001, ManualDebtDirection.OWED_TO_ME, "Bob, Inge"))
        runCurrent()
        assertEquals(mapOf("bob" to 1L, "inge" to 1L), credits.first().shares)
        assertEquals(mapOf("bob" to 501L, "inge" to 500L), credits.last().shares)
        assertTrue(queued.isEmpty())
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
        pending.value = PendingManualDebts()
        runCurrent()
        assertTrue(model.delete(owed, "Bob, Inge"))
        runCurrent()
        assertEquals(ManualDebtChange("stable", owed, null), changes.last())
        // The creditor queues both changes, labelled with the debtors' names.
        assertEquals(listOf("alice", "alice"), changeSubmitters)
        assertEquals(listOf("Inge", "Bob, Inge"), changeNames)
      }

  @Test
  fun aDebtWhoseChangeIsPendingIsNotQueuedAgainAndOthersAreUnaffected() =
      runTest(dispatcher) {
        runCurrent()
        val debt = SharedExpense("manual-debt-entry", "home", "inge", 5000, mapOf("alice" to 5000L))
        val other = SharedExpense("manual-debt-other", "home", "bob", 900, mapOf("alice" to 900L))
        assertTrue(model.correct(debt, setOf("inge"), 4000, "Inge"))
        runCurrent()
        assertEquals(setOf(debt.id), model.pendingDebts.first().debtIds)
        // A second change of the same debt is refused at once and nothing is queued.
        assertFalse(model.delete(debt, "Inge"))
        runCurrent()
        assertEquals(1, changes.size)
        // Another debt is not blocked by the pending one.
        operation = "other-change"
        assertTrue(model.delete(other, "Bob"))
        runCurrent()
        assertEquals(2, changes.size)
        assertEquals(ManualDebtStatus.PENDING, model.state.value)
        assertEquals(2, model.pendingCount.value)
      }

  @Test
  fun workOfAnOlderAppHoldsEveryChangeBackUntilItFinishesButNotNewDebts() =
      runTest(dispatcher) {
        runCurrent()
        val debt = SharedExpense("manual-debt-entry", "home", "inge", 5000, mapOf("alice" to 5000L))
        // An offline upgrade: the old app's request names no debt, so it may touch this one.
        pending.value = PendingManualDebts(legacyCount = 1)
        runCurrent()
        assertEquals(1, model.pendingCount.value)
        assertEquals(ManualDebtStatus.PENDING, model.state.value)
        assertFalse(model.correct(debt, setOf("inge"), 4000, "Inge"))
        assertFalse(model.delete(debt, "Inge"))
        assertTrue(changes.isEmpty())
        assertTrue(model.submit("inge", 700, "Inge"))
        runCurrent()
        assertEquals(listOf("manual-debt-stable"), queued.map { it.id })
        pending.value = PendingManualDebts(setOf("manual-debt-stable"))
        runCurrent()
        assertTrue(model.delete(debt, "Inge"))
        runCurrent()
        assertEquals(1, changes.size)
      }

  @Test
  fun nothingIsWrittenUntilTheQueueIsKnown() =
      runTest(dispatcher) {
        val unknown =
            object : ManualDebtQueue {
              override fun observePending(householdId: String, submitterId: String) =
                  MutableSharedFlow<PendingManualDebts>()

              override suspend fun enqueue(expense: SharedExpense, s: String, name: String) =
                  error("The queue is not known yet")

              override suspend fun enqueueChange(change: ManualDebtChange, s: String, n: String) =
                  error("The queue is not known yet")
            }
        val waiting = ManualDebtViewModel(unknown, null, "home", "alice") { operation }
        store.put("waiting", waiting)
        runCurrent()
        assertNull(waiting.state.value)
        assertEquals(0, waiting.pendingCount.value)
        assertEquals(PendingManualDebts(), waiting.pendingDebts.first())
        assertFalse(waiting.submit("inge", 5000, "Inge"))
      }
}
