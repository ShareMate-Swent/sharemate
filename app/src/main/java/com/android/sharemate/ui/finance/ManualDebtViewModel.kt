// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.finance.DirectExpenseRepository
import com.android.sharemate.model.finance.EqualSplit
import com.android.sharemate.model.finance.FinanceAmounts.MAX_EXPENSE_CENTS
import com.android.sharemate.model.finance.FinanceFields.MANUAL_DEBT_ID_PREFIX
import com.android.sharemate.model.finance.ManualDebtChange
import com.android.sharemate.model.finance.ManualDebtDirection
import com.android.sharemate.model.finance.ManualDebtQueue
import com.android.sharemate.model.finance.ManualDebtStatus
import com.android.sharemate.model.finance.SharedExpense
import com.android.sharemate.model.finance.isValidFor
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

/**
 * Coordinates manual debts for [userId] in [householdId]. The signed-in flow retains this model so
 * it can report the server's result even if the user leaves Balances after local acceptance.
 */
internal class ManualDebtViewModel(
    private val queue: ManualDebtQueue,
    private val directExpenses: DirectExpenseRepository?,
    private val householdId: String,
    private val userId: String,
    private val operationId: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {
  private val saving = MutableStateFlow(false)
  private val localError = MutableStateFlow(false)
  private val directStatus = MutableStateFlow<ManualDebtStatus?>(null)

  /** Whether Firestore confirmed the last direct creditor write. */
  val creditorDebtConfirmed = directStatus.map { it == ManualDebtStatus.RECORDED }

  private val status =
      queue.observe(householdId, userId).stateIn(viewModelScope, SharingStarted.Eagerly, null)
  val state =
      combine(status, saving, localError, directStatus) { stored, accepting, failed, direct ->
            when {
              accepting -> ManualDebtStatus.SAVING
              stored == ManualDebtStatus.PENDING -> ManualDebtStatus.PENDING
              failed -> ManualDebtStatus.FAILED
              direct != null -> direct
              stored == ManualDebtStatus.FAILED -> ManualDebtStatus.IDLE
              else -> stored
            }
          }
          .stateIn(viewModelScope, SharingStarted.Eagerly, null)

  /** Queues that the user owes [member] [amountCents]; see the [submit] overload. */
  fun submit(
      member: String,
      amountCents: Long,
      name: String,
      direction: ManualDebtDirection = ManualDebtDirection.I_OWE
  ): Boolean = submit(setOf(member), amountCents, direction, name)

  /**
   * Queues a debt of [amountCents] between the user and [members] in [direction]. With
   * [ManualDebtDirection.OWED_TO_ME] the total is split equally between [members]; with
   * [ManualDebtDirection.I_OWE] there must be exactly one member. [names] labels the members in the
   * sync result. Returns false for invalid input, including a total too small to give every member
   * a cent, and ignores repeats while a write is pending.
   */
  fun submit(
      members: Set<String>,
      amountCents: Long,
      direction: ManualDebtDirection,
      names: String
  ): Boolean {
    val id = operationId()
    if (direction == ManualDebtDirection.I_OWE || directExpenses == null) {
      val expense =
          debt("$MANUAL_DEBT_ID_PREFIX$id", members, amountCents, direction) ?: return false
      return queueWrite { queue.enqueue(expense, userId, names) }
    }
    val expense = debt(id, members, amountCents, direction) ?: return false
    return queueWrite {
      val queued = directExpenses.queueNewExpense(expense)
      directStatus.value = ManualDebtStatus.PENDING
      viewModelScope.launch {
        directStatus.value =
            if (queued.confirmation.await().isSuccess) ManualDebtStatus.RECORDED
            else ManualDebtStatus.FAILED
      }
    }
  }

  /** The user's side of [debt]: its creditor ([ManualDebtDirection.OWED_TO_ME]) or a debtor. */
  fun directionOf(debt: SharedExpense): ManualDebtDirection =
      if (debt.paidBy == userId) ManualDebtDirection.OWED_TO_ME else ManualDebtDirection.I_OWE

  /**
   * Queues a correction of [original], which the user recorded, to [amount] between the user and
   * [members], keeping the user on the same side of the debt. [names] labels the members in the
   * sync result. Returns false for invalid input or an unchanged debt.
   */
  fun correct(original: SharedExpense, members: Set<String>, amount: Long, names: String): Boolean {
    val replacement = debt(original.id, members, amount, directionOf(original)) ?: return false
    if (replacement == original) return false
    return change(original, replacement, names)
  }

  /** Queues deletion of the confirmed entry, leaving existing payments in the ledger. */
  fun delete(original: SharedExpense, names: String): Boolean = change(original, null, names)

  /** Builds a direct creditor expense or a legacy record for the callable and its corrections. */
  private fun debt(
      id: String,
      members: Set<String>,
      amountCents: Long,
      direction: ManualDebtDirection
  ): SharedExpense? {
    if (members.isEmpty() ||
        members.any { it.isBlank() || it == userId } ||
        (direction == ManualDebtDirection.I_OWE && members.size != 1) ||
        amountCents !in members.size.toLong()..MAX_EXPENSE_CENTS)
        return null
    return when (direction) {
      ManualDebtDirection.I_OWE ->
          SharedExpense(
              id, householdId, members.single(), amountCents, mapOf(userId to amountCents))
      ManualDebtDirection.OWED_TO_ME ->
          if (id.startsWith(MANUAL_DEBT_ID_PREFIX))
              SharedExpense(
                  id, householdId, userId, amountCents, EqualSplit.shares(amountCents, members))
          else SharedExpense.fromParticipants(id, householdId, userId, amountCents, members)
    }
  }

  private fun change(original: SharedExpense, replacement: SharedExpense?, names: String): Boolean {
    if (original.householdId != householdId) return false
    val change = ManualDebtChange(operationId(), original, replacement)
    if (!change.isValidFor(userId)) return false
    return queueWrite { queue.enqueueChange(change, userId, names) }
  }

  private fun queueWrite(write: suspend () -> Unit): Boolean {
    val current = status.value
    if (current == null ||
        current == ManualDebtStatus.PENDING ||
        directStatus.value == ManualDebtStatus.PENDING ||
        saving.value)
        return false
    saving.value = true
    localError.value = false
    directStatus.value = null
    viewModelScope.launch {
      try {
        write()
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        localError.value = true
      } finally {
        saving.value = false
      }
    }
    return true
  }
}
