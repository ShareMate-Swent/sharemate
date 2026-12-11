// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.android.sharemate.model.auth.*
import com.android.sharemate.model.finance.*
import com.android.sharemate.model.household.*
import java.time.Instant
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.*

@OptIn(ExperimentalCoroutinesApi::class)
class SettlementViewModelTest {
  private val dispatcher = StandardTestDispatcher()
  private val session = MutableStateFlow<AuthSession?>(AuthSession("alice", null))
  private val auth = mock(AuthRepository::class.java)
  private val households = mock(HouseholdRepository::class.java)
  private val home = Household(id = "home", memberIds = listOf("alice", "bob"))
  private val expense = SharedExpense("e", "home", "bob", 1500, mapOf("alice" to 1500L))
  private val ledger = MutableStateFlow(snapshot())
  private val submitted = MutableStateFlow(emptySet<String>())
  private val unconfirmed = MutableStateFlow(emptySet<String>())
  private val requests = mutableListOf<Settlement>()
  private val retries = mutableListOf<Settlement>()
  private val voidRequests = mutableListOf<Pair<Settlement, Boolean>>()
  private var voidAnswer = CompletableDeferred<Unit>()
  private var answer = CompletableDeferred<Settlement>()
  private var listenerFailure = false
  private var silent = false
  private var nextOperation = 0
  private var subscriptions = 0
  private val store = ViewModelStore()
  private val repository =
      object : HouseholdFinanceRepository {
        override fun observeHouseholdFinances(householdId: String) = flow {
          subscriptions++
          if (listenerFailure) error("denied")
          if (silent) awaitCancellation()
          emitAll(ledger)
        }

        override fun observeExpenseSubmissions(householdId: String, userId: String) = submitted

        override suspend fun recordSettlement(settlement: Settlement): Settlement {
          requests += settlement
          return answer.await()
        }

        override suspend fun retrySettlement(settlement: Settlement): Settlement {
          retries += settlement
          return recordSettlement(settlement)
        }

