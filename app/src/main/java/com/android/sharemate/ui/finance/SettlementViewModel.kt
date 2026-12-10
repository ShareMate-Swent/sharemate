// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.auth.AuthRepository
import com.android.sharemate.model.finance.*
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.household.HouseholdRepository
import com.android.sharemate.model.profile.UserProfile
import com.android.sharemate.model.profile.UserProfileRepository
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

enum class SettlementPhase {
  IDLE,
  SUBMITTING,
  AWAITING_CONFIRMATION,
  FAILED,
  REJECTED
}

data class SettlementSubmission(
    val phase: SettlementPhase = SettlementPhase.IDLE,
    val operation: Settlement? = null,
)

/** Settlement changes that failed before the new balance could be confirmed. */
enum class SettlementWriteFailure {
  CREATION_REJECTED,
  ONLY_PAYER,
  VOID_REJECTED,
  RESTORE_REJECTED,
}

sealed interface SettlementUiState {
  data object Loading : SettlementUiState

  data object Unavailable : SettlementUiState

  data object Error : SettlementUiState

  data object Offline : SettlementUiState

  data object InvalidData : SettlementUiState

  data class Ready(
      val currentUserId: String,
      val summary: BalanceSummary,
      val submission: SettlementSubmission,
      val memberNames: Map<String, String> = emptyMap(),
      val isSynced: Boolean = true,
      val settlements: List<Settlement> = emptyList(),
      val pendingSettlementIds: Set<String> = emptySet(),
      val changingSettlementIds: Set<String> = emptySet(),
      val hasPendingWrites: Boolean = false,
      val failure: SettlementWriteFailure? = null,
      val recipientIds: Set<String> = summary.debts.map { it.creditorId }.toSet(),
      val memberPhotos: Map<String, String> = emptyMap(),
  ) : SettlementUiState
}

/**
 * The names and profile photo URLs of the household members, by user ID. A member without a name or
 * a photo has no entry in that map.
 */
private data class MemberProfiles(
    val names: Map<String, String> = emptyMap(),
    val photos: Map<String, String> = emptyMap(),
)

/** Keeps the non-blank names and photo URLs of [this] profiles. */
private fun List<UserProfile>.toMemberProfiles() =
    MemberProfiles(
        names =
            mapNotNull { member ->
                  member.displayName?.trim()?.takeIf { it.isNotEmpty() }?.let { member.uid to it }
                }
                .toMap(),
        photos =
            mapNotNull { member ->
                  member.photoUrl?.takeIf { it.isNotBlank() }?.let { member.uid to it }
                }
                .toMap())

/**
 * One account/household per navigation entry. The settlement dialog consumes this state. All writes
 * use the authoritative repository; a displayed debt only guards accidental input. An uncertain
 * failure retains the exact operation in saved state, including across recreation.
 * [unconfirmedDebtIds] are manual debts written locally that the server has not confirmed: the
 * balances leave them out until then, like the debts a debtor queues.
 */
