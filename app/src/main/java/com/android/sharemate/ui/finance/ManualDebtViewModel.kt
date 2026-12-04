// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.finance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.finance.FinanceAmounts.MAX_EXPENSE_CENTS
import com.android.sharemate.model.finance.FinanceFields.MANUAL_DEBT_ID_PREFIX
import com.android.sharemate.model.finance.ManualDebtQueue
import com.android.sharemate.model.finance.ManualDebtStatus
import com.android.sharemate.model.finance.SharedExpense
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
              else -> stored
            }
          }
          .stateIn(viewModelScope, SharingStarted.Eagerly, null)

  /** Accepts valid input for local queueing and ignores repeats while a write is pending. */
  fun submit(recipient: String, amountCents: Long): Boolean {
    val current = status.value
    if (current == null ||
        current == ManualDebtStatus.PENDING ||
        saving.value ||
        recipient.isBlank() ||
        recipient == debtorId ||
        amountCents !in 1..MAX_EXPENSE_CENTS)
        return false
    val expense =
        SharedExpense(
            "$MANUAL_DEBT_ID_PREFIX${operationId()}",
            householdId,
            recipient,
            amountCents,
            mapOf(debtorId to amountCents))
    saving.value = true
    localError.value = false
    viewModelScope.launch {
      try {
        queue.enqueue(expense)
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