        override suspend fun setSettlementVoided(settlement: Settlement, voided: Boolean) {
          voidRequests += settlement to voided
          voidAnswer.await()
        }
      }

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    `when`(auth.session).thenReturn(session)
  }

  @After
  fun tearDown() {
    store.clear()
    Dispatchers.resetMain()
  }

  private suspend fun create(
      saved: SavedStateHandle = SavedStateHandle(),
      household: Household? = home,
      profiles: com.android.sharemate.model.profile.UserProfileRepository? = null,
      expenseChanges: ExpenseChangesViewModel? = null,
      owner: ViewModelStore = store,
  ): SettlementViewModel {
    `when`(households.getHousehold("home")).thenReturn(household)
    return SettlementViewModel(
            repository,
            households,
            auth,
            "home",
            "alice",
            unconfirmed,
            saved,
            dispatcher,
            profiles,
            expenseChanges) {
              "operation-${nextOperation++}"
            }
        .also { owner.put("vm${owner.keys().size}", it) }
  }

  private fun snapshot(vararg payments: Settlement) =
      HouseholdFinanceSnapshot("home", listOf(expense), payments.toList())

  private fun pending(payment: Settlement) =
      HouseholdFinanceSnapshot(
          "home",
          listOf(expense),
          listOf(payment),
          isSynced = false,
          pendingSettlementIds = setOf(payment.id),
      )

  private fun ready(vm: SettlementViewModel) = vm.state.value as SettlementUiState.Ready

  private fun debt(vm: SettlementViewModel) = ready(vm).summary.debts.single()

  private fun remaining(vm: SettlementViewModel) =
      ready(vm).summary.netBalancesCents.getValue("bob")

  @Test
  fun expenseControlsOnlyExposeEligiblePayerRecords() = runTest {
    val changes = mock(ExpenseChangesRepository::class.java)
    val owned = directExpense("owned")
    val uncreated = directExpense("uncreated", createdAt = null)
    val otherPayer = directExpense("other", paidBy = "bob")
    val debtorAuthored =
        SharedExpense.fromParticipants(
            "debtor-authored",
            "home",
            "alice",
            100,
            listOf("bob"),
            authorId = "bob",
            createdAt = Instant.EPOCH)
    val debt = directExpense("${FinanceFields.MANUAL_DEBT_ID_PREFIX}debt")
    ledger.value =
        HouseholdFinanceSnapshot(
            "home",
            listOf(owned, uncreated, otherPayer, debtorAuthored, debt, expense),
            emptyList())
    val vm = create(expenseChanges = ExpenseChangesViewModel(changes))
    val withoutWriter = create()
    advanceUntilIdle()

    assertEquals(listOf(owned), vm.managedExpenses.first().map { it.record })
    assertTrue(withoutWriter.managedExpenses.first().isEmpty())
    val void = ExpenseChange.SetVoided(true)
    for (ineligible in listOf(uncreated, otherPayer, debt, expense, directExpense("stale"))) {
      assertFalse(vm.changeExpense(ineligible, void))
    }
    assertFalse(vm.changeExpense(debtorAuthored, void))
    assertFalse(withoutWriter.changeExpense(owned, void))
    assertFalse(vm.changeExpense(owned, ExpenseChange.Edit(150, setOf("outsider"))))
    verifyNoInteractions(changes)
  }

  @Test
  fun expenseFeedbackTracksLocalAndFirestorePendingWritesAndRejection() = runTest {
    val changes = mock(ExpenseChangesRepository::class.java)
    val owned = directExpense("owned")
    val initial = HouseholdFinanceSnapshot("home", listOf(owned), emptyList())
    val change = ExpenseChange.SetVoided(true)
    val first = CompletableDeferred<Result<Unit>>()
    val retry = CompletableDeferred<Result<Unit>>()
    `when`(changes.queueChange(owned, change)).thenReturn(first, retry)
    val invalid = ExpenseChange.Edit(0, setOf("alice", "bob"))
    `when`(changes.queueChange(owned, invalid)).thenThrow(IllegalArgumentException())
    ledger.value = initial
    val feedback = ExpenseChangesViewModel(changes).also { store.put("expenseFeedback", it) }
    val entry = ViewModelStore()
    val vm = create(expenseChanges = feedback, owner = entry)
    advanceUntilIdle()

    assertFalse(vm.changeExpense(owned, invalid))
    ledger.value =
        HouseholdFinanceSnapshot(
            "home", listOf(owned), emptyList(), pendingExpenseIds = setOf(owned.id))
    advanceUntilIdle()
    assertEquals(ExpenseFeedback.PENDING, vm.managedExpenses.first().single().feedback)
    assertFalse(vm.changeExpense(owned, change))
    ledger.value = initial
    advanceUntilIdle()
    assertTrue(vm.changeExpense(owned, change))
    assertEquals(ExpenseFeedback.PENDING, vm.managedExpenses.first().single().feedback)
    assertFalse(vm.changeExpense(owned, change))

    entry.clear()
    first.complete(Result.failure(IllegalStateException("denied")))
    val reopened = create(expenseChanges = feedback)
    advanceUntilIdle()
    assertEquals(ExpenseFeedback.REJECTED, reopened.managedExpenses.first().single().feedback)
    assertTrue(reopened.changeExpense(owned, change))

    retry.complete(Result.success(Unit))
    advanceUntilIdle()
    assertNull(reopened.managedExpenses.first().single().feedback)
    verify(changes, times(2)).queueChange(owned, change)
  }

  private fun directExpense(
      id: String,
      paidBy: String = "alice",
      createdAt: Instant? = Instant.EPOCH
  ) =
      SharedExpense.fromParticipants(
          id, "home", paidBy, 100, listOf("alice", "bob"), createdAt = createdAt)

  @Test
  fun controlsOnlyIncludeManualDebtsTheSignedInMemberSubmittedOnEitherSide() = runTest {
    val own = SharedExpense("manual-debt-own", "home", "bob", 1500, expense.shares)
    val fromBob = SharedExpense("manual-debt-creditor", "home", "bob", 1500, expense.shares)
    val owedToMe = SharedExpense("manual-debt-owed", "home", "alice", 1500, mapOf("bob" to 1500L))
    val notSubmitted = SharedExpense("manual-debt-other", "home", "alice", 15, mapOf("bob" to 15L))
    val split =
        SharedExpense("manual-debt-split", "home", "bob", 15, mapOf("alice" to 10L, "bob" to 5L))
    ledger.value =
        HouseholdFinanceSnapshot(
            "home", listOf(own, fromBob, owedToMe, notSubmitted, expense, split), emptyList())
    submitted.value = setOf(own.id, owedToMe.id, expense.id, split.id)
    val vm = create()
    advanceUntilIdle()
    assertEquals(listOf(own, owedToMe), vm.ownManualDebts.first())
  }

  @Test
  fun emptyCacheShowsAZeroBalanceMarkedAsNotSyncedAndAllowsManualDebts() = runTest {
    val profiles = mock(com.android.sharemate.model.profile.UserProfileRepository::class.java)
    `when`(profiles.observeMembers("home"))
        .thenReturn(
            flowOf(
                listOf(
                    com.android.sharemate.model.profile.UserProfile("bob", "Bob"),
                    com.android.sharemate.model.profile.UserProfile("alice", "Alice"))))
    ledger.value = HouseholdFinanceSnapshot("home", emptyList(), emptyList(), isSynced = false)
    val vm = create(profiles = profiles)
    advanceUntilIdle()
    val cached = ready(vm)
    assertTrue(cached.summary.debts.isEmpty())
    assertFalse(cached.isSynced)
    assertFalse(cached.hasPendingWrites)
    assertEquals(setOf("alice", "bob"), cached.recipientIds)
    assertEquals(mapOf("bob" to "Bob"), vm.manualDebtRecipients.first())
    // There is no debt to settle yet, so no payment can be queued.
    assertFalse(vm.settle(Debt("alice", "bob", 1500), 600))
    ledger.value = HouseholdFinanceSnapshot("home", emptyList(), emptyList())
    advanceUntilIdle()
    assertTrue(ready(vm).summary.debts.isEmpty())
    assertTrue(ready(vm).isSynced)
    // Losing the server again keeps the zero balance, flagged as cached.
    ledger.value = HouseholdFinanceSnapshot("home", emptyList(), emptyList(), isSynced = false)
    advanceUntilIdle()
    assertTrue(ready(vm).summary.debts.isEmpty())
    assertFalse(ready(vm).isSynced)
  }

  @Test
  fun aPendingDebtOwedToTheUserStaysOutOfTheBalanceUntilTheServerConfirmsIt() = runTest {
    val owedToMe = SharedExpense.fromParticipants("direct", "home", "alice", 1500, listOf("bob"))
    fun pendingLedger() =
        HouseholdFinanceSnapshot(
            "home",
            listOf(owedToMe),
            emptyList(),
            isSynced = false,
            pendingExpenseIds = setOf(owedToMe.id),
            hasPendingWrites = true)
    ledger.value = pendingLedger()
    unconfirmed.value = setOf(owedToMe.id)
    val vm = create()
    advanceUntilIdle()
    // Like a debt the user owes: nothing changes until the server confirms it.
    assertTrue(ready(vm).summary.debts.isEmpty())
    assertFalse(ready(vm).hasPendingWrites)
    assertFalse(ready(vm).isSynced)
    // The server confirmed it: the snapshot no longer lists it as pending.
    ledger.value = HouseholdFinanceSnapshot("home", listOf(owedToMe), emptyList())
    advanceUntilIdle()
    assertEquals(listOf(Debt("bob", "alice", 1500)), ready(vm).summary.debts)
    assertFalse(ready(vm).hasPendingWrites)
    // A debt that is not tracked as unconfirmed, or that is refused, never stays hidden.
    ledger.value = pendingLedger()
    unconfirmed.value = emptySet()
    advanceUntilIdle()
    assertEquals(listOf(Debt("bob", "alice", 1500)), ready(vm).summary.debts)
    assertTrue(ready(vm).hasPendingWrites)
  }

  @Test
  fun otherPendingWritesStayProvisionalWhileAUnconfirmedDebtIsHidden() = runTest {
    val owedToMe = SharedExpense.fromParticipants("direct", "home", "alice", 1500, listOf("bob"))
    val receipt = SharedExpense.fromParticipants("receipt", "home", "bob", 600, listOf("alice"))
    ledger.value =
        HouseholdFinanceSnapshot(
            "home",
            listOf(owedToMe, receipt),
            emptyList(),
            isSynced = false,
            pendingExpenseIds = setOf(owedToMe.id, receipt.id),
            hasPendingWrites = true)
    unconfirmed.value = setOf(owedToMe.id)
    val vm = create()
    advanceUntilIdle()
    assertEquals(listOf(Debt("alice", "bob", 600)), ready(vm).summary.debts)
    assertTrue(ready(vm).hasPendingWrites)
  }

  @Test
  fun cachedBalancesRemainProvisionalAndUncertainRetryKeepsItsIdentity() = runTest {
    ledger.value = HouseholdFinanceSnapshot("home", listOf(expense), emptyList(), isSynced = false)
    val vm = create()
    advanceUntilIdle()
    assertEquals(1500L, remaining(vm))
    assertFalse(ready(vm).isSynced)
    assertTrue(vm.settle(debt(vm), 600))
    advanceUntilIdle()
    val payment = requests.single()
    answer.completeExceptionally(java.io.IOException("offline"))
    advanceUntilIdle()
    assertEquals(1500L, remaining(vm))
    assertEquals(SettlementPhase.FAILED, ready(vm).submission.phase)
    answer = CompletableDeferred()
    vm.retrySettlement()
    advanceUntilIdle()
    assertEquals(listOf(payment, payment), requests)
    assertEquals(1500L, remaining(vm))
    assertEquals(listOf(payment), retries)
    assertFalse(ready(vm).isSynced)
    ledger.value = snapshot(payment)
    advanceUntilIdle()
    assertEquals(SettlementSubmission(), ready(vm).submission)
    assertTrue(ready(vm).isSynced)
  }

  @Test
  fun pendingPaymentIsCountedOnceAndAnotherCanBeQueuedBeforeSync() = runTest {
    val saved = SavedStateHandle()
    val vm = create(saved)
    advanceUntilIdle()
    assertTrue(vm.settle(debt(vm), 600))
    advanceUntilIdle()
    val payment = requests.single()
    ledger.value = pending(payment)
    advanceUntilIdle()
    assertEquals(900L, remaining(vm))
    assertFalse(ready(vm).isSynced)
    assertEquals(setOf(payment.id), ready(vm).pendingSettlementIds)
    assertTrue(ready(vm).hasPendingWrites)
    assertEquals(SettlementPhase.IDLE, ready(vm).submission.phase)
    assertNull(saved.get<ArrayList<String>>("settlement_home_alice"))
    val firstAnswer = answer
    answer = CompletableDeferred()
    assertTrue(vm.settle(debt(vm), 900))
    advanceUntilIdle()
    val second = requests.last()
    firstAnswer.complete(payment)
    advanceUntilIdle()
    assertEquals(second, ready(vm).submission.operation)
    ledger.value = snapshot(payment, second)
    advanceUntilIdle()
    assertTrue(ready(vm).isSynced)
    assertFalse(ready(vm).hasPendingWrites)
    assertEquals(0L, remaining(vm))
  }

  @Test
  fun silentLedgerTimesOutAndRetryRecoversWithSafeNamesAndInvalidDataClearsAmounts() = runTest {
    val profiles = mock(com.android.sharemate.model.profile.UserProfileRepository::class.java)
    `when`(profiles.observeMembers("home"))
        .thenReturn(
            flowOf(
                listOf(
                    com.android.sharemate.model.profile.UserProfile("bob", " Bob "),
                    com.android.sharemate.model.profile.UserProfile("alice", " "))))
    silent = true
    val vm = create(profiles = profiles)
    runCurrent()
    advanceTimeBy(9999)
    runCurrent()
    assertEquals(SettlementUiState.Loading, vm.state.value)
    advanceTimeBy(1)
    runCurrent()
    assertEquals(SettlementUiState.Offline, vm.state.value)
    assertTrue(vm.manualDebtRecipients.first().isEmpty())
    silent = false
    vm.retryLoading()
    advanceUntilIdle()
    assertEquals(mapOf("bob" to "Bob"), ready(vm).memberNames)
    ledger.value = HouseholdFinanceSnapshot("other", emptyList(), emptyList())
    advanceUntilIdle()
    assertEquals(SettlementUiState.InvalidData, vm.state.value)
    assertFalse(vm.settle(Debt("alice", "bob", 1500), 1))
  }

  @Test
  fun incompleteLedgerHidesBalancesBlocksSettlementAndRecoversWhenFixed() = runTest {
    val vm = create()
    advanceUntilIdle()
    assertEquals(1500L, remaining(vm))
    ledger.value =
        HouseholdFinanceSnapshot(
            "home", listOf(expense), emptyList(), invalidRecordPaths = listOf("settlements/bad"))
    advanceUntilIdle()
    assertEquals(SettlementUiState.InvalidData, vm.state.value)
    assertFalse(vm.settle(Debt("alice", "bob", 1500), 600))
    assertTrue(vm.manualDebtRecipients.first().isEmpty())
    ledger.value = snapshot()
    advanceUntilIdle()
    assertEquals(1500L, remaining(vm))
  }

  @Test
  fun serverTimestampOnObservedSettlementConfirmsSubmittedOperation() = runTest {
    val saved = SavedStateHandle()
    val vm = create(saved)
    advanceUntilIdle()
    assertTrue(vm.settle(debt(vm), 600))
    advanceUntilIdle()
    val payment = requests.single()
    ledger.value =
        snapshot(payment.copy(createdAt = java.time.Instant.parse("2026-12-06T12:00:00Z")))
    advanceUntilIdle()
    assertEquals(SettlementSubmission(), ready(vm).submission)
    assertNull(saved.get<ArrayList<String>>("settlement_home_alice"))
    assertEquals(900L, remaining(vm))
  }

  @Test
  fun firstConfirmedSnapshotWithVoidedSettlementClearsSubmissionWithoutChangingBalance() = runTest {
    val saved = SavedStateHandle()
    val vm = create(saved)
    advanceUntilIdle()
    assertTrue(vm.settle(debt(vm), 600))
    advanceUntilIdle()
    val payment = requests.single()
    ledger.value =
        snapshot(payment.copy(voidedAt = java.time.Instant.parse("2026-12-07T09:00:00Z")))
    advanceUntilIdle()
    assertEquals(SettlementSubmission(), ready(vm).submission)
    assertNull(saved.get<ArrayList<String>>("settlement_home_alice"))
    assertEquals(1500L, remaining(vm))
  }

  @Test
  fun manualDebtRecipientsExcludeTheDebtorAndProfilesOutsideTheHousehold() = runTest {
    val profiles = mock(com.android.sharemate.model.profile.UserProfileRepository::class.java)
    val names = listOf("alice" to "Alice", "bob" to "Bob", "outsider" to "Eve")
    `when`(profiles.observeMembers("home"))
        .thenReturn(
            flowOf(
                names.map { (id, name) ->
                  com.android.sharemate.model.profile.UserProfile(id, name)
                }))
    val vm = create(profiles = profiles)
    advanceUntilIdle()
    assertEquals(mapOf("bob" to "Bob"), vm.manualDebtRecipients.first())
  }

  @Test
  fun readyStateCarriesTheNonBlankProfilePhotosOfTheMembers() = runTest {
    val profiles = mock(com.android.sharemate.model.profile.UserProfileRepository::class.java)
    `when`(profiles.observeMembers("home"))
        .thenReturn(
            flowOf(
                listOf(
                    com.android.sharemate.model.profile.UserProfile(
                        "bob", "Bob", photoUrl = "https://photos/bob.jpg"),
                    com.android.sharemate.model.profile.UserProfile(
                        "alice", "Alice", photoUrl = " "))))
    val vm = create(profiles = profiles)
    advanceUntilIdle()
    assertEquals(mapOf("bob" to "https://photos/bob.jpg"), ready(vm).memberPhotos)
    assertEquals(mapOf("bob" to "Bob", "alice" to "Alice"), ready(vm).memberNames)
  }

  @Test
  fun missingProfilesDoNotHideFinancialDataAndSignOutClearsNames() = runTest {
    val profiles = mock(com.android.sharemate.model.profile.UserProfileRepository::class.java)
    `when`(profiles.observeMembers("home"))
        .thenReturn(flow { throw java.io.IOException("offline") })
    val vm = create(profiles = profiles)
    advanceUntilIdle()
    assertEquals(1500L, remaining(vm))
    assertTrue(ready(vm).memberNames.isEmpty())
    assertTrue(ready(vm).memberPhotos.isEmpty())
    session.value = null
    advanceUntilIdle()
    assertEquals(SettlementUiState.Unavailable, vm.state.value)
  }

  @Test
  fun paymentsAffectBalancesOnlyWhenObservedInLedger() = runTest {
    val vm = create()
    assertEquals(SettlementUiState.Loading, vm.state.value)
    advanceUntilIdle()
    val original = debt(vm)
    assertTrue(vm.settle(original, 600))
    assertFalse(vm.settle(original, 600))
    advanceUntilIdle()
    assertEquals(1500L, remaining(vm))
    assertEquals(SettlementPhase.SUBMITTING, ready(vm).submission.phase)
    val payment = requests.single()
    answer.complete(payment)
    advanceUntilIdle()
    assertEquals(SettlementPhase.AWAITING_CONFIRMATION, ready(vm).submission.phase)
    assertFalse(vm.settle(debt(vm), 900))
    ledger.value = snapshot(payment)
    advanceUntilIdle()
    assertEquals(900L, remaining(vm))
    assertEquals(SettlementPhase.IDLE, ready(vm).submission.phase)
    assertFalse(vm.settle(original, 600))
    answer = CompletableDeferred()
    assertTrue(vm.settle(debt(vm), 900))
    advanceUntilIdle()
    assertEquals(900L, remaining(vm))
    val full = requests.last()
    ledger.value = snapshot(payment, full)
    advanceUntilIdle()
    // Observation is enough even while the write response is unresolved.
    assertTrue(ready(vm).summary.debts.isEmpty())
    assertEquals(SettlementPhase.IDLE, ready(vm).submission.phase)
  }

  @Test
  fun ambiguousPaymentRetriesWithIdenticalPayload() = runTest {
    val vm = create()
    advanceUntilIdle()
    vm.settle(debt(vm), 600)
    advanceUntilIdle()
    val payment = requests.single()
    answer.completeExceptionally(IllegalStateException("rejected"))
    advanceUntilIdle()
    assertEquals(1500L, remaining(vm))
    assertEquals(SettlementPhase.FAILED, ready(vm).submission.phase)
    assertFalse(vm.settle(debt(vm), 100))
    answer = CompletableDeferred()
    vm.retrySettlement()
    vm.retrySettlement()
    advanceUntilIdle()
    assertEquals(listOf(payment, payment), requests)
    assertEquals(1500L, remaining(vm))
    ledger.value = snapshot(payment)
    advanceUntilIdle()
    answer.completeExceptionally(IllegalStateException("response lost after observation"))
    advanceUntilIdle()
    assertEquals(SettlementPhase.IDLE, ready(vm).submission.phase)
    assertEquals(900L, remaining(vm))
  }

  @Test
  fun repositoryCancellationCanRetryWithSavedPayload() = runTest {
    val saved = SavedStateHandle()
    val vm = create(saved)
    advanceUntilIdle()
    assertTrue(vm.settle(debt(vm), 600))
    advanceUntilIdle()
    val payment = requests.single()
    assertEquals(1500L, remaining(vm))
    answer.cancel(CancellationException("repository cancelled"))
    advanceUntilIdle()
    assertEquals(1500L, remaining(vm))
    assertEquals(SettlementPhase.FAILED, ready(vm).submission.phase)
    assertEquals(payment, ready(vm).submission.operation)
    assertEquals(
        arrayListOf(payment.id, payment.recipientId, payment.amountCents.toString()),
        saved.get<ArrayList<String>>("settlement_home_alice"))
    assertFalse(vm.settle(debt(vm), 100))
    answer = CompletableDeferred()
    vm.retrySettlement()
    vm.retrySettlement()
    advanceUntilIdle()
    assertEquals(listOf(payment, payment), requests)
    assertEquals(SettlementPhase.SUBMITTING, ready(vm).submission.phase)
    assertEquals(1500L, remaining(vm))
    answer.complete(payment)
    advanceUntilIdle()
    assertEquals(SettlementPhase.IDLE, ready(vm).submission.phase)
    ledger.value = snapshot(payment)
    advanceUntilIdle()
    assertEquals(SettlementPhase.IDLE, ready(vm).submission.phase)
    assertEquals(900L, remaining(vm))
    assertNull(saved.get<ArrayList<String>>("settlement_home_alice"))
  }

  @Test
  fun recreationRetainsOriginalOperationAndReconcilesAnUncertainCommit() = runTest {
    val saved = SavedStateHandle()
    val vm = create(saved)
    advanceUntilIdle()
    vm.settle(debt(vm), 600)
    advanceUntilIdle()
    val payment = requests.single()
    val restored =
        SavedStateHandle(
            mapOf("settlement_home_alice" to saved.get<ArrayList<String>>("settlement_home_alice")))
    store.clear()
    val recreated = create(restored)
    advanceUntilIdle()
    assertEquals(SettlementPhase.FAILED, ready(recreated).submission.phase)
    assertEquals(1500L, remaining(recreated))
    answer = CompletableDeferred()
    recreated.retrySettlement()
    advanceUntilIdle()
    assertEquals(payment, requests.last())
    ledger.value = snapshot(payment)
    advanceUntilIdle()
    assertNull(restored.get<ArrayList<String>>("settlement_home_alice"))
    assertEquals(900L, remaining(recreated))
  }

  @Test
  fun guardsRejectInvalidAmountsForeignPayersAndStaleDebts() = runTest {
    val vm = create()
    assertFalse(vm.settle(Debt("alice", "bob", 1500), 600))
    vm.retrySettlement()
    advanceUntilIdle()
    for (amount in
        listOf(
            Long.MIN_VALUE,
            -1L,
            0L,
            FinanceAmounts.MAX_EXPENSE_CENTS + 1,
            Long.MAX_VALUE,
        )) assertFalse(vm.settle(debt(vm), amount))
    assertFalse(vm.settle(Debt("bob", "alice", 1500), 1))
    assertFalse(vm.settle(Debt("alice", "carol", 1500), 1))
    assertFalse(vm.settle(Debt("alice", "bob", 1501), 1))
    assertTrue(requests.isEmpty())
    assertTrue(vm.settle(debt(vm), 1501))
    advanceUntilIdle()
    val payment = requests.single()
    assertEquals(1501L, payment.amountCents)
    ledger.value = pending(payment)
    advanceUntilIdle()
    assertEquals(-1L, remaining(vm))
  }

  @Test
  fun staleDebtOnUncertainRetryDoesNotPreviewAnOverpayment() = runTest {
    val vm = create()
    advanceUntilIdle()
    vm.settle(debt(vm), 600)
    advanceUntilIdle()
    answer.completeExceptionally(IllegalStateException("timeout"))
    advanceUntilIdle()
    ledger.value = snapshot(Settlement("other", "home", "alice", "bob", 1400))
    advanceUntilIdle()
    answer = CompletableDeferred()
    vm.retrySettlement()
    advanceUntilIdle()
    assertEquals(requests.first(), requests.last())
    assertEquals(100L, remaining(vm))
    answer.completeExceptionally(IllegalStateException("stale"))
    advanceUntilIdle()
    assertEquals(100L, remaining(vm))
  }

  @Test
  fun accessAndListenerFailuresHideBalancesAndRetryReloadsMembership() = runTest {
    listenerFailure = true
    val vm = create()
    advanceUntilIdle()
    assertEquals(SettlementUiState.Error, vm.state.value)
    assertFalse(vm.settle(Debt("alice", "bob", 1500), 1))
    listenerFailure = false
    vm.retryLoading()
    advanceUntilIdle()
    assertEquals(1500L, remaining(vm))
    assertEquals(2, subscriptions)
    vm.retryLoading()
    session.value = AuthSession("bob", null)
    advanceUntilIdle()
    assertEquals(SettlementUiState.Unavailable, vm.state.value)
    assertEquals(2, subscriptions)
    session.value = null
    advanceUntilIdle()
    assertEquals(SettlementUiState.Unavailable, vm.state.value)
  }

  @Test
  fun missingPrivateAndNonmemberHouseholdsNeverObserve() = runTest {
    for (household in
        listOf(null, home.copy(type = FridgeType.PRIVATE), home.copy(memberIds = listOf("bob")))) {
      val vm = create(household = household)
      advanceUntilIdle()
      assertEquals(SettlementUiState.Unavailable, vm.state.value)
      store.clear()
    }
    assertEquals(0, subscriptions)
  }

  @Test
  fun observedConfirmationReleasesGuardBeforeNetworkResponse() = runTest {
    val vm = create()
    advanceUntilIdle()
    vm.settle(debt(vm), 600)
    advanceUntilIdle()
    ledger.value = snapshot(requests.single())
    advanceUntilIdle()
    assertEquals(SettlementPhase.IDLE, ready(vm).submission.phase)
    assertTrue(vm.settle(debt(vm), 900))
    advanceUntilIdle()
    assertEquals(2, requests.size)
    assertNotEquals(requests.first().id, requests.last().id)
    assertEquals(900L, remaining(vm))
  }

  @Test
  fun definitiveRejectionAllowsCorrectedAmountAndClearsSavedOperation() = runTest {
    val saved = SavedStateHandle()
    val vm = create(saved)
    advanceUntilIdle()
    vm.settle(debt(vm), 600)
    advanceUntilIdle()
    ledger.value = snapshot(Settlement("concurrent", "home", "alice", "bob", 1400))
    // Observe the reduced debt before the rejection; a later ledger update clears the banner.
    advanceUntilIdle()
    answer.completeExceptionally(SettlementRejectedException())
    advanceUntilIdle()
    assertEquals(100L, remaining(vm))
    assertEquals(SettlementPhase.REJECTED, ready(vm).submission.phase)
    assertNull(saved.get<ArrayList<String>>("settlement_home_alice"))
    vm.retrySettlement()
    assertEquals(1, requests.size)
    answer = CompletableDeferred()
    assertTrue(vm.settle(debt(vm), 100))
    advanceUntilIdle()
    assertNotEquals(requests.first().id, requests.last().id)
    assertEquals(100L, remaining(vm))
  }

  @Test
  fun changedLedgerKeepsDefinitiveRejectionEvenWhenDebtDisappears() = runTest {
    val vm = create()
    advanceUntilIdle()
    assertTrue(vm.settle(debt(vm), 600))
    advanceUntilIdle()
    answer.completeExceptionally(SettlementRejectedException())
    advanceUntilIdle()
    assertEquals(SettlementPhase.REJECTED, ready(vm).submission.phase)

    ledger.value = snapshot(Settlement("other", "home", "alice", "bob", 1500))
    advanceUntilIdle()
    assertEquals(SettlementPhase.REJECTED, ready(vm).submission.phase)
    assertTrue(ready(vm).summary.debts.isEmpty())
  }

  @Test
  fun namesOnlyChangePreservesDefinitiveRejection() = runTest {
    val profiles = mock(com.android.sharemate.model.profile.UserProfileRepository::class.java)
    val names =
        MutableStateFlow(listOf(com.android.sharemate.model.profile.UserProfile("bob", "Bob")))
    `when`(profiles.observeMembers("home")).thenReturn(names)
    val vm = create(profiles = profiles)
    advanceUntilIdle()
    assertTrue(vm.settle(debt(vm), 600))
    advanceUntilIdle()
    answer.completeExceptionally(SettlementRejectedException())
    advanceUntilIdle()
    val rejection = ready(vm).submission
    assertEquals(SettlementPhase.REJECTED, rejection.phase)

    names.value = listOf(com.android.sharemate.model.profile.UserProfile("bob", "Robert"))
    advanceUntilIdle()
    assertEquals(mapOf("bob" to "Robert"), ready(vm).memberNames)
    assertEquals(rejection, ready(vm).submission)
    assertEquals(1500L, remaining(vm))
  }

  @Test
  fun observationRestartClearsDefinitiveRejectionAndSavedOperation() = runTest {
    val saved = SavedStateHandle()
    val vm = create(saved)
    advanceUntilIdle()
    assertTrue(vm.settle(debt(vm), 600))
    advanceUntilIdle()
    answer.completeExceptionally(SettlementRejectedException())
    advanceUntilIdle()
    assertEquals(SettlementPhase.REJECTED, ready(vm).submission.phase)

    session.value = null
    advanceUntilIdle()
    session.value = AuthSession("alice", null)
    advanceUntilIdle()
    assertEquals(2, subscriptions)
    assertEquals(SettlementSubmission(), ready(vm).submission)
    assertNull(saved.get<ArrayList<String>>("settlement_home_alice"))
    assertEquals(1500L, remaining(vm))
  }

  @Test
  fun aPendingIntentDoesNotAffectAnUnrelatedLedgerUpdate() = runTest {
    val vm = create()
    advanceUntilIdle()
    vm.settle(debt(vm), 600)
    advanceUntilIdle()
    ledger.value =
        HouseholdFinanceSnapshot(
            "home",
            listOf(
                SharedExpense(
                    "reversed", "home", "alice", Long.MAX_VALUE, mapOf("bob" to Long.MAX_VALUE))),
            emptyList(),
        )
    advanceUntilIdle()
    assertEquals(Long.MAX_VALUE, ready(vm).summary.netBalancesCents["alice"])
    assertEquals(SettlementPhase.SUBMITTING, ready(vm).submission.phase)
  }

  @Test
  fun accountSwitchCancelsWriteAndReturningAccountRetainsRetryIdentity() = runTest {
    val vm = create()
    advanceUntilIdle()
    vm.settle(debt(vm), 600)
    advanceUntilIdle()
    val payment = requests.single()
    session.value = AuthSession("bob", null)
    advanceUntilIdle()
    assertEquals(SettlementUiState.Unavailable, vm.state.value)
    assertFalse(vm.settle(Debt("alice", "bob", 1500), 1))
    session.value = AuthSession("alice", null)
    advanceUntilIdle()
    assertEquals(payment, ready(vm).submission.operation)
    assertEquals(SettlementPhase.FAILED, ready(vm).submission.phase)
    assertEquals(1500L, remaining(vm))
  }

  @Test
  fun mismatchedAcknowledgementAndConflictingLedgerRecordFailSafely() = runTest {
    val vm = create()
    advanceUntilIdle()
    vm.settle(debt(vm), 600)
    advanceUntilIdle()
    val payment = requests.single()
    answer.complete(payment.copy(amountCents = 1))
    advanceUntilIdle()
    assertEquals(SettlementPhase.FAILED, ready(vm).submission.phase)
    assertEquals(1500L, remaining(vm))
    ledger.value = snapshot(payment.copy(amountCents = 1))
    advanceUntilIdle()
    assertEquals(1499L, remaining(vm))
    assertEquals(SettlementPhase.FAILED, ready(vm).submission.phase)
  }

  @Test
  fun serverRefusalAfterOptimisticSnapshotLeavesOriginalBalanceAndShowsFailure() = runTest {
    val vm = create()
    advanceUntilIdle()
    assertTrue(vm.settle(debt(vm), 600))
    advanceUntilIdle()
    ledger.value = pending(requests.single())
    advanceUntilIdle()
    assertEquals(900L, remaining(vm))
    ledger.value = snapshot()
    advanceUntilIdle()
    answer.completeExceptionally(SettlementRejectedException())
    advanceUntilIdle()
    assertEquals(1500L, remaining(vm))
    assertEquals(SettlementWriteFailure.CREATION_REJECTED, ready(vm).failure)
    vm.retrySettlement()
    assertTrue(retries.isEmpty())
  }

  @Test
  fun deferredRetryRetainsItsIdAcrossRecreationWhileAnotherPaymentIsBeingQueued() = runTest {
    val saved = SavedStateHandle()
    val vm = create(saved)
    advanceUntilIdle()
    assertTrue(vm.settle(debt(vm), 600))
    advanceUntilIdle()
    val first = requests.single()
    val firstAnswer = answer
    ledger.value = pending(first)
    advanceUntilIdle()
    answer = CompletableDeferred()
    assertTrue(vm.settle(debt(vm), 100))
    advanceUntilIdle()
    val second = requests.last()
    ledger.value = snapshot()
    firstAnswer.completeExceptionally(java.io.IOException("uncertain"))
    advanceUntilIdle()
    assertEquals(second, ready(vm).submission.operation)
    val key = "settlement_home_alice"
    val recreatedState = SavedStateHandle(mapOf(key to saved.get<ArrayList<String>>(key)))
    store.clear()
    val recreated = create(recreatedState)
    advanceUntilIdle()
    assertEquals(second, ready(recreated).submission.operation)
    ledger.value = snapshot(second)
    advanceUntilIdle()
    assertEquals(SettlementPhase.FAILED, ready(recreated).submission.phase)
    assertEquals(first, ready(recreated).submission.operation)
    answer = CompletableDeferred()
    recreated.retrySettlement()
    advanceUntilIdle()
    assertEquals(listOf(first), retries)
    answer.complete(first)
    advanceUntilIdle()
    assertNull(recreatedState.get<ArrayList<String>>(key))
  }

  @Test
  fun payerVoidsAndRestoresAnExistingPaymentWhileOffline() = runTest {
    val payment = Settlement("payment", "home", "alice", "bob", 1500)
    ledger.value = snapshot(payment)
    val vm = create()
    advanceUntilIdle()
    assertTrue(ready(vm).summary.debts.isEmpty())
    vm.setSettlementVoided(payment, true)
    vm.setSettlementVoided(payment, true)
    advanceUntilIdle()
    assertEquals(listOf(payment to true), voidRequests)
    val voided = payment.copy(voidedAt = java.time.Instant.EPOCH)
    ledger.value = pending(voided)
    advanceUntilIdle()
    assertEquals(1500L, remaining(vm))
    assertEquals(listOf(voided), ready(vm).settlements)
    vm.setSettlementVoided(voided, true)
    vm.setSettlementVoided(voided, false)
    advanceUntilIdle()
    assertEquals(listOf(payment to true, voided to false), voidRequests)
    ledger.value = pending(payment)
    advanceUntilIdle()
    assertEquals(0L, remaining(vm))
    assertTrue(ready(vm).hasPendingWrites)
  }

  @Test
  fun rejectsNonpayerVoidAndShowsFailedRestorationAfterLedgerRollback() = runTest {
    val received = Settlement("received", "home", "bob", "alice", 100)
    val voided = Settlement("own", "home", "alice", "bob", 600, voidedAt = java.time.Instant.EPOCH)
    ledger.value = snapshot(received, voided)
    val vm = create()
    advanceUntilIdle()
    vm.setSettlementVoided(received, true)
    vm.setSettlementVoided(voided.copy(id = "absent"), false)
    advanceUntilIdle()
    assertTrue(voidRequests.isEmpty())
    assertEquals(SettlementWriteFailure.ONLY_PAYER, ready(vm).failure)
    vm.setSettlementVoided(voided, false)
    advanceUntilIdle()
    assertNull(ready(vm).failure)
    ledger.value = snapshot(received, voided.copy(voidedAt = null))
    advanceUntilIdle()
    assertEquals(1000L, remaining(vm))
    voidAnswer.completeExceptionally(SettlementRejectedException())
    ledger.value = snapshot(received, voided)
    advanceUntilIdle()
    assertEquals(1600L, remaining(vm))
    assertEquals(SettlementWriteFailure.RESTORE_REJECTED, ready(vm).failure)
  }
}