class SettlementViewModel(
    private val finances: HouseholdFinanceRepository,
    private val households: HouseholdRepository,
    auth: AuthRepository,
    private val householdId: String,
    private val userId: String,
    private val unconfirmedDebtIds: Flow<Set<String>>,
    private val savedState: SavedStateHandle = SavedStateHandle(),
    private val calculationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val profiles: UserProfileRepository? = null,
    private val expenseChanges: ExpenseChangesViewModel? = null,
    private val operationId: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {
  private data class Ledger(
      val snapshot: HouseholdFinanceSnapshot,
      val members: List<String>,
      val names: Map<String, String>,
      val submittedIds: Set<String>,
      val photos: Map<String, String> = emptyMap(),
  )

  private class VoidRequest(val voided: Boolean)

  private data class Edits(
      val pending: Map<String, VoidRequest> = emptyMap(),
      val failure: SettlementWriteFailure? = null,
  )

  private val edits = MutableStateFlow(Edits())
  private val savedKey = "settlement_${householdId}_${userId}"
  private val deferredRetries =
      ArrayDeque(
          savedState.get<ArrayList<String>>(savedKey).orEmpty().chunked(SAVED_PAYMENT_FIELDS).map {
              (id, recipient, cents) ->
            Settlement(id, householdId, userId, recipient, cents.toLong())
          })
  private val submission =
      MutableStateFlow(
          deferredRetries.removeFirstOrNull()?.let {
            SettlementSubmission(SettlementPhase.FAILED, it)
          } ?: SettlementSubmission())
  private val ledger = MutableStateFlow<Ledger?>(null)

  /**
   * Named recipients from the currently authorized household, including an empty offline ledger.
   */
  internal val manualDebtRecipients =
      ledger
          .map { records ->
            records?.names.orEmpty().filterKeys { it != userId && it in records?.members.orEmpty() }
          }
          .distinctUntilChanged()

  /** Payer controls and feedback for the currently authorized ledger. */
  internal val managedExpenses =
      combine(ledger, expenseChanges?.feedback ?: flowOf(emptyMap())) { records, changes ->
        records
            ?.takeIf { expenseChanges != null }
            ?.let { current ->
              current.snapshot.expenses
                  .filter { it.canChangeExpense(userId) }
                  .map { expense ->
                    val status =
                        if (expense.id in current.snapshot.pendingExpenseIds)
                            ExpenseFeedback.PENDING
                        else changes[expense.id]
                    ManagedExpense(
                        expense, current.members.associateWith { current.names[it] }, status)
                  }
            }
            .orEmpty()
      }

  /**
   * Queues changes to a current, eligible ledger record. Returns false for stale or invalid input.
   */
  internal fun changeExpense(expense: SharedExpense, change: ExpenseChange): Boolean {
    val repository = expenseChanges ?: return false
    val current = ledger.value ?: return false
    if (!expense.canChangeExpense(userId) ||
        expense !in current.snapshot.expenses ||
        expense.id in current.snapshot.pendingExpenseIds ||
        repository.feedback.value[expense.id] == ExpenseFeedback.PENDING)
        return false
    val participants = (change as? ExpenseChange.Edit)?.participants
    if (participants != null && !current.members.containsAll(participants)) return false
    return repository.queue(expense, change)
  }

  /** Single-debtor entries submitted by this user, including entries hidden by netting. */
  internal val ownManualDebts =
      ledger
          .map { records ->
            records?.snapshot?.expenses.orEmpty().filter {
              it.id in records?.submittedIds.orEmpty() && it.isManualDebtChangeableBy(userId)
            }
          }
          .distinctUntilChanged()

  private val availability = MutableStateFlow<SettlementUiState>(SettlementUiState.Loading)
  private val mutableState = MutableStateFlow<SettlementUiState>(SettlementUiState.Loading)
  val state = mutableState.asStateFlow()
  private val retries = MutableStateFlow(0)
  private var renderedLedger: Ledger? = null
  private var writeLifetime = SupervisorJob(viewModelScope.coroutineContext[Job])

  init {
    viewModelScope.launch {
      combine(ledger, submission, availability, edits, unconfirmedDebtIds) {
              records,
              payment,
              fallback,
              changes,
              unconfirmed ->
            if (records == null) fallback
            else {
              // An empty, unsynced ledger shows a zero balance: the screen flags it as cached.
              val snapshot = records.snapshot.withoutPendingExpenses(unconfirmed)
              val summary =
                  try {
                    withContext(calculationDispatcher) {
                      BalanceCalculator.calculate(snapshot, records.members)
                    }
                  } catch (cancelled: CancellationException) {
                    throw cancelled
                  } catch (error: Exception) {
                    Log.w(TAG, "Could not calculate settlement balances", error)
                    return@combine SettlementUiState.Error
                  }
              renderedLedger = records
              SettlementUiState.Ready(
                  userId,
                  summary,
                  payment,
                  records.names,
                  snapshot.isSynced,
                  snapshot.settlements,
                  snapshot.pendingSettlementIds,
                  changes.pending.keys,
                  snapshot.hasPendingWrites,
                  changes.failure,
                  records.members.toSet(),
                  records.photos,
              )
            }
          }
          .collect { mutableState.value = it }
    }
    viewModelScope.launch {
      combine(auth.session, retries) { session, _ -> session }
          .collectLatest { session ->
            ledger.value = null
            renderedLedger = null
            resetWriteObservation()
            availability.value = SettlementUiState.Loading
            val waiting = launch {
              delay(INITIAL_LOAD_TIMEOUT_MS)
              if (ledger.value == null) availability.value = SettlementUiState.Offline
            }
            try {
              val home = if (session?.uid == userId) households.getHousehold(householdId) else null
              if (home == null || home.type != FridgeType.SHARED || userId !in home.memberIds) {
                availability.value = SettlementUiState.Unavailable
              } else {
                val people =
                    profiles
                        ?.observeMembers(householdId)
                        ?.map { it.toMemberProfiles() }
                        ?.onStart { emit(MemberProfiles()) }
                        ?.catch { failure ->
                          if (failure is CancellationException) throw failure
                          Log.w(TAG, "Could not load settlement member names", failure)
                          emit(MemberProfiles())
                        } ?: flowOf(MemberProfiles())
                val submittedIds =
                    finances
                        .observeExpenseSubmissions(householdId, userId)
                        .onStart { emit(emptySet()) }
                        .catch { emit(emptySet()) }
                combine(
                        finances.observeHouseholdFinances(householdId),
                        people,
                        submittedIds,
                        { snapshot, members, ids ->
                          Ledger(snapshot, home.memberIds, members.names, ids, members.photos)
                        })
                    .collect { records ->
                      val snapshot = records.snapshot
                      require(snapshot.householdId == householdId)
                      if (snapshot.invalidRecordPaths.isNotEmpty()) {
                        renderedLedger = null
                        ledger.value = null
                        availability.value = SettlementUiState.InvalidData
                        resetWriteObservation()
                        waiting.cancel()
                        return@collect
                      }
                      observeWrites(snapshot)
                      ledger.value = records
                      waiting.cancel()
                    }
              }
            } catch (cancelled: CancellationException) {
              throw cancelled
            } catch (failure: Exception) {
              ledger.value = null
              availability.value =
                  if (failure is IllegalArgumentException) SettlementUiState.InvalidData
                  else SettlementUiState.Error
              resetWriteObservation()
              Log.w(TAG, "Could not observe settlement balances", failure)
            } finally {
              waiting.cancel()
            }
          }
    }
  }

  private fun observeWrites(snapshot: HouseholdFinanceSnapshot) {
    val removedDeferred =
        deferredRetries.removeAll { payment ->
          snapshot.settlements.any { it.matchesOperation(payment) }
        }
    val payment = submission.value.operation
    if (payment != null && snapshot.settlements.any { it.matchesOperation(payment) }) {
      finishSubmission()
    } else if (removedDeferred) {
      saveRetries()
    }
    val current = edits.value
    val finished =
        snapshot.settlements.filter { (it.voidedAt != null) == current.pending[it.id]?.voided }
    if (finished.isNotEmpty()) {
      edits.value = current.copy(pending = current.pending - finished.map { it.id }.toSet())
    }
  }

  /** Queues a valid payment for a current debt, including a confirmed overpayment. */
  fun settle(debt: Debt, amountCents: Long): Boolean {
    val ready = state.value as? SettlementUiState.Ready ?: return false
    val records = ledger.value ?: return false
    if (records !== renderedLedger ||
        submission.value.phase !in setOf(SettlementPhase.IDLE, SettlementPhase.REJECTED) ||
        debt.debtorId != userId ||
        debt !in ready.summary.debts ||
        debt.creditorId !in records.members ||
        !FinanceAmounts.isValidSettlementAmount(amountCents))
        return false
    val payment = Settlement(operationId(), householdId, userId, debt.creditorId, amountCents)
    send(payment, retry = false)
    return true
  }

  /** Verifies the original payment by ID before attempting another create. */
  fun retrySettlement() {
    val payment = submission.value.operation ?: return
    if (ledger.value == null || submission.value.phase != SettlementPhase.FAILED) return
    send(payment, retry = true)
  }

  /** Queues the requested void or restore once for the payer of a visible settlement. */
  fun setSettlementVoided(settlement: Settlement, voided: Boolean) {
    val records = ledger.value ?: return
    val current = records.snapshot.settlements.firstOrNull { it.id == settlement.id } ?: return
    if (current.payerId != userId) {
      edits.value = edits.value.copy(failure = SettlementWriteFailure.ONLY_PAYER)
      return
    }
    if (!current.matchesOperation(settlement) ||
        (current.voidedAt != null) == voided ||
        current.id in edits.value.pending)
        return
    val request = VoidRequest(voided)
    edits.value =
        edits.value.copy(pending = edits.value.pending + (current.id to request), failure = null)
    viewModelScope.launch(writeLifetime) {
      try {
        finances.setSettlementVoided(current, voided)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        Log.w(TAG, "Could not change settlement void status", error)
        val failure =
            if (voided) SettlementWriteFailure.VOID_REJECTED
            else SettlementWriteFailure.RESTORE_REJECTED
        edits.value = edits.value.copy(failure = failure)
      } finally {
        val latest = edits.value
        if (latest.pending[current.id] === request) {
          edits.value = latest.copy(pending = latest.pending - current.id)
        }
      }
    }
  }

  private fun saveRetries() {
    val payments = listOfNotNull(submission.value.operation) + deferredRetries
    if (payments.isEmpty()) {
      savedState.remove<ArrayList<String>>(savedKey)
    } else {
      savedState[savedKey] =
          ArrayList(payments.flatMap { listOf(it.id, it.recipientId, it.amountCents.toString()) })
    }
  }

  private fun finishSubmission(phase: SettlementPhase = SettlementPhase.IDLE) {
    val next = deferredRetries.removeFirstOrNull()
    submission.value =
        if (next == null) SettlementSubmission(phase)
        else SettlementSubmission(SettlementPhase.FAILED, next)
    saveRetries()
  }

  private fun keepForRetry(payment: Settlement) {
    val snapshot = ledger.value?.snapshot
    if (snapshot != null &&
        payment.id !in snapshot.pendingSettlementIds &&
        snapshot.settlements.any { it.matchesOperation(payment) })
        return
    val active = submission.value.operation
    if (active == null || active == payment) {
      submission.value = SettlementSubmission(SettlementPhase.FAILED, payment)
    } else {
      deferredRetries.addLast(payment)
    }
    saveRetries()
  }

  private fun send(payment: Settlement, retry: Boolean) {
    edits.value = edits.value.copy(failure = null)
    submission.value = SettlementSubmission(SettlementPhase.SUBMITTING, payment)
    saveRetries()
    viewModelScope.launch(writeLifetime) {
      try {
        val acknowledged =
            if (retry) finances.retrySettlement(payment) else finances.recordSettlement(payment)
        check(acknowledged.matchesOperation(payment)) { "Settlement acknowledgement mismatch" }
        if (submission.value.operation == payment) {
          if (retry) finishSubmission()
          else
              submission.value =
                  SettlementSubmission(SettlementPhase.AWAITING_CONFIRMATION, payment)
        }
      } catch (cancelled: CancellationException) {
        if (submission.value.operation == payment) {
          submission.value = SettlementSubmission(SettlementPhase.FAILED, payment)
        }
        throw cancelled
      } catch (error: SettlementRejectedException) {
        Log.w(TAG, "Settlement creation refused", error)
        if (submission.value.operation == payment) finishSubmission(SettlementPhase.REJECTED)
        else edits.value = edits.value.copy(failure = SettlementWriteFailure.CREATION_REJECTED)
      } catch (error: Exception) {
        Log.w(TAG, "Settlement creation could not be confirmed", error)
        keepForRetry(payment)
      }
    }
  }

  private fun resetWriteObservation() {
    // Cancelling the waiter leaves writes already queued in the Firestore SDK.
    writeLifetime.cancel()
    writeLifetime = SupervisorJob(viewModelScope.coroutineContext[Job])
    edits.value = Edits()
    if (submission.value.phase == SettlementPhase.REJECTED) finishSubmission()
  }

  fun retryLoading() {
    if (state.value == SettlementUiState.Error || state.value == SettlementUiState.Offline)
        retries.value += 1
  }

  companion object {
    /** Time before a missing server result is presented as offline while observation continues. */
    internal const val INITIAL_LOAD_TIMEOUT_MS = 10_000L

    private const val TAG = "SettlementViewModel"
    private const val SAVED_PAYMENT_FIELDS = 3
  }
}
