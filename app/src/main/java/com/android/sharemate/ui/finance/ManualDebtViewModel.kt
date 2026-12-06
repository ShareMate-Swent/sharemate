// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.finance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.finance.FinanceAmounts.MAX_EXPENSE_CENTS
import com.android.sharemate.model.finance.FinanceFields.MANUAL_DEBT_ID_PREFIX
import com.android.sharemate.model.finance.ManualDebtChange
import com.android.sharemate.model.finance.ManualDebtQueue
import com.android.sharemate.model.finance.ManualDebtStatus
import com.android.sharemate.model.finance.SharedExpense
import com.android.sharemate.model.finance.isManualDebtOf
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

/** Coordinates manual submissions within one account and household. */
internal class ManualDebtViewModel(
    private val queue: ManualDebtQueue,
    private val householdId: String,
    private val debtorId: String,
    private val operationId: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {
  private val saving = MutableStateFlow(false)
  private val localError = MutableStateFlow(false)
  private val status =
      queue.observe(householdId, debtorId).stateIn(viewModelScope, SharingStarted.Eagerly, null)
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

  /** Accepts valid input for local queueing and ignores repeats while a write is pending. */
  fun submit(recipient: String, amountCents: Long, creditorName: String = recipient): Boolean {
    if (!validDebt(recipient, amountCents)) return false
    val expense =
        SharedExpense(
            "$MANUAL_DEBT_ID_PREFIX${operationId()}",
            householdId,
            recipient,
            amountCents,
            mapOf(debtorId to amountCents))
    return queueWrite { queue.enqueue(expense, creditorName) }
  }

  /** Queues a corrected amount and creditor against the exact debt shown in confirmation. */
  fun correct(original: SharedExpense, recipient: String, amount: Long, name: String): Boolean {
    if (!validDebt(recipient, amount)) return false
    val replacement =
        SharedExpense(original.id, householdId, recipient, amount, mapOf(debtorId to amount))
    if (replacement == original) return false
    return change(original, replacement, name)
  }

  /** Queues deletion of the confirmed entry, leaving existing payments in the ledger. */
  fun delete(original: SharedExpense, name: String): Boolean = change(original, null, name)

  private fun change(original: SharedExpense, replacement: SharedExpense?, name: String): Boolean {
    if (original.householdId != householdId || !original.isManualDebtOf(debtorId)) return false
    return queueWrite {
      queue.enqueueChange(ManualDebtChange(operationId(), original, replacement), name)
    }
  }

  private fun validDebt(recipient: String, amount: Long): Boolean =
      recipient.isNotBlank() && recipient != debtorId && amount in 1..MAX_EXPENSE_CENTS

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
