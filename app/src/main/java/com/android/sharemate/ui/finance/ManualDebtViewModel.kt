// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.finance.EqualSplit
import com.android.sharemate.model.finance.FinanceAmounts.MAX_EXPENSE_CENTS
import com.android.sharemate.model.finance.FinanceFields.MANUAL_DEBT_ID_PREFIX
import com.android.sharemate.model.finance.ManualDebtChange
import com.android.sharemate.model.finance.ManualDebtDirection
import com.android.sharemate.model.finance.ManualDebtQueue
import com.android.sharemate.model.finance.ManualDebtStatus
import com.android.sharemate.model.finance.SharedExpense
import com.android.sharemate.model.finance.isManualDebtOf
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

/** Coordinates manual submissions of [userId] in [householdId], in either debt direction. */
internal class ManualDebtViewModel(
    private val queue: ManualDebtQueue,
    private val householdId: String,
    private val userId: String,
    private val operationId: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {
  private val saving = MutableStateFlow(false)
  private val localError = MutableStateFlow(false)
  private val status =
      queue.observe(householdId, userId).stateIn(viewModelScope, SharingStarted.Eagerly, null)
  val state =
      combine(status, saving, localError) { stored, accepting, failed ->
            when {
              accepting -> ManualDebtStatus.SAVING
              stored == ManualDebtStatus.PENDING -> ManualDebtStatus.PENDING
              failed -> ManualDebtStatus.FAILED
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
    if (members.isEmpty() ||
        members.any { it.isBlank() || it == userId } ||
        (direction == ManualDebtDirection.I_OWE && members.size != 1) ||
        amountCents !in members.size.toLong()..MAX_EXPENSE_CENTS)
        return false
    val (creditor, shares) =
        when (direction) {
          ManualDebtDirection.I_OWE -> members.single() to mapOf(userId to amountCents)
          ManualDebtDirection.OWED_TO_ME -> userId to EqualSplit.shares(amountCents, members)
        }
    val expense =
        SharedExpense(
            "$MANUAL_DEBT_ID_PREFIX${operationId()}", householdId, creditor, amountCents, shares)
    return queueWrite { queue.enqueue(expense, userId, names) }
  }

  /** Queues a corrected amount and creditor against the exact debt shown in confirmation. */
  fun correct(original: SharedExpense, recipient: String, amount: Long, name: String): Boolean {
    if (!validDebt(recipient, amount)) return false
    val replacement =
        SharedExpense(original.id, householdId, recipient, amount, mapOf(userId to amount))
    if (replacement == original) return false
    return change(original, replacement, name)
  }

  /** Queues deletion of the confirmed entry, leaving existing payments in the ledger. */
  fun delete(original: SharedExpense, name: String): Boolean = change(original, null, name)

  private fun change(original: SharedExpense, replacement: SharedExpense?, name: String): Boolean {
    if (original.householdId != householdId || !original.isManualDebtOf(userId)) return false
    return queueWrite {
      queue.enqueueChange(ManualDebtChange(operationId(), original, replacement), name)
    }
  }

  private fun validDebt(recipient: String, amount: Long): Boolean =
      recipient.isNotBlank() && recipient != userId && amount in 1..MAX_EXPENSE_CENTS

  private fun queueWrite(write: suspend () -> Unit): Boolean {
    val current = status.value
    if (current == null || current == ManualDebtStatus.PENDING || saving.value) return false
    saving.value = true
    localError.value = false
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
